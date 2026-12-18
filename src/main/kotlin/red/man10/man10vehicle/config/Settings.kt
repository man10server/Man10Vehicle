package red.man10.man10vehicle.config

import org.bukkit.Material
import org.bukkit.World
import org.bukkit.configuration.ConfigurationSection
import red.man10.man10vehicle.model.PaintColor
import red.man10.man10vehicle.model.PaintSpec
import red.man10.man10vehicle.model.VehicleModel
import red.man10.man10vehicle.payment.Cost
import red.man10.man10vehicle.payment.TicketSpec
import red.man10.man10vehicle.upgrade.Tuning
import red.man10.man10vehicle.upgrade.Upgrade
import red.man10.man10vehicle.upgrade.UpgradeSpec
import red.man10.man10vehicle.vehicle.Performance

data class MysqlSettings(
    val host: String,
    val port: Int,
    val database: String,
    val user: String,
    val password: String,
) {
    // MySQL 8 hands out its public key for the default password exchange only when the client allows it.
    val jdbcUrl: String
        get() = "jdbc:mysql://$host:$port/$database?useSSL=false&allowPublicKeyRetrieval=true&characterEncoding=utf8"
}

data class Settings(
    val mysql: MysqlSettings,
    /** How long a vehicle stays out with nobody riding it, in seconds. */
    val idleSeconds: Int,
    /** How many ticks pass between two times a vehicle with wheels of its own is drawn anew as it stands. */
    val wheelUpdateTicks: Int,
    /** The vehicles on offer, by their name in config.yml and in the order it lists them. */
    val models: Map<String, VehicleModel>,
    private val upgrades: Map<Upgrade, UpgradeSpec>,
    /** Share of its top speed from which a vehicle that runs into something is damaged by it. */
    val crashSpeed: Double,
    /** How many blocks a vehicle falls, at the least, to be damaged by landing. */
    val fallHeight: Double,
    /** What it costs to mend a damaged vehicle, however damaged it is. */
    val repairCost: Cost,
    val ticket: TicketSpec,
    val paint: PaintSpec,
    /** The names of the worlds vehicles may be used in, as config.yml writes them. In no other world can one be brought out. */
    val allowedWorlds: List<String>,
) {

    /** Whether vehicles may be used in [world]. Capitals in its name do not matter. */
    fun allows(world: World): Boolean = allowedWorlds.any { it.equals(world.name, ignoreCase = true) }

    /** The model called [id] in config.yml, or null when it lists none by that name. */
    fun model(id: String): VehicleModel? = models[id]

    fun upgrade(upgrade: Upgrade): UpgradeSpec = upgrades.getValue(upgrade)

    /** What it costs a vehicle of [model] to take [upgrade] from [level] to the next. */
    fun upgradeCost(model: VehicleModel, upgrade: Upgrade, level: Int): Cost =
        upgrade(upgrade).costAfter(level) * model.priceMultiplier

    /** How a vehicle of [model] drives once [tuning] has been done to it. */
    fun performance(model: VehicleModel, tuning: Tuning): Performance {
        fun effect(upgrade: Upgrade) = upgrade(upgrade).effect(tuning.level(upgrade))
        val stock = model.performance
        return Performance(
            maxSpeed = stock.maxSpeed * effect(Upgrade.SPEED),
            acceleration = stock.acceleration * effect(Upgrade.ACCELERATION),
            turnRate = stock.turnRate * effect(Upgrade.HANDLING),
            braking = stock.braking * effect(Upgrade.BRAKING),
            boost = stock.boost * effect(Upgrade.NITRO),
        )
    }

    /** The chance that a crash does no damage to a vehicle [tuning] has been done to. */
    fun toughness(tuning: Tuning): Double = upgrade(Upgrade.TOUGHNESS).effect(tuning.level(Upgrade.TOUGHNESS))

    /** Whether the key of a vehicle [tuning] has been done to glints. */
    fun keyGlints(tuning: Tuning): Boolean = upgrade(Upgrade.KEY_GLINT).effect(tuning.level(Upgrade.KEY_GLINT)) > 0.0

    companion object {
        /** Throws [IllegalArgumentException] with a readable reason when config.yml is unusable. */
        fun parse(config: ConfigurationSection): Settings {
            // Either the models the file lists or the ones bundled with the plugin, never a mix of the two.
            val listed = (if (config.isSet("models")) config else config.defaultSection)?.getConfigurationSection("models")
            requireNotNull(listed) { "models がありません" }
            val models = listed.getKeys(false).associateWithTo(LinkedHashMap()) { id ->
                val section = requireNotNull(listed.get(id, null) as? ConfigurationSection) { "models.$id に車種の設定を書いてください" }
                VehicleModel.parse(id, section, "models.$id")
            }
            val mysql = MysqlSettings(
                host = config.getString("mysql.host") ?: "localhost",
                port = config.getInt("mysql.port", 3306),
                database = config.getString("mysql.database") ?: "man10_vehicle",
                user = config.getString("mysql.user") ?: "root",
                password = config.getString("mysql.password") ?: "",
            )
            val idleSeconds = config.getInt("idle_seconds")
            require(idleSeconds >= 1) { "idle_seconds は 1 以上にしてください（現在の値: $idleSeconds）" }
            val wheelUpdateTicks = config.getInt("wheel_update_ticks")
            require(wheelUpdateTicks in 1..MAX_WHEEL_UPDATE_TICKS) {
                "wheel_update_ticks は 1〜$MAX_WHEEL_UPDATE_TICKS にしてください（現在の値: $wheelUpdateTicks）"
            }
            val upgrades = Upgrade.entries.associateWith { upgrade ->
                val path = "upgrades.${upgrade.key}"
                val effects = config.getDoubleList("$path.effects")
                val allowed = if (upgrade.multiplies) Double.MIN_VALUE..Double.MAX_VALUE else 0.0..1.0
                require(effects.isNotEmpty() && effects.all { it in allowed }) {
                    "$path.effects には、レベル 0 から順に各レベルの値を書いてください（値は" +
                        (if (upgrade.multiplies) " 0 より大きい数" else " 0〜1 ") + "）"
                }
                val costs = config.getMapList("$path.costs").mapIndexed { index, map ->
                    Cost.parse(map, "$path.costs[$index]")
                }
                require(costs.size == effects.size - 1) {
                    "$path.costs には、レベル 1 以降の ${effects.size - 1} レベル分の費用を書いてください（現在 ${costs.size} 個）"
                }
                UpgradeSpec(effects, costs)
            }
            val crashSpeed = config.getDouble("crash.damage_speed")
            require(crashSpeed > 0.0 && crashSpeed <= 1.0) { "crash.damage_speed は 0 より大きく 1 以下にしてください（現在の値: $crashSpeed）" }
            val fallHeight = config.getDouble("crash.fall_height")
            require(fallHeight > 0.0) { "crash.fall_height は 0 より大きくしてください（現在の値: $fallHeight）" }
            val ticketMaterial = config.getString("ticket.material").orEmpty()
            val ticket = TicketSpec(
                material = requireNotNull(Material.matchMaterial(ticketMaterial)?.takeIf { it.isItem && !it.isAir }) {
                    "ticket.material: $ticketMaterial というアイテムはありません"
                },
                name = config.getString("ticket.name").orEmpty(),
                lore = config.getStringList("ticket.lore"),
                customModelData = config.getInt("ticket.custom_model_data"),
            )
            require(ticket.name.isNotBlank()) { "ticket.name を書いてください" }
            require(ticket.customModelData >= 0) { "ticket.custom_model_data は 0 以上にしてください（現在の値: ${ticket.customModelData}）" }
            val paintColors = config.getMapList("paint.colors").mapIndexed { index, color ->
                val at = "paint.colors[$index]"
                val name = color["name"]?.toString()
                require(!name.isNullOrBlank()) { "$at.name を書いてください" }
                PaintColor(name, PaintSpec.parseColor(color["color"], "$at.color"))
            }
            require(paintColors.size in 1..PaintSpec.MAX_COLORS) { "paint.colors の色は 1〜${PaintSpec.MAX_COLORS} 個にしてください（現在 ${paintColors.size} 個）" }
            val paint = PaintSpec(costAt(config, "paint.cost"), paintColors)
            val repairCost = costAt(config, "repair.cost")
            return Settings(
                mysql,
                idleSeconds,
                wheelUpdateTicks,
                models,
                upgrades,
                crashSpeed,
                fallHeight,
                repairCost,
                ticket,
                paint,
                config.getStringList("allowed_worlds"),
            )
        }

        /**
         * The price written at [path]. A section's own values leave out the defaults bundled with the plugin,
         * so a config.yml without the price is read from those instead; mixing the two would add the bundled
         * money to a price set in tickets.
         */
        private fun costAt(config: ConfigurationSection, path: String): Cost {
            val source = if (config.isSet(path)) config else config.defaultSection
            val section = requireNotNull(source?.getConfigurationSection(path)) { "$path がありません" }
            return Cost.parse(section.getValues(false), path)
        }

        // Told any less often, a wheel at speed would roll more than half a turn between two times, and seem to roll backwards.
        private const val MAX_WHEEL_UPDATE_TICKS = 5
    }
}

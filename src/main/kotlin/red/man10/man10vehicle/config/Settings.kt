package red.man10.man10vehicle.config

import org.bukkit.Material
import org.bukkit.World
import org.bukkit.configuration.ConfigurationSection
import red.man10.man10vehicle.body.BodySpec
import red.man10.man10vehicle.body.BodyType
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
    /** How long a registered vehicle stays out with nobody riding it, in seconds. */
    val idleSeconds: Int,
    /** Whether players shrink to the scale of the body while they ride it. */
    val shrinkRiders: Boolean,
    private val bodies: Map<BodyType, BodySpec>,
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
    /** The names of the worlds vehicles may be used in, as config.yml writes them. In no other world can one be brought out. */
    val allowedWorlds: List<String>,
) {

    /** Whether vehicles may be used in [world]. Capitals in its name do not matter. */
    fun allows(world: World): Boolean = allowedWorlds.any { it.equals(world.name, ignoreCase = true) }

    fun body(type: BodyType): BodySpec = bodies.getValue(type)

    fun upgrade(upgrade: Upgrade): UpgradeSpec = upgrades.getValue(upgrade)

    /** What it costs a body of class [type] to take [upgrade] from [level] to the next. */
    fun upgradeCost(type: BodyType, upgrade: Upgrade, level: Int): Cost =
        upgrade(upgrade).costAfter(level) * body(type).priceMultiplier

    /** How a body of class [type] drives once [tuning] has been done to it. */
    fun performance(type: BodyType, tuning: Tuning): Performance {
        fun effect(upgrade: Upgrade) = upgrade(upgrade).effect(tuning.level(upgrade))
        val stock = body(type).performance
        return Performance(
            maxSpeed = stock.maxSpeed * effect(Upgrade.SPEED),
            acceleration = stock.acceleration * effect(Upgrade.ACCELERATION),
            turnRate = stock.turnRate * effect(Upgrade.HANDLING),
            braking = stock.braking * effect(Upgrade.BRAKING),
        )
    }

    /** The chance that a crash does no damage to a vehicle [tuning] has been done to. */
    fun toughness(tuning: Tuning): Double = upgrade(Upgrade.TOUGHNESS).effect(tuning.level(Upgrade.TOUGHNESS))

    /** Whether the key of a vehicle [tuning] has been done to glints. */
    fun keyGlints(tuning: Tuning): Boolean = upgrade(Upgrade.KEY_GLINT).effect(tuning.level(Upgrade.KEY_GLINT)) > 0.0

    /** Seats of the roomiest body class. */
    val maxSeats: Int get() = bodies.values.maxOf { it.seats }

    companion object {
        /** Throws [IllegalArgumentException] with a readable reason when config.yml is unusable. */
        fun parse(config: ConfigurationSection): Settings {
            val bodies = BodyType.entries.associateWith { type ->
                val path = "bodies.${type.key}"
                val spec = BodySpec(
                    width = config.getInt("$path.width"),
                    length = config.getInt("$path.length"),
                    height = config.getInt("$path.height"),
                    displayWidth = config.getDouble("$path.display_width"),
                    seats = config.getInt("$path.seats"),
                    performance = Performance(
                        maxSpeed = config.getDouble("$path.performance.max_speed"),
                        acceleration = config.getDouble("$path.performance.acceleration"),
                        turnRate = config.getDouble("$path.performance.turn_rate"),
                        braking = config.getDouble("$path.performance.braking"),
                    ),
                    durability = config.getInt("$path.durability"),
                    priceMultiplier = config.getDouble("$path.price_multiplier"),
                    registrationCost = costAt(config, "$path.registration_cost"),
                )
                require(spec.priceMultiplier > 0.0) { "$path.price_multiplier must be more than 0, got ${spec.priceMultiplier}" }
                require(spec.durability >= 1) { "$path.durability must be 1 or more, got ${spec.durability}" }
                require(spec.width in 1..MAX_SIZE && spec.length in 1..MAX_SIZE && spec.height in 1..MAX_SIZE) {
                    "$path: width, length and height must be between 1 and $MAX_SIZE"
                }
                require(spec.displayWidth > 0.0) { "$path.display_width must be more than 0, got ${spec.displayWidth}" }
                require(spec.seats >= 1) { "$path.seats must be 1 or more, got ${spec.seats}" }
                val performance = spec.performance
                require(
                    performance.maxSpeed > 0.0 && performance.acceleration > 0.0 &&
                        performance.turnRate > 0.0 && performance.braking > 0.0,
                ) { "$path.performance: max_speed, acceleration, turn_rate and braking must all be more than 0" }
                spec
            }
            // Either the models the file lists or the ones bundled with the plugin, never a mix of the two.
            val listed = (if (config.isSet("models")) config else config.defaultSection)?.getConfigurationSection("models")
            requireNotNull(listed) { "models is missing" }
            val models = listed.getKeys(false).associateWithTo(LinkedHashMap()) { id ->
                val section = requireNotNull(listed.get(id, null) as? ConfigurationSection) { "models.$id must describe a model" }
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
            require(idleSeconds >= 1) { "idle_seconds must be 1 or more, got $idleSeconds" }
            val upgrades = Upgrade.entries.associateWith { upgrade ->
                val path = "upgrades.${upgrade.key}"
                val effects = config.getDoubleList("$path.effects")
                val allowed = if (upgrade.multiplies) Double.MIN_VALUE..Double.MAX_VALUE else 0.0..1.0
                require(effects.isNotEmpty() && effects.all { it in allowed }) {
                    "$path.effects must list a value for every level, starting with level 0, " +
                        if (upgrade.multiplies) "each above 0" else "each from 0 to 1"
                }
                val costs = config.getMapList("$path.costs").mapIndexed { index, map ->
                    Cost.parse(map, "$path.costs[$index]")
                }
                require(costs.size == effects.size - 1) {
                    "$path.costs must list a price for each of the ${effects.size - 1} levels above 0, got ${costs.size}"
                }
                UpgradeSpec(effects, costs)
            }
            val crashSpeed = config.getDouble("crash.damage_speed")
            require(crashSpeed > 0.0 && crashSpeed <= 1.0) { "crash.damage_speed must be above 0 and at most 1, got $crashSpeed" }
            val fallHeight = config.getDouble("crash.fall_height")
            require(fallHeight > 0.0) { "crash.fall_height must be more than 0, got $fallHeight" }
            val ticketMaterial = config.getString("ticket.material").orEmpty()
            val ticket = TicketSpec(
                material = requireNotNull(Material.matchMaterial(ticketMaterial)?.takeIf { it.isItem && !it.isAir }) {
                    "ticket.material: $ticketMaterial is not an item"
                },
                name = config.getString("ticket.name").orEmpty(),
                lore = config.getStringList("ticket.lore"),
                customModelData = config.getInt("ticket.custom_model_data"),
            )
            require(ticket.name.isNotBlank()) { "ticket.name must not be empty" }
            require(ticket.customModelData >= 0) { "ticket.custom_model_data must not be negative, got ${ticket.customModelData}" }
            val repairCost = costAt(config, "repair.cost")
            return Settings(
                mysql,
                idleSeconds,
                config.getBoolean("shrink_riders"),
                bodies,
                models,
                upgrades,
                crashSpeed,
                fallHeight,
                repairCost,
                ticket,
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
            val section = requireNotNull(source?.getConfigurationSection(path)) { "$path is missing" }
            return Cost.parse(section.getValues(false), path)
        }

        // Far beyond any sensible vehicle; only keeps a typo from turning a capture into a huge scan.
        private const val MAX_SIZE = 64
    }
}

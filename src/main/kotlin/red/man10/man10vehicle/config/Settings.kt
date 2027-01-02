package red.man10.man10vehicle.config

import org.bukkit.Material
import org.bukkit.World
import org.bukkit.configuration.ConfigurationSection
import red.man10.man10vehicle.garage.KeySpec
import red.man10.man10vehicle.garage.VoucherSpec
import red.man10.man10vehicle.model.Appearance
import red.man10.man10vehicle.model.PaintColor
import red.man10.man10vehicle.model.PaintSpec
import red.man10.man10vehicle.model.VehicleModel
import red.man10.man10vehicle.payment.Cost
import red.man10.man10vehicle.payment.TicketSpec
import red.man10.man10vehicle.upgrade.Tuning
import red.man10.man10vehicle.upgrade.Upgrade
import red.man10.man10vehicle.upgrade.UpgradeSpec
import red.man10.man10vehicle.vehicle.LampGlow
import red.man10.man10vehicle.vehicle.LampGlowSpec
import red.man10.man10vehicle.vehicle.Performance

data class MysqlSettings(
    /** false なら、データベースを使わずに、車をサーバーのメモリーに置く。 */
    val enabled: Boolean,
    val host: String,
    val port: Int,
    val database: String,
    val user: String,
    val password: String,
) {
    // MySQL 8 は、既定のパスワード認証で使う公開鍵を、クライアントが許可したときにしか渡さない。
    val jdbcUrl: String
        get() = "jdbc:mysql://$host:$port/$database?useSSL=false&allowPublicKeyRetrieval=true&characterEncoding=utf8"
}

/** 車の展示の設定。[worlds] は展示できるワールドの名前、[limit] は 1 人が同時に展示できる台数。 */
data class ParkingSpec(val worlds: List<String>, val limit: Int) {
    /** [world] に展示できるか。ワールド名の大文字と小文字は区別しない。 */
    fun allows(world: World): Boolean = worlds.any { it.equals(world.name, ignoreCase = true) }
}

/**
 * サーキットモードの設定。[worlds] はサーキットモードにするワールドの名前、[speed] はそこで前に走るときの最高速度に掛ける倍率。
 */
data class CircuitSpec(val worlds: List<String>, val speed: Double)

data class Settings(
    val mysql: MysqlSettings,
    /** だれも乗っていない車を出したままにしておく時間（秒）。 */
    val idleSeconds: Int,
    /** タイヤを車体と別に表示する車を、今の状態に合わせて表示し直す間隔（tick）。 */
    val wheelUpdateTicks: Int,
    /** 車が曲がったとき、乗っている人の視線も同じだけ回すかどうか。 */
    val turnView: Boolean,
    /** ハンドルを切り始めてから、いっぱいまで切れるまでの時間（tick）。 */
    val steeringTicks: Int,
    /** 販売する車種。config.yml での名前をキーにして、config.yml に書かれた順に並べる。 */
    val models: Map<String, VehicleModel>,
    /** ファイルに誤りがあって使えない車種の、名前と、ファイルの名前つきの理由。 */
    val broken: Map<String, String>,
    private val upgrades: Map<Upgrade, UpgradeSpec>,
    /** 強化のレベルを下げる費用。そのレベルに上げたときの費用に対する割合で表す。 */
    val downgradeRate: Double,
    /** 何かにぶつかった車がダメージを受ける速さの下限。その車のふだんの最高速度に対する割合で表す。 */
    val crashSpeed: Double,
    /** 着地で車がダメージを受ける、最小の落下距離（ブロック）。 */
    val fallHeight: Double,
    /** 車が一度で廃車になる、水や溶岩の深さ（ブロック）。0 なら、浸かっても廃車にならない。 */
    val sinkDepth: Double,
    /** 点灯したランプが周りを照らす明るさ。 */
    val lampGlow: LampGlowSpec,
    /** ダメージを受けた車を修理する費用。ダメージの大きさによらず一定。 */
    val repairCost: Cost,
    /** 廃車になった車を修理する費用。その車の価格に対する割合で表す。 */
    val scrapRepairRate: Double,
    val ticket: TicketSpec,
    val voucher: VoucherSpec,
    val key: KeySpec,
    /** 1 台の車で同時に使える合鍵の数。0 なら合鍵を作れない。 */
    val spareLimit: Int,
    val paint: PaintSpec,
    /** 車を使えるワールドの名前（config.yml に書かれたとおり）。ほかのワールドでは車を出せない。 */
    val allowedWorlds: List<String>,
    val parking: ParkingSpec,
    val circuit: CircuitSpec,
) {

    /** [world] で車を使えるか。ワールド名の大文字と小文字は区別しない。 */
    fun allows(world: World): Boolean = allowedWorlds.any { it.equals(world.name, ignoreCase = true) }

    /** [world] で、車の最高速度に掛ける倍率。サーキットモードのワールドでなければ 1。ワールド名の大文字と小文字は区別しない。 */
    fun boostIn(world: World): Double = if (isCircuit(world)) circuit.speed else 1.0

    /** [world] が、サーキットモードのワールドかどうか。 */
    fun isCircuit(world: World): Boolean = circuit.worlds.any { it.equals(world.name, ignoreCase = true) }

    /** config.yml で [id] という名前の車種。その名前の車種がなければ null。 */
    fun model(id: String): VehicleModel? = models[id]

    fun upgrade(upgrade: Upgrade): UpgradeSpec = upgrades.getValue(upgrade)

    /** [model] の車の [upgrade] が [level] のときの効果。車種で決めた効果か、なければ全車種共通の効果。 */
    fun effect(model: VehicleModel, upgrade: Upgrade, level: Int): Double {
        val common = upgrade(upgrade)
        return model.upgradeEffects[upgrade]?.get(level.coerceIn(0, common.maxLevel)) ?: common.effect(level)
    }

    /** [model] の車の [upgrade] を、[level] から次のレベルに上げる費用。 */
    fun upgradeCost(model: VehicleModel, upgrade: Upgrade, level: Int): Cost =
        upgrade(upgrade).costAfter(level) * model.priceMultiplier

    /**
     * [model] の車の [upgrade] を、[level] から 1 つ下のレベルに下げる費用。そのレベルに上げたときの費用に
     * [downgradeRate] を掛けた額で、端数は切り上げる。
     */
    fun downgradeCost(model: VehicleModel, upgrade: Upgrade, level: Int): Cost = upgradeCost(model, upgrade, level - 1) * downgradeRate

    /** [model] の車を 1 か所塗装する費用。車種で決めた額か、なければ全車種共通の額。 */
    fun paintCost(model: VehicleModel): Cost = model.paintCost ?: paint.cost

    /**
     * [model] の車を、[tuning] の強化と [appearance] の見た目にするのにかかる費用。実際に払った額ではなく、今の設定の費用で
     * 計算する。買ったときのままの色とパーツは数えない。
     */
    fun customCost(model: VehicleModel, tuning: Tuning, appearance: Appearance): Cost {
        val upgrades = Upgrade.entries.flatMap { upgrade ->
            // 設定を変えて最高レベルが下がっていると、車のレベルのほうが高いことがある。
            (0 until minOf(tuning.level(upgrade), upgrade(upgrade).maxLevel)).map { upgradeCost(model, upgrade, it) }
        }
        val paints = model.colors.indices.filter { model.colorOf(appearance, it) != model.colors[it].default }.map { paintCost(model) }
        val parts = model.options.indices.map { model.choiceOf(appearance, it) }
            .filterIndexed { option, choice -> choice !== model.options[option].choices.first() }.map { it.cost }
        return (upgrades + paints + parts).fold(Cost.FREE, Cost::plus)
    }

    /** [model] の車に [tuning] の強化をしたときの走行性能。 */
    fun performance(model: VehicleModel, tuning: Tuning): Performance {
        fun effect(upgrade: Upgrade) = effect(model, upgrade, tuning.level(upgrade))
        val stock = model.performance
        return Performance(
            maxSpeed = stock.maxSpeed * effect(Upgrade.SPEED),
            acceleration = stock.acceleration * effect(Upgrade.ACCELERATION),
            // 最小回転半径は、車の作りで決まるもの。どの強化でも変わらない。
            turningRadius = stock.turningRadius,
            grip = stock.grip * effect(Upgrade.HANDLING),
            braking = stock.braking * effect(Upgrade.BRAKING),
            coasting = stock.coasting,
        )
    }

    /** ダメージが [damage] の [model] の車を修理する費用。耐久力が尽きた車（廃車）は [scrapCost]、それ以外は [repairCost]。 */
    fun repairCost(model: VehicleModel, damage: Int): Cost = if (damage >= model.durability) scrapCost(model) else repairCost

    /** 廃車になった [model] の車を修理する費用。車の価格に [scrapRepairRate] を掛けた額（端数は切り上げ）か、車種で決めた額。 */
    fun scrapCost(model: VehicleModel): Cost = model.scrapRepair ?: (model.price * scrapRepairRate)

    /** [tuning] の強化をした車が、衝突してもダメージを受けない確率。 */
    fun toughness(tuning: Tuning): Double = upgrade(Upgrade.TOUGHNESS).effect(tuning.level(Upgrade.TOUGHNESS))

    /** [tuning] の強化をした車の鍵を光らせるか。 */
    fun keyGlints(tuning: Tuning): Boolean = upgrade(Upgrade.KEY_GLINT).effect(tuning.level(Upgrade.KEY_GLINT)) > 0.0

    companion object {
        /**
         * config.yml の中身 [config] と、車種のファイルから読んだ [models]・[broken] を設定にする。
         * [config] が使えない内容なら、理由の分かる [IllegalArgumentException] を投げる。
         * 強化のレベルの数が [config] と合わない車種は、[Settings.broken] に移す。
         */
        fun parse(config: ConfigurationSection, models: Map<String, VehicleModel>, broken: Map<String, String> = emptyMap()): Settings {
            val mysql = MysqlSettings(
                // 以前からある config.yml にはこの項目がない。その場合は、これまでどおりデータベースを使う。
                enabled = config.getBoolean("mysql.enabled", true),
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
            // レベルの数は config.yml で決まるので、車種のファイルを読むときには確かめられない。
            val wrongLevels = models.mapNotNull { (id, model) ->
                val wrong = model.upgradeEffects.entries.find { (upgrade, effects) -> effects.size != upgrades.getValue(upgrade).effects.size }
                wrong?.let { (upgrade, effects) ->
                    id to "${SettingsStore.VEHICLES}/$id.yml: $id.upgrade_effects.${upgrade.key} には、config.yml の upgrades.${upgrade.key}.effects と" +
                        "同じ ${upgrades.getValue(upgrade).effects.size} 個の値を書いてください（現在 ${effects.size} 個）"
                }
            }.toMap()
            // 項目のない config.yml（この設定ができる前のもの）では、上げたときの 1 割。
            val downgradeRate = config.getDouble("upgrades.downgrade_rate", 0.1)
            require(downgradeRate >= 0.0) { "upgrades.downgrade_rate は 0 以上にしてください（現在の値: $downgradeRate）" }
            // 項目のない config.yml（この設定ができる前のもの）では、8 tick。
            val steeringTicks = config.getInt("steering_ticks", 8)
            require(steeringTicks in 1..MAX_STEERING_TICKS) {
                "steering_ticks は 1〜$MAX_STEERING_TICKS にしてください（現在の値: $steeringTicks）"
            }
            val crashSpeed = config.getDouble("crash.damage_speed")
            require(crashSpeed > 0.0 && crashSpeed <= 1.0) { "crash.damage_speed は 0 より大きく 1 以下にしてください（現在の値: $crashSpeed）" }
            val fallHeight = config.getDouble("crash.fall_height")
            require(fallHeight > 0.0) { "crash.fall_height は 0 より大きくしてください（現在の値: $fallHeight）" }
            // 項目のない config.yml（この設定ができる前のもの）では、1 ブロック。
            val sinkDepth = config.getDouble("crash.sink_depth", 1.0)
            require(sinkDepth >= 0.0) { "crash.sink_depth は 0 以上にしてください（現在の値: $sinkDepth）" }
            val lampGlow = LampGlowSpec(
                headlights = config.getInt("lamp_glow.headlights"),
                brake = config.getInt("lamp_glow.brake"),
                updateTicks = config.getInt("lamp_glow.update_ticks"),
            )
            for ((key, level) in listOf("headlights" to lampGlow.headlights, "brake" to lampGlow.brake)) {
                require(level in 0..LampGlow.MAX_LEVEL) { "lamp_glow.$key は 0〜${LampGlow.MAX_LEVEL} にしてください（現在の値: $level）" }
            }
            require(lampGlow.updateTicks in 1..MAX_GLOW_UPDATE_TICKS) {
                "lamp_glow.update_ticks は 1〜$MAX_GLOW_UPDATE_TICKS にしてください（現在の値: ${lampGlow.updateTicks}）"
            }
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
            val voucherMaterial = config.getString("voucher.material").orEmpty()
            val voucher = VoucherSpec(
                material = requireNotNull(Material.matchMaterial(voucherMaterial)?.takeIf { it.isItem && !it.isAir }) {
                    "voucher.material: $voucherMaterial というアイテムはありません"
                },
                name = config.getString("voucher.name").orEmpty(),
                lore = config.getStringList("voucher.lore"),
                usedName = config.getString("voucher.used_name").orEmpty(),
                usedLore = config.getStringList("voucher.used_lore"),
                customModelData = config.getInt("voucher.custom_model_data"),
            )
            require(!voucher.material.isBlock) { "voucher.material には、ブロックとして置けないアイテムを書いてください（現在の値: $voucherMaterial）" }
            require(voucher.name.isNotBlank()) { "voucher.name を書いてください" }
            require(voucher.usedName.isNotBlank()) { "voucher.used_name を書いてください" }
            require(voucher.customModelData >= 0) { "voucher.custom_model_data は 0 以上にしてください（現在の値: ${voucher.customModelData}）" }
            // 項目のない config.yml（この設定ができる前のもの）では、Man10 のリソースパックの「スマートキー」。
            val keyMaterial = config.getString("key.material", "GOLDEN_HOE").orEmpty()
            val keyModelData = config.getInt("key.custom_model_data", 38)
            val key = KeySpec(
                material = requireNotNull(Material.matchMaterial(keyMaterial)?.takeIf { it.isItem && !it.isAir }) {
                    "key.material: $keyMaterial というアイテムはありません"
                },
                customModelData = keyModelData,
                // 項目のない config.yml（この設定ができる前のもの）では、鍵と同じ見た目。
                spareModelData = config.getInt("key.spare_custom_model_data", keyModelData),
            )
            require(!key.material.isBlock) { "key.material には、ブロックとして置けないアイテムを書いてください（現在の値: $keyMaterial）" }
            require(key.customModelData >= 0) { "key.custom_model_data は 0 以上にしてください（現在の値: ${key.customModelData}）" }
            require(key.spareModelData >= 0) { "key.spare_custom_model_data は 0 以上にしてください（現在の値: ${key.spareModelData}）" }
            // 項目のない config.yml（この設定ができる前のもの）では、5 本。
            val spareLimit = config.getInt("key.spare_limit", 5)
            require(spareLimit >= 0) { "key.spare_limit は 0 以上にしてください（現在の値: $spareLimit）" }
            val paintColors = config.getMapList("paint.colors").mapIndexed { index, color ->
                val at = "paint.colors[$index]"
                val name = color["name"]?.toString()
                require(!name.isNullOrBlank()) { "$at.name を書いてください" }
                PaintColor(name, PaintSpec.parseColor(color["color"], "$at.color"))
            }
            require(paintColors.size in 1..PaintSpec.MAX_COLORS) { "paint.colors の色は 1〜${PaintSpec.MAX_COLORS} 個にしてください（現在 ${paintColors.size} 個）" }
            val paint = PaintSpec(costAt(config, "paint.cost"), paintColors)
            val repairCost = costAt(config, "repair.cost")
            // 項目のない config.yml（この設定ができる前のもの）では、価格の 1 割。
            val scrapRepairRate = config.getDouble("repair.scrap_rate", 0.1)
            require(scrapRepairRate >= 0.0) { "repair.scrap_rate は 0 以上にしてください（現在の値: $scrapRepairRate）" }
            val parking = ParkingSpec(config.getStringList("parking.worlds"), config.getInt("parking.limit"))
            require(parking.limit >= 0) { "parking.limit は 0 以上にしてください（現在の値: ${parking.limit}）" }
            // 項目のない config.yml（この設定ができる前のもの）では、どのワールドもサーキットモードにしない。
            val circuit = CircuitSpec(config.getStringList("circuit_worlds"), config.getDouble("circuit_speed", 4.0))
            require(circuit.speed in 1.0..MAX_CIRCUIT_SPEED) { "circuit_speed は 1〜${MAX_CIRCUIT_SPEED.toInt()} にしてください（現在の値: ${circuit.speed}）" }
            return Settings(
                mysql,
                idleSeconds,
                wheelUpdateTicks,
                // 項目のない config.yml（この設定ができる前のもの）では、回す。
                config.getBoolean("turn_view", true),
                steeringTicks,
                models - wrongLevels.keys,
                broken + wrongLevels,
                upgrades,
                downgradeRate,
                crashSpeed,
                fallHeight,
                sinkDepth,
                lampGlow,
                repairCost,
                scrapRepairRate,
                ticket,
                voucher,
                key,
                spareLimit,
                paint,
                config.getStringList("allowed_worlds"),
                parking,
                circuit,
            )
        }

        /**
         * [path] に書かれた費用。セクションの値にはプラグイン同梱のデフォルトが含まれないので、
         * config.yml に費用が書かれていなければ、同梱のデフォルトの方から読む。
         * 両者を混ぜると、カーチケットで決めた費用に、同梱のデフォルトのお金が足されてしまう。
         */
        private fun costAt(config: ConfigurationSection, path: String): Cost {
            val source = if (config.isSet(path)) config else config.defaultSection
            val section = requireNotNull(source?.getConfigurationSection(path)) { "$path がありません" }
            return Cost.parse(section.getValues(false), path)
        }

        // これより間隔を空けると、速く走るタイヤが 1 回の表示の間に半回転以上進み、逆向きに回っているように見える。
        private const val MAX_WHEEL_UPDATE_TICKS = 5
        private const val MAX_STEERING_TICKS = 40

        // サーキットモードの倍率の上限。車が 1 tick に進む道のりは細かく区切って調べるので、桁を間違えるとサーバーが重くなる。
        private const val MAX_CIRCUIT_SPEED = 10.0

        // 明かりを車の位置に合わせる間隔の上限（1 秒）。これより空けると、明かりが車から大きく遅れる。
        private const val MAX_GLOW_UPDATE_TICKS = 20
    }
}

package red.man10.man10vehicle.config

import org.bukkit.configuration.ConfigurationSection
import red.man10.man10vehicle.body.BodySpec
import red.man10.man10vehicle.body.BodyType
import red.man10.man10vehicle.upgrade.Cost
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
    private val upgrades: Map<Upgrade, UpgradeSpec>,
) {

    fun body(type: BodyType): BodySpec = bodies.getValue(type)

    fun upgrade(upgrade: Upgrade): UpgradeSpec = upgrades.getValue(upgrade)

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
                )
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
                require(effects.isNotEmpty() && effects.all { it > 0.0 }) {
                    "$path.effects must list a value above 0 for every level, starting with level 0"
                }
                val costs = config.getMapList("$path.costs").mapIndexed { index, map ->
                    Cost.parse(map, "$path.costs[$index]")
                }
                require(costs.size == effects.size - 1) {
                    "$path.costs must list a price for each of the ${effects.size - 1} levels above 0, got ${costs.size}"
                }
                UpgradeSpec(effects, costs)
            }
            return Settings(mysql, idleSeconds, config.getBoolean("shrink_riders"), bodies, upgrades)
        }

        // Far beyond any sensible vehicle; only keeps a typo from turning a capture into a huge scan.
        private const val MAX_SIZE = 64
    }
}

package red.man10.man10vehicle.config

import org.bukkit.configuration.ConfigurationSection
import red.man10.man10vehicle.body.BodySpec
import red.man10.man10vehicle.body.BodyType

data class Settings(
    /** Whether players shrink to the scale of the body while they ride it. */
    val shrinkRiders: Boolean,
    private val bodies: Map<BodyType, BodySpec>,
) {

    fun body(type: BodyType): BodySpec = bodies.getValue(type)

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
                )
                require(spec.width in 1..MAX_SIZE && spec.length in 1..MAX_SIZE && spec.height in 1..MAX_SIZE) {
                    "$path: width, length and height must be between 1 and $MAX_SIZE"
                }
                require(spec.displayWidth > 0.0) { "$path.display_width must be more than 0, got ${spec.displayWidth}" }
                require(spec.seats >= 1) { "$path.seats must be 1 or more, got ${spec.seats}" }
                spec
            }
            return Settings(config.getBoolean("shrink_riders"), bodies)
        }

        // Far beyond any sensible vehicle; only keeps a typo from turning a capture into a huge scan.
        private const val MAX_SIZE = 64
    }
}

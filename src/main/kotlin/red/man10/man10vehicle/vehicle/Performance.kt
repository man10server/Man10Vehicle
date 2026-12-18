package red.man10.man10vehicle.vehicle

/** How a vehicle drives. Speeds are in blocks per tick, and what changes them in blocks per tick squared. */
data class Performance(
    val maxSpeed: Double,
    val acceleration: Double,
    /** Degrees turned per tick at top speed. Slower, the vehicle turns in proportion, so it never turns on the spot. */
    val turnRate: Double,
    /** How fast the vehicle slows down while its driver brakes or steers against the way it is going. */
    val braking: Double,
    /** How many times [maxSpeed] the vehicle reaches while its nitro burns. It has no nitro unless this is above 1. */
    val boost: Double,
)

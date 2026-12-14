package red.man10.man10vehicle.body

import red.man10.man10vehicle.payment.Cost
import red.man10.man10vehicle.vehicle.Performance

/** The size classes of vehicle body. Each one's limits come from config.yml as a [BodySpec]. */
enum class BodyType(val displayName: String) {
    SMALL("小型"),
    MEDIUM("中型"),
    LARGE("大型"),
    ;

    /** Name used in config.yml and commands. */
    val key: String = name.lowercase()
}

/**
 * Limits and display size of one body class. [width], [length] and [height] are the largest build
 * allowed, in blocks; [displayWidth] is how wide a build of full width appears in the world, in blocks.
 * [seats] is how many players the body carries, the driver included. [performance] is how a body of
 * the class drives before anything is done to it, and [durability] how many crashes its body takes.
 * Upgrades cost a body of the class [priceMultiplier] times their base price,
 * and registering a build as a vehicle of the class costs [registrationCost].
 */
data class BodySpec(
    val width: Int,
    val length: Int,
    val height: Int,
    val displayWidth: Double,
    val seats: Int,
    val performance: Performance,
    val durability: Int,
    val priceMultiplier: Double,
    val registrationCost: Cost,
) {

    /** Size of one block of the build once displayed. */
    val scale: Float get() = (displayWidth / width).toFloat()

    /** Most blocks a body may show: the volume of the largest build, scaled down like the build itself. */
    val maxBlocks: Int get() = (width.toLong() * length * height * displayWidth / width).toInt()
}

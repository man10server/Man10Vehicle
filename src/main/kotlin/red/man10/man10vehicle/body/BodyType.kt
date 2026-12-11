package red.man10.man10vehicle.body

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
 * [seats] is how many players the body carries, the driver included.
 */
data class BodySpec(val width: Int, val length: Int, val height: Int, val displayWidth: Double, val seats: Int) {

    /** Size of one block of the build once displayed. */
    val scale: Float get() = (displayWidth / width).toFloat()

    /** Most blocks a body may show: the volume of the largest build, scaled down like the build itself. */
    val maxBlocks: Int get() = (width.toLong() * length * height * displayWidth / width).toInt()
}

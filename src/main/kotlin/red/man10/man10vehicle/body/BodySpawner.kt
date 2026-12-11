package red.man10.man10vehicle.body

import org.bukkit.Location
import org.bukkit.entity.BlockDisplay
import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.cos
import kotlin.math.sin

/** Turns a [BodyDesign] into block displays, one per piece. */
object BodySpawner {

    /**
     * Spawns [design] standing on [ground], its bottom face centered there and its front pointing at [heading].
     * Every display sits at [ground] itself and is offset through its transformation, so the whole body
     * shares one position and turns as one when its displays are rotated together.
     * The displays are not saved with the world.
     */
    fun spawn(design: BodyDesign, scale: Float, ground: Location, heading: Float): List<BlockDisplay> {
        val anchor = ground.clone().apply {
            yaw = Location.normalizeYaw(heading - design.front)
            pitch = 0f
        }
        return design.pieces.map { piece ->
            val transformation = Transformation(
                Vector3f(
                    (piece.x - design.sizeX / 2f) * scale,
                    piece.y * scale,
                    (piece.z - design.sizeZ / 2f) * scale,
                ),
                Quaternionf(),
                Vector3f(scale),
                Quaternionf(),
            )
            anchor.world.spawn(anchor, BlockDisplay::class.java) { display ->
                display.block = piece.data
                display.transformation = transformation
                display.isPersistent = false
            }
        }
    }

    /** Where [seat] is in the world when [design] stands on [ground] with its front pointing at [heading]. */
    fun seatLocation(design: BodyDesign, seat: BodyDesign.Seat, scale: Float, ground: Location, heading: Float): Location =
        locate(design, seat.x, seat.y, seat.z, scale, ground, heading)

    /**
     * Where the point [x], [y], [z] of [design], in blocks of the build, is in the world
     * when the body stands on [ground] with its front pointing at [heading].
     */
    fun locate(design: BodyDesign, x: Float, y: Float, z: Float, scale: Float, ground: Location, heading: Float): Location {
        val offsetX = (x - design.sizeX / 2f) * scale
        val offsetZ = (z - design.sizeZ / 2f) * scale
        val radians = Math.toRadians((heading - design.front).toDouble())
        return Location(
            ground.world,
            ground.x + offsetX * cos(radians) - offsetZ * sin(radians),
            ground.y + y * scale,
            ground.z + offsetX * sin(radians) + offsetZ * cos(radians),
        )
    }
}

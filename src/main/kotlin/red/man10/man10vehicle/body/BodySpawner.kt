package red.man10.man10vehicle.body

import org.bukkit.Location
import org.bukkit.entity.BlockDisplay
import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f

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
}

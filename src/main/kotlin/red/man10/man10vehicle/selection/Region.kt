package red.man10.man10vehicle.selection

import org.bukkit.World
import org.bukkit.block.Block
import kotlin.math.max
import kotlin.math.min

/** Inclusive cuboid of blocks in a single world. */
class Region(
    val world: World,
    val minX: Int,
    val minY: Int,
    val minZ: Int,
    val maxX: Int,
    val maxY: Int,
    val maxZ: Int,
) {
    val sizeX: Int get() = maxX - minX + 1
    val sizeY: Int get() = maxY - minY + 1
    val sizeZ: Int get() = maxZ - minZ + 1

    /** Every block of the region. */
    val blocks: Sequence<Block>
        get() = sequence {
            for (x in minX..maxX) for (y in minY..maxY) for (z in minZ..maxZ) yield(world.getBlockAt(x, y, z))
        }

    operator fun contains(block: Block): Boolean =
        block.world == world && block.x in minX..maxX && block.y in minY..maxY && block.z in minZ..maxZ

    companion object {
        fun between(a: Block, b: Block): Region = Region(
            a.world,
            min(a.x, b.x), min(a.y, b.y), min(a.z, b.z),
            max(a.x, b.x), max(a.y, b.y), max(a.z, b.z),
        )
    }
}

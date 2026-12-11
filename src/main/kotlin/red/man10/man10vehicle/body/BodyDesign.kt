package red.man10.man10vehicle.body

import com.destroystokyo.paper.MaterialTags
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.Tag
import org.bukkit.block.data.BlockData
import org.bukkit.persistence.PersistentDataType
import org.bukkit.structure.Structure
import org.bukkit.util.BlockVector
import red.man10.man10vehicle.selection.Region
import red.man10.man10vehicle.selection.SeatMark
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

/**
 * A vehicle body as a player built it. [structure] is the build itself and carries the front and the seats
 * along, so it is all that needs storing. [pieces] are the blocks of it that get displayed, placed inside
 * their own bounding box of [sizeX] x [sizeY] x [sizeZ] blocks, so empty space around the build does not
 * shift the body. [seats] are in the order they were marked, the driver's seat first.
 */
class BodyDesign private constructor(
    val type: BodyType,
    /** Yaw the front of the build points at, a multiple of 90. */
    val front: Float,
    private val structure: Structure,
    val pieces: List<Piece>,
    val seats: List<Seat>,
    val sizeX: Int,
    val sizeY: Int,
    val sizeZ: Int,
) {
    class Piece(val x: Int, val y: Int, val z: Int, val data: BlockData)

    /** Where a player sits, in blocks of the build measured from the same corner as the pieces. */
    class Seat(val x: Float, val y: Float, val z: Float)

    /** Whether the length of the build lies on its Z axis, and so its width on its X axis. */
    val lengthOnZ: Boolean get() = runsAlongZ(front)

    val width: Int get() = if (lengthOnZ) sizeX else sizeZ
    val length: Int get() = if (lengthOnZ) sizeZ else sizeX
    val height: Int get() = sizeY

    /** The design in the form [load] reads back: the structure as compressed NBT. */
    fun toBytes(): ByteArray {
        val bytes = ByteArrayOutputStream()
        Bukkit.getStructureManager().saveStructure(bytes, structure)
        return bytes.toByteArray()
    }

    sealed interface Result {
        data class Captured(val design: BodyDesign) : Result
        data class TooLarge(val width: Int, val length: Int, val height: Int) : Result
        data class Unsupported(val materials: Set<Material>) : Result
        data class TooManyBlocks(val blocks: Int) : Result
        data class TooManySeats(val seats: Int) : Result
        data object Empty : Result
    }

    /** The blocks of a structure that draw something as a block display, by their position in it. */
    private class Grid(structure: Structure) {
        private val sizeX = structure.size.blockX
        private val sizeY = structure.size.blockY
        private val sizeZ = structure.size.blockZ
        private val blocks = arrayOfNulls<BlockData>(sizeX * sizeY * sizeZ)

        init {
            for (state in structure.palettes.first().blocks) {
                val material = state.type
                if (material.isAir || material in INVISIBLE) continue
                blocks[index(state.x, state.y, state.z)] = state.blockData
            }
        }

        val materials: Set<Material> get() = blocks.mapNotNullTo(HashSet()) { it?.material }

        fun has(x: Int, y: Int, z: Int): Boolean = contains(x, y, z) && blocks[index(x, y, z)] != null

        /** The blocks that are not walled in on all six sides. */
        fun visible(): List<Piece> {
            val visible = ArrayList<Piece>()
            for (x in 0 until sizeX) for (y in 0 until sizeY) for (z in 0 until sizeZ) {
                val data = blocks[index(x, y, z)] ?: continue
                val hidden = occludes(x - 1, y, z) && occludes(x + 1, y, z) &&
                    occludes(x, y - 1, z) && occludes(x, y + 1, z) &&
                    occludes(x, y, z - 1) && occludes(x, y, z + 1)
                if (!hidden) visible += Piece(x, y, z, data)
            }
            return visible
        }

        // Faces on the boundary count as exposed: the blocks beyond it are not part of the body.
        private fun occludes(x: Int, y: Int, z: Int): Boolean =
            contains(x, y, z) && blocks[index(x, y, z)]?.material?.isOccluding == true

        private fun contains(x: Int, y: Int, z: Int): Boolean =
            x in 0 until sizeX && y in 0 until sizeY && z in 0 until sizeZ

        private fun index(x: Int, y: Int, z: Int) = (x * sizeY + y) * sizeZ + z
    }

    companion object {
        /**
         * Captures the blocks of [region] as a body of class [type], checking them against [spec].
         * [yaw], snapped to a cardinal direction, becomes the front of the build.
         * Of [marks], only those on a block of the build become seats; the rest are left over from other builds.
         */
        fun capture(region: Region, yaw: Float, type: BodyType, spec: BodySpec, marks: List<SeatMark>): Result {
            val front = Location.normalizeYaw((yaw / 90f).roundToInt() * 90f)
            val alongZ = runsAlongZ(front)
            val width = if (alongZ) region.sizeX else region.sizeZ
            val length = if (alongZ) region.sizeZ else region.sizeX
            if (width > spec.width || length > spec.length || region.sizeY > spec.height) {
                return Result.TooLarge(width, length, region.sizeY)
            }

            val structure = Bukkit.getStructureManager().createStructure()
            structure.fill(
                Location(region.world, region.minX.toDouble(), region.minY.toDouble(), region.minZ.toDouble()),
                BlockVector(region.sizeX, region.sizeY, region.sizeZ),
                false,
            )

            val grid = Grid(structure)
            val unsupported = grid.materials.filterTo(sortedSetOf()) { it in UNRENDERED }
            if (unsupported.isNotEmpty()) return Result.Unsupported(unsupported)
            val visible = grid.visible()
            if (visible.isEmpty()) return Result.Empty
            if (visible.size > spec.maxBlocks) return Result.TooManyBlocks(visible.size)

            val seats = marks
                .filter { mark ->
                    val block = mark.block
                    block in region && grid.has(block.x - region.minX, block.y - region.minY, block.z - region.minZ)
                }
                .map { mark ->
                    Seat(
                        x = mark.block.x - region.minX + 0.5f,
                        y = (mark.y - region.minY).toFloat(),
                        z = mark.block.z - region.minZ + 0.5f,
                    )
                }
            if (seats.size > spec.seats) return Result.TooManySeats(seats.size)

            val data = structure.persistentDataContainer
            data.set(FRONT_KEY, PersistentDataType.FLOAT, front)
            data.set(SEATS_KEY, PersistentDataType.LIST.floats(), seats.flatMap { listOf(it.x, it.y, it.z) })
            return Result.Captured(assemble(type, structure, visible, front, seats))
        }

        /**
         * Restores a design of class [type] from what [toBytes] made of it. The limits of the class are not
         * checked again: a body stays what it was built as, whatever the configuration has become since.
         * Throws [IllegalArgumentException] when [bytes] do not hold a design.
         */
        fun load(type: BodyType, bytes: ByteArray): BodyDesign {
            val structure = try {
                Bukkit.getStructureManager().loadStructure(ByteArrayInputStream(bytes))
            } catch (e: Exception) {
                throw IllegalArgumentException("not a structure", e)
            }
            val data = structure.persistentDataContainer
            val front = requireNotNull(data.get(FRONT_KEY, PersistentDataType.FLOAT)) { "the structure has no front" }
            val seats = requireNotNull(data.get(SEATS_KEY, PersistentDataType.LIST.floats())) { "the structure has no seats" }
                .chunked(3) { (x, y, z) -> Seat(x, y, z) }
            return assemble(type, structure, Grid(structure).visible(), front, seats)
        }

        /** Builds the design from blocks and seats positioned in [structure], moving both into the bounding box of the blocks. */
        private fun assemble(
            type: BodyType,
            structure: Structure,
            visible: List<Piece>,
            front: Float,
            seats: List<Seat>,
        ): BodyDesign {
            // The outermost blocks are never hidden, so the visible pieces span the whole build.
            val minX = visible.minOf { it.x }
            val minY = visible.minOf { it.y }
            val minZ = visible.minOf { it.z }
            return BodyDesign(
                type = type,
                front = front,
                structure = structure,
                pieces = visible.map { Piece(it.x - minX, it.y - minY, it.z - minZ, it.data) },
                seats = seats.map { Seat(it.x - minX, it.y - minY, it.z - minZ) },
                sizeX = visible.maxOf { it.x } - minX + 1,
                sizeY = visible.maxOf { it.y } - minY + 1,
                sizeZ = visible.maxOf { it.z } - minZ + 1,
            )
        }

        /** Whether a build whose front points at [front] has its length on the Z axis. */
        private fun runsAlongZ(front: Float): Boolean = front % 180f == 0f

        // Stored inside the structure, so that a design is a single blob.
        private val FRONT_KEY = NamespacedKey("man10vehicle", "front")
        private val SEATS_KEY = NamespacedKey("man10vehicle", "seats")

        // Blocks that draw nothing as a block display. They are left out like air.
        private val INVISIBLE = setOf(
            Material.WATER,
            Material.LAVA,
            Material.BUBBLE_COLUMN,
            Material.BARRIER,
            Material.LIGHT,
            Material.STRUCTURE_VOID,
            Material.MOVING_PISTON,
        )

        // Blocks drawn by their block entity, which a block display does not have. Players expect
        // to see these, so a build containing them is refused instead of silently losing them.
        private val UNRENDERED: Set<Material> = buildSet {
            addAll(Tag.ALL_SIGNS.values)
            addAll(Tag.BANNERS.values)
            addAll(Tag.BEDS.values)
            addAll(Tag.SHULKER_BOXES.values)
            addAll(MaterialTags.SKULLS.values)
            add(Material.CHEST)
            add(Material.TRAPPED_CHEST)
            add(Material.ENDER_CHEST)
            add(Material.BELL)
            add(Material.CONDUIT)
            add(Material.DECORATED_POT)
            add(Material.END_PORTAL)
            add(Material.END_GATEWAY)
        }
    }
}

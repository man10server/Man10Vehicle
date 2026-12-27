package red.man10.man10vehicle.vehicle

import org.bukkit.Location
import org.bukkit.World
import org.bukkit.util.BoundingBox
import red.man10.man10vehicle.model.VehicleModel
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * 車体の底面（車が地面に占める長方形）と、地形との当たり判定。
 * 底面にかかるブロックを順に見て、その当たり判定の形と底面が重なるかどうかで、乗れる地面の高さや障害物の有無を調べる。
 * 柵の柱のような細いものや、ブロックの角だけがかかっているときも見落とさない。
 */
internal class Footprint(private val model: VehicleModel) {

    // 壁ちょうどに寄せた車が、触れているだけの壁に塞がれないように、底面をわずかに小さく見る。
    private val halfWidth = model.width / 2 - EDGE_MARGIN
    private val halfLength = model.length / 2 - EDGE_MARGIN

    /** 中心が ([x], [z])、前が [heading] を向いた底面。 */
    private inner class Base(val x: Double, val z: Double, heading: Float) {
        // 車の前の向きは (-sin, cos)、右の向きは (-cos, -sin)。
        private val sin = sin(Math.toRadians(heading.toDouble()))
        private val cos = cos(Math.toRadians(heading.toDouble()))

        /** 底面が、中心から x と z の方向にそれぞれどこまで届くか。 */
        val reachX = halfWidth * abs(cos) + halfLength * abs(sin)
        val reachZ = halfWidth * abs(sin) + halfLength * abs(cos)

        /** 上から見て、x が [minX]〜[maxX]、z が [minZ]〜[maxZ] の長方形と重なっているかどうか。 */
        fun overlaps(minX: Double, maxX: Double, minZ: Double, maxZ: Double): Boolean {
            val dx = (minX + maxX) / 2 - x
            val dz = (minZ + maxZ) / 2 - z
            val halfX = (maxX - minX) / 2
            val halfZ = (maxZ - minZ) / 2
            // 2 つの長方形は、どちらかの辺の向きで見て隙間があれば、重なっていない。
            return abs(dx) < reachX + halfX &&
                abs(dz) < reachZ + halfZ &&
                abs(dx * cos + dz * sin) < halfWidth + halfX * abs(cos) + halfZ * abs(sin) &&
                abs(dz * cos - dx * sin) < halfLength + halfX * abs(sin) + halfZ * abs(cos)
        }

        /** 中心から、ブロック ([blockX], [blockZ]) の中にある [box] の中心までの、水平の距離の 2 乗。 */
        fun distanceSquared(blockX: Int, blockZ: Int, box: BoundingBox): Double {
            val dx = blockX + box.centerX - x
            val dz = blockZ + box.centerZ - z
            return dx * dx + dz * dz
        }
    }

    /**
     * [base] に少しでもかかる、高さ [low] から [high] までのブロックの当たり判定の形を、上の段から順に [visit] へ渡す。
     * 渡すのは、ブロックの座標と、その中での形。[visit] が false を返すか、読み込まれていないチャンクにかかっていれば、
     * そこでやめて false を返す。[enough] が true を返したら、それより下の段は見ない。
     */
    private inline fun shapes(
        world: World,
        base: Base,
        low: Double,
        high: Double,
        enough: (layer: Int) -> Boolean,
        visit: (blockX: Int, blockY: Int, blockZ: Int, box: BoundingBox) -> Boolean,
    ): Boolean {
        val columnsX = Location.locToBlock(base.x - base.reachX)..Location.locToBlock(base.x + base.reachX)
        val columnsZ = Location.locToBlock(base.z - base.reachZ)..Location.locToBlock(base.z + base.reachZ)
        for (chunkX in (columnsX.first shr 4)..(columnsX.last shr 4)) {
            for (chunkZ in (columnsZ.first shr 4)..(columnsZ.last shr 4)) {
                if (!world.isChunkLoaded(chunkX, chunkZ)) return false
            }
        }
        // 柵のように、自分のブロックより上まで伸びている形があるので、その分だけ下の段から見る。
        for (blockY in Location.locToBlock(high) downTo Location.locToBlock(low - OVERHANG)) {
            if (enough(blockY)) return true
            for (blockX in columnsX) {
                for (blockZ in columnsZ) {
                    if (!base.overlaps(blockX.toDouble(), blockX + 1.0, blockZ.toDouble(), blockZ + 1.0)) continue
                    val block = world.getBlockAt(blockX, blockY, blockZ)
                    if (block.isEmpty) continue
                    for (box in block.collisionShape.boundingBoxes) {
                        if (blockY + box.minY >= high || blockY + box.maxY < low) continue
                        if (!base.overlaps(blockX + box.minX, blockX + box.maxX, blockZ + box.minZ, blockZ + box.maxZ)) continue
                        if (!visit(blockX, blockY, blockZ, box)) return false
                    }
                }
            }
        }
        return true
    }

    /** 車がいまいる位置と向き。底面の中心が ([x], [z])。 */
    class Place(val x: Double, val z: Double, val heading: Float)

    /**
     * 底面の中心が ([x], [z])、向きが [heading] のときに、車体が乗る地面の高さを返す。
     * 高さ [base] から来たものとして、1 段上から [reach] 下までの範囲で、底面の下にある一番高い面を探す。
     * その範囲に地面がなければ NaN を、底面の一部が 1 段より高いものにめり込むなら null を返す。
     *
     * [from] は、そこへ動く前の車の位置。動く前からめり込んでいたもの（車の中に置かれたブロックなど）からは、
     * 離れていく動きだけを通す。そうしないと、めり込んだ車が二度と動けなくなる。
     */
    fun ground(world: World, x: Double, base: Double, z: Double, heading: Float, reach: Double, from: Place? = null): Double? {
        val there = Base(x, z, heading)
        val here = from?.let { Base(it.x, it.z, it.heading) }
        var ground = Double.NaN
        val clear = shapes(
            world, there, base - PROBE_MARGIN - reach, base + STEP_HEIGHT + PROBE_MARGIN,
            // これより下の段は、一番高く伸びる形でも、見つけた地面より高くならない。
            enough = { layer -> ground >= layer + 1 + OVERHANG },
        ) { blockX, blockY, blockZ, box ->
            val height = blockY + box.maxY
            if (height <= base + STEP_HEIGHT) {
                if (ground.isNaN() || height > ground) ground = height
                true
            } else {
                here != null &&
                    here.overlaps(blockX + box.minX, blockX + box.maxX, blockZ + box.minZ, blockZ + box.maxZ) &&
                    there.distanceSquared(blockX, blockZ, box) > here.distanceSquared(blockX, blockZ, box)
            }
        }
        return if (clear) ground else null
    }

    /**
     * 底面の中心を [ground]、向きを [heading] にして車を置けるかどうか。
     * 走るときに乗り越えられる 1 段の高さから屋根までの間に、底面の上を塞ぐものがなければ置ける。
     */
    fun fits(ground: Location, heading: Float): Boolean {
        val low = ground.y + STEP_HEIGHT + PROBE_MARGIN
        // 1 段より低い車でも、壁の中には置けないようにする。
        val high = max(ground.y + model.height, low + PROBE_MARGIN)
        return shapes(ground.world, Base(ground.x, ground.z, heading), low, high, enough = { false }) { _, _, _, _ -> false }
    }

    private companion object {
        // 車が乗り越えられる段差の高さ（ブロック）。
        const val STEP_HEIGHT = 1.0

        // 調べる高さの範囲を、面からわずかに広げる幅。
        const val PROBE_MARGIN = 0.01

        // 底面を、実際の大きさより小さく見る幅（片側）。
        const val EDGE_MARGIN = 0.001

        // 当たり判定の形が、自分のブロックより上に伸びる高さの上限。柵や塀は、高さが 1.5 ブロックある。
        const val OVERHANG = 0.5
    }
}

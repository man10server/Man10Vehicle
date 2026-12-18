package red.man10.man10vehicle.vehicle

import org.bukkit.FluidCollisionMode
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.util.Vector
import red.man10.man10vehicle.model.VehicleModel
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * 車体の底面（車が地面に占める範囲）と、地形との当たり判定。
 * 底面に格子状の調査点を置き、各点から上下にブロックを探して、乗れる地面の高さや障害物の有無を調べる。
 */
internal class Footprint(private val model: VehicleModel) {

    /** 調査点 1 つ。底面の中心から右に [right]、前に [forward] ブロックの位置。 */
    private class Probe(val right: Double, val forward: Double)

    // 底面の端も含めて等間隔に並べた調査点。間隔を 1 ブロック未満にして、2 点の間にブロックが丸ごと収まらないようにしている。
    private val probes: List<Probe> = run {
        val across = ceil(model.width / PROBE_SPACING).toInt()
        val along = ceil(model.length / PROBE_SPACING).toInt()
        (0..across).flatMap { i ->
            (0..along).map { j ->
                Probe(-model.width / 2 + model.width * i / across, -model.length / 2 + model.length * j / along)
            }
        }
    }

    // 車の向きに合わせて回した調査点の位置（底面の中心からの x と z のずれ）。
    // 1 tick の間に何度も調べるが、向きが変わるのは多くても 1 回なので、向きが変わったときだけ計算し直す。
    private val offsetX = DoubleArray(probes.size)
    private val offsetZ = DoubleArray(probes.size)
    private var turnedTo = Float.NaN

    /** 調査点を、向き [heading] に合わせて回す。前回と同じ向きなら何もしない。 */
    private fun turnTo(heading: Float) {
        if (heading == turnedTo) return
        turnedTo = heading
        val radians = Math.toRadians(heading.toDouble())
        val cos = cos(radians)
        val sin = sin(radians)
        probes.forEachIndexed { index, probe ->
            offsetX[index] = -probe.right * cos - probe.forward * sin
            offsetZ[index] = -probe.right * sin + probe.forward * cos
        }
    }

    /** ([x], [z]) のあるチャンクが読み込まれているかどうか。 */
    private fun isLoaded(world: World, x: Double, z: Double): Boolean =
        world.isChunkLoaded(Location.locToBlock(x) shr 4, Location.locToBlock(z) shr 4)

    /**
     * 底面の中心が ([x], [z])、向きが [heading] のときに、車体が乗る地面の高さを返す。
     * 高さ [base] から来たものとして、1 段上から [reach] 下までの範囲で、底面の下にある一番高い面を探す。
     * その範囲に地面がなければ NaN を、底面の一部が 1 段より高いものにめり込むなら null を返す。
     */
    fun ground(world: World, x: Double, base: Double, z: Double, heading: Float, reach: Double): Double? {
        turnTo(heading)
        val top = base + STEP_HEIGHT + PROBE_MARGIN
        var ground = Double.NaN
        // 隣り合う調査点はたいてい同じチャンクにあるので、チャンクが変わったときだけ読み込みを確かめる。
        var chunkX = Int.MIN_VALUE
        var chunkZ = Int.MIN_VALUE
        for (index in offsetX.indices) {
            val probeX = x + offsetX[index]
            val probeZ = z + offsetZ[index]
            val inChunkX = Location.locToBlock(probeX) shr 4
            val inChunkZ = Location.locToBlock(probeZ) shr 4
            if (inChunkX != chunkX || inChunkZ != chunkZ) {
                if (!world.isChunkLoaded(inChunkX, inChunkZ)) return null
                chunkX = inChunkX
                chunkZ = inChunkZ
            }
            val hit = world.rayTraceBlocks(
                Location(world, probeX, top, probeZ),
                DOWN,
                STEP_HEIGHT + PROBE_MARGIN * 2 + reach,
                FluidCollisionMode.NEVER,
                true,
            ) ?: continue
            // ブロックの中から始まった調査は、始点の高さで当たったと報告される。その高さは 1 段の上限を超える。
            val height = hit.hitPosition.y
            if (height > base + STEP_HEIGHT) return null
            if (ground.isNaN() || height > ground) ground = height
        }
        return ground
    }

    /**
     * 底面の中心を [ground]、向きを [heading] にして車を置けるかどうか。
     * 走るときに乗り越えられる 1 段の高さから屋根までの間に、底面の上を塞ぐものがなければ置ける。
     */
    fun fits(ground: Location, heading: Float): Boolean {
        turnTo(heading)
        val world = ground.world
        val from = ground.y + STEP_HEIGHT + PROBE_MARGIN
        // ブロックの中から始まった調査はすぐに当たるので、1 段より低い車でも壁を見つけられる。
        val room = max(model.height - STEP_HEIGHT - PROBE_MARGIN, PROBE_MARGIN)
        return offsetX.indices.none { index ->
            val probeX = ground.x + offsetX[index]
            val probeZ = ground.z + offsetZ[index]
            !isLoaded(world, probeX, probeZ) ||
                world.rayTraceBlocks(Location(world, probeX, from, probeZ), UP, room, FluidCollisionMode.NEVER, true) != null
        }
    }

    private companion object {
        // 車が乗り越えられる段差の高さ（ブロック）。
        const val STEP_HEIGHT = 1.0

        // 調査の始点と終点を、面からわずかにずらす幅。面ちょうどの位置から始めると、当たり方が安定しない。
        const val PROBE_MARGIN = 0.01

        // 調査点の間隔の上限（ブロック）。
        const val PROBE_SPACING = 0.9

        val DOWN = Vector(0, -1, 0)
        val UP = Vector(0, 1, 0)
    }
}

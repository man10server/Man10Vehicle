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

    /**
     * 底面の中心が ([x], [z])、向きが [heading] のときに、車体が乗る地面の高さを返す。
     * 高さ [base] から来たものとして、1 段上から [reach] 下までの範囲で、底面の下にある一番高い面を探す。
     * その範囲に地面がなければ NaN を、底面の一部が 1 段より高いものにめり込むなら null を返す。
     */
    fun ground(world: World, x: Double, base: Double, z: Double, heading: Float, reach: Double): Double? {
        val radians = Math.toRadians(heading.toDouble())
        val cos = cos(radians)
        val sin = sin(radians)
        val top = base + STEP_HEIGHT + PROBE_MARGIN
        var ground = Double.NaN
        for (probe in probes) {
            val probeX = x - probe.right * cos - probe.forward * sin
            val probeZ = z - probe.right * sin + probe.forward * cos
            if (!world.isChunkLoaded(Location.locToBlock(probeX) shr 4, Location.locToBlock(probeZ) shr 4)) return null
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
        val world = ground.world
        val radians = Math.toRadians(heading.toDouble())
        val cos = cos(radians)
        val sin = sin(radians)
        val from = ground.y + STEP_HEIGHT + PROBE_MARGIN
        // ブロックの中から始まった調査はすぐに当たるので、1 段より低い車でも壁を見つけられる。
        val room = max(model.height - STEP_HEIGHT - PROBE_MARGIN, PROBE_MARGIN)
        return probes.none { probe ->
            val probeX = ground.x - probe.right * cos - probe.forward * sin
            val probeZ = ground.z - probe.right * sin + probe.forward * cos
            !world.isChunkLoaded(Location.locToBlock(probeX) shr 4, Location.locToBlock(probeZ) shr 4) ||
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

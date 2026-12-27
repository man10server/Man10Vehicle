package red.man10.man10vehicle.vehicle

import org.bukkit.Location
import org.bukkit.World
import red.man10.man10vehicle.model.VehicleModel
import kotlin.math.cos
import kotlin.math.sin

/** 車が走れる場所を決めるもの。 */
fun interface DrivingAreas {
    /** [world] のブロック ([x], [y], [z]) に車が入ってよいか。 */
    fun allows(world: World, x: Int, y: Int, z: Int): Boolean
}

/**
 * [model] の車が、[areas] で走れない場所に踏み込まないかを調べる。車の四隅と、前と後ろの真ん中の 6 点で見る。
 *
 * 止めるのは、どれかの点が、走れる場所から走れない場所へ移る動きだけにする。はじめから走れない場所にある点は、
 * どこへ動いてもよい。そうしないと、後から走れなくなった場所にいた車が、外へ出られなくなる。
 */
internal class AreaBorder(private val model: VehicleModel, private val areas: DrivingAreas) {

    /** 車の位置と向き。([x], [y], [z]) は底面の中心。 */
    class Pose(val x: Double, val y: Double, val z: Double, heading: Float) {
        private val sin = sin(Math.toRadians(heading.toDouble()))
        private val cos = cos(Math.toRadians(heading.toDouble()))

        /** 中心から右へ [right]、前へ [forward] ブロックの点がある、ブロックの x 座標。 */
        fun blockX(right: Double, forward: Double): Int = Location.locToBlock(x - right * cos - forward * sin)

        /** 中心から右へ [right]、前へ [forward] ブロックの点がある、ブロックの z 座標。 */
        fun blockZ(right: Double, forward: Double): Int = Location.locToBlock(z - right * sin + forward * cos)

        // 地面ちょうどの高さは、計算の誤差で、地面のブロックに数えられることがある。
        val blockY: Int get() = Location.locToBlock(y + FLOOR_MARGIN)
    }

    /** 車が [from] から [to] に動くと、走れない場所に踏み込むか。 */
    fun crosses(world: World, from: Pose, to: Pose): Boolean = anyPoint { right, forward ->
        val fromX = from.blockX(right, forward)
        val fromZ = from.blockZ(right, forward)
        val toX = to.blockX(right, forward)
        val toZ = to.blockZ(right, forward)
        // 走れるかどうかは、ブロックごとに決まる。同じブロックの中で動く間は、調べるまでもない。
        val moved = fromX != toX || fromZ != toZ || from.blockY != to.blockY
        moved && !areas.allows(world, toX, to.blockY, toZ) && areas.allows(world, fromX, from.blockY, fromZ)
    }

    /** [pose] にある車が、少しでも走れない場所にかかっているか。 */
    fun touches(world: World, pose: Pose): Boolean = anyPoint { right, forward ->
        !areas.allows(world, pose.blockX(right, forward), pose.blockY, pose.blockZ(right, forward))
    }

    private inline fun anyPoint(test: (right: Double, forward: Double) -> Boolean): Boolean {
        for (end in ENDS) {
            for (side in SIDES) {
                if (test(side * model.width / 2, end * model.length / 2)) return true
            }
        }
        return false
    }

    private companion object {
        const val FLOOR_MARGIN = 1e-4
        val ENDS = intArrayOf(1, -1)
        val SIDES = intArrayOf(-1, 0, 1)
    }
}

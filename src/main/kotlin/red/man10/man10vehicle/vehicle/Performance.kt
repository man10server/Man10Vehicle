package red.man10.man10vehicle.vehicle

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** 車の走行性能。速度の単位はブロック/tick、速度を変える量の単位はブロック/tick²。 */
data class Performance(
    val maxSpeed: Double,
    val acceleration: Double,
    /** 最高速度で走っているときに 1 tick で曲がる角度（度）。遅いほど比例して小さくなるので、その場では回れない。 */
    val turnRate: Double,
    /** ブレーキをかけている間、または進行方向と逆に入力している間の減速の強さ。 */
    val braking: Double,
) {
    /**
     * いまの速度が [speed] のとき、1 tick 後の速度を返す。
     * [throttle] は前進が 1、後退が -1、入力なしが 0。[brake] はブレーキ。
     */
    fun speedAfter(speed: Double, throttle: Int, brake: Boolean): Double {
        val slowed = if (speed > 0) max(speed - braking, 0.0) else min(speed + braking, 0.0)
        return when {
            brake -> slowed
            // 進行方向と逆の入力は、まずブレーキとして働く。
            throttle > 0 -> if (speed < 0) slowed else min(speed + acceleration, maxSpeed)
            throttle < 0 -> if (speed > 0) slowed else max(speed - acceleration, -maxSpeed * REVERSE_RATIO)
            abs(speed) < STOP_SPEED -> 0.0
            else -> speed * FRICTION
        }
    }

    private companion object {
        // 後退の最高速度。前進の最高速度に対する割合。
        const val REVERSE_RATIO = 0.375

        // だれも操作していない間、1 tick ごとに残る速度の割合。
        const val FRICTION = 0.9

        // これより遅くなったら止まったことにする速度（ブロック/tick）。
        const val STOP_SPEED = 0.005
    }
}

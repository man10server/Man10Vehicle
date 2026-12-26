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
    /** 運転手がアクセルもブレーキも踏んでいない間の減速の強さ（エンジンブレーキ）。 */
    val coasting: Double,
) {
    /**
     * いまの速度が [speed] のとき、1 tick 後の速度を返す。
     * [throttle] は前進が 1、後退が -1、入力なしが 0。[brake] はブレーキ。[driven] は、操作している人（か自動運転）がいるか。
     */
    fun speedAfter(speed: Double, throttle: Int, brake: Boolean, driven: Boolean): Double {
        fun slowedBy(amount: Double) = if (speed > 0) max(speed - amount, 0.0) else min(speed + amount, 0.0)
        return when {
            brake -> slowedBy(braking)
            // 進行方向と逆の入力は、まずブレーキとして働く。
            throttle > 0 -> if (speed < 0) slowedBy(braking) else min(speed + acceleration, maxSpeed)
            throttle < 0 -> if (speed > 0) slowedBy(braking) else max(speed - acceleration, -maxSpeed * REVERSE_RATIO)
            // アクセルを離しただけなら、実車のように、ゆっくり減速する。
            driven -> slowedBy(coasting)
            // だれも乗っていない車は、遠くまで転がっていかないよう、すぐに止める。
            abs(speed) < STOP_SPEED -> 0.0
            else -> speed * FRICTION
        }
    }

    companion object {
        /**
         * 車の諸元表と同じ見方で書いた値から、走行性能を作る。1 ブロックを 1 m として換算する。
         * [maxSpeedKmh] は最高速度（km/h）、[zeroTo100Seconds] は 0→100 km/h にかかる秒数、
         * [turningRadius] は最小回転半径（m）、[brakingDistance] は 100 km/h から止まるまでの距離（m）、
         * [engineBraking] はアクセルを離したときの減速（m/s²）。
         * 加速とブレーキは、最高速度が 100 km/h に届かない車でも、同じ強さとして読む。
         */
        fun ofCatalog(maxSpeedKmh: Double, zeroTo100Seconds: Double, turningRadius: Double, brakingDistance: Double, engineBraking: Double): Performance {
            val maxSpeed = maxSpeedKmh / KMH_PER_SPEED
            return Performance(
                maxSpeed = maxSpeed,
                acceleration = HUNDRED / zeroTo100Seconds / TICKS_PER_SECOND,
                // 最高速度で 1 tick に進む弧の、中心から見た角度。
                turnRate = Math.toDegrees(maxSpeed / turningRadius),
                // 一定の強さで減速して、v² ÷ (2 × 距離) の減速度。
                braking = HUNDRED * HUNDRED / (2 * brakingDistance),
                coasting = engineBraking / (TICKS_PER_SECOND * TICKS_PER_SECOND),
            )
        }

        private const val TICKS_PER_SECOND = 20.0

        // 1 ブロック/tick を km/h にした値（20 tick/秒 × 3.6）。
        private const val KMH_PER_SPEED = TICKS_PER_SECOND * 3.6

        // 100 km/h を、ブロック/tick にした値。
        private const val HUNDRED = 100.0 / KMH_PER_SPEED

        // 後退の最高速度。前進の最高速度に対する割合。
        private const val REVERSE_RATIO = 0.375

        // だれも乗っていない車が走っている間、1 tick ごとに残る速度の割合。
        private const val FRICTION = 0.9

        // これより遅くなったら止まったことにする速度（ブロック/tick）。
        private const val STOP_SPEED = 0.005
    }
}

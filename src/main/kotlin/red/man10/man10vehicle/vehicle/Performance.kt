package red.man10.man10vehicle.vehicle

import kotlin.math.max
import kotlin.math.min

/** 車の走行性能。速度の単位はブロック/tick、速度を変える量の単位はブロック/tick²。 */
data class Performance(
    /**
     * ふだんの最高速度。後退の速さ、ぶつかった強さ、車体の傾き方は、サーキットモードでもこの速さを基準にする。
     * 前に走って出せる速さは [topSpeed]。
     */
    val maxSpeed: Double,
    val acceleration: Double,
    /** 最小回転半径（ブロック）。ハンドルをいっぱいに切って、ごくゆっくり走ったときに描く円の半径。 */
    val turningRadius: Double,
    /** 曲がるときの踏ん張り。大きいほど、速く走っても外へふくらまない。無限大なら、どの速さでも [turningRadius] で曲がる。 */
    val grip: Double,
    /** ブレーキをかけている間、または進行方向と逆に入力している間の減速の強さ。 */
    val braking: Double,
    /** アクセルもブレーキも踏んでいない間の減速の強さ（エンジンブレーキ）。運転手が降りた後の車も、この強さで減速する。 */
    val coasting: Double,
    /** 前に走るときの最高速度に掛ける倍率。サーキットモードのワールドでだけ 1 より大きい。 */
    val boost: Double = 1.0,
) {
    /** 前に走って出せる、一番速い速度。 */
    val topSpeed: Double get() = maxSpeed * boost

    /**
     * いまの速度が [speed] のとき、1 tick 後の速度を返す。
     * [throttle] は前進が 1、後退が -1、入力なしが 0。[brake] はブレーキ。
     */
    fun speedAfter(speed: Double, throttle: Int, brake: Boolean): Double {
        fun slowedBy(amount: Double) = if (speed > 0) max(speed - amount, 0.0) else min(speed + amount, 0.0)
        return when {
            brake -> slowedBy(braking)
            // 進行方向と逆の入力は、まずブレーキとして働く。
            throttle > 0 -> if (speed < 0) slowedBy(braking) else min(speed + acceleration, topSpeed)
            throttle < 0 -> if (speed > 0) slowedBy(braking) else max(speed - acceleration, -maxSpeed * REVERSE_RATIO)
            // アクセルを離しただけなら、実車のように、ゆっくり減速する。走っている途中で運転手が降りた車も同じで、
            // ブレーキはかからず、そのまま進んでいく。
            else -> slowedBy(coasting)
        }
    }

    /** 速度 [speed] でハンドルをいっぱいに切ったときに描く円の半径（ブロック）。速いほど外へふくらむ（アンダーステア）。 */
    fun turningRadiusAt(speed: Double): Double = turningRadius + speed * speed / grip

    /**
     * 速度 [speed] で、ハンドルを [steering]（左いっぱいの -1 から右いっぱいの 1）だけ切っているとき、1 tick で曲がる角度（度）。
     * 止まったままでは回れず、後退中は逆に曲がる。
     */
    fun turnAt(speed: Double, steering: Double): Double = steering * Math.toDegrees(speed / turningRadiusAt(speed))

    companion object {
        /**
         * 車の諸元表と同じ見方で書いた値から、走行性能を作る。1 ブロックを 1 m として換算する。
         * [maxSpeedKmh] は最高速度（km/h）、[zeroTo100Seconds] は 0→100 km/h にかかる秒数、
         * [turningRadius] は最小回転半径（m）、[turningRadiusAtMaxSpeed] は最高速度で曲がったときの回転半径（m）、
         * [brakingDistance] は 100 km/h から止まるまでの距離（m）、[engineBraking] はアクセルを離したときの減速（m/s²）。
         * 加速とブレーキは、最高速度が 100 km/h に届かない車でも、同じ強さとして読む。
         */
        fun ofCatalog(
            maxSpeedKmh: Double,
            zeroTo100Seconds: Double,
            turningRadius: Double,
            turningRadiusAtMaxSpeed: Double,
            brakingDistance: Double,
            engineBraking: Double,
        ): Performance {
            val maxSpeed = maxSpeedKmh / KMH_PER_SPEED
            return Performance(
                maxSpeed = maxSpeed,
                acceleration = HUNDRED / zeroTo100Seconds / TICKS_PER_SECOND,
                turningRadius = turningRadius,
                // 最高速度で、ちょうど turningRadiusAtMaxSpeed までふくらむ強さ。2 つの半径が同じなら無限大で、ふくらまない。
                grip = maxSpeed * maxSpeed / (turningRadiusAtMaxSpeed - turningRadius),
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
    }
}

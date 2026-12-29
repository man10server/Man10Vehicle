package red.man10.man10vehicle.vehicle

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt

/**
 * 車体を、先の向きまでまとめて回す計画。まとめて回す理由と、やめるときの決まりは [VehicleEntities] の aimBody にある。
 * 伝えた tick の車の向きと、その tick に曲がった角度（度）、
 * 曲がる角度が 1 tick ごとに変わっていく量（度）、伝えた tick とその時刻（ナノ秒）、伝え直す tick、伝えたときに見えていた人数。
 * [guessed] は、曲がり方が変わった直後で、変わっていく量をまだ確かめられないまま立てた計画かどうか。
 */
internal class Sweep(
    private val start: Float,
    private val rate: Float,
    private val change: Float,
    val guessed: Boolean,
    val from: Int,
    private val fromNanos: Long,
    val renewAt: Int,
    val viewers: Int,
) {
    /** 計画どおりに曲がり続けたとき、tick [tick] に車が向いている向き（度）。 */
    fun headingAt(tick: Int): Float = start + swept(rate, change, tick - from)

    /**
     * 伝えてから、tick [tick]（時刻 [nanos]）までに、クライアントがサーバーより何 tick 分多く回したか。
     * サーバーの tick が遅れると増え、遅れを取り戻そうと詰めて進むと減る。
     */
    fun ahead(tick: Int, nanos: Long): Double = (nanos - fromNanos) / NANOS_PER_TICK - (tick - from)

    companion object {
        /** 同じ速さで曲がり続けている車体を、最長で何 tick 先の向きまでまとめて回すか。 */
        const val MAX_TICKS = 40

        // まとめて回す角度の上限（度）。
        private const val MAX_SWEEP = 150f

        /** 曲がる速さが変わっていく車体をまとめて回すとき、途中の向きが本当の向きから何度までずれてよいか。 */
        const val MAX_BEND = 3f

        /** 1 tick の長さ（ナノ秒）。 */
        const val NANOS_PER_TICK = 50_000_000.0

        /**
         * 1 tick に [turn] 度ずつ曲がっていて、その角度が 1 tick ごとに [bend] 度ずつ変わっていく車体を、
         * 何 tick 先の向きまでまとめて回すか。[stanceTicks] は、まとめて回していないときに車体を描き直す間隔。
         */
        fun length(turn: Float, bend: Float, stanceTicks: Int): Int {
            var length = MAX_TICKS
            if (bend != 0f) {
                // クライアントは一定の速さで回すので、本当の向きとのずれは、まん中で「変わる量 × 長さの 2 乗 ÷ 8」になる。
                // 曲がる速さが上がっていく間は、その分だけ車体が先に回る。車の本当の向きを追い越さないよう、
                // 車体が遅れて描かれている角度（[stanceTicks] tick 分）までに抑える。
                val allowed = min(MAX_BEND, abs(turn) * stanceTicks)
                length = min(length, sqrt(8 * allowed / abs(bend)).toInt())
                // 曲がる速さが 0 になった先は、止まるだけで、逆には曲がらない。そこまでで区切る。
                if (turn * bend < 0) length = min(length, (abs(turn / bend)).toInt() + stanceTicks)
            }
            // 回す角度が半回転に近いと、クライアントは近いほう（逆回り）でつないでしまう。
            while (length > 0 && abs(swept(turn, bend, length - stanceTicks)) > MAX_SWEEP) length--
            return length
        }

        /** 1 tick 目に [turn] 度、その後は 1 tick ごとに [bend] 度ずつ多く曲がる車が、[ticks] tick の間に曲がる角度（度）。 */
        private fun swept(turn: Float, bend: Float, ticks: Int): Float = turn * ticks + bend * ticks * (ticks + 1) / 2
    }
}

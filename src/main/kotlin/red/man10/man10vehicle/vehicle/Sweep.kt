package red.man10.man10vehicle.vehicle

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sign

/**
 * 車体を、先の向きまでまとめて回す計画。まとめて回す理由と、やめるときの決まりは [VehicleEntities] の aimBody にある。
 * 伝えた tick の車の向き（度）、そこからの道のり（[path]）、伝えた tick とその時刻（ナノ秒）、伝え直す tick、伝えたときに見えていた人数。
 * [guessed] は、曲がり方が変わった直後で、道のりのとおりに曲がるかをまだ確かめられないまま立てた計画かどうか。
 */
internal class Sweep(
    private val start: Float,
    private val path: FloatArray,
    val guessed: Boolean,
    val from: Int,
    private val fromNanos: Long,
    val renewAt: Int,
    val viewers: Int,
) {
    /** 計画どおりに曲がり続けたとき、tick [tick] に車が向いている向き（度）。 */
    fun headingAt(tick: Int): Float = start + path[min(tick - from, path.lastIndex)]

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

        /** 曲がる速さが変わっていく車体をまとめて回すとき、途中の向きが、描くはずだった向きから何度までずれてよいか。 */
        const val MAX_BEND = 3f

        /**
         * サーキットモードでの [MAX_BEND]。速い車がブレーキをかけながら曲がると、曲がる速さがどんどん変わり、
         * 車体が視点に対してゆっくり振れて見えるので、短く区切って細かく伝える。
         */
        const val CIRCUIT_MAX_BEND = 1f

        /** 1 tick の長さ（ナノ秒）。 */
        const val NANOS_PER_TICK = 50_000_000.0

        /**
         * この先 1 tick ごとに [turns] 度ずつ曲がっていく車の道のり。n 番目は、n tick 後までに曲がる角度の合計（度）で、
         * [MAX_TICKS] tick 先まで求める。
         */
        fun path(turns: Sequence<Float>): FloatArray = turns.take(MAX_TICKS).runningFold(0f, Float::plus).toList().toFloatArray()

        /**
         * いま 1 tick に [turn] 度ずつ曲がっていて、この先は [path] の道のりで曲がる車体を、何 tick 先の向きまでまとめて回すか。
         * [stanceTicks] は、まとめて回していないときに車体を描き直す間隔、[maxBend] は、途中の向きが何度までずれてよいか。
         */
        fun length(turn: Float, path: FloatArray, stanceTicks: Int, maxBend: Float = MAX_BEND): Int {
            // いまの向きから見た、[tick] tick 後の向き。過ぎた分は、いまと同じ速さで曲がってきたとみなす。
            fun at(tick: Int): Float = if (tick < 0) turn * tick else path[tick]

            // 車体は、いつも stanceTicks tick 前の向きを描いている。クライアントはそこから一定の速さで回すので、
            // 途中では、描いているはずだった向きからずれる。先に回りすぎて、車の本当の向きを追い越してもいけない。
            fun fits(length: Int): Boolean {
                val from = at(-stanceTicks)
                val step = (at(length - stanceTicks) - from) / length
                return (1 until length).all { tick ->
                    val early = (from + step * tick - at(tick - stanceTicks)) * sign(turn)
                    early >= -maxBend && early <= min(maxBend, abs(at(tick) - at(tick - stanceTicks)) + ROUNDING)
                }
            }

            var length = 0
            while (length < path.lastIndex) {
                val reach = length + 1 - stanceTicks
                // 曲がり終えた先と、逆に曲がり始めた先は、別の計画にする。
                if (reach > 0 && (path[reach] - path[reach - 1]) * turn <= 0f) break
                // 回す角度が半回転に近いと、クライアントは近いほう（逆回り）でつないでしまう。
                if (abs(at(reach)) > MAX_SWEEP || !fits(length + 1)) break
                length++
            }
            return length
        }

        // 足し合わせた角度の丸めで出る、ごく小さな差（度）。
        private const val ROUNDING = 0.001f
    }
}

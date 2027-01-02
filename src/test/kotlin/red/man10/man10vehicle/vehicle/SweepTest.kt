package red.man10.man10vehicle.vehicle

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

class SweepTest {

    /** いま [turn] 度/tick で曲がっていて、1 tick ごとに [bend] 度ずつ速く曲がるようになる車の、この先の曲がる角度。0 になったら止まる。 */
    private fun turns(turn: Float, bend: Float): Sequence<Float> =
        generateSequence(turn + bend) { if (it == 0f || (it + bend) * turn <= 0f) 0f else it + bend }

    private fun length(turn: Float, bend: Float, stanceTicks: Int = 2, maxBend: Float = Sweep.MAX_BEND) =
        Sweep.length(turn, Sweep.path(turns(turn, bend)), stanceTicks, maxBend)

    private fun plan(turns: Sequence<Float>, fromNanos: Long = 0) =
        Sweep(start = 10f, Sweep.path(turns), guessed = false, from = 100, fromNanos, renewAt = 0, viewers = 0)

    @Test
    fun `同じ速さで曲がる間は、40 tick 先か、150 度まで回す`() {
        assertEquals(40, length(3f, 0f))
        // 描き直す間隔の分は、もう回し終えているので、数えない。
        assertEquals(32, length(5f, 0f))
        assertEquals(33, length(5f, 0f, stanceTicks = 3))
        assertEquals(32, length(-5f, 0f))
    }

    @Test
    fun `曲がる速さが変わる間は、途中の向きのずれが収まる長さで区切る`() {
        for ((turn, bend) in listOf(1f to 0.05f, 2f to 0.1f, 0.1f to 0.5f, 3f to -0.05f, 3f to -0.1f, -3f to 0.1f)) {
            val path = Sweep.path(turns(turn, bend))
            val length = length(turn, bend)
            assertTrue(length in 5 until Sweep.MAX_TICKS, "$turn, $bend: $length")
            val shown = { tick: Int -> if (tick < 0) turn * tick else path[tick] }
            for (tick in 0..length) {
                // クライアントは、2 tick 前の向きから、伝えた向きまで、一定の速さで回す。
                val drawn = shown(-2) + (shown(length - 2) - shown(-2)) * tick / length
                assertTrue(abs(drawn - shown(tick - 2)) <= Sweep.MAX_BEND + 0.01f, "$turn, $bend: $tick")
                assertTrue(abs(drawn) <= abs(shown(tick)) + 0.01f || drawn * turn < 0, "$turn, $bend: $tick")
            }
        }
    }

    @Test
    fun `サーキットモードでは、ずれが 1 度までに収まるように、短く区切る`() {
        // 曲がる速さが一定なら、途中の向きはずれないので、短くはならない。
        assertEquals(40, length(3f, 0f, stanceTicks = 1, maxBend = Sweep.CIRCUIT_MAX_BEND))
        for ((turn, bend) in listOf(2f to 0.07f, 3f to 0.07f, -3f to -0.07f)) {
            val path = Sweep.path(turns(turn, bend))
            val length = length(turn, bend, stanceTicks = 1, maxBend = Sweep.CIRCUIT_MAX_BEND)
            assertTrue(length in 6..length(turn, bend, stanceTicks = 1) / 3 * 2, "$turn, $bend: $length")
            val shown = { tick: Int -> if (tick < 0) turn * tick else path[tick] }
            for (tick in 0..length) {
                val drawn = shown(-1) + (shown(length - 1) - shown(-1)) * tick / length
                assertTrue(abs(drawn - shown(tick - 1)) <= 1.01f, "$turn, $bend: $tick")
            }
        }
    }

    @Test
    fun `曲がり終える先までは回さない`() {
        // 2.5 から 0.5 まで 5 tick 曲がって止まる。描き直す間隔の 2 tick を足した長さになる。
        assertEquals(7, length(3f, -0.5f))
        assertEquals(7, length(-3f, 0.5f))
    }

    @Test
    fun `計画の向きは、この先の曲がる角度を足し合わせたもの`() {
        val sweep = plan(turns(2f, 0.5f))
        assertEquals(10f, sweep.headingAt(100))
        // 2.5 + 3.0 + 3.5 + 4.0
        assertEquals(23f, sweep.headingAt(104))
    }

    @Test
    fun `サーバーの tick が遅れた分だけ、クライアントが先に回している`() {
        val sweep = plan(turns(2f, 0f), fromNanos = 1_000_000_000)
        assertEquals(0.0, sweep.ahead(104, 1_200_000_000))
        assertEquals(1.0, sweep.ahead(104, 1_250_000_000))
        assertEquals(-1.0, sweep.ahead(104, 1_150_000_000))
    }
}

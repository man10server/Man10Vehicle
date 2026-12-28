package red.man10.man10vehicle.vehicle

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import red.man10.man10vehicle.FakeServer
import red.man10.man10vehicle.TestModels

@ExtendWith(FakeServer::class)
class SweepTest {

    private val car = TestModels.model("wheels: { radius: 0.3, places: [{ right: 0.7, forward: 1.2, steers: true }] }")

    private fun length(turn: Float, bend: Float, stanceTicks: Int = 2) = GeometryCalls.sweepLength(car, turn, bend, stanceTicks)

    @Test
    fun `同じ速さで曲がる間は、40 tick 先か、150 度まで回す`() {
        assertEquals(40, length(3f, 0f))
        // 描き直す間隔の分は、もう回し終えているので、数えない。
        assertEquals(32, length(5f, 0f))
        assertEquals(33, length(5f, 0f, stanceTicks = 3))
    }

    @Test
    fun `曲がる速さが変わる間は、途中の向きのずれが収まる長さで区切る`() {
        assertEquals(17, length(1f, 0.05f))
        assertEquals(21, length(1f, 0.05f, stanceTicks = 3))
        assertEquals(15, length(2f, 0.1f))
        assertEquals(21, length(3f, -0.05f))
        assertEquals(10, length(3f, -0.2f))
        assertEquals(10, length(-3f, 0.2f))
        assertEquals(1, length(0.1f, 0.5f))
    }

    @Test
    fun `計画の向きは、変わっていく曲がる角度を足し合わせたもの`() {
        val sweep = GeometryCalls.sweep(start = 10f, rate = 2f, change = 0.5f, from = 100, fromNanos = 0)
        assertEquals(10f, GeometryCalls.headingAt(sweep, 100))
        // 2.5 + 3.0 + 3.5 + 4.0
        assertEquals(23f, GeometryCalls.headingAt(sweep, 104))
    }

    @Test
    fun `サーバーの tick が遅れた分だけ、クライアントが先に回している`() {
        val sweep = GeometryCalls.sweep(start = 10f, rate = 2f, change = 0f, from = 100, fromNanos = 1_000_000_000)
        assertEquals(0.0, GeometryCalls.ahead(sweep, 104, 1_200_000_000))
        assertEquals(1.0, GeometryCalls.ahead(sweep, 104, 1_250_000_000))
        assertEquals(-1.0, GeometryCalls.ahead(sweep, 104, 1_150_000_000))
    }
}

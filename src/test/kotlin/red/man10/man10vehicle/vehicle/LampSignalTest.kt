package red.man10.man10vehicle.vehicle

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LampSignalTest {

    /** 合図が終わるまでに、点いた回数。 */
    private fun flashes(times: Int, headlights: Boolean): Int {
        val signal = LampSignal().apply { start(times) }
        var before = false
        var count = 0
        while (signal.isActive) {
            val lit = signal.tick(headlights)
            if (lit && !before) count++
            before = lit
        }
        // 消えて終わらないと、最後の 1 回がスイッチの入ったライトとつながって見える。
        assertFalse(before)
        assertEquals(headlights, signal.tick(headlights))
        return count
    }

    @Test
    fun `決めた回数だけ光る。ライトが点いていても同じ`() {
        for (headlights in listOf(false, true)) {
            assertEquals(2, flashes(LampSignal.DRIVE, headlights))
            assertEquals(1, flashes(LampSignal.PARK, headlights))
        }
    }

    @Test
    fun `合図をしていなければ、スイッチのとおり`() {
        val signal = LampSignal()
        assertFalse(signal.isActive)
        assertTrue(signal.tick(true))
        assertFalse(signal.tick(false))
    }

    @Test
    fun `車が出た直後は光らない`() {
        val signal = LampSignal().apply { start(LampSignal.DRIVE) }
        assertFalse(signal.tick(true))
    }
}

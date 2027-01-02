package red.man10.man10vehicle.vehicle

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max

class SuspensionTest {

    /** 本当の高さが [heights] のとおりに変わったときの、見た目の高さ。 */
    private fun follow(heights: List<Double>): List<Double> {
        val suspension = Suspension(heights.first())
        return heights.map { suspension.run { follow(it); height } }
    }

    /** 昇り降りの速さが、1 tick ごとに平均でどれだけ変わるか。 */
    private fun roughness(heights: List<Double>): Double = heights.windowed(3) { (a, b, c) -> abs(a - 2 * b + c) }.average()

    @Test
    fun `一定の坂では遅れない`() {
        val slope = List(80) { it * 0.3 }
        assertEquals(slope.last(), follow(slope).last(), 0.01)
    }

    @Test
    fun `階段のような坂を、なめらかに上り下りする`() {
        for (direction in listOf(1, -1)) {
            val stairs = List(100) { floor(it * 0.35) * direction }
            val drawn = follow(stairs)
            assertTrue(roughness(drawn) < roughness(stairs) / 2, "${roughness(stairs)} ${roughness(drawn)}")
        }
    }

    @Test
    fun `高い所から落ちても、本当の高さから離れすぎず、着地したら同じ高さに落ち着く`() {
        var speed = 0.0
        var height = 20.0
        val fall = List(80) {
            speed += 0.08
            height = max(height - speed, 0.0)
            height
        }
        val drawn = follow(fall)
        fall.zip(drawn).forEach { (real, seen) -> assertTrue(abs(real - seen) <= Suspension.MAX_TRAVEL + 1e-9, "$real $seen") }
        assertEquals(0.0, drawn.last())
    }
}

package red.man10.man10vehicle.vehicle

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PerformanceTest {

    // 1 ブロック = 1 m、1 tick = 0.05 秒。
    private val hundred = 100 / 3.6 / 20

    private val car = catalog(turningRadiusAtMaxSpeed = 25.0)

    private fun catalog(turningRadiusAtMaxSpeed: Double): Performance = Performance.ofCatalog(
        maxSpeedKmh = 180.0,
        zeroTo100Seconds = 5.0,
        turningRadius = 10.0,
        turningRadiusAtMaxSpeed = turningRadiusAtMaxSpeed,
        brakingDistance = 40.0,
        engineBraking = 0.8,
    )

    /** [speed] から [until] になるまで [step] を続けたときの、tick 数と進んだ距離。 */
    private fun drive(speed: Double, until: (Double) -> Boolean, step: (Double) -> Double): Pair<Int, Double> {
        var now = speed
        var ticks = 0
        var distance = 0.0
        while (!until(now)) {
            now = step(now)
            distance += now
            check(++ticks < 100_000)
        }
        return ticks to distance
    }

    @Test
    fun `0 から 100 km_h までの秒数は、書いた値になる`() {
        val (ticks, _) = drive(0.0, { it >= hundred - 1e-9 }) { car.speedAfter(it, throttle = 1, brake = false) }
        assertEquals(5.0, ticks / 20.0, 0.051)
    }

    @Test
    fun `100 km_h から止まるまでの距離は、書いた値になる`() {
        val (_, distance) = drive(hundred, { it == 0.0 }) { car.speedAfter(it, throttle = 0, brake = true) }
        // 1 tick ごとに進むので、最初の 1 tick に進む分（約 1.4 m）までずれる。
        assertEquals(40.0, distance, hundred)
    }

    @Test
    fun `最高速度と後退の速さで止まる`() {
        assertEquals(180 / 72.0, car.speedAfter(180 / 72.0, throttle = 1, brake = false), 1e-9)
        val (_, _) = drive(0.0, { it <= -180 / 72.0 * 0.375 + 1e-9 }) { car.speedAfter(it, throttle = -1, brake = false) }
        assertEquals(-180 / 72.0 * 0.375, car.speedAfter(-180 / 72.0 * 0.375, throttle = -1, brake = false), 1e-9)
    }

    @Test
    fun `サーキットモードで変わるのは、前に走るときの最高速度だけ`() {
        val top = 180 / 72.0
        val boosted = car.copy(boost = 4.0)
        assertEquals(top * 4, boosted.topSpeed, 1e-9)
        assertEquals(top * 4, boosted.speedAfter(top * 4, throttle = 1, brake = false), 1e-9)
        assertEquals(-top * 0.375, boosted.speedAfter(-top * 0.375, throttle = -1, brake = false), 1e-9)
        for (speed in listOf(0.0, top / 2)) {
            assertEquals(car.speedAfter(speed, throttle = 1, brake = false), boosted.speedAfter(speed, throttle = 1, brake = false), 1e-9)
            assertEquals(car.speedAfter(speed, throttle = 0, brake = true), boosted.speedAfter(speed, throttle = 0, brake = true), 1e-9)
            assertEquals(car.turnAt(speed, 1.0), boosted.turnAt(speed, 1.0), 1e-9)
        }
    }

    /** ハンドルを [steering] だけ切ったまま、速度 [speed] で 1 周する円の半径。 */
    private fun Performance.circle(speed: Double, steering: Double = 1.0): Double = 360 / turnAt(speed, steering) * speed / (2 * Math.PI)

    @Test
    fun `曲がる円の半径は、ゆっくりなら最小回転半径、最高速度なら書いた値になる`() {
        assertEquals(10.0, car.circle(1e-6), 1e-6)
        assertEquals(25.0, car.circle(car.maxSpeed), 1e-9)
        // ふくらむ分は、速度の 2 乗に比例する。半分の速さなら 1/4。
        assertEquals(10 + 15 / 4.0, car.circle(car.maxSpeed / 2), 1e-9)
    }

    @Test
    fun `ハンドルを半分だけ切ると、どの速さでも半径は 2 倍になる`() {
        assertEquals(20.0, car.circle(1e-6, steering = 0.5), 1e-6)
        assertEquals(50.0, car.circle(car.maxSpeed, steering = 0.5), 1e-9)
    }

    @Test
    fun `2 つの半径が同じなら、どの速さでも同じ半径で曲がる`() {
        val sticky = catalog(turningRadiusAtMaxSpeed = 10.0)
        assertEquals(10.0, sticky.circle(sticky.maxSpeed / 3), 1e-9)
        assertEquals(10.0, sticky.circle(sticky.maxSpeed), 1e-9)
    }

    @Test
    fun `止まったままでは回れず、後退中は逆に曲がる`() {
        assertEquals(0.0, car.turnAt(0.0, 1.0))
        assertEquals(-car.turnAt(0.5, 1.0), car.turnAt(-0.5, 1.0), 1e-9)
    }

    @Test
    fun `進む向きと逆に入力すると、まずブレーキになり、逆走し始めない`() {
        assertEquals(1.0 - car.braking, car.speedAfter(1.0, throttle = -1, brake = false), 1e-9)
        assertEquals(0.0, car.speedAfter(car.braking / 2, throttle = -1, brake = false))
        assertEquals(0.0, car.speedAfter(-car.braking / 2, throttle = 1, brake = false))
    }

    @Test
    fun `アクセルを離すと、ブレーキより弱く減速する`() {
        val coasted = car.speedAfter(1.0, throttle = 0, brake = false)
        // 0.8 m/s² は、1 tick あたり 0.002 ブロック/tick。
        assertEquals(1.0 - 0.002, coasted, 1e-9)
        assertTrue(coasted > car.speedAfter(1.0, throttle = 0, brake = true))
    }
}

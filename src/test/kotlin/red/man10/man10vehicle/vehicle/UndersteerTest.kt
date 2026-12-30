package red.man10.man10vehicle.vehicle

import org.bukkit.Location
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.inventory.EquipmentSlot
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import red.man10.man10vehicle.FakeServer
import red.man10.man10vehicle.FakeServer.Companion.server
import red.man10.man10vehicle.PluginHarness
import red.man10.man10vehicle.TestPlayer
import kotlin.math.hypot

@ExtendWith(FakeServer::class)
class UndersteerTest {

    private val harness = PluginHarness()
    private val player = TestPlayer()
    private val vehicle: Vehicle

    init {
        val key = harness.deliver(player)
        harness.bringOut(player, key)
        vehicle = checkNotNull(harness.vehicle(key))
        server.pluginManager.callEvent(PlayerInteractEntityEvent(player, vehicle.hitbox, EquipmentSlot.HAND))
        assertEquals(player, vehicle.seats.first().rider)
        harness.tick(20)
    }

    /** ハンドルを右いっぱいに切ったまま、最高速度 [maxSpeed] で回り続けたときの、円の半径。 */
    private fun circle(maxSpeed: Double, grip: Double = harness.model.performance.grip): Double {
        // 最高速度まで、すぐに届くようにする。
        vehicle.performance = harness.model.performance.copy(maxSpeed = maxSpeed, acceleration = 0.1, grip = grip)
        player.input = TestPlayer.Keys(forward = true, right = true)
        harness.tick(30)
        assertEquals(maxSpeed, vehicle.velocity, 1e-9)
        val from = vehicle.location
        val heading = vehicle.heading
        harness.tick()
        val to = vehicle.location
        val turned = Location.normalizeYaw(vehicle.heading - heading).toDouble()
        return hypot(to.x - from.x, to.z - from.z) / Math.toRadians(turned)
    }

    @Test
    fun `速く走るほど外へふくらみ、踏ん張りが強いほどふくらみにくい`() {
        val model = harness.model.performance
        assertEquals(5.0, circle(maxSpeed = 0.02), 0.01)
        assertEquals(5 + 7.5 / 4, circle(maxSpeed = model.maxSpeed / 2), 0.01)
        assertEquals(12.5, circle(maxSpeed = model.maxSpeed), 0.01)
        assertEquals(5 + 7.5 / 3, circle(maxSpeed = model.maxSpeed, grip = model.grip * 3), 0.01)
    }

    /** [controls] の操作を続けて、この先 [ticks] tick の曲がり方が、見込んだとおりになることを確かめる。 */
    private fun turnsAsExpected(controls: Vehicle.Controls, ticks: Int = 40) {
        player.input = TestPlayer.Keys(forward = controls.throttle > 0, jump = controls.brake, right = controls.steer > 0)
        // 操作が変わった最初の tick から、見込みは新しい操作のものになる。
        val expected = vehicle.turnsAhead(controls, steeringTicks = 8).take(ticks).toList()
        for (turn in expected) {
            val heading = vehicle.heading
            harness.tick()
            assertEquals(turn, Location.normalizeYaw(vehicle.heading - heading), 1e-3f)
        }
        assertTrue(expected.any { it != 0f })
    }

    @Test
    fun `この先の曲がり方は、加速や減速をしていても見込める`() {
        vehicle.performance = harness.model.performance.copy(maxSpeed = 0.6, acceleration = 0.01)
        turnsAsExpected(Vehicle.Controls(throttle = 1, steer = 1, brake = false))
        // 途中で最高速度に届く。
        turnsAsExpected(Vehicle.Controls(throttle = 1, steer = 1, brake = false))
        turnsAsExpected(Vehicle.Controls(throttle = 0, steer = 1, brake = false))
        // ハンドルをまっすぐに戻す。
        turnsAsExpected(Vehicle.Controls(throttle = 1, steer = 0, brake = false), ticks = 10)
        // 途中で止まる。
        turnsAsExpected(Vehicle.Controls(throttle = 0, steer = 1, brake = true))
    }
}

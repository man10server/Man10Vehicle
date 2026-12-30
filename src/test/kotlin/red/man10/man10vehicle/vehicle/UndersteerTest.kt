package red.man10.man10vehicle.vehicle

import org.bukkit.Location
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.inventory.EquipmentSlot
import org.junit.jupiter.api.Assertions.assertEquals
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
}

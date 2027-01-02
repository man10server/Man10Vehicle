package red.man10.man10vehicle.vehicle

import org.bukkit.Location
import org.bukkit.entity.ItemDisplay
import org.joml.Vector3f
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import red.man10.man10vehicle.FakeServer
import red.man10.man10vehicle.PluginHarness
import red.man10.man10vehicle.TestPlayer
import kotlin.math.atan2

@ExtendWith(FakeServer::class)
class BodyTurnTest {

    private val harness = PluginHarness()

    @Test
    fun `曲がっている途中でランプが変わった tick には、車体の向きも伝え直す`() {
        val player = TestPlayer()
        val key = harness.deliver(player).also { harness.bringOut(player, it) }
        val vehicle = checkNotNull(harness.vehicle(key))
        assertTrue(vehicle.seatDriver(player))
        player.input = TestPlayer.Keys(forward = true, right = true)
        harness.tick(40)
        // 車体は数 tick おきに描き直すので、続けて変えれば、描き直さない tick にも当たる。
        repeat(6) {
            vehicle.headlights = !vehicle.headlights
            harness.tick()
            assertEquals(0f, Location.normalizeYaw(vehicle.heading - drawnHeading(vehicle)), 0.01f, "$it")
        }
    }

    /** 車体に最後に伝えた向き。 */
    private fun drawnHeading(vehicle: Vehicle): Float {
        val front = (vehicle.hitbox.vehicle as ItemDisplay).transformation.leftRotation.transform(Vector3f(0f, 0f, 1f))
        return Math.toDegrees(atan2(-front.x.toDouble(), front.z.toDouble())).toFloat()
    }
}

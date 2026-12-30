package red.man10.man10vehicle.vehicle

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import red.man10.man10vehicle.FakeServer
import red.man10.man10vehicle.PluginHarness
import red.man10.man10vehicle.TestPlayer

/** サーキットモードのワールドに出した車。 */
@ExtendWith(FakeServer::class)
class CircuitTest {

    // ワールド名の大文字と小文字は区別しない。
    private val harness = PluginHarness { it.set("circuit_worlds", listOf("WORLD")) }
    private val player = TestPlayer()
    private val key = harness.deliver(player).also { harness.bringOut(player, it) }
    private val vehicle = checkNotNull(harness.vehicle(key))

    @Test
    fun `最高速度が上がり、強化しても上がったままになる`() {
        val stock = harness.model.performance
        assertEquals(stock.copy(boost = 4.0), vehicle.performance)

        val tuned = stock.copy(maxSpeed = stock.maxSpeed * 1.5)
        harness.vehicles.retune(key.vehicleId, tuned, toughness = 0.0)
        assertEquals(stock.maxSpeed * 6, vehicle.performance.topSpeed, 1e-9)
    }
}

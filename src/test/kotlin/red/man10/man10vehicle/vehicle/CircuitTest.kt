package red.man10.man10vehicle.vehicle

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import red.man10.man10vehicle.FakeServer
import red.man10.man10vehicle.PluginHarness
import red.man10.man10vehicle.TestPlayer
import red.man10.man10vehicle.config.CircuitSpec
import red.man10.man10vehicle.config.SettingsStore
import red.man10.man10vehicle.upgrade.Tuning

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
        harness.vehicles.retune(key.vehicleId, Tuning.STOCK, tuned, toughness = 0.0)
        assertEquals(stock.maxSpeed * 6, vehicle.performance.topSpeed, 1e-9)
    }

    @Test
    fun `ワールドの一覧を書き換えると、config_yml に残り、ほかの設定は変わらない`() {
        val store = SettingsStore(harness.plugin, SettingsStore.read(harness.plugin))
        val before = store.current
        store.setCircuits(listOf("world", "race"))
        for (settings in listOf(store.current, SettingsStore.read(harness.plugin))) {
            assertEquals(CircuitSpec(listOf("world", "race"), 4.0), settings.circuit)
            assertEquals(before.allowedWorlds, settings.allowedWorlds)
        }
        store.setCircuits(emptyList())
        assertEquals(1.0, store.current.boostIn(harness.world))
    }

    @Test
    fun `曲がっている間、車体を毎 tick 描き直す`() {
        assertTrue(vehicle.seatDriver(player))
        player.input = TestPlayer.Keys(forward = true, right = true)
        harness.tick(20)
        repeat(6) {
            harness.tick()
            assertEquals(0f, bodyLag(vehicle), 0.01f, "$it")
        }
    }
}

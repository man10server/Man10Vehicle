package red.man10.man10vehicle.garage

import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import red.man10.man10vehicle.FakeServer
import red.man10.man10vehicle.PluginHarness
import red.man10.man10vehicle.TestPlayer
import red.man10.man10vehicle.storage.MemoryVehicleRepository
import red.man10.man10vehicle.storage.VehicleRepository

/** ほかのサーバーで鍵が再発行されたとき。 */
@ExtendWith(FakeServer::class)
open class RekeyTest {

    /** 車の保存先。同じ試験を MySQL にも流せるように、差し替えられるようにする。 */
    protected open fun repository(): VehicleRepository = MemoryVehicleRepository()

    private val harness = PluginHarness(repository()) { it.set("idle_seconds", 600) }
    private val player = TestPlayer()
    private val key = harness.deliver(player)

    private fun reissue() = harness.repository.run { reissueKey(player.uniqueId, find(key.vehicleId)!!.number) }

    @Test
    fun `古い鍵で出ている車は、1 分のうちにしまわれて、乗っている人に理由が伝わる`() {
        harness.bringOut(player, key)
        harness.vehicles.seatDriver(key.vehicleId, player)
        harness.tick(1300)
        assertNotNull(harness.vehicle(key))

        reissue()
        harness.tick(1300)
        harness.until("車をしまう") { harness.vehicle(key) == null }
        assertTrue(harness.messages(player).any { "鍵が再発行されたため" in it })
    }

    @Test
    fun `車を出す途中で再発行されたら、古い鍵では出せない`() {
        harness.beforeStorage = { if (it == "lock") reissue() }
        harness.use(player, harness.keyItem(player, key))
        harness.until("断りの文") { harness.messages(player).any { "この鍵は無効になっています。" in it } }
        assertNull(harness.vehicle(key))
    }
}

package red.man10.man10vehicle.garage

import org.bukkit.entity.Interaction
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.inventory.EquipmentSlot
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import red.man10.man10vehicle.FakeServer
import red.man10.man10vehicle.FakeServer.Companion.server
import red.man10.man10vehicle.PluginHarness
import red.man10.man10vehicle.TestPlayer
import red.man10.man10vehicle.command.Permissions
import java.util.Collections
import java.util.concurrent.CountDownLatch

/** 前の処理が終わるまで、同じ処理を重ねて始めないこと。終わったら、また始められること。 */
@ExtendWith(FakeServer::class)
class BusyTest {

    private val harness = PluginHarness { it.set("parking.worlds", listOf("world")) }
    private val player = TestPlayer()
    private val key = harness.deliver(player)
    private val used = Collections.synchronizedList(ArrayList<String>())

    private fun times(operation: String) = used.count { it == operation }

    /** [start] を始めて、保存先の [operation] を待っている間に、もう一度 [start] をする。その後、[operation] を進める。 */
    private fun twiceDuring(operation: String, start: () -> Unit) {
        val waiting = CountDownLatch(1)
        val resumed = CountDownLatch(1)
        used.clear()
        harness.beforeStorage = {
            used += it
            if (it == operation) {
                waiting.countDown()
                resumed.await()
            }
        }
        start()
        harness.until(operation) { waiting.count == 0L }
        // 右クリックの連打よけに引っかからない間を空ける。
        harness.tick(20)
        start()
        harness.tick(20)
        resumed.countDown()
    }

    private fun use() = harness.use(player, harness.keyItem(player, key))

    private fun park() = harness.vehicles.onSneakClicked(player, key)

    /** 展示されている車を右クリックする。 */
    private fun clickParked() {
        player.inventory.setItemInMainHand(harness.keyItem(player, key))
        val hitbox = harness.world.entities.first { it is Interaction }
        server.pluginManager.callEvent(PlayerInteractEntityEvent(player, hitbox, EquipmentSlot.HAND))
    }

    private fun parked() = harness.repository.find(key.vehicleId)!!.parkingSpot

    @Test
    fun `車を読み込んでいる間や、ロックを待つ間に鍵を使っても、2 回目は何もしない`() {
        for (operation in listOf("find", "lock")) {
            twiceDuring(operation, ::use)
            harness.until("車が出る") { harness.vehicle(key) != null }
            harness.tick(20)
            assertEquals(1, times("find"))
            assertEquals(1, times("lock"))
            use()
            assertNull(harness.vehicle(key))
        }
    }

    @Test
    fun `車を出せない場所で断られても、次は出せる`() {
        val other = TestPlayer("other")
        harness.bringOut(other, harness.deliver(other))
        harness.messages(player)
        use()
        harness.until("断りの文") { harness.messages(player).any { it.startsWith("他の車で") } }
        player.teleport(player.location.add(10.0, 0.0, 0.0))
        harness.bringOut(player, key)
    }

    @Test
    fun `展示を保存している間の 2 回目は何もせず、展示をやめた後は、また展示できる`() {
        player.addAttachment(harness.plugin, Permissions.USER, true)
        harness.bringOut(player, key)
        repeat(2) {
            twiceDuring("park", ::park)
            harness.until("展示") { harness.vehicle(key) == null }
            assertNotNull(parked())
            harness.tick(20)
            assertEquals(1, times("park"))

            twiceDuring("lock", ::clickParked)
            harness.until("展示をやめる") { harness.vehicle(key) != null }
            assertNull(parked())
            harness.tick(20)
            assertEquals(1, times("find"))
            assertEquals(1, times("lock"))
            player.leaveVehicle()
            harness.tick(20)
        }
    }
}

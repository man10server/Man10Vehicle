package red.man10.man10vehicle

import org.bukkit.attribute.Attribute
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import red.man10.man10vehicle.FakeServer.Companion.server
import red.man10.man10vehicle.command.Permissions
import red.man10.man10vehicle.garage.Menu
import red.man10.man10vehicle.storage.MemoryVehicleRepository
import red.man10.man10vehicle.storage.VehicleRepository
import java.util.Collections

/** 保存の途中で、サーバーが止まったり、プラグインが無効になったりしたとき。 */
@ExtendWith(FakeServer::class)
open class DisableTest {

    /** 車の保存先。同じ試験を MySQL にも流せるように、差し替えられるようにする。 */
    protected open fun repository(): VehicleRepository = MemoryVehicleRepository()

    private val harness = PluginHarness(repository())
    private val player = TestPlayer()

    private fun disable() = server.pluginManager.disablePlugin(harness.plugin)

    @Test
    fun `納車券を使った直後に無効になっても、鍵が届く`() {
        harness.beforeStorage = { Thread.sleep(50) }
        harness.use(player, harness.voucher())
        disable()

        assertNotNull(harness.keyOf(player))
    }

    @Test
    fun `納車の保存に失敗した直後に無効になっても、納車券が戻る`() {
        harness.beforeStorage = { if (it == "insert") error("テスト") }
        harness.use(player, harness.voucher())
        disable()

        assertNull(harness.keyOf(player))
        assertEquals(1, player.inventory.contents.filterNotNull().sumOf { it.amount })
    }

    @Test
    fun `車を出したまま無効になると、車をしまって、ロックを外す`() {
        val key = harness.deliver(player)
        harness.use(player, harness.keyItem(player, key))
        harness.until("車が出る") { harness.vehicle(key) != null }
        val used = Collections.synchronizedList(ArrayList<String>())
        harness.beforeStorage = { used += it }
        disable()

        assertEquals(listOf("unlock"), used)
        assertNull(harness.vehicle(key))
    }

    @Test
    fun `車を出している途中で無効になると、車は出さず、ロックも残さない`() {
        val key = harness.deliver(player)
        val used = Collections.synchronizedList(ArrayList<String>())
        harness.beforeStorage = { used += it }
        harness.use(player, harness.keyItem(player, key))
        harness.until("ロック") { "lock" in used }
        disable()

        assertEquals("unlock", used.last())
        assertNull(harness.vehicle(key))
    }

    @Test
    fun `車に乗っていた人の大きさが、元に戻る`() {
        val key = harness.deliver(player)
        harness.bringOut(player, key)
        assertTrue(harness.vehicles.seatDriver(key.vehicleId, player))
        val scale = player.getAttribute(Attribute.SCALE)!!
        assertEquals(1, scale.modifiers.size)
        disable()

        assertEquals(0, scale.modifiers.size)
    }

    @Test
    fun `開いていた強化画面は閉じる`() {
        val key = harness.deliver(player)
        player.addAttachment(harness.plugin, Permissions.USER, true)
        player.isSneaking = true
        harness.use(player, harness.keyItem(player, key))
        harness.until("画面") { player.openInventory.topInventory.holder is Menu }
        disable()

        assertFalse(player.openInventory.topInventory.holder is Menu)
    }
}

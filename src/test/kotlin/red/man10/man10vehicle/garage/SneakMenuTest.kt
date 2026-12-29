package red.man10.man10vehicle.garage

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import red.man10.man10vehicle.FakeServer
import red.man10.man10vehicle.PluginHarness
import red.man10.man10vehicle.TestPlayer
import red.man10.man10vehicle.command.Permissions

/** 鍵を持ったスニーク右クリックで、強化画面を開く。 */
@ExtendWith(FakeServer::class)
class SneakMenuTest {

    private val harness = PluginHarness()
    private val player = TestPlayer()
    private val key = harness.deliver(player)

    private val menuOpen get() = player.openInventory.topInventory.holder is Menu

    private fun sneakClick() {
        player.isSneaking = true
        harness.messages(player)
        harness.use(player, harness.keyItem(player, key))
    }

    @Test
    fun `権限があれば開く`() {
        player.addAttachment(harness.plugin, Permissions.USER, true)
        sneakClick()
        harness.until("画面") { menuOpen }
    }

    @Test
    fun `権限がなければ、断って開かない`() {
        var read = 0
        harness.beforeStorage = { read++ }
        sneakClick()
        harness.tick(20)
        assertFalse(menuOpen)
        assertTrue(harness.messages(player).any { it.contains("権限") })
        assertTrue(read == 0) { "車を読み込んでいる: $read 回" }
    }
}

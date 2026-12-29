package red.man10.man10vehicle.garage

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import red.man10.man10vehicle.FakeServer
import red.man10.man10vehicle.FakeServer.Companion.server
import red.man10.man10vehicle.PluginHarness
import red.man10.man10vehicle.TestPlayer

/** 車を受け取るまで。 */
@ExtendWith(FakeServer::class)
class DealerTest {

    private val harness = PluginHarness()
    private val player = TestPlayer()

    @Test
    fun `納車券を 1 枚使うと、使用済みの券と、その人の名前で登録された車の鍵が届く`() {
        harness.use(player, harness.voucher(3))
        harness.until("納車") { harness.keyOf(player) != null }

        assertEquals(2, player.inventory.itemInMainHand.amount)
        assertEquals(1, harness.keyOf(player)!!.version)
        // 使える券 2 枚、使用済みの券、鍵。
        assertEquals(3, player.inventory.contents.filterNotNull().size)
    }

    @Test
    fun `右クリックを押し続けても、納車券は 1 枚しか使わない`() {
        harness.use(player, harness.voucher(3))
        harness.click(player)

        assertEquals(2, player.inventory.itemInMainHand.amount)
    }

    @Test
    fun `鍵を使うと車が出て、もう一度使うとしまわれる`() {
        val key = harness.deliver(player)
        assertNull(harness.vehicle(key))

        harness.use(player, harness.keyItem(player, key))
        harness.until("車が出る") { harness.vehicle(key) != null }
        assertNotNull(harness.vehicle(key))

        harness.use(player, harness.keyItem(player, key))
        assertNull(harness.vehicle(key))
    }
}

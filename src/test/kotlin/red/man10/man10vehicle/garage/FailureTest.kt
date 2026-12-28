package red.man10.man10vehicle.garage

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import red.man10.man10vehicle.FakeServer
import red.man10.man10vehicle.PluginHarness
import red.man10.man10vehicle.TestPlayer
import red.man10.man10vehicle.payment.Cost
import red.man10.man10vehicle.payment.Payment
import red.man10.man10vehicle.payment.PaymentKind
import red.man10.man10vehicle.upgrade.Upgrade
import java.time.LocalDateTime
import java.util.Collections

/** 途中で思わぬ例外が出ても、その車が使えないままにならないこと。 */
@ExtendWith(FakeServer::class)
class FailureTest {

    private class Broken : RuntimeException("テスト")

    private val harness = PluginHarness()
    private val player = TestPlayer()
    private val key = harness.deliver(player)

    private fun useAndFail() {
        harness.use(player, harness.keyItem(player, key))
        assertThrows(Broken::class.java) { harness.until("例外") { false } }
    }

    @Test
    fun `車を出せるか調べる途中で例外が出ても、次は出せる`() {
        harness.world.beforeChunkCheck = { throw Broken() }
        useAndFail()
        harness.world.beforeChunkCheck = {}
        harness.bringOut(player, key)
    }

    @Test
    fun `車を出す途中で例外が出たら、ロックを外す`() {
        val used = Collections.synchronizedList(ArrayList<String>())
        harness.beforeStorage = { used += it }
        harness.world.beforeSpawn = { throw Broken() }
        useAndFail()
        harness.until("ロックの解除") { "unlock" in used }

        harness.world.beforeSpawn = {}
        harness.bringOut(player, key)
    }

    @Test
    fun `最高レベルを超えている強化は、理由を伝えて下げず、その後も買い物ができる`() {
        repeat(6) {
            harness.repository.raise(key.vehicleId, Upgrade.SPEED, it, Payment(PaymentKind.UPGRADE, Cost.FREE, player.uniqueId, LocalDateTime.now()))
        }
        val outcomes = ArrayList<Boolean>()
        harness.workshop.downgrade(player, key, Upgrade.SPEED) { outcomes += it }
        harness.until("ダウングレード") { outcomes.size == 1 }
        assertTrue(harness.messages(player).last().endsWith("最高速度は今は下げられません。"))

        harness.workshop.downgrade(player, key, Upgrade.HANDLING) { outcomes += it }
        harness.until("別のダウングレード") { outcomes.size == 2 }
        assertTrue(harness.messages(player).last().endsWith("曲がりやすさはまだ強化していません。"))
        assertEquals(6, harness.repository.find(key.vehicleId)!!.tuning.level(Upgrade.SPEED))
    }
}

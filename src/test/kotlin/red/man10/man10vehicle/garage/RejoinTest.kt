package red.man10.man10vehicle.garage

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import red.man10.man10vehicle.FakeServer
import red.man10.man10vehicle.PluginHarness
import red.man10.man10vehicle.TestPlayer
import java.util.concurrent.CountDownLatch

/** 保存先を待っている間に、抜けて入り直した人。 */
@ExtendWith(FakeServer::class)
class RejoinTest {

    private val harness = PluginHarness()
    private val before = TestPlayer()

    /** 保存先の [operation] の間に、[before] が抜けて入り直す。入り直した後の Player を返す。 */
    private fun rejoinDuring(operation: String, fail: Boolean = false, start: () -> Unit): TestPlayer {
        val waiting = CountDownLatch(1)
        val rejoined = CountDownLatch(1)
        harness.beforeStorage = {
            if (it == operation) {
                waiting.countDown()
                rejoined.await()
                if (fail) error("テスト")
            }
        }
        start()
        harness.until(operation) { waiting.count == 0L }
        val after = before.rejoin()
        harness.messages(after)
        rejoined.countDown()
        return after
    }

    @Test
    fun `納車券を使った人は、入り直した後の持ち物に鍵を受け取る`() {
        val after = rejoinDuring("insert") { harness.use(before, harness.voucher()) }
        harness.until("鍵") { harness.keyOf(after) != null }
        assertTrue(harness.messages(after).any { "を受け取りました。" in it })
    }

    @Test
    fun `修理の保存に失敗した人は、入り直した後の持ち物に代金が戻る`() {
        val key = damaged()
        var outcome: Boolean? = null
        val after = rejoinDuring("repair", fail = true) { harness.workshop.repair(before, key) { outcome = it } }
        assertEquals(1, harness.tickets.count(after))

        harness.until("返金") { outcome != null }
        assertFalse(outcome!!)
        assertEquals(2, harness.tickets.count(after))
    }

    @Test
    fun `車を読み込んでいる間に入り直した人からは、代金を取らず、修理もしない`() {
        val key = damaged()
        var outcome: Boolean? = null
        val after = rejoinDuring("find") { harness.workshop.repair(before, key) { outcome = it } }
        harness.until("修理") { outcome != null }
        assertFalse(outcome!!)
        assertEquals(2, harness.tickets.count(after))
        assertEquals(1, harness.repository.find(key.vehicleId)!!.damage)
    }

    /** 傷んだ車の鍵とカーチケット 2 枚を、[before] に渡す。 */
    private fun damaged(): KeyData = harness.deliver(before).also {
        harness.repository.addDamage(it.vehicleId, 1)
        harness.tickets.give(before, 2)
    }
}

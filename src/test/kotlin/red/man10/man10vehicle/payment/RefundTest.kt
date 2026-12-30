package red.man10.man10vehicle.payment

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import red.man10.man10vehicle.FakeServer
import red.man10.man10vehicle.PluginHarness
import red.man10.man10vehicle.TestPlayer
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord

/** お金での支払いと返金。修理の費用を 100 にして試す。 */
@ExtendWith(FakeServer::class)
class RefundTest {

    private val harness = PluginHarness {
        it.set("repair.cost.money", 100)
        it.set("repair.cost.ticket", 0)
    }
    private val economy = FakeEconomy(1000.0)
    private val player = TestPlayer()
    private val key = harness.deliver(player)
    private val logged = ArrayList<LogRecord>()

    init {
        harness.repository.addDamage(key.vehicleId, 1)
        harness.messages(player)
        harness.plugin.logger.addHandler(object : Handler() {
            override fun publish(record: LogRecord) = Unit.also { logged += record }
            override fun flush() = Unit
            override fun close() = Unit
        })
    }

    private fun repair(): Boolean {
        var outcome: Boolean? = null
        harness.workshop.repair(player, key) { outcome = it }
        harness.until("修理") { outcome != null }
        return outcome!!
    }

    private fun log(level: Level) = logged.filter { it.level == level }.map { it.message }

    @Test
    fun `修理すると、費用が引き落とされる`() {
        assertTrue(repair())
        assertEquals(900.0, economy.balance)
    }

    @Test
    fun `保存に失敗したら、費用が戻る`() {
        harness.beforeStorage = { if (it == "repair") error("テスト") }
        assertFalse(repair())
        assertEquals(1000.0, economy.balance)
        assertEquals("修理できなかったため費用を返金しました。", harness.messages(player).single())
    }

    @Test
    fun `返金を断られたら、本人に運営への連絡を頼み、だれにいくら返せなかったかをログに残す`() {
        harness.beforeStorage = { if (it == "repair") error("テスト") }
        economy.deposits = false
        assertFalse(repair())
        assertEquals("修理できず費用も返金できませんでした。運営に連絡してください。", harness.messages(player).single())
        assertEquals("tester（${player.uniqueId}）に 100.0 を返金できませんでした", log(Level.SEVERE).last())
    }

    @Test
    fun `引き落としを断られたら、修理せず、理由を伝える`() {
        economy.withdraws = false
        assertFalse(repair())
        assertEquals("支払いに失敗しました。", harness.messages(player).single())
        assertEquals("tester（${player.uniqueId}）から 100.0 を引き落とせませんでした", log(Level.WARNING).single())
        assertEquals(1, harness.repository.find(key.vehicleId)!!.damage)
    }
}

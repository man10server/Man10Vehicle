package red.man10.man10vehicle.vehicle

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import red.man10.man10vehicle.FakeServer
import red.man10.man10vehicle.PluginHarness
import red.man10.man10vehicle.TestPlayer
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord

@ExtendWith(FakeServer::class)
class VehicleManagerTest {

    private val harness = PluginHarness()
    private val logged = ArrayList<LogRecord>()

    init {
        harness.plugin.logger.addHandler(object : Handler() {
            override fun publish(record: LogRecord) = Unit.also { if (record.level == Level.SEVERE) logged += record }
            override fun flush() = Unit
            override fun close() = Unit
        })
    }

    /** [name] が、[x] の位置に車を出して走らせる。 */
    private fun drive(name: String, x: Double): Vehicle {
        val player = TestPlayer(name)
        player.teleport(player.location.apply { this.x = x })
        val key = harness.deliver(player)
        harness.bringOut(player, key)
        return checkNotNull(harness.vehicle(key)).also { it.autopilot = Vehicle.Controls(throttle = 1, steer = 0, brake = false) }
    }

    @Test
    fun `1 台で例外が出続けても、ほかの車は走り、ログには 1 度だけ残る`() {
        val broken = drive("a", -8.0)
        val other = drive("b", 8.0)
        broken.obstacles = { error("テスト") }
        val from = other.location.z
        harness.tick(30)

        assertTrue(other.location.z > from + 1)
        assertEquals(1, logged.size)
    }

    @Test
    fun `サーキットモードでないワールドでは、最高速度は変わらない`() {
        assertEquals(harness.model.performance, drive("a", 0.0).performance)
    }

    @Test
    fun `だれも乗っていない車は、決めた時間が経つとしまわれる`() {
        val player = TestPlayer()
        val key = harness.deliver(player)
        harness.bringOut(player, key)
        // idle_seconds の初期値は 300。
        harness.tick(20 * 290)
        harness.vehicle(key).let(::checkNotNull)
        harness.tick(20 * 15)
        assertNull(harness.vehicle(key))
    }
}

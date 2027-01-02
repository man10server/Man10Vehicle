package red.man10.man10vehicle.hold

import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.plugin.Plugin
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockbukkit.mockbukkit.MockBukkit
import red.man10.man10vehicle.FakeServer
import red.man10.man10vehicle.FakeServer.Companion.server
import red.man10.man10vehicle.FlatWorld
import red.man10.man10vehicle.PluginHarness
import red.man10.man10vehicle.TestPlayer
import red.man10.man10vehicle.api.EndReason
import red.man10.man10vehicle.api.HoldListener
import red.man10.man10vehicle.api.HoldTerms
import red.man10.man10vehicle.api.VehicleApi
import red.man10.man10vehicle.api.VehicleHold
import red.man10.man10vehicle.api.VehicleMove
import java.time.Duration
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord

/** 確保した車に起きたことの知らせ。 */
@ExtendWith(FakeServer::class)
class HoldNewsTest {

    private val harness = PluginHarness()
    private val api = checkNotNull(server.servicesManager.load(VehicleApi::class.java))
    private val race: Plugin = MockBukkit.createMockPlugin("Race")
    private val player = TestPlayer().also { it.teleport(it.location.apply { z = -20.0 }) }
    private val key = harness.deliver(player).also { harness.bringOut(player, it) }

    private val moves = ArrayList<VehicleMove>()
    private val news = ArrayList<String>()
    private var onMove: (VehicleHold) -> Unit = {}

    private val listener = object : HoldListener {
        override fun onDriverLeft(hold: VehicleHold) = Unit.also { news += "left" }
        override fun onMove(hold: VehicleHold, move: VehicleMove) {
            moves += move
            if (news.lastOrNull() != "move") news += "move"
            onMove(hold)
        }
        override fun onEnded(hold: VehicleHold, reason: EndReason) = Unit.also { news += "$reason" }
    }

    init {
        for (x in -2..2) for (z in -8..8) harness.world.loadChunk(x, z)
        assertTrue(harness.vehicles.seatDriver(key.vehicleId, player))
        // 強くぶつけて、すぐに廃車にできるようにする。
        harness.vehicle(key)!!.performance = harness.model.performance.copy(acceleration = 0.5, boost = 4.0)
    }

    private val hold = checkNotNull(api.holdDriven(race, player, HoldTerms("レース中", true, true, Duration.ofMinutes(1)), listener))

    private fun go() {
        player.input = TestPlayer.Keys(forward = true)
    }

    private fun wallAt(z: Int) {
        for (x in -8..8) for (y in FlatWorld.GROUND..FlatWorld.GROUND + 3) harness.world.getBlockAt(x, y, z).type = Material.STONE
    }

    @Test
    fun `動いた分が、途切れずに 1 tick ずつ届き、止まっている間は届かない`() {
        harness.tick(5)
        assertTrue(moves.isEmpty())
        go()
        harness.tick(10)
        assertEquals(10, moves.size)
        for ((before, after) in moves.zipWithNext()) {
            assertEquals(before.to, after.from)
            assertEquals(before.tick + 1, after.tick)
        }
        assertEquals(hold.location!!.toVector(), moves.last().to)
    }

    @Test
    fun `置いて動かした分は届かず、次は、置いた先から始まる`() {
        go()
        harness.tick(5)
        moves.clear()
        val ground = Location(harness.world, 10.0, FlatWorld.GROUND.toDouble(), 30.0)
        assertTrue(hold.place(ground, 0f))
        harness.tick(1)
        assertEquals(ground.toVector(), moves.single().from)
    }

    @Test
    fun `運転席を離れると 1 回だけ届き、置き直すとまた届く`() {
        player.leaveVehicle()
        harness.tick(5)
        assertEquals(listOf("left"), news)
        assertTrue(hold.place(hold.location!!, 0f))
        player.leaveVehicle()
        harness.tick(5)
        assertEquals(listOf("left", "left"), news)
    }

    @Test
    fun `廃車になった tick の動きは、廃車より先に届く`() {
        harness.crash(key, 9)
        wallAt(0)
        go()
        harness.tick(40)
        assertEquals(listOf("move", "WRECKED"), news)
        // 壁の手前まで動いた分が届いている。
        assertTrue(moves.last().to.z > -4)
    }

    @Test
    fun `知らされた中で解放してしまうと、その後は何も届かない`() {
        harness.crash(key, 9)
        wallAt(0)
        onMove = { if (moves.last().to.z > -4) it.release(putAway = true) }
        go()
        harness.tick(40)
        assertEquals(listOf("move"), news)
    }

    @Test
    fun `知らされた側で例外が出続けても、車は走り、ログには 1 度だけ残る`() {
        val logged = ArrayList<LogRecord>()
        harness.plugin.logger.addHandler(object : Handler() {
            override fun publish(record: LogRecord) = Unit.also { if (record.level == Level.SEVERE) logged += record }
            override fun flush() = Unit
            override fun close() = Unit
        })
        onMove = { throw NoSuchMethodError("テスト") }
        go()
        harness.tick(10)
        assertEquals(10, moves.size)
        assertTrue(hold.speed > 1)
        assertEquals(1, logged.size)
    }
}

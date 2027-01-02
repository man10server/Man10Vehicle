package red.man10.man10vehicle.hold

import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityMountEvent
import org.bukkit.plugin.Plugin
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockbukkit.mockbukkit.MockBukkit
import red.man10.man10vehicle.FakeServer
import red.man10.man10vehicle.FakeServer.Companion.server
import red.man10.man10vehicle.FlatWorld
import red.man10.man10vehicle.PluginHarness
import red.man10.man10vehicle.TestPlayer
import red.man10.man10vehicle.api.HoldListener
import red.man10.man10vehicle.api.HoldTerms
import red.man10.man10vehicle.api.VehicleApi
import red.man10.man10vehicle.api.VehicleHold
import red.man10.man10vehicle.garage.KeyData
import java.time.Duration
import java.util.Collections

/** 確保した車を、グリッドに並べ、スタートまで止め、チェックポイントに戻す。 */
@ExtendWith(FakeServer::class)
class HoldPlaceTest {

    private val harness = PluginHarness { it.set("allowed_worlds", listOf("world", "course")) }
    private val course = FlatWorld("course").also(server::addWorld)
    private val api = checkNotNull(server.servicesManager.load(VehicleApi::class.java))
    private val race: Plugin = MockBukkit.createMockPlugin("Race")
    private val player = TestPlayer()
    private val key = harness.deliver(player)
    private val grid = at(course, 10.0, -5.0)

    private fun at(world: FlatWorld, x: Double, z: Double) = Location(world, x, FlatWorld.GROUND.toDouble(), z)

    private fun hold(player: TestPlayer = this.player, key: KeyData = this.key, collides: Boolean = true): VehicleHold {
        player.inventory.setItemInMainHand(harness.keyItem(player, key))
        var hold: VehicleHold? = null
        api.holdByKey(race, player, HoldTerms("レース中", false, collides, Duration.ofMinutes(1)), object : HoldListener {}) { hold = it }
        harness.until("確保") { hold != null }
        return hold!!
    }

    private fun assertAt(expected: Location, actual: Location?) {
        assertEquals(expected.world, actual?.world)
        assertEquals(0.0, expected.distance(actual!!), 1e-6)
    }

    private fun wallAt(place: Location) {
        for (x in -3..3) for (z in -3..3) for (y in 0..3) {
            place.clone().add(x.toDouble(), y.toDouble(), z.toDouble()).block.type = Material.STONE
        }
    }

    @Test
    fun `出ていない車を別のワールドのグリッドに置くと、参加者が座っていて、合図があるまで動かない`() {
        val hold = hold()
        assertNull(hold.location)
        assertFalse(hold.isDriven)
        hold.isFrozen = true
        assertTrue(hold.place(grid, 90f))
        assertAt(grid, hold.location)
        assertTrue(hold.isDriven)
        assertEquals(90f, harness.vehicle(key)!!.heading)

        player.input = TestPlayer.Keys(forward = true, right = true)
        harness.tick(20)
        assertAt(grid, hold.location)
        assertEquals(90f, harness.vehicle(key)!!.heading)

        hold.isFrozen = false
        harness.tick(20)
        assertTrue(hold.speed > 0)
        assertTrue(hold.location!!.x < grid.x - 0.5)

        hold.isFrozen = true
        harness.tick()
        assertEquals(0.0, hold.speed)
    }

    @Test
    fun `走っている車をチェックポイントに戻すと、そこで止まる。降りていても座り直す`() {
        val hold = hold()
        assertTrue(hold.place(grid, 90f))
        player.input = TestPlayer.Keys(forward = true)
        harness.tick(30)
        player.input = TestPlayer.Keys()
        val checkpoint = at(course, -5.0, 10.0)
        assertTrue(hold.place(checkpoint, 0f))
        assertEquals(0.0, hold.speed)
        harness.tick(5)
        assertAt(checkpoint, hold.location)

        player.leaveVehicle()
        harness.tick(5)
        assertFalse(hold.isDriven)
        assertTrue(hold.place(grid, 90f))
        assertTrue(hold.isDriven)
        assertAt(grid, hold.location)
    }

    @Test
    fun `塞がれた場所、車を使えないワールド、ほかのワールドには置けず、車はそのまま`() {
        val hold = hold()
        val blocked = at(course, -10.0, -10.0)
        wallAt(blocked)
        assertFalse(hold.place(blocked, 0f))
        assertNull(harness.vehicle(key))

        assertTrue(hold.place(grid, 90f))
        assertFalse(hold.place(blocked, 0f))
        assertFalse(hold.place(at(harness.world, 0.0, 0.0), 0f))
        val closed = FlatWorld("closed").also(server::addWorld)
        assertFalse(hold.place(at(closed, 0.0, 0.0), 0f))
        assertAt(grid, hold.location)
        assertTrue(hold.isDriven)
    }

    @Test
    fun `ほかの車がいる場所には置けないが、すり抜ける車なら置ける`() {
        val rival = TestPlayer("rival")
        val other = hold(rival, harness.deliver(rival))
        assertTrue(other.place(grid, 90f))

        val solid = hold()
        assertFalse(solid.place(grid, 90f))
        solid.release(putAway = true)

        val ghost = hold(collides = false)
        assertTrue(ghost.place(grid, 90f))
    }

    @Test
    fun `参加者がいないか、確保が終わっていれば、置けない`() {
        val hold = hold()
        player.disconnect()
        assertFalse(hold.place(grid, 90f))
        hold.release(putAway = true)

        val back = TestPlayer(player.name, player.uniqueId).also { it.inventory.contents = player.inventory.contents }
        val again = hold(back)
        again.release(putAway = true)
        assertFalse(again.place(grid, 90f))
        assertNull(harness.vehicle(key))
    }

    @Test
    fun `読み込まれていないチャンクにも置ける`() {
        val far = at(course, 200.0, 200.0)
        assertFalse(course.isChunkLoaded(12, 12))
        assertTrue(hold().place(far, 0f))
        assertNotNull(harness.vehicle(key))
    }

    @Test
    fun `座席に座らせられなければ、車は出さず、確保もロックも続く`() {
        val hold = hold()
        val used = Collections.synchronizedList(ArrayList<String>())
        harness.beforeStorage = { used += it }
        // 車は、ほかのプラグインが取り消した乗車を元に戻すので、その後で取り消す。
        val blocker = object : Listener {
            @EventHandler(priority = EventPriority.MONITOR)
            fun onMount(event: EntityMountEvent) {
                event.isCancelled = true
            }
        }
        server.pluginManager.registerEvents(blocker, race)
        assertFalse(hold.place(grid, 90f))
        assertNull(harness.vehicle(key))
        assertTrue(hold.isActive)
        harness.tick(5)
        assertTrue("unlock" !in used)

        HandlerList.unregisterAll(blocker)
        assertTrue(hold.place(grid, 90f))
    }
}

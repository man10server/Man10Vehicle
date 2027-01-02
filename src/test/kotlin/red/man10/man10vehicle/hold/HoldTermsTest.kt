package red.man10.man10vehicle.hold

import org.bukkit.Material
import org.bukkit.plugin.Plugin
import org.junit.jupiter.api.Assertions.assertEquals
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
import red.man10.man10vehicle.api.EndReason
import red.man10.man10vehicle.api.HoldListener
import red.man10.man10vehicle.api.HoldTerms
import red.man10.man10vehicle.api.VehicleApi
import red.man10.man10vehicle.api.VehicleHold
import java.time.Duration

/** 確保している車が、傷むかどうかと、ほかの車をすり抜けるかどうか。 */
@ExtendWith(FakeServer::class)
class HoldTermsTest {

    private val harness = PluginHarness { it.set("crash.sink_depth", 1.0) }
    private val api = checkNotNull(server.servicesManager.load(VehicleApi::class.java))
    private val race: Plugin = MockBukkit.createMockPlugin("Race")
    private val news = ArrayList<String>()

    init {
        for (x in -2..2) for (z in -8..8) harness.world.loadChunk(x, z)
    }

    /** [z] の位置から前へ走る、確保した車。[takesDamage] が null なら確保しない。 */
    private inner class Ride(name: String, z: Double, takesDamage: Boolean?, collides: Boolean = true) {
        val player = TestPlayer(name).also { it.teleport(it.location.apply { this.z = z }) }
        val key = harness.deliver(player).also { harness.bringOut(player, it) }
        val vehicle = checkNotNull(harness.vehicle(key))
        val hold: VehicleHold?

        init {
            assertTrue(vehicle.seatDriver(player))
            vehicle.performance = vehicle.performance.copy(acceleration = 0.5, braking = 1.0, boost = 4.0)
            hold = takesDamage?.let {
                val listener = object : HoldListener {
                    override fun onSunk(hold: VehicleHold) = Unit.also { news += "$name sunk" }
                    override fun onEnded(hold: VehicleHold, reason: EndReason) = Unit.also { news += "$name $reason" }
                }
                checkNotNull(api.holdDriven(race, player, HoldTerms("レース中", it, collides, Duration.ofMinutes(1)), listener))
            }
        }

        fun go() {
            player.input = TestPlayer.Keys(forward = true)
        }
    }

    private fun wallAt(z: Int) {
        for (x in -8..8) for (y in FlatWorld.GROUND..FlatWorld.GROUND + 3) harness.world.getBlockAt(x, y, z).type = Material.STONE
    }

    @Test
    fun `傷まない決まりなら、最高速度で壁に当たっても傷まず、確保が終われば傷む`() {
        val ride = Ride("a", -40.0, takesDamage = false)
        wallAt(0)
        ride.go()
        harness.tick(40)
        assertEquals(0.0, ride.vehicle.velocity)
        assertEquals(0, harness.damageOf(ride.key))

        ride.hold!!.release(putAway = false)
        harness.crash(ride.key, 2)
        assertEquals(2, harness.damageOf(ride.key))
    }

    @Test
    fun `傷む決まりなら、ふだんと同じように傷む`() {
        val ride = Ride("a", -40.0, takesDamage = true)
        wallAt(0)
        ride.go()
        harness.tick(40)
        assertEquals(5, harness.damageOf(ride.key))
    }

    @Test
    fun `傷まない車は、沈んでも廃車にならず、沈むたびに 1 回だけ知らせる`() {
        val ride = Ride("a", 0.0, takesDamage = false)
        repeat(2) {
            harness.world.waterDepth = 3
            harness.tick(60)
            harness.world.waterDepth = 0
            harness.tick(40)
        }
        assertNotNull(harness.vehicle(ride.key))
        assertEquals(listOf("a sunk", "a sunk"), news)
    }

    @Test
    fun `傷む車は、沈むと廃車になって、確保が終わる`() {
        val ride = Ride("a", 0.0, takesDamage = true)
        harness.world.waterDepth = 3
        harness.tick(21)
        assertNull(harness.vehicle(ride.key))
        assertEquals(listOf("a WRECKED"), news)
    }

    @Test
    fun `すり抜ける車は、どちらから当たっても、お互いを通り抜ける`() {
        // すり抜ける車が、止まっている車へ。
        val ghost = Ride("a", -40.0, takesDamage = false, collides = false)
        val parked = Ride("b", -20.0, takesDamage = null)
        ghost.go()
        harness.tick(20)
        assertTrue(ghost.vehicle.location.z > parked.vehicle.location.z + 5)
        ghost.player.input = TestPlayer.Keys(jump = true)
        harness.tick(40)

        // ふつうの車が、止まっているすり抜ける車へ。
        assertEquals(0.0, ghost.vehicle.velocity)
        parked.go()
        harness.tick(25)
        assertTrue(parked.vehicle.location.z > ghost.vehicle.location.z + 5)
        assertEquals(0, harness.damageOf(parked.key))
    }

    @Test
    fun `ぶつかる決まりの車は、ほかの車に塞がれる`() {
        val rear = Ride("a", -40.0, takesDamage = true)
        val front = Ride("b", -20.0, takesDamage = null)
        rear.go()
        harness.tick(20)
        assertTrue(rear.vehicle.location.z < front.vehicle.location.z)
        assertTrue(harness.damageOf(rear.key) > 0)
        assertTrue(harness.damageOf(front.key) > 0)
    }

    @Test
    fun `すり抜ける車は、壁にはぶつかる`() {
        val ghost = Ride("a", -40.0, takesDamage = false, collides = false)
        wallAt(0)
        ghost.go()
        harness.tick(40)
        assertTrue(ghost.vehicle.location.z < 0)
    }
}

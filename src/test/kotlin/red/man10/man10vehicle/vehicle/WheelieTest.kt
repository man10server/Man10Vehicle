package red.man10.man10vehicle.vehicle

import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Material
import org.bukkit.entity.Entity
import org.bukkit.entity.Interaction
import org.bukkit.entity.ItemDisplay
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.inventory.EquipmentSlot
import org.joml.Vector3f
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import red.man10.man10vehicle.FakeServer
import red.man10.man10vehicle.FakeServer.Companion.server
import red.man10.man10vehicle.FlatWorld
import red.man10.man10vehicle.PluginHarness
import red.man10.man10vehicle.TestModels
import red.man10.man10vehicle.TestPlayer
import red.man10.man10vehicle.garage.KeyData
import kotlin.math.asin

@ExtendWith(FakeServer::class)
class WheelieTest {

    private val bike = "lean: 30\nwheelie: 35\n${TestModels.BIKE_WHEELS}"

    private inner class Ride(extra: String = bike) {
        val harness = PluginHarness(extra = extra)
        val player = TestPlayer()
        val key: KeyData = harness.deliver(player)
        val vehicle: Vehicle

        init {
            harness.bringOut(player, key)
            vehicle = checkNotNull(harness.vehicle(key))
            clickOn(vehicle.hitbox)
            assertEquals(player, vehicle.seats.first().rider)
            harness.tick(20)
        }

        /** 運転手の目を包んでいる当たり判定。出ていなければ null。 */
        val pad: Interaction? get() = harness.world.entities.filterIsInstance<Interaction>().find { it != vehicle.hitbox }

        /** [entity] を右クリックする。クリックが取り消されたかどうかを返す。 */
        fun clickOn(entity: Entity): Boolean =
            PlayerInteractEntityEvent(player, entity, EquipmentSlot.HAND).also(server.pluginManager::callEvent).isCancelled

        fun accelerate() {
            player.input = TestPlayer.Keys(forward = true)
            harness.tick(30)
        }

        /** 車体が、前を何度上げて描かれているか。 */
        fun lift(): Double {
            return Math.toDegrees(asin(body.transformation.leftRotation.transform(Vector3f(0f, 0f, 1f)).y.toDouble()))
        }

        val body: ItemDisplay get() = vehicle.hitbox.vehicle as ItemDisplay
    }

    @Test
    fun `走りながら右クリックすると前輪が上がり、もう一度で下りる`() {
        val ride = Ride()
        ride.accelerate()
        assertTrue(ride.clickOn(ride.pad!!))
        assertTrue(ride.vehicle.wheelie)
        ride.harness.tick(3)
        assertTrue(ride.lift() in 1.0..20.0, "${ride.lift()}")
        ride.harness.tick(40)
        assertEquals(35.0, ride.lift(), 0.01)
        // 後輪の車軸は、地面から 0.3、中心から 1 後ろにあるので、底面の中心は上がる。車のいる高さは変わらない。
        assertEquals(FlatWorld.GROUND + 0.3 * (1 - 0.81915) + 0.57358, ride.body.location.y, 1e-3)
        assertEquals(FlatWorld.GROUND.toDouble(), ride.vehicle.location.y, 1e-9)

        assertTrue(ride.clickOn(ride.pad!!))
        ride.harness.tick(40)
        assertEquals(0.0, ride.lift(), 0.01)
        assertEquals(FlatWorld.GROUND.toDouble(), ride.body.location.y, 1e-9)
        assertNotNull(ride.harness.vehicle(ride.key))
    }

    @Test
    fun `ウィリーしても速さは変わらない`() {
        val ride = Ride()
        ride.accelerate()
        ride.clickOn(ride.pad!!)
        repeat(20) {
            val expected = ride.vehicle.performance.speedAfter(ride.vehicle.velocity, 1, brake = false)
            ride.harness.tick()
            assertEquals(expected, ride.vehicle.velocity, 1e-9)
        }
        assertTrue(ride.vehicle.wheelie)
    }

    @Test
    fun `鍵を持って右クリックしても、乗っている間はしまわれず、降りればしまわれる`() {
        val ride = Ride()
        ride.accelerate()
        ride.player.inventory.setItemInMainHand(ride.harness.keyItem(ride.player, ride.key))
        ride.harness.click(ride.player)
        assertNotNull(ride.harness.vehicle(ride.key))
        assertTrue(ride.vehicle.wheelie)

        ride.player.leaveVehicle()
        ride.harness.tick(20)
        ride.harness.click(ride.player)
        assertNull(ride.harness.vehicle(ride.key))
    }

    /** ウィリーしている間に [end] が起きると、すぐにやめて、前輪が下りる。 */
    private fun dropsAfter(end: (Ride) -> Unit) {
        val ride = Ride()
        ride.accelerate()
        ride.clickOn(ride.pad!!)
        ride.harness.tick(20)
        assertTrue(ride.vehicle.wheelie)
        end(ride)
        ride.harness.tick(2)
        assertFalse(ride.vehicle.wheelie)
        ride.harness.tick(40)
        assertEquals(0.0, ride.lift(), 0.01)
    }

    @Test
    fun `ブレーキをかけると、ひとりでに下りる`() = dropsAfter { it.player.input = TestPlayer.Keys(jump = true) }

    @Test
    fun `逆に入力しても、ひとりでに下りる`() = dropsAfter { it.player.input = TestPlayer.Keys(backward = true) }

    @Test
    fun `運転手が降りると、ひとりでに下りる`() = dropsAfter { it.player.leaveVehicle() }

    @Test
    fun `何かにぶつかって止まると、ひとりでに下りる`() = dropsAfter { ride ->
        val wall = ride.vehicle.location
        for (x in -3..3) for (z in 3..30) ride.harness.world.getBlockAt(wall.blockX + x, FlatWorld.GROUND + 1, wall.blockZ + z).type = Material.STONE
        ride.harness.tick(20)
        assertEquals(0.0, ride.vehicle.velocity)
    }

    @Test
    fun `止まっている間は始まらず、やり方が出る`() {
        val ride = Ride()
        while (ride.player.nextActionBar() != null) Unit
        ride.clickOn(ride.pad!!)
        assertFalse(ride.vehicle.wheelie)
        assertEquals("スピードを出して右クリックするとウィリーします。", PlainTextComponentSerializer.plainText().serialize(ride.player.nextActionBar()!!))
    }

    @Test
    fun `押し続けている間に続けて届く右クリックは、1 回と数える`() {
        val ride = Ride()
        ride.accelerate()
        repeat(6) {
            ride.clickOn(ride.pad!!)
            ride.harness.tick(4)
            assertTrue(ride.vehicle.wheelie)
        }
        ride.harness.tick(4)
        ride.clickOn(ride.pad!!)
        assertFalse(ride.vehicle.wheelie)
    }

    @Test
    fun `右クリックを受け取る当たり判定は、運転手にだけ見えて、降りるか車がしまわれると消える`() {
        val ride = Ride()
        val pad = ride.pad!!
        val other = TestPlayer("other")
        assertTrue(ride.player.canSee(pad))
        assertFalse(other.canSee(pad))
        assertEquals(ride.vehicle.seats.first().carrier, pad.vehicle)
        ride.player.leaveVehicle()
        ride.harness.tick()
        assertNull(ride.pad)

        ride.clickOn(ride.vehicle.hitbox)
        ride.harness.tick(3)
        assertNotNull(ride.pad)
        ride.harness.vehicles.putAway(ride.key.vehicleId)
        assertNull(ride.pad)
    }

    @Test
    fun `角度を書いていない車種では、右クリックは今までどおり`() {
        val ride = Ride("lean: 30\n${TestModels.BIKE_WHEELS}")
        ride.accelerate()
        assertNull(ride.pad)
        assertFalse(ride.vehicle.toggleWheelie())
        ride.harness.use(ride.player, ride.harness.keyItem(ride.player, ride.key))
        assertNull(ride.harness.vehicle(ride.key))
    }
}

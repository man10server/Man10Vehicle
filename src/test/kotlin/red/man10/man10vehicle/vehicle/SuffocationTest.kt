package red.man10.man10vehicle.vehicle

import org.bukkit.damage.DamageSource
import org.bukkit.damage.DamageType
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.entity.EntityDamageEvent.DamageCause
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import red.man10.man10vehicle.FakeServer
import red.man10.man10vehicle.FakeServer.Companion.server
import red.man10.man10vehicle.PluginHarness
import red.man10.man10vehicle.TestPlayer

@ExtendWith(FakeServer::class)
class SuffocationTest {

    private val harness = PluginHarness()
    private val player = TestPlayer()

    /** [player] が [cause] でダメージを受けようとしたとき、止められるかどうか。 */
    private fun isSpared(cause: DamageCause, type: DamageType): Boolean {
        val event = EntityDamageEvent(player, cause, DamageSource.builder(type).build(), 1.0)
        server.pluginManager.callEvent(event)
        return event.isCancelled
    }

    @Test
    fun `乗っている間だけ、頭が天井に入っても窒息しない`() {
        val key = harness.deliver(player)
        harness.bringOut(player, key)
        assertFalse(isSpared(DamageCause.SUFFOCATION, DamageType.IN_WALL))

        assertTrue(harness.vehicles.seatDriver(key.vehicleId, player))
        assertTrue(isSpared(DamageCause.SUFFOCATION, DamageType.IN_WALL))
        assertFalse(isSpared(DamageCause.LAVA, DamageType.LAVA))

        player.leaveVehicle()
        assertFalse(isSpared(DamageCause.SUFFOCATION, DamageType.IN_WALL))
    }
}

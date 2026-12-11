package red.man10.man10vehicle.vehicle

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.NamespacedKey
import org.bukkit.attribute.Attribute
import org.bukkit.attribute.AttributeModifier
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityDismountEvent
import org.bukkit.event.entity.EntityMountEvent
import org.bukkit.event.player.PlayerInteractAtEntityEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.plugin.Plugin
import red.man10.man10vehicle.body.BodyDesign
import java.util.UUID

/**
 * Keeps track of the vehicles in the world: who gets in and out of them, and when they are put away.
 * With [shrinkRiders], players are scaled down like the body for as long as they ride one.
 */
class VehicleManager(private val plugin: Plugin, private val shrinkRiders: Boolean) : Listener {

    private val riderScaleKey = NamespacedKey(plugin, "rider_scale")

    private class Entry(val vehicle: Vehicle) {
        var idleSeconds = 0
    }

    private val entries = ArrayList<Entry>()

    // By the unique id of a vehicle's hitbox and of each of its seat carriers.
    private val byEntity = HashMap<UUID, Vehicle>()

    // By the unique id of the player who took the vehicle out.
    private val testDrives = HashMap<UUID, Vehicle>()

    private var ticks = 0

    init {
        plugin.server.scheduler.runTaskTimer(plugin, Runnable { tick() }, 1L, 1L)
    }

    /**
     * Puts a temporary vehicle built from [design] where [player] stands, with them in the driver's seat.
     * It replaces their previous one, and goes away once nobody has been riding it for a while.
     */
    fun testDrive(player: Player, design: BodyDesign, scale: Float) {
        testDrives.remove(player.uniqueId)?.let(::remove)
        val vehicle = Vehicle.spawn(design, scale, player.location, design.front)
        entries += Entry(vehicle)
        byEntity[vehicle.hitbox.uniqueId] = vehicle
        vehicle.seats.forEach { byEntity[it.carrier.uniqueId] = vehicle }
        testDrives[player.uniqueId] = vehicle
        vehicle.boardDriver(player)
    }

    fun removeAll() {
        entries.map { it.vehicle }.forEach(::remove)
    }

    @EventHandler
    fun onInteract(event: PlayerInteractEntityEvent) {
        // A click on an entity arrives twice, once with the clicked position and once without.
        if (event is PlayerInteractAtEntityEvent || event.hand != EquipmentSlot.HAND) return
        val vehicle = byEntity[event.rightClicked.uniqueId] ?: return
        val player = event.player
        if (player.vehicle != null) return
        val seat = vehicle.board(player)
        if (seat == null) {
            player.sendMessage(Component.text("空いている座席がありません。", NamedTextColor.RED))
        } else if (seat === vehicle.seats.first()) {
            player.sendActionBar(Component.text(DRIVING_HELP, NamedTextColor.GREEN))
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onMount(event: EntityMountEvent) {
        if (!shrinkRiders) return
        val player = event.entity as? Player ?: return
        val vehicle = byEntity[event.mount.uniqueId] ?: return
        val size = player.getAttribute(Attribute.SCALE) ?: return
        size.removeModifier(riderScaleKey)
        // Transient, so that a crash cannot leave anyone small: the modifier is not saved with the player.
        size.addTransientModifier(
            AttributeModifier(riderScaleKey, vehicle.scale - 1.0, AttributeModifier.Operation.MULTIPLY_SCALAR_1),
        )
    }

    @EventHandler(ignoreCancelled = true)
    fun onDismount(event: EntityDismountEvent) {
        val player = event.entity as? Player ?: return
        // Whatever was left, and however: a vehicle being put away is no longer known here when its riders come off.
        player.getAttribute(Attribute.SCALE)?.removeModifier(riderScaleKey)
        // Putting the vehicles away on disable also gets everyone out, when no task can be scheduled any more.
        if (!plugin.isEnabled) return
        val vehicle = byEntity[event.dismounted.uniqueId] ?: return
        val seat = vehicle.seatOn(event.dismounted) ?: return
        val exit = vehicle.exitLocation(seat) ?: return
        val left = event.dismounted.location
        // The server still moves the player off the seat after this event, which would undo a teleport made here.
        plugin.server.scheduler.runTask(
            plugin,
            Runnable {
                // Someone taken off the seat by a teleport is already where they are meant to be.
                val now = player.location
                val gotOut = now.world == left.world && now.distanceSquared(left) <= GOT_OUT_RANGE * GOT_OUT_RANGE
                if (player.isOnline && !player.isDead && player.vehicle == null && gotOut) {
                    player.teleport(exit.setDirection(now.direction))
                }
            },
        )
    }

    private fun tick() {
        entries.forEach { it.vehicle.tick() }
        if (++ticks % 20 == 0) sweep()
    }

    /** Drops vehicles that are gone from the world and puts away those nobody has ridden for a while. */
    private fun sweep() {
        for (entry in entries.toList()) {
            val vehicle = entry.vehicle
            if (!vehicle.isValid) {
                remove(vehicle)
                continue
            }
            entry.idleSeconds = if (vehicle.hasRiders) 0 else entry.idleSeconds + 1
            if (entry.idleSeconds >= IDLE_SECONDS) remove(vehicle)
        }
    }

    private fun remove(vehicle: Vehicle) {
        entries.removeIf { it.vehicle === vehicle }
        byEntity.values.removeIf { it === vehicle }
        testDrives.values.removeIf { it === vehicle }
        vehicle.remove()
    }

    companion object {
        /** How long a vehicle stays out with nobody riding it. */
        const val IDLE_SECONDS = 60

        // How far from the seat the server may put someone who simply got out, in blocks.
        private const val GOT_OUT_RANGE = 3.0

        const val DRIVING_HELP = "W/S で前後、A/D で旋回、スニークで降ります。"
    }
}

package red.man10.man10vehicle.vehicle

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Location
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
import red.man10.man10vehicle.body.BodySpec
import red.man10.man10vehicle.garage.KeyData
import red.man10.man10vehicle.garage.VehicleKeys
import java.util.UUID

/**
 * Keeps track of the vehicles in the world: who gets in and out of them, and when they are put away.
 * With [shrinkRiders], players are scaled down like the body for as long as they ride one.
 */
class VehicleManager(
    private val plugin: Plugin,
    private val keys: VehicleKeys,
    private val shrinkRiders: Boolean,
) : Listener {

    /** A vehicle that is out. [key] is what its driver must hold; a test drive has none and anyone may drive it. */
    private class Entry(val vehicle: Vehicle, val key: KeyData?, val idleLimit: Int) {
        var idleSeconds = 0
    }

    private val riderScaleKey = NamespacedKey(plugin, "rider_scale")

    private val entries = ArrayList<Entry>()

    // By the unique id of a vehicle's hitbox and of each of its seat carriers.
    private val byEntity = HashMap<UUID, Entry>()

    // Test drives, by the unique id of the player who took the vehicle out.
    private val testDrives = HashMap<UUID, Entry>()

    // Registered vehicles, by their own id.
    private val registered = HashMap<UUID, Entry>()

    private var ticks = 0

    init {
        plugin.server.scheduler.runTaskTimer(plugin, Runnable { tick() }, 1L, 1L)
    }

    /**
     * Puts a temporary vehicle built from [design] where [player] stands, with them in the driver's seat.
     * It replaces their previous one, and goes away once nobody has been riding it for a while.
     */
    fun testDrive(player: Player, design: BodyDesign, spec: BodySpec) {
        testDrives.remove(player.uniqueId)?.let(::remove)
        val vehicle = Vehicle.spawn(design, spec.scale, spec.performance, player.location, design.front)
        val entry = add(vehicle, null, TEST_DRIVE_IDLE_SECONDS)
        testDrives[player.uniqueId] = entry
        entry.vehicle.boardDriver(player)
    }

    /** The key the registered vehicle [id] was brought out with, or null when it is not out. */
    fun keyOf(id: UUID): KeyData? = registered[id]?.key

    /**
     * Brings the registered vehicle that [key] opens out onto [ground], its front pointing at [heading],
     * to drive as [performance] says. Only holders of [key] may drive it, and it is put away once nobody
     * has ridden it for [idleSeconds].
     */
    fun bringOut(
        key: KeyData,
        design: BodyDesign,
        scale: Float,
        performance: Performance,
        ground: Location,
        heading: Float,
        idleSeconds: Int,
    ) {
        registered.remove(key.vehicleId)?.let(::remove)
        registered[key.vehicleId] = add(Vehicle.spawn(design, scale, performance, ground, heading), key, idleSeconds)
    }

    /** Makes the registered vehicle [id] drive as [performance] says from now on, if it is out. */
    fun retune(id: UUID, performance: Performance) {
        registered[id]?.vehicle?.performance = performance
    }

    /** Puts the registered vehicle [id] away. False when it was not out. */
    fun putAway(id: UUID): Boolean {
        remove(registered.remove(id) ?: return false)
        return true
    }

    fun removeAll() {
        entries.toList().forEach(::remove)
    }

    @EventHandler
    fun onInteract(event: PlayerInteractEntityEvent) {
        // A click on an entity arrives twice, once with the clicked position and once without.
        if (event is PlayerInteractAtEntityEvent || event.hand != EquipmentSlot.HAND) return
        val entry = byEntity[event.rightClicked.uniqueId] ?: return
        val vehicle = entry.vehicle
        val player = event.player
        if (player.vehicle != null) return
        val mayDrive = entry.key == null || keys.holds(player, entry.key)
        val seat = vehicle.board(player, mayDrive)
        if (seat === vehicle.seats.first()) {
            player.sendActionBar(Component.text(DRIVING_HELP, NamedTextColor.GREEN))
        } else if (seat == null) {
            val message = if (!mayDrive && vehicle.seats.first().rider == null) {
                "運転席に座るには、この車の鍵が必要です。"
            } else {
                "空いている座席がありません。"
            }
            player.sendMessage(Component.text(message, NamedTextColor.RED))
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onMount(event: EntityMountEvent) {
        if (!shrinkRiders) return
        val player = event.entity as? Player ?: return
        val vehicle = byEntity[event.mount.uniqueId]?.vehicle ?: return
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
        val vehicle = byEntity[event.dismounted.uniqueId]?.vehicle ?: return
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
            if (!entry.vehicle.isValid) {
                remove(entry)
                continue
            }
            entry.idleSeconds = if (entry.vehicle.hasRiders) 0 else entry.idleSeconds + 1
            if (entry.idleSeconds >= entry.idleLimit) remove(entry)
        }
    }

    private fun add(vehicle: Vehicle, key: KeyData?, idleLimit: Int): Entry {
        val entry = Entry(vehicle, key, idleLimit)
        entries += entry
        byEntity[vehicle.hitbox.uniqueId] = entry
        vehicle.seats.forEach { byEntity[it.carrier.uniqueId] = entry }
        return entry
    }

    private fun remove(entry: Entry) {
        entries.remove(entry)
        byEntity.values.removeIf { it === entry }
        testDrives.values.removeIf { it === entry }
        registered.values.removeIf { it === entry }
        entry.vehicle.remove()
    }

    companion object {
        /** How long a test drive stays out with nobody riding it. */
        const val TEST_DRIVE_IDLE_SECONDS = 60

        // How far from the seat the server may put someone who simply got out, in blocks.
        private const val GOT_OUT_RANGE = 3.0

        const val DRIVING_HELP = "W/S で前後、A/D で旋回、スペースでブレーキ、スニークで降ります。"
    }
}

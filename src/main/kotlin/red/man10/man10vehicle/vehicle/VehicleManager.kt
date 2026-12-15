package red.man10.man10vehicle.vehicle

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Location
import org.bukkit.NamespacedKey
import org.bukkit.Sound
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
import red.man10.man10vehicle.config.SettingsStore
import red.man10.man10vehicle.garage.KeyData
import red.man10.man10vehicle.garage.VehicleKeys
import red.man10.man10vehicle.message.Messages
import java.util.UUID
import kotlin.random.Random

/**
 * How much more the body of a registered vehicle takes: [damage] counts the crashes it has taken out of the
 * [durability] it has, and [toughness] is the chance that a crash does not count.
 */
class Condition(val durability: Int, var damage: Int, var toughness: Double) {
    val isBroken: Boolean get() = damage >= durability
}

/**
 * Keeps track of the vehicles in the world: who gets in and out of them, what crashes do to them, and when
 * they are put away. Where the settings say so, players are scaled down like the body for as long as they ride one.
 * A vehicle that runs into something as fast as the settings count as a crash is damaged by it,
 * and so is one that falls as far as they count as one.
 */
class VehicleManager(
    private val plugin: Plugin,
    private val keys: VehicleKeys,
    private val settings: SettingsStore,
) : Listener {

    /**
     * A vehicle that is out. One with no [registration] is a preview: anyone may sit in it, nothing damages it,
     * and it stays until it is taken away.
     */
    private class Entry(val vehicle: Vehicle, val registration: Registration?)

    /**
     * What a registered vehicle is out with: the [key] its driver must hold, the [condition] its body is in,
     * the seconds it may stand with nobody riding it before it is put away, and the player who brought it out.
     */
    private class Registration(val key: KeyData, val condition: Condition, val idleLimit: Int, val bringer: UUID) {
        var idleSeconds = 0

        // Whether its riders have been told, since it was brought out, that crashes damage it.
        var warned = false
    }

    /** Told the id of a registered vehicle and its new damage whenever a crash damages it. */
    var onDamaged: (UUID, Int) -> Unit = { _, _ -> }

    private val riderScaleKey = NamespacedKey(plugin, "rider_scale")

    private val entries = ArrayList<Entry>()

    // By the unique id of a vehicle's hitbox and of each of its seat carriers.
    private val byEntity = HashMap<UUID, Entry>()

    // Registered vehicles, by their own id.
    private val registered = HashMap<UUID, Entry>()

    // Previews, by the unique id of the player they are shown to.
    private val previews = HashMap<UUID, Entry>()

    private var ticks = 0

    init {
        plugin.server.scheduler.runTaskTimer(plugin, Runnable { tick() }, 1L, 1L)
    }

    /**
     * Stands the vehicle [design] would be where [player] is, facing the way it was built, for them to look at
     * and sit in before it is registered. It cannot be driven, and stays until [endPreview] takes it away;
     * it replaces their previous one.
     */
    fun preview(player: Player, design: BodyDesign, spec: BodySpec) {
        endPreview(player.uniqueId)
        val vehicle = Vehicle.spawn(design, spec.scale, spec.performance, player.location, design.front)
        vehicle.immobile = true
        previews[player.uniqueId] = add(vehicle, null)
    }

    /** Takes away the preview shown to the player [playerId], if there is one. */
    fun endPreview(playerId: UUID) {
        previews.remove(playerId)?.let(::remove)
    }

    /** The key the registered vehicle [id] was brought out with, or null when it is not out. */
    fun keyOf(id: UUID): KeyData? = registered[id]?.registration?.key

    /**
     * Brings the registered vehicle that [key] opens out onto [ground], its front pointing at [heading],
     * to drive as [performance] says and in the state [condition] says. Only holders of [key] may drive it,
     * and it is put away once nobody has ridden it for [idleSeconds]. A player has one vehicle out at a time:
     * whatever else [bringer] had brought out is put away, and the answer is whether there was anything.
     */
    fun bringOut(
        bringer: UUID,
        key: KeyData,
        design: BodyDesign,
        scale: Float,
        performance: Performance,
        condition: Condition,
        ground: Location,
        heading: Float,
        idleSeconds: Int,
    ): Boolean {
        registered.remove(key.vehicleId)?.let(::remove)
        val others = registered.values.filter { it.registration?.bringer == bringer }
        others.forEach(::remove)
        val vehicle = Vehicle.spawn(design, scale, performance, ground, heading)
        vehicle.immobile = condition.isBroken
        registered[key.vehicleId] = add(vehicle, Registration(key, condition, idleSeconds, bringer))
        return others.isNotEmpty()
    }

    /**
     * Makes the registered vehicle [id] drive as [performance] says and shrug crashes off
     * with a chance of [toughness] from now on, if it is out.
     */
    fun retune(id: UUID, performance: Performance, toughness: Double) {
        val entry = registered[id] ?: return
        entry.vehicle.performance = performance
        entry.registration?.condition?.toughness = toughness
    }

    /** Undoes all the damage to the registered vehicle [id], if it is out. */
    fun repair(id: UUID) {
        val entry = registered[id] ?: return
        entry.registration?.condition?.damage = 0
        entry.vehicle.immobile = false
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
        val registration = entry.registration
        val mayDrive = registration == null || keys.holds(player, registration.key)
        val seat = vehicle.board(player, mayDrive)
        if (seat === vehicle.seats.first()) {
            when {
                registration == null -> player.sendActionBar(Component.text(PREVIEW_HELP, NamedTextColor.YELLOW))
                registration.condition.isBroken ->
                    player.sendMessage(Messages.error("この車は壊れていて走れません。").append(Messages.note(" $BROKEN_HELP")))
                else -> player.sendActionBar(Component.text(DRIVING_HELP, NamedTextColor.GREEN))
            }
        } else if (seat == null) {
            val message = if (!mayDrive && vehicle.seats.first().rider == null) {
                "運転席に座るには、この車の鍵が必要です。"
            } else {
                "空いている座席がありません。"
            }
            player.sendMessage(Messages.error(message))
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onMount(event: EntityMountEvent) {
        if (!settings.current.shrinkRiders) return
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
        val settings = settings.current
        for (entry in entries) {
            val impact = entry.vehicle.tick() ?: continue
            when {
                impact.speed >= settings.crashSpeed -> crashed(entry, "ぶつかって車体にダメージが入った！")
                impact.fall >= settings.fallHeight -> crashed(entry, "落下の衝撃で車体にダメージが入った！")
                impact.speed >= BUMP_SPEED || impact.fall >= BUMP_FALL -> {
                    val at = entry.vehicle.location
                    at.world.playSound(at, Sound.ENTITY_ZOMBIE_ATTACK_WOODEN_DOOR, BUMP_VOLUME, BUMP_PITCH)
                }
            }
        }
        if (++ticks % 20 == 0) sweep()
    }

    /**
     * [entry] hit something hard enough to be damaged by it: makes the noise of it, and damages the body
     * unless it is tough enough this time. Its riders hear [warning] the first time since it was brought out.
     */
    private fun crashed(entry: Entry, warning: String) {
        val vehicle = entry.vehicle
        val at = vehicle.location
        at.world.playSound(at, Sound.ENTITY_ZOMBIE_ATTACK_IRON_DOOR, CRASH_VOLUME, CRASH_PITCH)
        val registration = entry.registration ?: return
        val condition = registration.condition
        if (condition.isBroken || Random.nextDouble() < condition.toughness) return

        condition.damage++
        onDamaged(registration.key.vehicleId, condition.damage)
        val riders = vehicle.seats.mapNotNull { it.rider }
        if (!registration.warned) {
            registration.warned = true
            riders.forEach { it.sendMessage(Messages.warn(warning)) }
        }
        val left = condition.durability - condition.damage
        riders.forEach {
            it.sendActionBar(Component.text("車体の耐久力 $left/${condition.durability}", NamedTextColor.YELLOW))
        }
        if (condition.isBroken) {
            vehicle.immobile = true
            at.world.playSound(at, Sound.ENTITY_ITEM_BREAK, CRASH_VOLUME, BREAK_PITCH)
            val news = Messages.error("車が壊れて動かなくなった！").append(Messages.note(" $BROKEN_HELP"))
            riders.forEach { it.sendMessage(news) }
        }
    }

    /**
     * Drops vehicles that are gone from the world, and puts away registered ones nobody has ridden for a while
     * or whose world vehicles are no longer allowed in.
     */
    private fun sweep() {
        for (entry in entries.toList()) {
            if (!entry.vehicle.isValid) {
                remove(entry)
                continue
            }
            val registration = entry.registration ?: continue
            // The world may have stopped being one vehicles are allowed in since this one was brought out.
            if (!settings.current.allows(entry.vehicle.location.world)) {
                val news = Messages.warn("このワールドでは車を使えなくなったため、車をしまいました。")
                entry.vehicle.seats.mapNotNull { it.rider }.forEach { it.sendMessage(news) }
                remove(entry)
                continue
            }
            registration.idleSeconds = if (entry.vehicle.hasRiders) 0 else registration.idleSeconds + 1
            if (registration.idleSeconds >= registration.idleLimit) remove(entry)
        }
    }

    private fun add(vehicle: Vehicle, registration: Registration?): Entry {
        val entry = Entry(vehicle, registration)
        entries += entry
        byEntity[vehicle.hitbox.uniqueId] = entry
        vehicle.seats.forEach { byEntity[it.carrier.uniqueId] = entry }
        return entry
    }

    private fun remove(entry: Entry) {
        entries.remove(entry)
        byEntity.values.removeIf { it === entry }
        previews.values.removeIf { it === entry }
        registered.values.removeIf { it === entry }
        entry.vehicle.remove()
    }

    companion object {
        // How far from the seat the server may put someone who simply got out, in blocks.
        private const val GOT_OUT_RANGE = 3.0

        const val DRIVING_HELP = "W/S で前後、A/D で旋回、スペースでブレーキ、スニークで降ります。"

        private const val PREVIEW_HELP = "プレビュー中の車は走れません。スニークで降ります。"

        private const val BROKEN_HELP = "鍵を持って /vehicle tune で修理できます。"

        // Share of its top speed below which a vehicle touching something makes no noise.
        // Above the speed a vehicle gains in a tick, so that one held against a wall stays quiet.
        private const val BUMP_SPEED = 0.2

        // Blocks a vehicle falls before landing makes a noise: more than it drops going down a slab.
        private const val BUMP_FALL = 1.0

        private const val BUMP_VOLUME = 0.6f
        private const val BUMP_PITCH = 0.7f
        private const val CRASH_VOLUME = 1.0f
        private const val CRASH_PITCH = 0.8f
        private const val BREAK_PITCH = 0.6f
    }
}

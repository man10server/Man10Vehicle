package red.man10.man10vehicle.vehicle

import io.papermc.paper.event.player.PrePlayerAttackEntityEvent
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Location
import org.bukkit.NamespacedKey
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.SoundCategory
import org.bukkit.attribute.Attribute
import org.bukkit.attribute.AttributeModifier
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityDismountEvent
import org.bukkit.event.block.Action
import org.bukkit.event.entity.EntityMountEvent
import org.bukkit.event.player.PlayerInteractAtEntityEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerSwapHandItemsEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.plugin.Plugin
import red.man10.man10vehicle.config.SettingsStore
import red.man10.man10vehicle.garage.KeyData
import red.man10.man10vehicle.garage.VehicleKeys
import red.man10.man10vehicle.message.Messages
import red.man10.man10vehicle.model.VehicleModel
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * How much more the body of a vehicle takes: [damage] counts the crashes it has taken out of the
 * [durability] it has, and [toughness] is the chance that a crash does not count.
 */
class Condition(val durability: Int, var damage: Int, var toughness: Double) {
    val isBroken: Boolean get() = damage >= durability
}

/**
 * Keeps track of the vehicles in the world: who gets in and out of them, what crashes do to them, and when
 * they are put away. While players ride one, they are as large as its model says.
 * A vehicle that runs into something as fast as the settings count as a crash is damaged by it,
 * and so is one that falls as far as they count as one.
 */
class VehicleManager(
    private val plugin: Plugin,
    private val keys: VehicleKeys,
    private val settings: SettingsStore,
) : Listener {

    /**
     * A vehicle that is out: the [key] its driver must hold, the [condition] its body is in, the seconds
     * it may stand with nobody riding it before it is put away, and the player who brought it out.
     */
    private class Entry(
        val vehicle: Vehicle,
        val key: KeyData,
        val condition: Condition,
        val idleLimit: Int,
        val bringer: UUID,
    ) {
        var idleSeconds = 0

        // Whether its riders have been told, since it was brought out, that crashes damage it.
        var warned = false

        // The server tick the horn was last sounded in.
        var honked = 0

        // The server tick until which the driver is left to read what the action bar was last used for.
        var meterHidden = 0

        // Whether its nitro was burning a tick ago.
        var boosted = false
    }

    /** Told the id of a vehicle and its new damage whenever a crash damages it. */
    var onDamaged: (UUID, Int) -> Unit = { _, _ -> }

    /** Told who opens the trunk of which vehicle, by its id, and the model that vehicle is one of. */
    var onTrunk: (Player, UUID, VehicleModel) -> Unit = { _, _, _ -> }

    private val riderScaleKey = NamespacedKey(plugin, "rider_scale")

    private val entries = ArrayList<Entry>()

    // By the unique id of a vehicle's hitbox and of each of its seat carriers.
    private val byEntity = HashMap<UUID, Entry>()

    // By the vehicle's own id.
    private val byId = HashMap<UUID, Entry>()

    private var ticks = 0

    init {
        plugin.server.scheduler.runTaskTimer(plugin, Runnable { tick() }, 1L, 1L)
    }

    /** The key the vehicle [id] was brought out with, or null when it is not out. */
    fun keyOf(id: UUID): KeyData? = byId[id]?.key

    /**
     * Brings the vehicle that [key] opens, one of [model] that looks like [look], out onto [ground] with its
     * front pointing at [heading], to drive as [performance] says and in the state [condition] says, and
     * with [horn] for a horn if it is to have one. Only
     * holders of [key] may drive it, and it is put away once nobody has ridden it for [idleSeconds].
     * A player has one vehicle out at a time: whatever else [bringer] had brought out is put away,
     * and the answer is whether there was anything.
     */
    fun bringOut(
        bringer: UUID,
        key: KeyData,
        model: VehicleModel,
        look: VehicleModel.Look,
        horn: String?,
        performance: Performance,
        condition: Condition,
        ground: Location,
        heading: Float,
        idleSeconds: Int,
    ): Boolean {
        byId.remove(key.vehicleId)?.let(::remove)
        val others = byId.values.filter { it.bringer == bringer }
        others.forEach(::remove)
        val vehicle = Vehicle.spawn(model, look, performance, ground, heading, settings.current.wheelUpdateTicks)
        vehicle.immobile = condition.isBroken
        vehicle.horn = horn
        register(Entry(vehicle, key, condition, idleSeconds, bringer))
        return others.isNotEmpty()
    }

    /**
     * Stands [count] vehicles of [model] that look like [look] and drive as [performance] says around [center],
     * for measuring what vehicles cost the server. They drive as [autopilot] says, or stand still without one.
     * They belong to nobody, nothing damages them, and they stay until [stopStress] takes them away.
     */
    fun startStress(model: VehicleModel, look: VehicleModel.Look, performance: Performance, center: Location, count: Int, autopilot: Vehicle.Controls?) {
        // The same places every time, so that one run can be compared with another.
        val places = Random(STRESS_SEED)
        repeat(count) {
            val ground = center.clone().add(places.nextDouble(-STRESS_SPREAD, STRESS_SPREAD), 0.0, places.nextDouble(-STRESS_SPREAD, STRESS_SPREAD))
            val heading = places.nextDouble(-180.0, 180.0).toFloat()
            val vehicle = Vehicle.spawn(model, look, performance, ground, heading, settings.current.wheelUpdateTicks)
            vehicle.autopilot = autopilot
            // A crash never counts against a toughness of 1, and no key opens a vehicle nobody registered.
            val untouchable = Condition(Int.MAX_VALUE, 0, toughness = 1.0)
            register(Entry(vehicle, KeyData(UUID.randomUUID(), 0), untouchable, Int.MAX_VALUE, STRESS))
        }
    }

    /** Takes the vehicles [startStress] put out away again, and answers how many there were. */
    fun stopStress(): Int {
        val stressed = entries.filter { it.bringer == STRESS }
        stressed.forEach(::remove)
        return stressed.size
    }

    /**
     * Makes the vehicle [id] drive as [performance] says and shrug crashes off
     * with a chance of [toughness] from now on, if it is out.
     */
    fun retune(id: UUID, performance: Performance, toughness: Double) {
        val entry = byId[id] ?: return
        entry.vehicle.performance = performance
        entry.condition.toughness = toughness
    }

    /** Makes the vehicle [id] look like [look] and sound like [horn], if it is out. */
    fun restyle(id: UUID, look: VehicleModel.Look, horn: String?) {
        val vehicle = byId[id]?.vehicle ?: return
        vehicle.restyle(look)
        vehicle.horn = horn
    }

    /** Undoes all the damage to the vehicle [id], if it is out. */
    fun repair(id: UUID) {
        val entry = byId[id] ?: return
        entry.condition.damage = 0
        entry.vehicle.immobile = false
    }

    /** Puts the vehicle [id] away. False when it was not out. */
    fun putAway(id: UUID): Boolean {
        remove(byId.remove(id) ?: return false)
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
        val mayDrive = keys.holds(player, entry.key)
        // Sneaking gets a player out of a seat at once, so a click made sneaking is not for getting in: it is for the trunk.
        if (player.isSneaking) {
            when {
                vehicle.model.trunk == 0 -> player.sendMessage(Messages.error("この車にトランクはありません。"))
                !mayDrive -> player.sendMessage(Messages.error("トランクを開けるには、この車の鍵が必要です。"))
                else -> onTrunk(player, entry.key.vehicleId, vehicle.model)
            }
            return
        }
        val seat = vehicle.board(player, mayDrive)
        if (seat === vehicle.seats.first()) {
            if (entry.condition.isBroken) {
                player.sendMessage(Messages.error("この車は壊れていて走れません。").append(Messages.note(" $BROKEN_HELP")))
            } else {
                val help = if (vehicle.nitro == null) DRIVING_HELP else "$DRIVING_HELP ・ $NITRO_HELP"
                player.sendActionBar(Component.text(help, NamedTextColor.GREEN))
                entry.meterHidden = plugin.server.currentTick + HELP_TICKS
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
        val player = event.entity as? Player ?: return
        val vehicle = byEntity[event.mount.uniqueId]?.vehicle ?: return
        val size = player.getAttribute(Attribute.SCALE) ?: return
        size.removeModifier(riderScaleKey)
        val scale = vehicle.model.riderScale
        if (scale == 1.0) return
        // Transient, so that a crash cannot leave anyone small: the modifier is not saved with the player.
        size.addTransientModifier(AttributeModifier(riderScaleKey, scale - 1.0, AttributeModifier.Operation.MULTIPLY_SCALAR_1))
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

    // A left click is the horn of whoever drives: one at nothing, or at a block,
    @EventHandler
    fun onLeftClick(event: PlayerInteractEvent) {
        if (event.action == Action.LEFT_CLICK_AIR || event.action == Action.LEFT_CLICK_BLOCK) honk(event.player)
    }

    // or one at an entity, which from the driver's seat is mostly the vehicle itself.
    @EventHandler
    fun onAttack(event: PrePlayerAttackEntityEvent) {
        if (honk(event.player)) event.isCancelled = true
    }

    /** Sounds the horn of the vehicle [player] drives. False when they drive none. */
    private fun honk(player: Player): Boolean {
        val entry = driving(player) ?: return false
        val horn = entry.vehicle.horn ?: return true
        val now = plugin.server.currentTick
        if (now - entry.honked < HORN_COOLDOWN_TICKS) return true
        entry.honked = now
        val at = entry.vehicle.location
        at.world.playSound(at, horn, SoundCategory.PLAYERS, HORN_VOLUME, 1f)
        return true
    }

    // The key that swaps hands is the light switch of whoever drives.
    @EventHandler(ignoreCancelled = true)
    fun onSwapHands(event: PlayerSwapHandItemsEvent) {
        val vehicle = driving(event.player)?.vehicle ?: return
        event.isCancelled = true
        vehicle.headlights = !vehicle.headlights
        event.player.playSound(event.player.location, Sound.BLOCK_LEVER_CLICK, SWITCH_VOLUME, if (vehicle.headlights) 1.2f else 0.9f)
    }

    /** The vehicle [player] sits in the driver's seat of, or null when they drive none. */
    private fun driving(player: Player): Entry? {
        val carrier = player.vehicle ?: return null
        val entry = byEntity[carrier.uniqueId] ?: return null
        return entry.takeIf { it.vehicle.seats.first().carrier == carrier }
    }

    // Someone who leaves the server in a seat would come back where the seat was, which is in the ground.
    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        val carrier = event.player.vehicle ?: return
        val vehicle = byEntity[carrier.uniqueId]?.vehicle ?: return
        vehicle.seatOn(carrier)?.let(vehicle::unseat)
    }

    private fun tick() {
        val settings = settings.current
        for (entry in entries) {
            val vehicle = entry.vehicle
            val impact = vehicle.tick()
            if (vehicle.boosting && !entry.boosted) {
                val at = vehicle.location
                at.world.playSound(at, Sound.ITEM_FIRECHARGE_USE, SoundCategory.PLAYERS, NITRO_VOLUME, NITRO_PITCH)
            }
            entry.boosted = vehicle.boosting
            if (vehicle.boosting) {
                // The flame the model shows is as short as a model has room for: these trail behind it.
                val tail = vehicle.tail
                tail.world.spawnParticle(Particle.SOUL_FIRE_FLAME, tail, NITRO_PARTICLES, NITRO_SPREAD, 0.05, NITRO_SPREAD, 0.01)
            }
            if (impact == null) continue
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
        if (ticks % METER_TICKS == 0) entries.forEach(::showSpeed)
    }

    /** Shows whoever drives [entry] how fast they are going, while they are going at all. */
    private fun showSpeed(entry: Entry) {
        val vehicle = entry.vehicle
        val velocity = vehicle.velocity
        if (velocity == 0.0 || plugin.server.currentTick < entry.meterHidden) return
        val driver = vehicle.seats.first().rider ?: return
        val share = abs(velocity) / vehicle.performance.maxSpeed
        val lit = (share * METER_SEGMENTS).roundToInt().coerceIn(0, METER_SEGMENTS)
        val color = when {
            share > 0.9 -> NamedTextColor.RED
            share > 0.6 -> NamedTextColor.YELLOW
            else -> NamedTextColor.GREEN
        }
        // A block is a metre and a tick a twentieth of a second.
        val kmh = (abs(velocity) * 20 * 3.6).roundToInt()
        var meter = Component.text(if (velocity < 0) "R " else "", NamedTextColor.GRAY)
            .append(Component.text("▮".repeat(lit), color))
            .append(Component.text("▮".repeat(METER_SEGMENTS - lit), NamedTextColor.DARK_GRAY))
            .append(Component.text(" $kmh km/h", NamedTextColor.WHITE))
        vehicle.nitro?.let { tank ->
            val full = (tank * NITRO_SEGMENTS).roundToInt()
            meter = meter.append(Component.text("  N ", NamedTextColor.GRAY))
                .append(Component.text("▮".repeat(full), if (vehicle.boosting) NamedTextColor.GOLD else NamedTextColor.AQUA))
                .append(Component.text("▮".repeat(NITRO_SEGMENTS - full), NamedTextColor.DARK_GRAY))
        }
        driver.sendActionBar(meter)
    }

    /**
     * [entry] hit something hard enough to be damaged by it: makes the noise of it, and damages the body
     * unless it is tough enough this time. Its riders hear [warning] the first time since it was brought out.
     */
    private fun crashed(entry: Entry, warning: String) {
        val vehicle = entry.vehicle
        val at = vehicle.location
        at.world.playSound(at, Sound.ENTITY_ZOMBIE_ATTACK_IRON_DOOR, CRASH_VOLUME, CRASH_PITCH)
        val condition = entry.condition
        if (condition.isBroken || Random.nextDouble() < condition.toughness) return

        condition.damage++
        onDamaged(entry.key.vehicleId, condition.damage)
        val riders = vehicle.seats.mapNotNull { it.rider }
        if (!entry.warned) {
            entry.warned = true
            riders.forEach { it.sendMessage(Messages.warn(warning)) }
        }
        val left = condition.durability - condition.damage
        riders.forEach {
            it.sendActionBar(Component.text("車体の耐久力 $left/${condition.durability}", NamedTextColor.YELLOW))
        }
        entry.meterHidden = plugin.server.currentTick + NOTICE_TICKS
        if (condition.isBroken) {
            vehicle.immobile = true
            at.world.playSound(at, Sound.ENTITY_ITEM_BREAK, CRASH_VOLUME, BREAK_PITCH)
            val news = Messages.error("車が壊れて動かなくなった！").append(Messages.note(" $BROKEN_HELP"))
            riders.forEach { it.sendMessage(news) }
        }
    }

    /**
     * Drops vehicles that are gone from the world, and puts away those nobody has ridden for a while
     * or whose world vehicles are no longer allowed in.
     */
    private fun sweep() {
        for (entry in entries.toList()) {
            if (!entry.vehicle.isValid) {
                remove(entry)
                continue
            }
            // The world may have stopped being one vehicles are allowed in since this one was brought out.
            if (!settings.current.allows(entry.vehicle.location.world)) {
                val news = Messages.warn("このワールドでは車を使えなくなったため、車をしまいました。")
                entry.vehicle.seats.mapNotNull { it.rider }.forEach { it.sendMessage(news) }
                remove(entry)
                continue
            }
            entry.idleSeconds = if (entry.vehicle.hasRiders) 0 else entry.idleSeconds + 1
            if (entry.idleSeconds >= entry.idleLimit) remove(entry)
        }
    }

    private fun register(entry: Entry) {
        entries += entry
        byEntity[entry.vehicle.hitbox.uniqueId] = entry
        entry.vehicle.seats.forEach { byEntity[it.carrier.uniqueId] = entry }
        byId[entry.key.vehicleId] = entry
    }

    private fun remove(entry: Entry) {
        entries.remove(entry)
        byEntity.values.removeIf { it === entry }
        byId.values.removeIf { it === entry }
        entry.vehicle.remove()
    }

    companion object {
        // Who the vehicles of a stress test count as brought out by.
        private val STRESS = UUID(0L, 0L)

        // How far from the middle of a stress test its vehicles start, in blocks, and what picks where.
        private const val STRESS_SPREAD = 15.0
        private const val STRESS_SEED = 611

        // How far from the seat the server may put someone who simply got out, in blocks.
        private const val GOT_OUT_RANGE = 3.0

        const val DRIVING_HELP = "W/S 前後 ・ A/D 旋回 ・ スペース ブレーキ ・ F ライト ・ 左クリック ホーン ・ スニーク 降りる"

        // What the driver of a vehicle with nitro is told on top of that.
        private const val NITRO_HELP = "ダッシュ ニトロ"

        // How often the driver is shown their speed, and in how many segments of a bar; then the nitro tank's.
        private const val METER_TICKS = 2
        private const val METER_SEGMENTS = 10
        private const val NITRO_SEGMENTS = 5

        // How many particles a burning nitro leaves behind each tick, and how far to either side of the tail's middle.
        private const val NITRO_PARTICLES = 3
        private const val NITRO_SPREAD = 0.3

        private const val NITRO_VOLUME = 1.5f
        private const val NITRO_PITCH = 0.7f

        // How long the action bar is left to what else it says: how to drive, and what a crash did.
        private const val HELP_TICKS = 60
        private const val NOTICE_TICKS = 40

        // Loud enough to be heard some thirty blocks off, and no oftener than twice a second.
        private const val HORN_VOLUME = 2.0f
        private const val HORN_COOLDOWN_TICKS = 10

        private const val SWITCH_VOLUME = 0.6f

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

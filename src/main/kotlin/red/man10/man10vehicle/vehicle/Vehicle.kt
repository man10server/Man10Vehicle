package red.man10.man10vehicle.vehicle

import io.papermc.paper.entity.TeleportFlag
import org.bukkit.FluidCollisionMode
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.block.BlockFace
import org.bukkit.entity.BlockDisplay
import org.bukkit.entity.Display
import org.bukkit.entity.Entity
import org.bukkit.entity.Interaction
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.util.Transformation
import org.bukkit.util.Vector
import org.joml.Quaternionf
import org.joml.Vector3f
import red.man10.man10vehicle.model.VehicleModel
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * A vehicle brought into the world to be ridden. The display that shows its model carries the hitbox
 * players click to get in, so moving the one moves the other. Each seat is an invisible carrier of its own
 * instead, because passengers all sit at the same point of what they ride, and do not turn with it.
 * The display itself never turns either: which way the vehicle heads is part of how its model is drawn.
 * A client that is told where an entity has moved without being told how it is turned, as it is of
 * a vehicle that goes on after a turn, leaves the entity turned only as far as it had got in gliding
 * there, and that is short of where the vehicle heads.
 * Wheels shown apart from the body ride it too, each a display that is told where under the body it is,
 * how far it has rolled and which way it is steered. None of it is saved with the world.
 */
class Vehicle private constructor(
    val model: VehicleModel,
    private val body: ItemDisplay,
    /** What the vehicle looks like with its lamps out: an item of its model. */
    private var look: ItemStack,
    val hitbox: Interaction,
    val seats: List<Seat>,
    private val wheels: List<Wheel>,
    /** How many ticks pass between two times the body and the wheels are drawn anew as the vehicle stands. */
    private val stanceTicks: Int,
    /** How the vehicle drives. It may change while the vehicle is out, as when it is upgraded. */
    var performance: Performance,
    heading: Float,
) {
    /** One seat of the vehicle. The first seat of a vehicle is the driver's. */
    class Seat(val spec: VehicleModel.Seat, val carrier: Display) {
        val rider: Player? get() = carrier.passengers.firstNotNullOfOrNull { it as? Player }
    }

    /** A wheel shown apart from the body, and how it was last [drawn]. */
    private class Wheel(val spec: VehicleModel.Wheel, val display: ItemDisplay, var drawn: Transformation)

    /** How a vehicle stands: where it heads, how far its wheels have rolled, and how far the steered ones are turned. */
    private data class Stance(val heading: Float, val roll: Double, val lock: Double)

    /**
     * What is asked of a vehicle for a tick: [throttle] and [steer] are -1, 0 or 1, backwards and left being
     * the negative, and [boost] asks for the nitro on top of the throttle.
     */
    class Controls(val throttle: Int, val steer: Int, val brake: Boolean, val boost: Boolean = false)

    /**
     * What a vehicle ran into during a tick: [speed] is how fast it hit something in its way, as a share
     * of its top speed, and [fall] how far it fell before it landed, in blocks. Either is 0 when it did not.
     */
    class Impact(val speed: Double, val fall: Double)

    /** A point of the vehicle's footprint, in blocks from its middle: to its right, and towards its front. */
    private class Probe(val right: Double, val forward: Double)

    // World yaw the front of the vehicle points at.
    private var heading = heading
    private var speed = 0.0
    private var fallSpeed = 0.0

    // Height the bottom of the body was at when it last left the ground, or NaN while it stands on some.
    private var fellFrom = Double.NaN

    private val probes = footprint(model)

    // How far the wheels have rolled, in radians, and how far the steered ones are turned to the right, in degrees.
    private var roll = 0.0
    private var lock = 0.0

    // How the body and the wheels were last drawn to stand, and the ticks the vehicle has been moved for.
    private var shown = Stance(heading, 0.0, 0.0)
    private var ticks = 0

    /** An immobile vehicle does not answer to the throttle. It still steers, brakes and rolls to a stop. */
    var immobile = false

    /** What drives the vehicle while nobody sits in the driver's seat. With none, it rolls to a stop. */
    var autopilot: Controls? = null

    /** The sound the horn makes, by its name in the game or the resource pack. Null when the vehicle has no horn. */
    var horn: String? = null

    /** Whether the headlights are on, which is for the driver to say. */
    var headlights = false
        set(value) {
            field = value
            light()
        }

    private var braking = false

    // Ticks of burning left in the nitro tank, which fills again while none of it burns.
    private var fuel = NITRO_TICKS.toDouble()

    /** Whether the nitro is burning. */
    var boosting = false
        private set

    /** How full the nitro tank is, from 0 to 1. Null when the vehicle has no nitro. */
    val nitro: Double? get() = if (performance.boost > 1.0) fuel / NITRO_TICKS else null

    // The lamps as the body was last shown with them, in the order the item model knows them by.
    private var lit = lamps()

    val isValid: Boolean get() = body.isValid

    /** Where the middle of the vehicle's footprint is, on the ground it stands on. */
    val location: Location get() = body.location

    val hasRiders: Boolean get() = seats.any { it.rider != null }

    /**
     * Where players see the middle of the vehicle's tail, at the height its exhaust is about at. Clients glide
     * the vehicle to where it is, so they see it as far behind that as it goes in the ticks the glide takes.
     */
    val tail: Location
        get() = place(body.location, 0.0, model.height * EXHAUST_HEIGHT, -model.length / 2 - speed * TELEPORT_DURATION, heading)

    /** How fast the vehicle is going, in blocks a tick: backwards when negative. */
    val velocity: Double get() = speed

    fun seatOn(carrier: Entity): Seat? = seats.find { it.carrier == carrier }

    /**
     * Seats [player] in the free seat closest to them and returns it, or null when there is none for them.
     * Without [mayDrive] the driver's seat is not theirs to take.
     */
    fun board(player: Player, mayDrive: Boolean): Seat? {
        val from = player.location
        val seat = seats.filter { it.rider == null && (mayDrive || it !== seats.first()) }
            .minByOrNull { it.carrier.location.distanceSquared(from) }
            ?: return null
        return if (seat.carrier.addPassenger(player)) seat else null
    }

    /**
     * Where someone leaving [seat] ends up: on the ground beside the vehicle, on the side the seat is on.
     * Null when something is in the way there.
     */
    fun exitLocation(seat: Seat): Location? {
        val beside = model.width / 2 + EXIT_CLEARANCE
        val exit = place(body.location, if (seat.spec.right < 0) -beside else beside, 0.0, seat.spec.forward, heading)
        val feet = exit.block
        return if (feet.isPassable && feet.getRelative(BlockFace.UP).isPassable) exit else null
    }

    /**
     * Moves the vehicle by one tick of what its driver, or else its autopilot, asks for. Without either
     * it rolls to a stop. Returns what it ran into on the way, or null when it ran into nothing.
     */
    fun tick(): Impact? {
        if (!body.isValid) return null
        val controls = seats.first().rider?.currentInput
            ?.let { Controls(axis(it.isForward, it.isBackward), axis(it.isRight, it.isLeft), it.isJump, it.isSprint) }
            ?: autopilot
        if (controls == null && speed == 0.0 && fallSpeed == 0.0) {
            braking = false
            burn(wanted = false)
            light()
            // Left alone, the steering comes back to the middle, and the wheels are drawn where they came to rest.
            stand(steer = 0, now = true)
            return null
        }
        // Braking is asking to stop: with the brake, or with the throttle against the way the vehicle is going.
        braking = controls != null && (controls.brake || controls.throttle * speed < 0)
        val throttle = if (controls == null || immobile) 0 else controls.throttle
        val steer = controls?.steer ?: 0
        burn(wanted = controls?.boost == true && throttle > 0 && !controls.brake)
        val carried = speed
        speed = accelerate(throttle, brake = controls?.brake == true)

        val from = body.location
        val world = from.world
        val previousHeading = heading
        // Steering scales with speed like a car: no turning on the spot, mirrored in reverse.
        // Past its own top speed, on nitro, it turns no faster, so the turn it makes is wider.
        if (steer != 0 && speed != 0.0) {
            val turn = steer * performance.turnRate * min(speed / performance.maxSpeed, 1.0)
            heading = Location.normalizeYaw(heading + turn.toFloat())
        }

        var x = from.x
        var y = from.y
        var z = from.z
        var hit = 0.0
        if (speed != 0.0) {
            // A fast vehicle moves in several short steps, so that it cannot jump over a wall thinner than its stride.
            val steps = ceil(abs(speed) / MAX_STRIDE).toInt()
            val radians = Math.toRadians(heading.toDouble())
            val strideX = -sin(radians) * speed / steps
            val strideZ = cos(radians) * speed / steps
            for (step in 1..steps) {
                val ground = probe(world, x + strideX, y, z + strideZ, 0.0)
                if (ground == null) {
                    // How hard it hits is how fast it was really going: the speed it brought into this tick,
                    // or less if it has braked since. What it gained this tick it never got to travel at, or a
                    // vehicle held against a wall would crash into it every tick once it accelerates fast enough.
                    hit = min(abs(carried), abs(speed)) / performance.maxSpeed
                    // Closes in on what is in the way, so that the next push on the throttle does not hit it again.
                    var part = 0.5
                    while (abs(speed) / steps * part >= CONTACT_GAP) {
                        val closer = probe(world, x + strideX * part, y, z + strideZ * part, 0.0)
                        if (closer != null) {
                            x += strideX * part
                            z += strideZ * part
                            if (!closer.isNaN()) y = closer
                        }
                        part /= 2
                    }
                    speed = 0.0
                    // A turn that could not be made without moving is not made at all.
                    if (x == from.x && z == from.z) heading = previousHeading
                    break
                }
                x += strideX
                z += strideZ
                if (!ground.isNaN()) y = ground
            }
        }
        // Where it has got to, the vehicle rests on the ground or goes on falling.
        val drop = fallSpeed + GRAVITY
        val ground = probe(world, x, y, z, drop)
        var fall = 0.0
        if (ground != null && ground.isNaN()) {
            if (fellFrom.isNaN()) fellFrom = y
            fallSpeed = drop
            y = max(y - drop, world.minHeight.toDouble())
        } else {
            fallSpeed = 0.0
            if (ground != null) y = ground
            if (!fellFrom.isNaN()) {
                fall = fellFrom - y
                fellFrom = Double.NaN
            }
        }

        if (x != from.x || y != from.y || z != from.z || heading != previousHeading) {
            val to = Location(world, x, y, z)
            body.teleport(to, TeleportFlag.EntityState.RETAIN_PASSENGERS)
            // The seats go where the body goes in the same tick, so that clients glide both alike.
            for (seat in seats) {
                seat.carrier.teleport(seatLocation(to, seat.spec, heading), TeleportFlag.EntityState.RETAIN_PASSENGERS)
            }
        }
        light()
        stand(steer, now = false)
        return if (hit > 0.0 || fall > 0.0) Impact(hit, fall) else null
    }

    /**
     * Rolls the wheels on by a tick at the speed the vehicle has, turns the steered ones a little further
     * towards where [steer] wants them, and draws the body and the wheels as the vehicle now stands:
     * every [stanceTicks] ticks, or at once when [now]. Drawn anew in the same tick and given as long
     * to get there, the wheels stay under the body through a turn.
     */
    private fun stand(steer: Int, now: Boolean) {
        model.wheels?.let { spec ->
            roll = (roll + (speed / spec.radius).coerceIn(-MAX_ROLL, MAX_ROLL)) % (Math.PI * 2)
            lock += (steer * MAX_LOCK - lock).coerceIn(-LOCK_RATE, LOCK_RATE)
        }
        if (!now && ++ticks % stanceTicks != 0) return
        val stance = Stance(heading, roll, lock)
        if (stance == shown) return
        if (stance.heading != shown.heading) {
            // From now, whatever it was told before, or a turn told in the middle of another would wait for that one to end.
            body.interpolationDelay = 0
            body.transformation = bodyTransformation(model, heading)
        }
        for (wheel in wheels) {
            val drawn = wheelTransformation(model, wheel.spec, stance)
            // A display told to start anew without anything new to get to goes through its last move once more.
            if (drawn == wheel.drawn) continue
            wheel.drawn = drawn
            wheel.display.interpolationDelay = 0
            wheel.display.transformation = drawn
        }
        shown = stance
    }

    /** Makes the vehicle look like [look] from now on. Lamps that are lit stay lit. */
    fun restyle(look: VehicleModel.Look) {
        this.look = look.body
        body.setItemStack(lighted(look.body, lit))
        wheels.forEach { it.display.setItemStack(look.wheel) }
    }

    // What the flags of the body's item say, in the order the item model knows them by: the lamps that are lit,
    // the nitro burning, and the wheels being shown apart from the body, which takes them off its model.
    private fun lamps(): List<Boolean> = listOf(braking, headlights, boosting, wheels.isNotEmpty())

    /** Shows the body with the lamps as they now are, if they are not as it was last shown. */
    private fun light() {
        val lamps = lamps()
        if (lamps == lit) return
        lit = lamps
        body.setItemStack(lighted(look, lamps))
    }

    /**
     * Takes whoever sits in [seat] out and puts them beside the vehicle, or at the foot of the seat when
     * there is no room beside it. A seat is lower than someone standing there would be, so a rider merely
     * let go of ends up in the ground.
     */
    fun unseat(seat: Seat) {
        val rider = seat.rider ?: return
        val to = exitLocation(seat) ?: place(body.location, seat.spec.right, 0.0, seat.spec.forward, heading)
        rider.leaveVehicle()
        rider.teleport(to.setDirection(rider.location.direction))
    }

    /** Removes the vehicle from the world, after getting everyone out of it. */
    fun remove() {
        seats.forEach(::unseat)
        seats.forEach { it.carrier.remove() }
        wheels.forEach { it.display.remove() }
        hitbox.remove()
        body.remove()
    }

    private fun axis(positive: Boolean, negative: Boolean): Int = (if (positive) 1 else 0) - (if (negative) 1 else 0)

    /**
     * Burns nitro for this tick if it is [wanted] and the vehicle has some, and lets the tank fill when not.
     * Lighting it takes more in the tank than keeping it lit, or holding the key on an empty tank
     * would make it sputter.
     */
    private fun burn(wanted: Boolean) {
        boosting = wanted && performance.boost > 1.0 && fuel >= (if (boosting) 1.0 else NITRO_IGNITION_TICKS)
        fuel = if (boosting) fuel - 1 else min(fuel + NITRO_REFILL, NITRO_TICKS.toDouble())
    }

    /** The speed after one tick of [throttle], which is -1, 0 or 1, or of braking. */
    private fun accelerate(throttle: Int, brake: Boolean): Double {
        val slowed = if (speed > 0) max(speed - performance.braking, 0.0) else min(speed + performance.braking, 0.0)
        val top = if (boosting) performance.maxSpeed * performance.boost else performance.maxSpeed
        val gain = if (boosting) performance.acceleration * NITRO_THRUST else performance.acceleration
        return when {
            brake -> slowed
            // Steering against the way the vehicle is going brakes it first.
            throttle > 0 -> when {
                speed < 0 -> slowed
                // Faster than it goes by itself, as when the nitro has just gone out, it eases back to what it can do.
                speed > top -> max(speed * NITRO_FADE, top)
                else -> min(speed + gain, top)
            }
            throttle < 0 ->
                if (speed > 0) slowed else max(speed - performance.acceleration, -performance.maxSpeed * REVERSE_RATIO)
            abs(speed) < STOP_SPEED -> 0.0
            else -> speed * FRICTION
        }
    }

    /**
     * The ground the body would stand on with its center at [x], [z], coming from height [base] and facing
     * the way it now does: the highest there is under its footprint, from a step up to [reach] below [base].
     * NaN when there is none in that range, and null when part of the footprint would be inside something
     * taller than a step.
     */
    private fun probe(world: World, x: Double, base: Double, z: Double, reach: Double): Double? {
        val radians = Math.toRadians(heading.toDouble())
        val cos = cos(radians)
        val sin = sin(radians)
        val top = base + STEP_HEIGHT + PROBE_MARGIN
        var ground = Double.NaN
        for (probe in probes) {
            val probeX = x - probe.right * cos - probe.forward * sin
            val probeZ = z - probe.right * sin + probe.forward * cos
            if (!world.isChunkLoaded(Location.locToBlock(probeX) shr 4, Location.locToBlock(probeZ) shr 4)) return null
            val hit = world.rayTraceBlocks(
                Location(world, probeX, top, probeZ),
                DOWN,
                STEP_HEIGHT + PROBE_MARGIN * 2 + reach,
                FluidCollisionMode.NEVER,
                true,
            ) ?: continue
            // A probe that starts inside a block reports a hit at its own height, which lands above the step limit.
            val height = hit.hitPosition.y
            if (height > base + STEP_HEIGHT) return null
            if (ground.isNaN() || height > ground) ground = height
        }
        return ground
    }

    companion object {
        // Top speed in reverse, as a share of the top speed forward.
        private const val REVERSE_RATIO = 0.375

        // Share of its speed a vehicle keeps each tick while nobody touches the controls.
        private const val FRICTION = 0.9

        // Blocks per tick, and blocks per tick squared.
        private const val STOP_SPEED = 0.005
        private const val GRAVITY = 0.08

        // How long a full tank of nitro burns, in ticks, how much of that there must be in it to light it,
        // and how much comes back each tick none burns: a full tank in ten seconds.
        private const val NITRO_TICKS = 60
        private const val NITRO_IGNITION_TICKS = 20.0
        private const val NITRO_REFILL = 0.3

        // How many times its own acceleration a vehicle has while its nitro burns,
        // and the share of its speed it keeps each tick while it is faster than it goes without.
        private const val NITRO_THRUST = 2.0
        private const val NITRO_FADE = 0.98

        // The farthest a vehicle moves between two looks at what is in its way, in blocks.
        private const val MAX_STRIDE = 0.4

        // How close a vehicle that is stopped by something gets to it before it gives up, in blocks.
        private const val CONTACT_GAP = 0.03

        private const val STEP_HEIGHT = 1.0
        private const val PROBE_MARGIN = 0.01
        private const val PROBE_SPACING = 0.9

        // Ticks the client takes to glide to each new position. One tick would be enough when updates arrive
        // evenly, but then every late server tick shows as a freeze followed by a jump, which riders feel
        // as stutter. Three ticks spreads the catch-up, like vanilla entity movement does.
        private const val TELEPORT_DURATION = 3

        // How often the body of a vehicle without wheels of its own is drawn anew while it turns, in ticks.
        // That is also how long clients take to turn it: a turn that takes as long as the wait for the next
        // is as smooth as one told every tick.
        private const val HEADING_TICKS = 2

        // The most a wheel is shown to roll in a tick, in radians. A fast wheel really rolls further, but two
        // stances more than half a turn apart would be joined the short way round, which is backwards.
        private const val MAX_ROLL = 0.6

        // How far the steered wheels turn at the most, and how fast they get there, in degrees and degrees a tick.
        private const val MAX_LOCK = 28.0
        private const val LOCK_RATE = 7.0

        // How far beyond its size a vehicle may show, in blocks: mirrors, a wing, whatever the model has sticking out.
        private const val CULLING_MARGIN = 1.0

        // How high its exhaust is, as a share of the height of the vehicle.
        private const val EXHAUST_HEIGHT = 0.25

        // How far from the side of the vehicle someone leaving it is put, in blocks.
        private const val EXIT_CLEARANCE = 0.6

        // What to turn the model by for its front, which is its north, to point where the vehicle heads.
        private const val MODEL_YAW = 0f

        private val DOWN = Vector(0, -1, 0)
        private val UP = Vector(0, 1, 0)

        /** Points spread evenly over the footprint, edges included, close enough that no full block fits between two. */
        private fun footprint(model: VehicleModel): List<Probe> {
            val halfWidth = model.width / 2
            val halfLength = model.length / 2
            val across = ceil(model.width / PROBE_SPACING).toInt()
            val along = ceil(model.length / PROBE_SPACING).toInt()
            return (0..across).flatMap { i ->
                (0..along).map { j ->
                    Probe(-halfWidth + model.width * i / across, -halfLength + model.length * j / along)
                }
            }
        }

        /**
         * Whether [model] has room to stand on [ground] with its front pointing at [heading]: nothing over
         * its footprint from the height of a step, which it would stand on as when it drives, up to its roof.
         */
        fun fits(model: VehicleModel, ground: Location, heading: Float): Boolean {
            val world = ground.world
            val from = ground.y + STEP_HEIGHT + PROBE_MARGIN
            // A ray that starts inside a block hits it at once, so even a vehicle lower than a step finds a wall.
            val room = max(model.height - STEP_HEIGHT - PROBE_MARGIN, PROBE_MARGIN)
            return footprint(model).none { probe ->
                val at = place(ground, probe.right, 0.0, probe.forward, heading)
                !world.isChunkLoaded(at.blockX shr 4, at.blockZ shr 4) ||
                    world.rayTraceBlocks(Location(world, at.x, from, at.z), UP, room, FluidCollisionMode.NEVER, true) != null
            }
        }

        /**
         * Spawns a vehicle of [model] that looks like [look], standing on [ground] with its front pointing
         * at [heading], to drive as [performance] says. If its wheels are shown apart from the body,
         * they and the body are drawn anew every [wheelTicks] ticks while it moves.
         */
        fun spawn(
            model: VehicleModel,
            look: VehicleModel.Look,
            performance: Performance,
            ground: Location,
            heading: Float,
            wheelTicks: Int,
        ): Vehicle {
            val base = ground.clone().apply {
                yaw = 0f
                pitch = 0f
            }
            val world = base.world
            val stanceTicks = if (model.wheels == null) HEADING_TICKS else wheelTicks
            val body = world.spawn(base, ItemDisplay::class.java) { body ->
                // No lamp is lit and no nitro burns yet: all there is to say is whether the wheels are apart.
                body.setItemStack(lighted(look.body, listOf(false, false, false, model.wheels != null)))
                body.transformation = bodyTransformation(model, heading)
                body.interpolationDuration = stanceTicks
                body.teleportDuration = TELEPORT_DURATION
                // Without a box to go by, clients draw a display wherever it is, behind them as well.
                body.displayWidth = (hypot(model.width, model.length) + CULLING_MARGIN * 2).toFloat()
                body.displayHeight = (model.height + CULLING_MARGIN).toFloat()
                body.isPersistent = false
            }
            // The hitbox cannot turn with the vehicle, so it is as wide as the vehicle is long.
            val hitbox = world.spawn(base, Interaction::class.java) { hitbox ->
                hitbox.interactionWidth = max(model.width, model.length).toFloat()
                hitbox.interactionHeight = model.height.toFloat()
                hitbox.isPersistent = false
            }
            body.addPassenger(hitbox)
            val seats = model.seats.map { seat ->
                val carrier = world.spawn(seatLocation(base, seat, heading), BlockDisplay::class.java) { carrier ->
                    carrier.teleportDuration = TELEPORT_DURATION
                    carrier.isPersistent = false
                }
                Seat(seat, carrier)
            }
            // A wheel never turns as an entity either: where it is and how it is turned is all in its transformation.
            val wheels = model.wheels?.places.orEmpty().map { place ->
                val drawn = wheelTransformation(model, place, Stance(heading, 0.0, 0.0))
                val display = world.spawn(base, ItemDisplay::class.java) { wheel ->
                    wheel.setItemStack(look.wheel)
                    wheel.transformation = drawn
                    wheel.interpolationDuration = stanceTicks
                    // It is drawn out from where the body is, anywhere under it.
                    wheel.displayWidth = body.displayWidth
                    wheel.displayHeight = body.displayHeight
                    wheel.isPersistent = false
                }
                body.addPassenger(display)
                Wheel(place, display, drawn)
            }
            return Vehicle(model, body, look.body, hitbox, seats, wheels, stanceTicks, performance, heading)
        }

        /**
         * [look] with [lamps] lit: the flags of its custom model data say which, the brake lamps first,
         * the headlights second and the flame of the nitro third, and the item model draws those that are.
         * The flag after them takes the wheels off the model, for a body whose wheels are shown apart from it.
         */
        private fun lighted(look: ItemStack, lamps: List<Boolean>): ItemStack {
            val item = look.clone()
            item.editMeta { meta ->
                val data = meta.customModelDataComponent
                data.flags = lamps
                meta.setCustomModelDataComponent(data)
            }
            return item
        }

        /**
         * What puts a wheel of [model] at [wheel] under a body that heads as [stance] says, rolled and steered
         * as it says. The wheel rides the body where the middle of the body's footprint is, and is not turned
         * with it, so this has to move it out to its place and turn it to the heading as well.
         */
        private fun wheelTransformation(model: VehicleModel, wheel: VehicleModel.Wheel, stance: Stance): Transformation {
            val at = place(Location(null, 0.0, 0.0, 0.0), wheel.right, model.wheels?.radius ?: 0.0, wheel.forward, stance.heading)
            // A display is drawn turned against the yaw it is given, and the wheel's axle is the x axis of its model.
            val yaw = Math.toRadians(stance.heading + if (wheel.steers) stance.lock else 0.0)
            val turned = Quaternionf().rotationY(-yaw.toFloat()).rotateX(stance.roll.toFloat())
            return Transformation(Vector3f(at.x.toFloat(), at.y.toFloat(), at.z.toFloat()), turned, Vector3f(model.scale), Quaternionf())
        }

        /** What draws the body of [model] standing on the ground with its front pointing at [heading]. */
        private fun bodyTransformation(model: VehicleModel, heading: Float): Transformation {
            // A display is drawn turned against the yaw it is given.
            val turned = Quaternionf().rotationY(-Math.toRadians((heading + MODEL_YAW).toDouble()).toFloat())
            // An item is drawn around the middle of its model, and the vehicle stands on the bottom of it.
            return Transformation(Vector3f(0f, model.scale / 2, 0f), turned, Vector3f(model.scale), Quaternionf())
        }

        private fun seatLocation(ground: Location, seat: VehicleModel.Seat, heading: Float): Location =
            place(ground, seat.right, seat.up, seat.forward, heading)

        /**
         * The point [right] of, [up] from and [forward] of the middle of a vehicle's footprint, in blocks,
         * when that middle is at [ground] and the vehicle's front points at [heading].
         */
        private fun place(ground: Location, right: Double, up: Double, forward: Double, heading: Float): Location {
            val radians = Math.toRadians(heading.toDouble())
            return Location(
                ground.world,
                ground.x - right * cos(radians) - forward * sin(radians),
                ground.y + up,
                ground.z - right * sin(radians) + forward * cos(radians),
            )
        }
    }
}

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
import org.bukkit.entity.Player
import org.bukkit.util.Vector
import red.man10.man10vehicle.body.BodyDesign
import red.man10.man10vehicle.body.BodySpawner
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * A body brought into the world to be ridden. An invisible root carries every block display of the body
 * and the hitbox players click to get in, so moving the root moves them all. Each seat is an invisible
 * carrier of its own instead, because passengers all sit at the same point of what they ride.
 * None of it is saved with the world.
 */
class Vehicle private constructor(
    private val design: BodyDesign,
    /** Size of one block of the build in the world. */
    val scale: Float,
    private val root: Display,
    private val pieces: List<Display>,
    val hitbox: Interaction,
    val seats: List<Seat>,
    heading: Float,
) {
    /** One seat of the vehicle. The first seat of a vehicle is the driver's. */
    class Seat(val spec: BodyDesign.Seat, val carrier: Display) {
        val rider: Player? get() = carrier.passengers.firstNotNullOfOrNull { it as? Player }
    }

    /** A point of the body's footprint, in blocks from its center along the axes of the build. */
    private class Probe(val x: Double, val z: Double)

    // World yaw the front of the vehicle points at. The displays are rotated by heading - design.front.
    private var heading = heading
    private var speed = 0.0
    private var fallSpeed = 0.0

    // Yaw the pieces were last told to face. Seeding the counter from the entity id spreads
    // the rotation updates of different vehicles over different ticks.
    private var sentYaw = Location.normalizeYaw(heading - design.front)
    private var ticks = root.entityId

    private val probes = footprint()

    val isValid: Boolean get() = root.isValid

    val hasRiders: Boolean get() = seats.any { it.rider != null }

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

    /** Seats [player] in the driver's seat. False when it is taken. */
    fun boardDriver(player: Player): Boolean {
        val seat = seats.first()
        return seat.rider == null && seat.carrier.addPassenger(player)
    }

    /**
     * Where someone leaving [seat] ends up: on the ground beside the body, on the side the seat is on.
     * Null when something is in the way there.
     */
    fun exitLocation(seat: Seat): Location? {
        var x = seat.spec.x
        var z = seat.spec.z
        val clearance = EXIT_CLEARANCE / scale
        if (design.lengthOnZ) {
            x = if (x < design.sizeX / 2f) -clearance else design.sizeX + clearance
        } else {
            z = if (z < design.sizeZ / 2f) -clearance else design.sizeZ + clearance
        }
        val exit = BodySpawner.locate(design, x, 0f, z, scale, root.location, heading)
        val feet = exit.block
        return if (feet.isPassable && feet.getRelative(BlockFace.UP).isPassable) exit else null
    }

    /** Moves the vehicle by one tick of what its driver asks for. Without a driver it rolls to a stop. */
    fun tick() {
        if (!root.isValid) return
        val driver = seats.first().rider
        if (driver == null && speed == 0.0 && fallSpeed == 0.0) return
        val input = driver?.currentInput
        val throttle = if (input == null) 0 else axis(input.isForward, input.isBackward)
        val steer = if (input == null) 0 else axis(input.isRight, input.isLeft)

        speed = when {
            throttle > 0 -> min(speed + ACCELERATION, MAX_SPEED)
            throttle < 0 -> max(speed - ACCELERATION, -MAX_REVERSE_SPEED)
            abs(speed) < STOP_SPEED -> 0.0
            else -> speed * FRICTION
        }

        val from = root.location
        val world = from.world
        val previousHeading = heading
        var x = from.x
        var z = from.z
        var y: Double? = null
        if (speed != 0.0) {
            // Steering scales with speed like a car: no turning on the spot, mirrored in reverse.
            if (steer != 0) heading = Location.normalizeYaw(heading + (steer * TURN_RATE * speed / MAX_SPEED).toFloat())
            val radians = Math.toRadians(heading.toDouble())
            x = from.x - sin(radians) * speed
            z = from.z + cos(radians) * speed
            y = settle(world, x, from.y, z)
        }
        if (y == null) {
            // Standing still, or stopped by something the move or the turn would run into.
            speed = 0.0
            heading = previousHeading
            x = from.x
            z = from.z
            y = settle(world, x, from.y, z) ?: from.y
        }

        val to = Location(world, x, y, z)
        if (x != from.x || y != from.y || z != from.z) {
            root.teleport(to, TeleportFlag.EntityState.RETAIN_PASSENGERS)
        }

        // Passengers do not turn with what they ride, so every piece costs a rotation packet per viewer.
        // The body therefore turns in steps, and the pieces' teleport duration glides between them.
        ticks++
        val yaw = Location.normalizeYaw(heading - design.front)
        if (yaw != sentYaw && ticks % ROTATION_INTERVAL == 0) {
            pieces.forEach { it.setRotation(yaw, 0f) }
            sentYaw = yaw
        }

        // Clients show the turn of the pieces about a tick later than the position of a seat sent
        // in the same tick, so the seats swing round the body with last tick's heading to stay on it.
        for (seat in seats) {
            val at = BodySpawner.seatLocation(design, seat.spec, scale, to, previousHeading)
            val now = seat.carrier.location
            if (at.x != now.x || at.y != now.y || at.z != now.z) {
                seat.carrier.teleport(at, TeleportFlag.EntityState.RETAIN_PASSENGERS)
            }
        }
    }

    /** Removes the vehicle from the world. Anyone riding it is left where their seat was. */
    fun remove() {
        seats.forEach { it.carrier.remove() }
        pieces.forEach { it.remove() }
        hitbox.remove()
        root.remove()
    }

    private fun axis(positive: Boolean, negative: Boolean): Int = (if (positive) 1 else 0) - (if (negative) 1 else 0)

    /**
     * Height the bottom of the body ends up at when its center moves to [x], [z] from height [base], facing
     * the way it now does: up a step, down by this tick's fall, or resting on the highest ground under its footprint.
     * Null when part of the footprint would end up inside something taller than a step.
     */
    private fun settle(world: World, x: Double, base: Double, z: Double): Double? {
        val radians = Math.toRadians((heading - design.front).toDouble())
        val cos = cos(radians)
        val sin = sin(radians)
        val drop = fallSpeed + GRAVITY
        val top = base + STEP_HEIGHT + PROBE_MARGIN
        var ground = Double.NEGATIVE_INFINITY
        for (probe in probes) {
            val probeX = x + probe.x * cos - probe.z * sin
            val probeZ = z + probe.x * sin + probe.z * cos
            if (!world.isChunkLoaded(Location.locToBlock(probeX) shr 4, Location.locToBlock(probeZ) shr 4)) return null
            val hit = world.rayTraceBlocks(
                Location(world, probeX, top, probeZ),
                DOWN,
                STEP_HEIGHT + PROBE_MARGIN + drop,
                FluidCollisionMode.NEVER,
                true,
            ) ?: continue
            // A probe that starts inside a block reports a hit at its own height, which lands above the step limit.
            val height = hit.hitPosition.y
            if (height > base + STEP_HEIGHT) return null
            ground = max(ground, height)
        }
        if (ground == Double.NEGATIVE_INFINITY) {
            fallSpeed = drop
            return max(base - drop, world.minHeight.toDouble())
        }
        fallSpeed = 0.0
        return ground
    }

    /** Points spread evenly over the footprint, edges included, close enough that no full block fits between two. */
    private fun footprint(): List<Probe> {
        val halfX = design.sizeX * scale / 2.0
        val halfZ = design.sizeZ * scale / 2.0
        val stepsX = ceil(halfX * 2 / PROBE_SPACING).toInt()
        val stepsZ = ceil(halfZ * 2 / PROBE_SPACING).toInt()
        return (0..stepsX).flatMap { i ->
            (0..stepsZ).map { j ->
                Probe(-halfX + halfX * 2 * i / stepsX, -halfZ + halfZ * 2 * j / stepsZ)
            }
        }
    }

    companion object {
        // Blocks per tick, and blocks per tick squared.
        private const val MAX_SPEED = 0.4
        private const val MAX_REVERSE_SPEED = 0.15
        private const val ACCELERATION = 0.02
        private const val FRICTION = 0.9
        private const val STOP_SPEED = 0.005
        private const val GRAVITY = 0.08

        // Degrees per tick at full speed.
        private const val TURN_RATE = 5.0

        private const val STEP_HEIGHT = 1.0
        private const val PROBE_MARGIN = 0.01
        private const val PROBE_SPACING = 0.9

        // Ticks the client takes to glide to each new position. One tick would be enough when updates arrive
        // evenly, but then every late server tick shows as a freeze followed by a jump, which riders feel
        // as stutter. Three ticks spreads the catch-up, like vanilla entity movement does.
        private const val TELEPORT_DURATION = 3

        // Ticks between rotation updates of the pieces while turning.
        private const val ROTATION_INTERVAL = 3

        // In units of 64 blocks: clients stop drawing the pieces beyond about 32 blocks.
        private const val VIEW_RANGE = 0.5f

        // How far from the side of the body someone leaving it is put, in blocks.
        private const val EXIT_CLEARANCE = 0.6f

        private val DOWN = Vector(0, -1, 0)

        /** Spawns [design] at [scale] standing on [ground] with its front pointing at [heading]. */
        fun spawn(design: BodyDesign, scale: Float, ground: Location, heading: Float): Vehicle {
            val base = ground.clone().apply {
                yaw = 0f
                pitch = 0f
            }
            val world = base.world
            val root = world.spawn(base, BlockDisplay::class.java) { root ->
                root.teleportDuration = TELEPORT_DURATION
                root.isPersistent = false
            }
            val pieces = BodySpawner.spawn(design, scale, base, heading)
            for (piece in pieces) {
                piece.teleportDuration = ROTATION_INTERVAL
                piece.viewRange = VIEW_RANGE
                root.addPassenger(piece)
            }
            // The hitbox cannot turn with the body, so it is as wide as the body is long.
            val hitbox = world.spawn(base, Interaction::class.java) { hitbox ->
                hitbox.interactionWidth = max(design.sizeX, design.sizeZ) * scale
                hitbox.interactionHeight = design.sizeY * scale
                hitbox.isPersistent = false
            }
            root.addPassenger(hitbox)
            val seats = design.seats.map { seat ->
                val at = BodySpawner.seatLocation(design, seat, scale, base, heading)
                val carrier = world.spawn(at, BlockDisplay::class.java) { carrier ->
                    carrier.teleportDuration = TELEPORT_DURATION
                    carrier.isPersistent = false
                }
                Seat(seat, carrier)
            }
            return Vehicle(design, scale, root, pieces, hitbox, seats, heading)
        }
    }
}

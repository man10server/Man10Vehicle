package red.man10.man10vehicle.vehicle

import org.bukkit.Location
import org.bukkit.block.BlockFace
import org.bukkit.entity.BlockDisplay
import org.bukkit.entity.Display
import org.bukkit.entity.Entity
import org.bukkit.entity.Interaction
import org.bukkit.entity.Player
import red.man10.man10vehicle.body.BodyDesign
import red.man10.man10vehicle.body.BodySpawner
import kotlin.math.max

/**
 * A body brought into the world to be ridden. An invisible root carries every block display of the body
 * and the hitbox players click to get in, so moving the root moves them all. Each seat is an invisible
 * carrier of its own instead, because passengers all sit at the same point of what they ride.
 * None of it is saved with the world.
 */
class Vehicle private constructor(
    private val design: BodyDesign,
    private val scale: Float,
    private val root: Display,
    private val pieces: List<Display>,
    val hitbox: Interaction,
    val seats: List<Seat>,
    /** World yaw the front of the vehicle points at. */
    private val heading: Float,
) {
    /** One seat of the vehicle. The first seat of a vehicle is the driver's. */
    class Seat(val spec: BodyDesign.Seat, val carrier: Display) {
        val rider: Player? get() = carrier.passengers.firstNotNullOfOrNull { it as? Player }
    }

    val isValid: Boolean get() = root.isValid

    val hasRiders: Boolean get() = seats.any { it.rider != null }

    fun seatOn(carrier: Entity): Seat? = seats.find { it.carrier == carrier }

    /** Seats [player] in the free seat closest to them. False when every seat is taken. */
    fun board(player: Player): Boolean {
        val from = player.location
        val seat = seats.filter { it.rider == null }
            .minByOrNull { it.carrier.location.distanceSquared(from) }
            ?: return false
        return seat.carrier.addPassenger(player)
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

    /** Removes the vehicle from the world. Anyone riding it is left where their seat was. */
    fun remove() {
        seats.forEach { it.carrier.remove() }
        pieces.forEach { it.remove() }
        hitbox.remove()
        root.remove()
    }

    companion object {
        // How far from the side of the body someone leaving it is put, in blocks.
        private const val EXIT_CLEARANCE = 0.6f

        /** Spawns [design] at [scale] standing on [ground] with its front pointing at [heading]. */
        fun spawn(design: BodyDesign, scale: Float, ground: Location, heading: Float): Vehicle {
            val base = ground.clone().apply {
                yaw = 0f
                pitch = 0f
            }
            val world = base.world
            val root = world.spawn(base, BlockDisplay::class.java) { it.isPersistent = false }
            val pieces = BodySpawner.spawn(design, scale, base, heading)
            pieces.forEach { root.addPassenger(it) }
            // The hitbox cannot turn with the body, so it is as wide as the body is long.
            val hitbox = world.spawn(base, Interaction::class.java) { hitbox ->
                hitbox.interactionWidth = max(design.sizeX, design.sizeZ) * scale
                hitbox.interactionHeight = design.sizeY * scale
                hitbox.isPersistent = false
            }
            root.addPassenger(hitbox)
            val seats = design.seats.map { seat ->
                val at = BodySpawner.seatLocation(design, seat, scale, base, heading)
                Seat(seat, world.spawn(at, BlockDisplay::class.java) { it.isPersistent = false })
            }
            return Vehicle(design, scale, root, pieces, hitbox, seats, heading)
        }
    }
}

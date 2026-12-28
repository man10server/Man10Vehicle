package red.man10.man10vehicle.vehicle

import org.bukkit.Location
import org.bukkit.block.BlockFace
import org.bukkit.entity.BlockDisplay
import org.bukkit.entity.Display
import org.bukkit.entity.Player
import red.man10.man10vehicle.model.VehicleModel

/** 座席 1 つ。[carrier] は、座った人を乗せる見えないエンティティ。車の最初の座席が運転席。 */
class Seat(val spec: VehicleModel.Seat, val carrier: Display) {
    val rider: Player? get() = carrier.passengers.firstNotNullOfOrNull { it as? Player }

    internal val view = RiderView()
}

/**
 * [model] の車 1 台の、ワールドに出ている座席 [all] と、その乗り降り。
 * 車の位置は持たない。必要なときに、底面の中心 `ground` と、前が向いている方角 `heading` を受け取る。
 */
internal class Seats private constructor(private val model: VehicleModel, val all: List<Seat>) {

    val hasRiders: Boolean get() = all.any { it.rider != null }

    /** 運転席に座っている人。いなければ null。 */
    val driver: Player? get() = all.first().rider

    /** いま座席に座らせている途中の人。座らせていなければ null。 */
    var seating: Player? = null
        private set

    /**
     * [player] に一番近い空席。座れる席がなければ null。[mayDrive] でなければ、運転席は数えない。
     * 空席のエンティティは車に追いついていないことがあるので、近さはエンティティではなく、座席のあるべき位置で比べる。
     */
    fun nearest(player: Player, mayDrive: Boolean, ground: Location, heading: Float): Seat? {
        val from = player.location
        return all.filter { it.rider == null && (mayDrive || it !== all.first()) }
            .minByOrNull { locationOf(it.spec, ground, heading).distanceSquared(from) }
    }

    /** [player] を [seat] に座らせる。ほかのプラグインなどに止められたら false。 */
    fun sit(player: Player, seat: Seat): Boolean {
        seating = player
        try {
            return seat.carrier.addPassenger(player)
        } finally {
            seating = null
        }
    }

    /** [seat] から降りた人が立つ場所。座席のある側の、車のすぐ横の地面。そこが塞がっていれば null。 */
    fun exitLocation(seat: Seat, ground: Location, heading: Float): Location? {
        val beside = model.width / 2 + EXIT_CLEARANCE
        val exit = VehicleEntities.place(ground, if (seat.spec.right < 0) -beside else beside, 0.0, seat.spec.forward, heading)
        val feet = exit.block
        return if (feet.isPassable && feet.getRelative(BlockFace.UP).isPassable) exit else null
    }

    /**
     * [seat] に座っている人を降ろして、車の横に立たせる。横が塞がっていれば、座席の真下に立たせる。
     * 座席は立っている人の足元より低いので、ただ降ろすだけだと地面に埋まってしまう。
     */
    fun unseat(seat: Seat, ground: Location, heading: Float) {
        val rider = seat.rider ?: return
        val to = exitLocation(seat, ground, heading)
            ?: VehicleEntities.place(ground, seat.spec.right, 0.0, seat.spec.forward, heading)
        rider.leaveVehicle()
        rider.teleport(to.setDirection(rider.location.direction))
    }

    /** 全員を降ろしてから、座席をワールドから消す。 */
    fun remove(ground: Location, heading: Float) {
        all.forEach { unseat(it, ground, heading) }
        all.forEach { it.carrier.remove() }
    }

    companion object {
        // 降りた人を、車の側面からどれだけ離して立たせるか（ブロック）。
        private const val EXIT_CLEARANCE = 0.6

        /** [model] の車の座席を、底面の中心が [ground]、前が [heading] を向いた車の、それぞれの位置に出す。 */
        fun spawn(model: VehicleModel, ground: Location, heading: Float): Seats = Seats(
            model,
            model.seats.map { spec ->
                val carrier = ground.world.spawn(locationOf(spec, ground, heading), BlockDisplay::class.java) { carrier ->
                    carrier.teleportDuration = VehicleEntities.GLIDE_TICKS
                    carrier.isPersistent = false
                }
                Seat(spec, carrier)
            },
        )

        /** 底面の中心が [ground]、前が [heading] を向いて、右に [lean] 度だけ傾いた車の、座席 [seat] の位置。 */
        fun locationOf(seat: VehicleModel.Seat, ground: Location, heading: Float, lean: Double = 0.0): Location =
            VehicleEntities.place(ground, seat.right, seat.up, seat.forward, heading, lean)
    }
}

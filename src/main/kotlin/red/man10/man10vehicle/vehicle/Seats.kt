package red.man10.man10vehicle.vehicle

import org.bukkit.Location
import org.bukkit.block.BlockFace
import org.bukkit.entity.BlockDisplay
import org.bukkit.entity.Display
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import org.bukkit.util.Transformation
import red.man10.man10vehicle.model.VehicleModel

/** 座席 1 つ。[carrier] は、座った人を乗せる見えないエンティティ。車の最初の座席が運転席。 */
class Seat(val spec: VehicleModel.Seat, val carrier: Display) {
    val rider: Player? get() = carrier.passengers.firstNotNullOfOrNull { it as? Player }

    internal val view = RiderView()

    // 座っている人の代わりに見せている人形。見せていなければ null。
    internal var doll: Doll? = null

    // 前の tick に座っていた人。人形を見せる座席でだけ覚えておく。
    internal var riderBefore: Player? = null
}

/**
 * [model] の車 1 台の、ワールドに出ている座席 [all] と、その乗り降り。
 * 車の位置は持たない。必要なときに、底面の中心 `ground` と、前が向いている方角 `heading` を受け取る。
 */
internal class Seats private constructor(private val model: VehicleModel, val all: List<Seat>) {

    // ウィリーできる車種の運転手から、右クリックを受け取る。
    private val pad = if (model.wheelie == 0.0) null else ClickPad(all.first().carrier)

    val hasRiders: Boolean get() = all.any { it.rider != null }

    /** 座っている人の代わりに見せている人形。 */
    val dolls: List<Doll> get() = all.mapNotNull { it.doll }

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
            .minByOrNull { locationOf(model, it.spec, ground, heading).distanceSquared(from) }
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

    /**
     * 姿勢を決めた座席に人が座っていれば、人形を見せて、頭をその人の視線に合わせる。降りていれば、人形を消す。毎 tick 呼ぶ。
     * 車体 [body] は、前が [heading] を向いて、[tilt] のとおりに傾いている。[pose] は、それを描く transformation を返す。
     * 新しく人形を出したら true を返す。
     */
    fun dress(skins: Skins, body: ItemDisplay, heading: Float, tilt: Tilt, pose: () -> Transformation): Boolean {
        var added = false
        for ((index, seat) in all.withIndex()) {
            if (seat.spec.neck == null) continue
            // 死んだ人は、復活するまで座席に残る。
            val rider = seat.rider?.takeUnless { it.isDead }
            // 座ったばかりの本人には、サーバーは、同じ tick のうちに変わった乗客を知らせない。すぐに人形の頭を座席に乗せると、
            // 本人の画面でだけ、頭が座席に付いてこない。次の tick まで待つ。
            val settled = rider == seat.riderBefore
            seat.riderBefore = rider
            seat.doll?.let { doll ->
                if (doll.rider == rider) {
                    doll.look(heading, tilt)
                    continue
                }
                doll.remove()
                seat.doll = null
            }
            if (rider == null || !settled) continue
            val skin = skins.of(rider) ?: continue
            seat.doll = Doll.spawn(model, index, rider, skin, body, seat.carrier, pose(), heading, tilt)
            added = true
        }
        return added
    }

    /** ウィリーできる車種の運転手の右クリックが、いつでも届くようにしておく。毎 tick 呼ぶ。 */
    fun listen(plugin: Plugin) {
        pad?.follow(driver, plugin)
    }

    /** [seat] から降りた人が立つ場所。座席のある側の、車のすぐ横の地面。そこが塞がっていれば null。 */
    fun exitLocation(seat: Seat, ground: Location, heading: Float): Location? {
        val beside = model.width / 2 + EXIT_CLEARANCE
        val exit = VehicleGeometry.place(ground, if (seat.spec.right < 0) -beside else beside, 0.0, seat.spec.forward, heading)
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
            ?: VehicleGeometry.place(ground, seat.spec.right, 0.0, seat.spec.forward, heading)
        rider.leaveVehicle()
        rider.teleport(to.setDirection(rider.location.direction))
    }

    /** 全員を降ろしてから、座席をワールドから消す。 */
    fun remove(ground: Location, heading: Float) {
        all.forEach { unseat(it, ground, heading) }
        pad?.remove()
        all.forEach {
            it.doll?.remove()
            it.carrier.remove()
        }
    }

    companion object {
        // 降りた人を、車の側面からどれだけ離して立たせるか（ブロック）。
        private const val EXIT_CLEARANCE = 0.6

        /** [model] の車の座席を、底面の中心が [ground]、前が [heading] を向いた車の、それぞれの位置に出す。 */
        fun spawn(model: VehicleModel, ground: Location, heading: Float): Seats = Seats(
            model,
            model.seats.map { spec ->
                val carrier = ground.world.spawn(locationOf(model, spec, ground, heading), BlockDisplay::class.java) { carrier ->
                    carrier.teleportDuration = VehicleEntities.GLIDE_TICKS
                    carrier.isPersistent = false
                }
                Seat(spec, carrier)
            },
        )

        /**
         * 底面の中心が [base]、前が [heading] を向いて、[tilt] のとおりに傾いた [model] の車の、座席 [seat] のエンティティの位置。
         * 人形を見せる座席では、座った人の目が、人形の目の高さに来る位置。
         */
        fun locationOf(model: VehicleModel, seat: VehicleModel.Seat, base: Location, heading: Float, tilt: Tilt = Tilt.UPRIGHT): Location {
            val neck = seat.neck ?: return VehicleGeometry.place(base, seat.right, seat.up, seat.forward, heading, tilt)
            return VehicleGeometry.place(base, neck.right, neck.up, neck.forward, heading, tilt).add(0.0, Doll.neckDrop(model), 0.0)
        }
    }
}

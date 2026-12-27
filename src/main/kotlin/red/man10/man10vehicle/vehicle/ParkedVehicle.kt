package red.man10.man10vehicle.vehicle

import org.bukkit.Location
import org.bukkit.entity.Interaction
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import red.man10.man10vehicle.model.VehicleModel

/**
 * 展示している車 1 台の、ワールドでの表示。走らないので、タイヤは車体のモデルが描く。
 * 数が増えても軽いように、エンティティは車体と当たり判定、窓のある車種ではそれに窓を足しただけにしている。
 * 座席は、だれかが乗っている間だけ出す。運転席からは、ランプとクラクションだけを操作できる。
 * ワールドには保存しない。
 */
internal class ParkedVehicle private constructor(
    override val model: VehicleModel,
    private var look: VehicleModel.Look,
    override var horn: VehicleModel.Horn?,
    private val ground: Location,
    private val heading: Float,
    private val body: ItemDisplay,
    val hitbox: Interaction,
    private val glass: ItemDisplay?,
) : Rideable {

    // だれも乗っていなければ空。
    override var seats: List<Seat> = emptyList()
        private set

    override var honked = 0

    override var headlights = false

    // 車体にいま描いているランプの状態。
    private var braking = false
    private var headlightsShown = false

    // 座席に座らせている途中の人。
    private var seating: Player? = null

    // 点灯したランプの明かりと、だれかが乗ってからの tick 数。
    private val glow = LampGlow()
    private var glowTicks = 0

    /** チャンクの読み込みが解除されたときなど、ワールドから消えていれば false。 */
    val isValid: Boolean get() = body.isValid && hitbox.isValid && glass?.isValid != false

    override val location: Location get() = ground.clone()

    override fun isSeating(player: Player): Boolean = seating == player

    override fun board(player: Player, mayDrive: Boolean): Seat? {
        if (seats.isEmpty()) seats = VehicleEntities.spawnSeats(model, ground, heading)
        val seat = VehicleEntities.nearestSeat(seats, player, ground, heading, mayDrive) ?: return null
        seating = player
        try {
            return if (seat.carrier.addPassenger(player)) seat else null
        } finally {
            seating = null
        }
    }

    override fun exitLocation(seat: Seat): Location? = VehicleEntities.exitLocation(model, seat, ground, heading)

    override fun unseat(seat: Seat) = VehicleEntities.unseat(model, seat, ground, heading)

    /**
     * ランプを、運転席に座っている人の操作に合わせる。毎 tick 呼ぶ。明かりの明るさと、合わせる間隔は [spec] のとおり。
     * 全員が降りていたら、ランプを消して座席を片付け、だれも乗る前の展示に戻す。
     */
    fun tick(spec: LampGlowSpec) {
        if (seats.isEmpty()) return
        if (seats.none { it.rider != null }) {
            removeSeats()
            headlights = false
            light(braking = false)
            return
        }
        light(braking = seats.first().rider?.currentInput?.isJump == true)
        if (glowTicks++ % spec.updateTicks == 0) {
            VehicleEntities.showGlow(glow, body.trackedBy, model, ground, heading, braking, headlights, spec)
        }
    }

    /** ランプの状態を車体に反映する。前回と同じなら何も送らない。 */
    private fun light(braking: Boolean) {
        if (braking == this.braking && headlights == headlightsShown) return
        this.braking = braking
        headlightsShown = headlights
        body.setItemStack(VehicleEntities.parkedBody(look, braking, headlights))
    }

    private fun removeSeats() {
        glow.clear()
        glowTicks = 0
        seats.forEach { it.carrier.remove() }
        seats = emptyList()
    }

    /** 見た目を [look] に、クラクションの音を [horn] に変える。点いているランプは点いたままにする。 */
    fun restyle(look: VehicleModel.Look, horn: VehicleModel.Horn?) {
        this.look = look
        this.horn = horn
        body.setItemStack(VehicleEntities.parkedBody(look, braking, headlightsShown))
        glass?.setItemStack(look.glass)
    }

    /** 全員を降ろしてから、車をワールドから消す。 */
    fun remove() {
        seats.forEach(::unseat)
        removeSeats()
        glass?.remove()
        hitbox.remove()
        body.remove()
    }

    companion object {
        /** [model] の車を、見た目 [look]、クラクション [horn] で [ground] に置く。前は [heading] を向く。 */
        fun spawn(model: VehicleModel, look: VehicleModel.Look, horn: VehicleModel.Horn?, ground: Location, heading: Float): ParkedVehicle {
            val body = VehicleEntities.spawnBody(model, VehicleEntities.parkedBody(look, braking = false, headlights = false), ground, heading)
            val hitbox = VehicleEntities.spawnHitbox(model, body)
            val glass = look.glass?.let { VehicleEntities.spawnGlass(model, body, it, heading) }
            return ParkedVehicle(model, look, horn, ground, heading, body, hitbox, glass)
        }
    }
}

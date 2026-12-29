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

    // 出している座席。だれも乗っていなければ null。
    private var cabin: Seats? = null

    override val seats: List<Seat> get() = cabin?.all.orEmpty()

    override var honked = 0

    override var headlights = false

    // 車体にいま描いているランプの状態。
    private var braking = false
    private var headlightsShown = false

    private val signal = LampSignal()

    // 点灯したランプの明かりと、だれかが乗ってからの tick 数。
    private val glow = LampGlow()
    private var glowTicks = 0

    /** チャンクの読み込みが解除されたときなど、ワールドから消えていれば false。 */
    val isValid: Boolean get() = body.isValid && hitbox.isValid && glass?.isValid != false

    override val location: Location get() = ground.clone()

    override fun isSeating(player: Player): Boolean = cabin?.seating == player

    override fun board(player: Player, mayDrive: Boolean): Seat? {
        val cabin = cabin ?: Seats.spawn(model, ground, heading).also { cabin = it }
        return cabin.nearest(player, mayDrive, ground, heading)?.takeIf { cabin.sit(player, it) }
    }

    override fun exitLocation(seat: Seat): Location? = cabin?.exitLocation(seat, ground, heading)

    override fun unseat(seat: Seat) {
        cabin?.unseat(seat, ground, heading)
    }

    /**
     * ランプを、運転席に座っている人の操作に合わせる。毎 tick 呼ぶ。明かりの明るさと、合わせる間隔は [spec] のとおり。
     * 全員が降りていたら、ランプを消して座席を片付け、だれも乗る前の展示に戻す。
     */
    fun tick(spec: LampGlowSpec) {
        if (cabin?.hasRiders == false) {
            removeSeats()
            headlights = false
        }
        val signaling = signal.isActive
        light(braking = cabin?.driver?.currentInput?.isJump == true, headlights = signal.tick(headlights))
        if (cabin == null && !signaling) return
        if (glowTicks++ % spec.updateTicks == 0 || signaling) {
            glow.show(body.trackedBy, model, ground, heading, braking, headlightsShown, spec)
        }
    }

    /** 姿勢を決めた座席に座っている人の代わりに、[skins] のスキンを写した人形を見せる。毎 tick 呼ぶ。 */
    fun dress(skins: Skins) {
        cabin?.dress(skins, body, heading, Tilt.UPRIGHT) { VehicleGeometry.bodyTransformation(model, heading) }
    }

    /** 合図として、ヘッドライトを [times] 回光らせる。 */
    fun signal(times: Int) = signal.start(times)

    /** ランプの状態を車体に反映する。前回と同じなら何も送らない。 */
    private fun light(braking: Boolean, headlights: Boolean) {
        if (braking == this.braking && headlights == headlightsShown) return
        this.braking = braking
        headlightsShown = headlights
        body.setItemStack(VehicleEntities.parkedBody(look, braking, headlights))
    }

    /** 全員を降ろしてから、座席と明かりを片付ける。 */
    private fun removeSeats() {
        glow.clear()
        glowTicks = 0
        cabin?.remove(ground, heading)
        cabin = null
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

package red.man10.man10vehicle.vehicle

import org.bukkit.Location
import org.bukkit.World
import org.bukkit.entity.Entity
import org.bukkit.entity.Interaction
import org.bukkit.entity.Player
import red.man10.man10vehicle.model.VehicleModel
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * 乗るためにワールドに出した車 1 台。
 * 運転手（いなければ自動運転）の入力を毎 tick 読んで車を進め、何かにぶつかったらそれを知らせる。
 * ワールド上の見た目は [VehicleEntities]、地形との当たり判定は [Footprint] が受け持つ。
 */
class Vehicle private constructor(
    val model: VehicleModel,
    private val entities: VehicleEntities,
    /** 走行性能。車を出している間にも、強化で変わることがある。 */
    var performance: Performance,
    heading: Float,
) {
    /**
     * 1 tick 分の操作。[throttle] と [steer] は -1・0・1 のどれかで、後退と左がマイナス。
     * [boost] は、アクセルに加えてニトロを使うかどうか。
     */
    class Controls(val throttle: Int, val steer: Int, val brake: Boolean, val boost: Boolean = false)

    /**
     * 1 tick の間に車がぶつかったもの。[speed] は行く手の何かに当たったときの速さ（最高速度に対する割合）、
     * [fall] は着地するまでに落ちた高さ（ブロック）。当たっていない・落ちていないほうは 0。
     */
    class Impact(val speed: Double, val fall: Double)

    private val footprint = Footprint(model)
    private val tank = NitroTank()

    // 底面の中心の位置と、車の前が向いている方角（ワールドの yaw）。
    private var x = entities.location.x
    private var y = entities.location.y
    private var z = entities.location.z
    private var heading = heading

    private var speed = 0.0
    private var fallSpeed = 0.0

    // 最後に地面を離れたときの底面の高さ。地面に乗っている間は NaN。
    private var fellFrom = Double.NaN

    private var braking = false

    /** 動けない車は、アクセルに反応しない。ハンドルとブレーキは効き、惰性で止まるまでは進む。 */
    var immobile = false

    /** 運転席にだれもいない間、車を動かす操作。null なら、惰性で止まる。 */
    var autopilot: Controls? = null

    /** クラクションの音。ゲームかリソースパックにある音の名前。クラクションのない車は null。 */
    var horn: String? = null

    /** ヘッドライトが点いているかどうか。運転手が切り替える。 */
    var headlights = false
        set(value) {
            field = value
            entities.light(braking, value, tank.burning)
        }

    /** ニトロを噴射しているかどうか。 */
    val boosting: Boolean get() = tank.burning

    /** ニトロのタンクの残量（0〜1）。ニトロの付いていない車は null。 */
    val nitro: Double? get() = if (performance.hasNitro) tank.level else null

    val hitbox: Interaction get() = entities.hitbox

    val seats: List<Seat> get() = entities.seats

    val isValid: Boolean get() = entities.isValid

    /** 底面の中心の位置。車が乗っている地面の高さにある。 */
    val location: Location get() = entities.location

    val hasRiders: Boolean get() = entities.hasRiders

    /**
     * プレイヤーから見える車の後端の中央。高さは排気口のあたり。
     * クライアントは車を滑らかに追従させて描くので、その時間に車が進む分だけ、実際の位置より後ろに見えている。
     */
    val tail: Location
        get() = entities.point(0.0, model.height * EXHAUST_HEIGHT, -model.length / 2 - speed * VehicleEntities.GLIDE_TICKS)

    /** 車の速度（ブロック/tick）。後退中はマイナス。 */
    val velocity: Double get() = speed

    fun seatOn(carrier: Entity): Seat? = entities.seatOn(carrier)

    /**
     * [player] を、空いている座席のうち一番近いものに座らせて、その座席を返す。座れる席がなければ null。
     * [mayDrive] でなければ、運転席には座らせない。
     */
    fun board(player: Player, mayDrive: Boolean): Seat? = entities.board(player, mayDrive)

    /** [seat] から降りた人が立つ場所（車のすぐ横の地面）。そこが塞がっていれば null。 */
    fun exitLocation(seat: Seat): Location? = entities.exitLocation(seat)

    /** [seat] に座っている人を降ろして、車の横に立たせる。 */
    fun unseat(seat: Seat) = entities.unseat(seat)

    /** 見た目を [look] に変える。点いているランプは点いたままにする。 */
    fun restyle(look: VehicleModel.Look) = entities.restyle(look)

    /** 全員を降ろしてから、車をワールドから消す。 */
    fun remove() = entities.remove()

    /**
     * 運転手（いなければ自動運転）の操作で、車を 1 tick 進める。どちらもなければ、惰性で止まるまで進む。
     * 途中で何かにぶつかったらそれを返し、何もなければ null を返す。
     */
    fun tick(): Impact? {
        if (!entities.isValid) return null
        val controls = driverControls() ?: autopilot
        if (controls == null && speed == 0.0 && fallSpeed == 0.0) {
            // だれも操作していない車が止まっている。位置は変わらないので、見た目だけを落ち着かせる。
            braking = false
            tank.tick(wanted = false)
            // 位置は同じでも呼んでおく。走っている間に置いていかれた空席が、ここで正しい位置に戻る。
            entities.moveTo(x, y, z, heading)
            entities.light(braking, headlights, tank.burning)
            // ハンドルを離すと前輪はまっすぐに戻る。タイヤを、止まった位置で描いておく。
            entities.animate(speed, steer = 0, now = true)
            return null
        }
        // 「止まろうとしている」のは、ブレーキをかけているときと、進行方向と逆に入力しているとき。
        braking = controls != null && (controls.brake || controls.throttle * speed < 0)
        val throttle = if (controls == null || immobile) 0 else controls.throttle
        val steer = controls?.steer ?: 0
        tank.tick(wanted = controls?.boost == true && throttle > 0 && !controls.brake && performance.hasNitro)
        val carried = speed
        speed = performance.speedAfter(speed, throttle, brake = controls?.brake == true, boosting = tank.burning)

        val world = entities.world
        val previousHeading = heading
        turn(steer)
        val hit = advance(world, carried, previousHeading)
        val fall = settle(world)

        entities.moveTo(x, y, z, heading)
        entities.light(braking, headlights, tank.burning)
        entities.animate(speed, steer, now = false)
        return if (hit > 0.0 || fall > 0.0) Impact(hit, fall) else null
    }

    /** 運転席に座っている人が、いま押しているキー。運転席にだれもいなければ null。 */
    private fun driverControls(): Controls? {
        val input = entities.driver?.currentInput ?: return null
        return Controls(axis(input.isForward, input.isBackward), axis(input.isRight, input.isLeft), input.isJump, input.isSprint)
    }

    private fun axis(positive: Boolean, negative: Boolean): Int = (if (positive) 1 else 0) - (if (negative) 1 else 0)

    /**
     * ハンドルを [steer] の向きに切って、車の向きを変える。
     * 曲がる角度は速度に比例する。止まったままでは回れず、後退中は逆に曲がる。本物の車と同じ。
     * ニトロで最高速度を超えていても、それ以上は速く曲がらない。その分、曲がる円は大きくなる。
     */
    private fun turn(steer: Int) {
        if (steer == 0 || speed == 0.0) return
        val turn = steer * performance.turnRate * min(speed / performance.maxSpeed, 1.0)
        heading = Location.normalizeYaw(heading + turn.toFloat())
    }

    /**
     * いまの向きへ、いまの速度の分だけ水平に進める。行く手を塞がれたら、その手前で止める。
     * [carried] はこの tick に入る前の速度、[previousHeading] は曲がる前の向き。
     * ぶつかった速さ（最高速度に対する割合）を返す。ぶつからなければ 0。
     */
    private fun advance(world: World, carried: Double, previousHeading: Float): Double {
        if (speed == 0.0) return 0.0
        val fromX = x
        val fromZ = z
        // 速い車は、短い歩幅に分けて進める。一度に進むと、歩幅より薄い壁を飛び越えてしまう。
        val steps = ceil(abs(speed) / MAX_STRIDE).toInt()
        val radians = Math.toRadians(heading.toDouble())
        val strideX = -sin(radians) * speed / steps
        val strideZ = cos(radians) * speed / steps
        repeat(steps) {
            val ground = footprint.ground(world, x + strideX, y, z + strideZ, heading, 0.0)
            if (ground == null) {
                // ぶつかった強さは、実際に出ていた速さで測る。この tick に入る前の速度か、その後ブレーキで落ちた速度の小さいほう。
                // この tick で加速した分は、まだその速さで走っていない。それも数えると、壁に押し付けられた車が、
                // 加速の強さしだいで毎 tick「衝突」してしまう。
                val hit = min(abs(carried), abs(speed)) / performance.maxSpeed
                // 塞いでいるものに、できるだけ近づけておく。次にアクセルを踏んだとき、また同じものにぶつからないように。
                var part = 0.5
                while (abs(speed) / steps * part >= CONTACT_GAP) {
                    val closer = footprint.ground(world, x + strideX * part, y, z + strideZ * part, heading, 0.0)
                    if (closer != null) {
                        x += strideX * part
                        z += strideZ * part
                        if (!closer.isNaN()) y = closer
                    }
                    part /= 2
                }
                speed = 0.0
                // 少しも進めなかったなら、向きも変えない。その場で回ることになってしまうため。
                if (x == fromX && z == fromZ) heading = previousHeading
                return hit
            }
            x += strideX
            z += strideZ
            if (!ground.isNaN()) y = ground
        }
        return 0.0
    }

    /**
     * いまいる場所で、車を地面に乗せる。足元に地面がなければ落ち続ける。
     * この tick で着地したなら、落ちた高さ（ブロック）を返す。それ以外は 0。
     */
    private fun settle(world: World): Double {
        val drop = fallSpeed + GRAVITY
        val ground = footprint.ground(world, x, y, z, heading, drop)
        if (ground != null && ground.isNaN()) {
            if (fellFrom.isNaN()) fellFrom = y
            fallSpeed = drop
            y = max(y - drop, world.minHeight.toDouble())
            return 0.0
        }
        fallSpeed = 0.0
        if (ground != null) y = ground
        if (fellFrom.isNaN()) return 0.0
        val fall = fellFrom - y
        fellFrom = Double.NaN
        return fall
    }

    companion object {
        // 落下の加速度（ブロック/tick²）。
        private const val GRAVITY = 0.08

        // 行く手を調べ直すまでに進む距離の上限（ブロック）。
        private const val MAX_STRIDE = 0.4

        // 何かに塞がれて止まるとき、これより近くまでは寄せない距離（ブロック）。
        private const val CONTACT_GAP = 0.03

        // 排気口の高さ。車の高さに対する割合。
        private const val EXHAUST_HEIGHT = 0.25

        /** [model] の車を、中心を [ground]、前を [heading] に向けて置く空きがあるかどうか。 */
        fun fits(model: VehicleModel, ground: Location, heading: Float): Boolean = Footprint(model).fits(ground, heading)

        /**
         * [model] の車を、見た目 [look]、走行性能 [performance] で [ground] に出す。前は [heading] を向く。
         * タイヤを別表示にする車種は、走っている間、車体とタイヤを [wheelTicks] tick ごとに描き直す。
         */
        fun spawn(
            model: VehicleModel,
            look: VehicleModel.Look,
            performance: Performance,
            ground: Location,
            heading: Float,
            wheelTicks: Int,
        ): Vehicle = Vehicle(model, VehicleEntities.spawn(model, look, ground, heading, wheelTicks), performance, heading)
    }
}

package red.man10.man10vehicle.vehicle

import org.bukkit.Fluid
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.entity.Interaction
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import red.man10.man10vehicle.model.VehicleModel
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin

/**
 * 乗るためにワールドに出した車 1 台。
 * 運転手（いなければ自動運転）の入力を毎 tick 読んで車を進め、何かにぶつかったらそれを知らせる。
 * ワールド上の見た目は [VehicleEntities]、地形との当たり判定は [Footprint] が受け持つ。
 */
class Vehicle private constructor(
    override val model: VehicleModel,
    private val entities: VehicleEntities,
    /** 走行性能。車を出している間にも、強化で変わることがある。 */
    var performance: Performance,
    heading: Float,
    // サーキットモードのワールドを走っているかどうか。
    private val circuit: Boolean,
) : Rideable {
    /** 1 tick 分の操作。[throttle] と [steer] は -1・0・1 のどれかで、後退と左がマイナス。 */
    class Controls(val throttle: Int, val steer: Int, val brake: Boolean)

    /** 車が沈む液体。 */
    enum class Liquid { WATER, LAVA }

    /**
     * 1 tick の間に車がぶつかったもの。[speed] は行く手の何かに当たったときの速さ（ふだんの最高速度に対する割合。
     * サーキットモードでは 1 を超える）、[fall] は着地するまでに落ちた高さ（ブロック）。当たっていない・落ちていないほうは 0。
     * [vehicle] は、行く手を塞いだのがほかの車だったかどうか。[struck] は、その車が走れる車なら、その車
     * （展示している車に塞がれたときは null）。
     * [force] は当たった強さで、[speed] から、[struck] が同じ向きへ逃げていた分の速さを引いたもの。
     */
    class Impact(val speed: Double, val fall: Double, val vehicle: Boolean, val struck: Vehicle?, val force: Double)

    private val footprint = Footprint(model)

    // 底面の中心の位置と、車の前が向いている方角（ワールドの yaw）。
    private var x = entities.location.x
    private var y = entities.location.y
    private var z = entities.location.z
    var heading = heading
        private set

    private var speed = 0.0
    private var fallSpeed = 0.0

    // 最後に地面を離れたときの底面の高さ。地面に乗っている間は NaN。
    private var fellFrom = Double.NaN

    private var braking = false

    private val signal = LampSignal()

    // ハンドルの切れ具合。-1（左いっぱい）から 1（右いっぱい）で、0 がまっすぐ。
    private var steering = 0.0

    private var tilt = Tilt.UPRIGHT

    /** ウィリーしている（前輪を上げて走っている）かどうか。変わるのは見た目だけで、走りも当たり判定も変わらない。 */
    var wheelie = false
        private set

    // この tick に行く手を塞いだのが、ほかの車だったかどうかと、それが走れる車なら、その車。
    private var struckVehicle = false
    private var struck: Vehicle? = null

    // この tick に何かに当たった強さ（[Impact.force]）。
    private var force = 0.0

    // この tick の前進で、最後に進んだ先の地面が、進む前と同じ高さにあったかどうか。
    private var onLevelGround = false

    /**
     * この車の近くにある、ほかの車の範囲を調べる手段。走っている間、行く手を塞ぐ車がないかを確かめるのに使う。
     * 決めていなければ、ほかの車とはぶつからない。
     */
    internal var obstacles: (Vehicle) -> List<Outline> = { emptyList() }

    /** 車で入れない場所の境界。決めていなければ、どこへでも進める。 */
    internal var border: AreaBorder? = null

    /** 直前の tick に、車で入れない場所の手前で止められたかどうか。 */
    var turnedAway = false
        private set

    // だれも操作しないまま止まっている tick 数。足元の地面を確かめる間隔を数える。
    private var idleTicks = 0

    /** 出してから走った水平方向の距離（ブロック）。後退も数える。 */
    var drivenDistance = 0.0
        private set

    /** 動けない車は、アクセルに反応しない。ハンドルとブレーキは効き、惰性で止まるまでは進む。 */
    var immobile = false

    /** true の間、車はその場に止まったままになる。落ちるのは止めない。 */
    var isFrozen = false

    /** 運転席にだれもいない間、車を動かす操作。null なら、惰性で止まる。 */
    var autopilot: Controls? = null

    override var horn: VehicleModel.Horn? = null

    override var honked = 0

    override var headlights = false
        set(value) {
            field = value
            entities.light(braking, value)
        }

    val hitbox: Interaction get() = entities.hitbox

    override val seats: List<Seat> get() = entities.seats.all

    val isValid: Boolean get() = entities.isValid

    override val location: Location get() = entities.location

    /**
     * 底面の中心から上に [up]、前に [forward] ブロックの所が、いまプレイヤーの画面で見えている位置。
     * 画面の車は、[VehicleEntities.GLIDE_TICKS] tick かけて追いつく分だけ、本当の位置より後ろに見えている。
     */
    internal fun seenAt(up: Double, forward: Double): Location {
        val base = VehicleGeometry.base(model, entities.drawn, heading, tilt)
        val seen = VehicleGeometry.place(base, 0.0, 0.0, -speed * VehicleEntities.GLIDE_TICKS, heading)
        return VehicleGeometry.place(seen, 0.0, up, forward, heading, tilt)
    }

    /** 車がいま占めている範囲。 */
    internal fun outline(): Outline = Outline(entities.world, x, z, heading, model, y, this)

    /** 底面の中心が、([x], [z]) から水平に [range] ブロック以内にあるかどうか。 */
    internal fun isWithin(world: World, x: Double, z: Double, range: Double): Boolean {
        val dx = this.x - x
        val dz = this.z - z
        return world == entities.world && dx * dx + dz * dz < range * range
    }

    /** 車がいま、深さ [depth] ブロック以上の水か溶岩に浸かっていれば、その液体。数え方は [sunkAt] のとおり。 */
    fun sunkIn(depth: Double): Liquid? = sunkAt(entities.world, x, y, z, depth)

    /** 地面の上で止まっているかどうか。 */
    val isStopped: Boolean get() = speed == 0.0 && fallSpeed == 0.0

    val hasRiders: Boolean get() = entities.seats.hasRiders

    /** 車の速度（ブロック/tick）。後退中はマイナス。 */
    val velocity: Double get() = speed

    override fun isSeating(player: Player): Boolean = entities.seats.seating == player

    override fun board(player: Player, mayDrive: Boolean): Seat? = entities.board(player, mayDrive)

    /** [player] を運転席に座らせる。ほかの人が座っているか、ほかのプラグインに止められたら false。 */
    fun seatDriver(player: Player): Boolean = entities.seatDriver(player)

    override fun exitLocation(seat: Seat): Location? = entities.seats.exitLocation(seat, location, heading)

    override fun unseat(seat: Seat) = entities.seats.unseat(seat, location, heading)

    /** 見た目を [look] に変える。点いているランプは点いたままにする。 */
    fun restyle(look: VehicleModel.Look) = entities.restyle(look)

    /** 点灯しているランプの明かりを、車のいまの位置に合わせる。明るさと、合わせる間隔は [spec] のとおり。 */
    fun glow(spec: LampGlowSpec) = entities.glow(spec, now = signal.isActive)

    /** 姿勢を決めた座席に座っている人の代わりに、[skins] のスキンを写した人形を見せる。毎 tick 呼ぶ。 */
    internal fun dress(skins: Skins) = entities.dress(skins)

    /** ウィリーできる車種の運転手の右クリックが、いつでも届くようにしておく。毎 tick 呼ぶ。 */
    internal fun listen(plugin: Plugin) = entities.seats.listen(plugin)

    /** ウィリーを始めるか、やめる。いまの走り方では始められないとき（[canWheelie]）は、何もせず false を返す。 */
    fun toggleWheelie(): Boolean {
        if (!wheelie && !canWheelie()) return false
        wheelie = !wheelie
        return true
    }

    /** ウィリーを続けられるかどうか。運転手がいて、ブレーキをかけずに、ある程度の速さで前に走っている間だけ。 */
    private fun canWheelie(): Boolean =
        model.wheelie != 0.0 && !braking && speed >= performance.maxSpeed * MIN_WHEELIE_SPEED && entities.seats.driver != null

    /** 合図として、ヘッドライトを [times] 回光らせる。 */
    fun signal(times: Int) = signal.start(times)

    /** 全員を降ろしてから、車をワールドから消す。 */
    fun remove() = entities.remove()

    /** 乗っている人ごと、底面の中心が同じワールドの [ground]、前が [heading] を向くように動かして、止める。途中のものには当たらない。 */
    fun moveTo(ground: Location, heading: Float) {
        val turned = Location.normalizeYaw(heading - this.heading)
        x = ground.x
        y = ground.y
        z = ground.z
        this.heading = Location.normalizeYaw(heading)
        speed = 0.0
        fallSpeed = 0.0
        fellFrom = Double.NaN
        steering = 0.0
        wheelie = false
        tilt = Tilt.UPRIGHT
        entities.level(y)
        // 1 回目は、曲がっている途中とみなされて、部品が先の向きに置かれる。同じ位置でもう一度呼ぶと、いまの向きに揃う。
        repeat(2) { entities.moveTo(x, y, z, this.heading, tilt) }
        if (turned != 0f) entities.turnRiders(turned)
        entities.animate(speed, steering, emptySequence(), now = true)
    }

    /**
     * 運転手（いなければ自動運転）の操作で、車を 1 tick 進める。どちらもなければ、惰性で止まるまで進む。
     * [turnView] なら、車が曲がった分だけ、乗っている人の視線も回す。
     * ハンドルは、[steeringTicks] tick かけて、まっすぐからいっぱいまで切れる。
     * 途中で何かにぶつかったらそれを返し、何もなければ null を返す。
     */
    fun tick(turnView: Boolean, steeringTicks: Int): Impact? {
        turnedAway = false
        if (!entities.isValid) return null
        val lit = signal.tick(headlights)
        val controls = driverControls() ?: autopilot
        steering = steered(steering, controls?.steer ?: 0, steeringTicks)
        if (controls == null && speed == 0.0 && fallSpeed == 0.0) {
            // だれも操作していない車が止まっている。位置は変わらないので、見た目だけを落ち着かせる。
            braking = false
            // 足元の地面は、後からなくなることがある（ブロックを壊された、空中に出された）。ときどき確かめて、
            // なくなっていれば落とし始める。落ち始めた車は、次の tick から、着地するまで毎 tick 進める。
            if (idleTicks++ % GROUND_CHECK_TICKS == 0) settle(entities.world)
            tilt()
            // 位置は同じでも呼んでおく。走っている間に置いていかれた空席が、ここで正しい位置に戻る。
            entities.moveTo(x, y, z, heading, tilt)
            entities.light(braking, lit)
            // ハンドルを離すと前輪はまっすぐに戻る。タイヤを、止まった位置で描いておく。
            entities.animate(speed, steering, emptySequence(), now = true)
            return null
        }
        idleTicks = 0
        // 「止まろうとしている」のは、ブレーキをかけているときと、進行方向と逆に入力しているとき。
        braking = controls != null && (controls.brake || controls.throttle * speed < 0)
        val carried = speed
        speed = accelerated(speed, controls)

        val world = entities.world
        val previousHeading = heading
        turn()
        val fromX = x
        val fromZ = z
        val hit = advance(world, carried, previousHeading)
        drivenDistance += hypot(x - fromX, z - fromZ)
        // 平らな所を走っている間は、前進の最後に調べた地面が、そのまま足元の地面になる。同じ場所をもう一度調べても
        // 結果は変わらないので、省く。段差を上り下りしたとき、何かに塞がれたとき、落ちている間は、今までどおり調べる。
        val fall = if (onLevelGround && fallSpeed == 0.0 && fellFrom.isNaN()) 0.0 else settle(world)

        tilt()
        entities.moveTo(x, y, z, heading, tilt)
        if (turnView && heading != previousHeading) entities.turnRiders(Location.normalizeYaw(heading - previousHeading))
        entities.light(braking, lit)
        entities.animate(speed, steering, turnsAhead(controls, steeringTicks), now = false)
        return if (hit > 0.0 || fall > 0.0) Impact(hit, fall, struckVehicle, struck, force) else null
    }

    /** 運転席に座っている人が、いま押しているキー。運転席にだれもいなければ null。 */
    private fun driverControls(): Controls? {
        val input = entities.seats.driver?.currentInput ?: return null
        return Controls(axis(input.isForward, input.isBackward), axis(input.isRight, input.isLeft), input.isJump)
    }

    private fun axis(positive: Boolean, negative: Boolean): Int = (if (positive) 1 else 0) - (if (negative) 1 else 0)

    /**
     * ハンドルを、[from] から、押されているキー [toward]（-1・0・1）の向きへ、1 tick 分だけ切ったときの切れ具合。
     * [ticks] tick 押し続けると、まっすぐからいっぱいまで切れる。軽く押せば少しだけ切れるので、細かい向きの調整ができる。
     * キーを離したときと、逆に切り返すときは、[STEERING_RETURN] 倍の速さで戻す。戻りが遅いと、曲がり終わっても曲がり続けてしまう。
     */
    private fun steered(from: Double, toward: Int, ticks: Int): Double {
        val step = 1.0 / ticks
        val returning = toward == 0 || from * toward < 0
        val reach = if (returning) step * STEERING_RETURN else step
        return from + (toward - from).coerceIn(-reach, reach)
    }

    /**
     * このまま [controls] の操作を続けて、何にもぶつからずに走ったときに、次の tick から 1 tick ごとに曲がる角度（度）。
     * どこまでも続く。
     */
    internal fun turnsAhead(controls: Controls?, steeringTicks: Int): Sequence<Float> = sequence {
        var steering = this@Vehicle.steering
        var speed = this@Vehicle.speed
        while (true) {
            steering = steered(steering, controls?.steer ?: 0, steeringTicks)
            speed = accelerated(speed, controls)
            yield(performance.turnAt(speed, steering).toFloat())
        }
    }

    /** [controls] の操作をしているとき、速度 [speed] の車の、1 tick 後の速度。動けない車は、アクセルが利かない。 */
    private fun accelerated(speed: Double, controls: Controls?): Double {
        if (isFrozen) return 0.0
        return performance.speedAfter(speed, if (controls == null || immobile) 0 else controls.throttle, brake = controls?.brake == true)
    }

    /**
     * ハンドルの切れ具合に合わせて、車の向きを変える。前輪は切った分だけ向きを変えるが、速いほど車は外へふくらむ。
     */
    private fun turn() {
        if (steering == 0.0 || speed == 0.0) return
        heading = Location.normalizeYaw(heading + performance.turnAt(speed, steering).toFloat())
    }

    /** 車体の傾きを 1 tick 分だけ進める。ウィリーを続けられなくなっていたら、やめて前輪を下ろす。 */
    private fun tilt() {
        if (!model.tilts) return
        if (!canWheelie()) wheelie = false
        val lift = if (wheelie) eased(tilt.lift, model.wheelie, RISE_EASING, MAX_RISE_STEP) else eased(tilt.lift, 0.0, DROP_EASING, MAX_DROP_STEP)
        tilt = Tilt(leaned(), lift)
    }

    /**
     * 傾く車種の車体を、曲がっている内側へ 1 tick 分だけ傾けた角度。ハンドルを切るほど、速いほど深く傾き、
     * 最高速度の [FULL_LEAN_SPEED] 倍より速ければ、車種の上限まで傾く。止まっている間と後退中は、まっすぐに立てる。
     */
    private fun leaned(): Double {
        val wanted = model.lean * steering * (speed / (performance.maxSpeed * FULL_LEAN_SPEED)).coerceIn(0.0, 1.0)
        return eased(tilt.lean, wanted, LEAN_EASING, MAX_LEAN_STEP)
    }

    /** 角度 [from] を [to] へ 1 tick 分だけ近づける。残りの [easing] 倍だけ、最大でも [step] 度だけ動かす。 */
    private fun eased(from: Double, to: Double, easing: Double, step: Double): Double {
        val rest = to - from
        // 少しずつ近づけるだけだと、いつまでも傾きが変わり続ける。ほぼ合ったら、そこで止める。
        return if (abs(rest) < TILT_SETTLED) to else from + (rest * easing).coerceIn(-step, step)
    }

    /**
     * いまの向きへ、いまの速度の分だけ水平に進める。行く手を塞がれたら、その手前で止める。
     * [carried] はこの tick に入る前の速度、[previousHeading] は曲がる前の向き。
     * ぶつかった速さ（ふだんの最高速度に対する割合）を返す。ぶつからなければ 0。
     */
    private fun advance(world: World, carried: Double, previousHeading: Float): Double {
        struckVehicle = false
        struck = null
        force = 0.0
        onLevelGround = false
        if (speed == 0.0) return 0.0
        val fromX = x
        val fromZ = z
        // 近くにほかの車がいるときだけ、車同士の重なりを調べる。
        val others = obstacles(this)
        val border = border
        var place = border?.let { AreaBorder.Pose(x, y, z, previousHeading) }
        // 車がいまいる位置と向き。曲がった先の向きは、少しでも進めるまでは決まらない。
        var here = Footprint.Place(x, z, previousHeading)
        var pose = if (others.isEmpty()) null else Outline(world, x, z, previousHeading, model, y)

        /**
         * 底面の中心を ([toX], [toZ]) に進めると重なる、ほかの車の範囲。重ならなければ null。
         * すでに重なっている車からは、離れていく動きだけを通す。そうしないと、重なった車が二度と動けなくなる。
         */
        fun blocker(toX: Double, toZ: Double): Outline? {
            val now = pose ?: return null
            val next = Outline(world, toX, toZ, heading, model, y)
            return others.firstOrNull { it.overlaps(next) && !(it.overlaps(now) && next.distanceSquared(it) > now.distanceSquared(it)) }
        }

        /** 底面の中心を ([toX], [toZ]) に進めたときの地面の高さ。ほかの車や地形に塞がれて進めなければ null。 */
        fun groundAt(toX: Double, toZ: Double): Double? =
            if (blocker(toX, toZ) != null) null else footprint.ground(world, toX, y, toZ, heading, 0.0, here)

        /** 底面の中心を ([toX], [toZ])、地面の高さ [ground] に進めると、車で入れない場所に踏み込むか。 */
        fun leavesArea(toX: Double, toZ: Double, ground: Double): Boolean {
            val now = place ?: return false
            val height = if (ground.isNaN()) y else ground
            return border?.crosses(world, now, AreaBorder.Pose(toX, height, toZ, heading)) == true
        }

        // 速い車は、短い歩幅に分けて進める。一度に進むと、歩幅より薄い壁を飛び越えてしまう。
        val steps = ceil(abs(speed) / MAX_STRIDE).toInt()
        val radians = Math.toRadians(heading.toDouble())
        val strideX = -sin(radians) * speed / steps
        val strideZ = cos(radians) * speed / steps
        repeat(steps) {
            val ground = groundAt(x + strideX, z + strideZ)
            val away = ground != null && leavesArea(x + strideX, z + strideZ, ground)
            if (ground == null || away) {
                onLevelGround = false
                turnedAway = away
                val blocking = blocker(x + strideX, z + strideZ)
                struckVehicle = blocking != null
                struck = blocking?.vehicle
                // ぶつかった強さは、実際に出ていた速さで測る。この tick に入る前の速度か、その後ブレーキで落ちた速度の小さいほう。
                // この tick で加速した分は、まだその速さで走っていない。それも数えると、壁に押し付けられた車が、
                // 加速の強さしだいで毎 tick「衝突」してしまう。
                val blow = min(abs(carried), abs(speed))
                val hit = blow / performance.maxSpeed
                // 前を走る車に追いついて当たっただけなら、速さの差の分しか強く当たらない。
                val fleeing = struck?.let { it.speed * cos(Math.toRadians((it.heading - heading).toDouble())) * sign(speed) } ?: 0.0
                force = (blow - fleeing.coerceIn(0.0, blow)) / performance.maxSpeed
                // 塞いでいるものに、できるだけ近づけておく。次にアクセルを踏んだとき、また同じものにぶつからないように。
                var part = 0.5
                while (abs(speed) / steps * part >= CONTACT_GAP) {
                    val closer = groundAt(x + strideX * part, z + strideZ * part)
                    if (closer != null && !leavesArea(x + strideX * part, z + strideZ * part, closer)) {
                        x += strideX * part
                        z += strideZ * part
                        if (!closer.isNaN()) y = closer
                        here = Footprint.Place(x, z, heading)
                        if (place != null) place = AreaBorder.Pose(x, y, z, heading)
                    }
                    part /= 2
                }
                speed = 0.0
                // 少しも進めなかったなら、向きも変えない。その場で回ることになってしまうため。
                if (x == fromX && z == fromZ) heading = previousHeading
                // 境界は壁ではないので、ぶつかったことにはしない。
                return if (away) 0.0 else hit
            }
            x += strideX
            z += strideZ
            onLevelGround = ground == y
            if (!ground.isNaN()) y = ground
            here = Footprint.Place(x, z, heading)
            if (pose != null) pose = Outline(world, x, z, heading, model, y)
            if (place != null) place = AreaBorder.Pose(x, y, z, heading)
        }
        return 0.0
    }

    /**
     * いまいる場所で、車を地面に乗せる。足元に地面がなければ落ち続ける。
     * この tick で着地したなら、落ちた高さ（ブロック）を返す。それ以外は 0。
     *
     * 速い車は、下り坂で 1 tick に進む間に、地面が大きく下がる。サーキットモードでは、[clingDepth] までなら落とさずに、
     * そのまま地面に沿わせる。そうしないと、坂を下りている間じゅう、飛び出しては着地することをくり返す。
     */
    private fun settle(world: World): Double {
        val drop = fallSpeed + GRAVITY
        val clinging = circuit && fallSpeed == 0.0 && fellFrom.isNaN()
        val ground = footprint.ground(world, x, y, z, heading, if (clinging) max(drop, clingDepth()) else drop)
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

    /** 地面が 1 tick でどれだけ下がるまで、車が地面に沿って走るか（ブロック）。速いほど深い。 */
    private fun clingDepth(): Double = min(CLING_BASE + abs(speed) * CLING_SLOPE, MAX_CLING)

    companion object {
        // 落下の加速度（ブロック/tick²）。
        private const val GRAVITY = 0.08

        // 地面に沿って走れる下り坂の、傾き（進んだ距離に対する割合）と、それに足す深さ、1 tick に下がれる上限（ブロック）。
        private const val CLING_SLOPE = 0.3
        private const val CLING_BASE = 0.1
        private const val MAX_CLING = 1.5

        // ハンドルを戻す速さ。切っていく速さに対する倍率。
        private const val STEERING_RETURN = 3.0

        // 車種の上限まで傾く速度。最高速度に対する割合。
        private const val FULL_LEAN_SPEED = 0.5

        // 1 tick に、目標の傾きまでの残りをどれだけ縮めるかと、その上限（度）。
        private const val LEAN_EASING = 0.35
        private const val MAX_LEAN_STEP = 4.0

        // ウィリーで車体を起こすときと、下ろすときの、同じ割合と上限。
        private const val RISE_EASING = 0.2
        private const val MAX_RISE_STEP = 3.0
        private const val DROP_EASING = 0.25
        private const val MAX_DROP_STEP = 4.0

        // ウィリーできる一番遅い速度。最高速度に対する割合。
        private const val MIN_WHEELIE_SPEED = 0.15

        // 目標の傾きに合ったとみなす差（度）。
        private const val TILT_SETTLED = 0.2

        // だれも操作しないまま止まっている車の、足元の地面を確かめる間隔（tick）。
        private const val GROUND_CHECK_TICKS = 10

        // 行く手を調べ直すまでに進む距離の上限（ブロック）。
        private const val MAX_STRIDE = 0.4

        // 何かに塞がれて止まるとき、これより近くまでは寄せない距離（ブロック）。
        private const val CONTACT_GAP = 0.03

        // 水源や溶岩源のブロックの、液面の高さ（ブロックの高さに対する割合）。液面は、ブロックの上の面より少し低い。
        private const val SOURCE_HEIGHT = 8.0 / 9.0

        private fun liquidOf(fluid: Fluid): Liquid? = when (fluid) {
            Fluid.WATER, Fluid.FLOWING_WATER -> Liquid.WATER
            Fluid.LAVA, Fluid.FLOWING_LAVA -> Liquid.LAVA
            else -> null
        }

        /**
         * 底面の中心が ([x], [y], [z]) にある車が、深さ [depth] ブロック以上の水か溶岩に浸かっていれば、その液体を返す。
         * 浸かっていなければ null。深さは、底面の中心で、底面から液面までを測る。
         * 水源や溶岩源のブロック 1 つ分を深さ 1 と数え、流れている液体は、薄いほど浅い。
         */
        fun sunkAt(world: World, x: Double, y: Double, z: Double, depth: Double): Liquid? {
            val blockX = Location.locToBlock(x)
            val blockZ = Location.locToBlock(z)
            if (!world.isChunkLoaded(blockX shr 4, blockZ shr 4)) return null
            var blockY = VehicleGeometry.blockY(y)
            val liquid = liquidOf(world.getFluidData(blockX, blockY, blockZ).fluidType) ?: return null
            while (blockY < world.maxHeight) {
                val fluid = world.getFluidData(blockX, blockY, blockZ)
                if (liquidOf(fluid.fluidType) != liquid) break
                val at = Location(world, blockX.toDouble(), blockY.toDouble(), blockZ.toDouble())
                val height = min(fluid.computeHeight(at) / SOURCE_HEIGHT, 1.0)
                if (blockY + height - y >= depth) return liquid
                // 上まで詰まっていないブロックが、液面。
                if (height < 1.0) break
                blockY++
            }
            return null
        }

        /** [model] の車を、中心を [ground]、前を [heading] に向けて置く空きがあるかどうか。 */
        fun fits(model: VehicleModel, ground: Location, heading: Float): Boolean = Footprint(model).fits(ground, heading)

        /**
         * [model] の車を、見た目 [look]、走行性能 [performance] で [ground] に出す。前は [heading] を向く。
         * タイヤを別表示にする車種は、走っている間、車体とタイヤを [wheelTicks] tick ごとに描き直す。
         * [circuit] は、サーキットモードのワールドかどうか。速く走るので、通信量が増えても、動きをなめらかにする。
         */
        fun spawn(
            model: VehicleModel,
            look: VehicleModel.Look,
            performance: Performance,
            ground: Location,
            heading: Float,
            wheelTicks: Int,
            circuit: Boolean,
        ): Vehicle = Vehicle(model, VehicleEntities.spawn(model, look, ground, heading, wheelTicks, circuit), performance, heading, circuit)
    }
}

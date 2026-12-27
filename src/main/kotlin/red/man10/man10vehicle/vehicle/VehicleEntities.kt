package red.man10.man10vehicle.vehicle

import io.papermc.paper.entity.TeleportFlag
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.block.BlockFace
import org.bukkit.entity.BlockDisplay
import org.bukkit.entity.Display
import org.bukkit.entity.Interaction
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f
import red.man10.man10vehicle.model.VehicleModel
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** 座席 1 つ。[carrier] は、座った人を乗せる見えないエンティティ。車の最初の座席が運転席。 */
class Seat(val spec: VehicleModel.Seat, val carrier: Display) {
    val rider: Player? get() = carrier.passengers.firstNotNullOfOrNull { it as? Player }

    internal val view = RiderView()
}

/**
 * 車 1 台をワールドに表示するエンティティ一式（車体・当たり判定・座席・タイヤ）と、その動かし方。
 *
 * - 車体は表示エンティティ 1 体。当たり判定を乗せてあるので、車体を動かせば当たり判定も一緒に動く。
 * - 座席は 1 つずつ別の見えないエンティティにしている。乗り物に乗ったエンティティは全員が同じ 1 点に座り、
 *   乗り物と一緒に回転もしないため。
 * - 車体のエンティティ自体は回転させず、車の向きはモデルの描き方（transformation）で表す。
 *   クライアントは「位置だけの移動」を知らされると、補間中だった回転をその時点の角度で打ち切る。
 *   エンティティの回転で向きを表すと、旋回をやめて走り続けた車が、向きのずれたまま描かれてしまう。
 * - タイヤを別表示にする車種では、タイヤも車体に乗せた表示エンティティにして、
 *   車体の下のどこにあるか・どれだけ転がったか・どちらに切れているかを transformation で伝える。
 * - 窓のある車種では、窓も車体に乗せた表示エンティティにして、車体と同じ向きに回す。
 *   車体と別にする理由は [VehicleModel] にある。
 * - ハンドルを別表示にする車種では、ハンドルも別の表示エンティティにして、前輪の切れ角に合わせて回す。
 *   ハンドルは車体の中心から離れているので、車体に乗せて位置を transformation で表すと、車体をまとめて回している間
 *   （[aimBody]）、位置だけがまっすぐに動いて車体からずれる。座席と同じように、エンティティごと動かす。
 *
 * どのエンティティもワールドには保存しない。
 */
internal class VehicleEntities private constructor(
    private val model: VehicleModel,
    private val body: ItemDisplay,
    val hitbox: Interaction,
    val seats: List<Seat>,
    private val wheels: List<Wheel>,
    private val glass: ItemDisplay?,
    private val steering: ItemDisplay?,
    // 車体とタイヤを描き直す間隔（tick）。
    private val stanceTicks: Int,
    // ランプがすべて消えているときの車体のアイテム。
    private var look: ItemStack,
    heading: Float,
) {
    /** 別表示のタイヤ 1 本。 */
    private class Wheel(val spec: VehicleModel.Wheel, val display: ItemDisplay)

    /**
     * 車体を、先の向きまでまとめて回す計画。伝えた tick の車の向きと、その tick に曲がった角度（度）、
     * 曲がる角度が 1 tick ごとに変わっていく量（度）、伝えた tick とその時刻（ナノ秒）、伝え直す tick、伝えたときに見えていた人数。
     * [guessed] は、曲がり方が変わった直後で、変わっていく量をまだ確かめられないまま立てた計画かどうか。
     */
    private class Sweep(
        val start: Float,
        val rate: Float,
        val change: Float,
        val guessed: Boolean,
        val from: Int,
        val fromNanos: Long,
        val renewAt: Int,
        val viewers: Int,
    ) {
        /** 計画どおりに曲がり続けたとき、tick [tick] に車が向いている向き（度）。 */
        fun headingAt(tick: Int): Float = start + swept(rate, change, tick - from)

        /**
         * 伝えてから、tick [tick]（時刻 [nanos]）までに、クライアントがサーバーより何 tick 分多く回したか。
         * サーバーの tick が遅れると増え、遅れを取り戻そうと詰めて進むと減る。
         */
        fun ahead(tick: Int, nanos: Long): Double = (nanos - fromNanos) / NANOS_PER_TICK - (tick - from)
    }

    /** 車の姿勢。向き、タイヤが転がった角度、前輪が切れている角度。 */
    private data class Stance(val heading: Float, val roll: Double, val lock: Double)

    /**
     * 姿勢 [stance] の車体の下に、[model] の車のタイヤを描くための transformation を作る。
     * タイヤは車体の底面の中心に乗っていて、車体と一緒には回転しない。そのため、タイヤの位置への移動と、
     * 車の向きへの回転も transformation で指定する。向きの三角関数と回転はどのタイヤでも同じなので、ここで 1 回だけ計算する。
     */
    private class WheelPose(private val model: VehicleModel, stance: Stance) {
        private val radians = Math.toRadians(stance.heading.toDouble())
        private val sin = sin(radians)
        private val cos = cos(radians)

        // 表示エンティティは、与えた yaw と逆向きに回して描かれる。タイヤの車軸は、モデルの x 軸。
        private val straight = turned(stance.heading.toDouble(), stance.roll, flipped = false)
        private val steered = turned(stance.heading + stance.lock, stance.roll, flipped = false)

        // 左のタイヤ。タイヤのモデルは、右のタイヤとして、外側（+x）だけを作ってある。左では、裏返して外側を外に向ける。
        private val straightLeft = turned(stance.heading.toDouble(), stance.roll, flipped = true)
        private val steeredLeft = turned(stance.heading + stance.lock, stance.roll, flipped = true)

        /**
         * 向き [heading]（度）の車で、[roll] だけ転がったタイヤの回転。
         * [flipped] なら、縦の軸のまわりに半回転させて裏返す。車軸の向きも逆になるので、同じ向きに転がるよう、転がす角度を逆にする。
         */
        private fun turned(heading: Double, roll: Double, flipped: Boolean): Quaternionf {
            val yaw = -Math.toRadians(heading)
            return if (flipped) {
                Quaternionf().rotationY((yaw + Math.PI).toFloat()).rotateX(-roll.toFloat())
            } else {
                Quaternionf().rotationY(yaw.toFloat()).rotateX(roll.toFloat())
            }
        }

        // タイヤの中心は、半径の分だけ地面から上にある。
        private val height = (model.wheels?.radius ?: 0.0).toFloat()

        fun of(wheel: VehicleModel.Wheel): Transformation = Transformation(
            Vector3f((-wheel.right * cos - wheel.forward * sin).toFloat(), height, (-wheel.right * sin + wheel.forward * cos).toFloat()),
            Quaternionf(
                when {
                    wheel.right < 0 -> if (wheel.steers) steeredLeft else straightLeft
                    else -> if (wheel.steers) steered else straight
                },
            ),
            Vector3f(model.scale),
            Quaternionf(),
        )
    }

    // 底面の中心の位置と、車の前が向いている方角（ワールドの yaw）。
    private var x = body.location.x
    private var y = body.location.y
    private var z = body.location.z
    private var heading = heading

    // タイヤが転がった角度（ラジアン）と、前輪が右に切れている角度（度）。
    private var roll = 0.0
    private var lock = 0.0

    // 最後に描いた姿勢と、動かし始めてからの tick 数。
    private var shown = Stance(heading, 0.0, 0.0)
    private var ticks = 0

    // 車体に最後に伝えた向きと、1 つ前の tick の車の向き・その tick に曲がった角度（度）。
    private var aimed = heading
    private var headingBefore = heading
    private var turnBefore = 0f

    // 1 つ前の tick に、曲がる角度が変わった量（度）。
    private var changeBefore = 0f

    // 1 つ前の tick の前輪の切れ角と、ハンドルに最後に伝えた切れ角（度）。
    private var lockBefore = 0.0
    private var lockShown = 0.0

    // ハンドルを最後に置いたときに、車の向きより先へ進めておいた角度（度）。
    private var steeringLead = 0f

    // 先の向きまでまとめて回している間の、その計画。していなければ null。
    private var sweep: Sweep? = null

    // 車体の向きを伝え直してよくなる tick。直前に伝えた向きまで回り切るのを待つ。
    private var settledAt = 0

    // 前の tick の時刻（ナノ秒）と、tick が 50 ms おきに続いた回数。
    private var tickNanos = System.nanoTime()
    private var calm = 0

    // 車を動かした回数と、空席のエンティティを古い位置に置いたままにしているかどうか。
    private var moves = 0
    private var seatsBehind = false

    // 最後に車体へ渡したフラグ。アイテムモデルが知っている順に並べてある。
    private var flags = flagsOf(braking = false, headlights = false)

    // 点灯したランプの明かりと、それを動かし始めてからの tick 数。
    private val glow = LampGlow()
    private var glowTicks = 0

    val isValid: Boolean get() = body.isValid

    val world: World get() = body.world

    /** 底面の中心の位置。車が乗っている地面の高さにある。 */
    val location: Location get() = Location(body.world, x, y, z)

    val hasRiders: Boolean get() = seats.any { it.rider != null }

    /** 運転席に座っている人。いなければ null。 */
    val driver: Player? get() = seats.first().rider

    /**
     * 底面の中心を ([x], [y], [z]) に、向きを [heading] にする。変わっていなければ、車体は動かさない。
     *
     * 人が座っている座席は、車体と同じ tick に動かす。そうすれば、クライアントは車体と座席を同じように滑らかに動かす。
     * 空席は見えないので、毎 tick は動かさない（動かすたびに、見ている人全員へ位置を送ることになる）。
     * 車から離れすぎないように [EMPTY_SEAT_TICKS] tick ごとに追いつかせ、車が止まったらすべて正しい位置に戻す。
     * ハンドルも同じで、だれかが乗っている間だけ、毎 tick 動かす。
     */
    fun moveTo(x: Double, y: Double, z: Double, heading: Float) {
        if (x == this.x && y == this.y && z == this.z && heading == this.heading) {
            if (seatsBehind) seats.forEach(::moveSeat)
            if (seatsBehind || steeringLead != 0f) {
                steeringLead = 0f
                moveSteering()
            }
            seatsBehind = false
            return
        }
        // クライアントは、エンティティの位置を、transformation で伝えた車体の向きより 1 tick ほど遅れて描く。
        // 曲がっている間は、その分だけ先の向きでの位置にハンドルを置いて、車体の中の位置からずれないようにする。
        steeringLead = Location.normalizeYaw(heading - this.heading) * STEERING_LEAD_TICKS
        this.x = x
        this.y = y
        this.z = z
        this.heading = heading
        body.teleport(location, TeleportFlag.EntityState.RETAIN_PASSENGERS)
        val everySeat = ++moves % EMPTY_SEAT_TICKS == 0
        for (seat in seats) {
            if (everySeat || seat.rider != null) moveSeat(seat) else seatsBehind = true
        }
        if (everySeat || hasRiders) moveSteering() else if (steering != null) seatsBehind = true
        if (everySeat) seatsBehind = false
    }

    /** ハンドルのエンティティを、車のいまの位置と、[steeringLead] だけ先の向きに合った場所へ動かす。 */
    private fun moveSteering() {
        val spec = model.steering ?: return
        steering?.teleport(place(location, spec.right, spec.up, spec.forward, heading + steeringLead))
    }

    /** [seat] のエンティティを、車のいまの位置と向きに合った場所へ動かす。 */
    private fun moveSeat(seat: Seat) {
        seat.carrier.teleport(seatLocation(location, seat.spec, heading), TeleportFlag.EntityState.RETAIN_PASSENGERS)
    }

    /** 車が [by] 度だけ向きを変えたので、乗っている人の視線も同じだけ回す。 */
    fun turnRiders(by: Float) {
        val now = body.server.currentTick
        for (seat in seats) seat.rider?.let { seat.view.turn(it, by, now) }
    }

    /** ブレーキランプとヘッドライトの状態を車体に反映する。前回と同じなら何も送らない。 */
    fun light(braking: Boolean, headlights: Boolean) {
        val now = flagsOf(braking, headlights)
        if (now == flags) return
        flags = now
        body.setItemStack(flagged(look, now))
    }

    /**
     * 点灯しているランプの明かりを、車のいまの位置に合わせる。明るさと、合わせる間隔（tick）は [spec] のとおり。
     * ヘッドライトは車の前の道を、ブレーキランプは車のすぐ後ろを照らす。
     */
    fun glow(spec: LampGlowSpec) {
        if (glowTicks++ % spec.updateTicks != 0) return
        val (braking, headlights) = flags
        showGlow(glow, body.trackedBy, model, location, heading, braking, headlights, spec)
    }

    /**
     * タイヤを 1 tick 分転がし、前輪をハンドルの切れ具合 [steering]（-1 から 1）に合わせてから、車体とタイヤをいまの姿勢で描き直す。
     * [speed] は車の速度。タイヤを描き直すのは [stanceTicks] tick ごとで、[now] ならすぐに描き直す。
     * 車体の向きは [aimBody] が決める。
     */
    fun animate(speed: Double, steering: Double, now: Boolean) {
        model.wheels?.let { spec ->
            roll = (roll + (speed / spec.radius).coerceIn(-MAX_ROLL, MAX_ROLL)) % (Math.PI * 2)
            lock = steering * MAX_LOCK
        }
        val due = now || ++ticks % stanceTicks == 0
        aimBody(due, now)
        if (!due) return
        // ハンドルは、車体と同じ tick に、同じ時間をかけて動かす（turnBody）。車体が回っていない間に
        // 前輪の切れ角だけが変わったら、ここで動かす。
        if (steering != null && sweep == null && lock != lockShown) turnSteering(aimed, stanceTicks)
        val stance = Stance(heading, roll, lock)
        if (stance == shown) return
        val turned = stance.heading != shown.heading
        if (wheels.isNotEmpty()) {
            // 向きも転がりも変わっていなければ、変わったのは前輪の切れ角だけ。そのときは後輪を描き直さない。
            // 行き先が変わっていないのに「動かし始めろ」とだけ伝えると、クライアントは直前の動きをもう一度再生してしまう。
            val rearMoved = turned || stance.roll != shown.roll
            val pose = WheelPose(model, stance)
            for (wheel in wheels) {
                if (!rearMoved && !wheel.spec.steers) continue
                wheel.display.interpolationDelay = 0
                wheel.display.transformation = pose.of(wheel.spec)
            }
        }
        shown = stance
    }

    /**
     * 車体を、車のいまの向きに合わせて回す。毎 tick 呼ぶ。[due] は描き直す間隔が来た tick かどうか、
     * [now] はすぐにいまの向きへ合わせるかどうか。
     *
     * クライアントは、向きを伝え直されるたびに、最後に描いた角度から回し直す。その間に進んでいたはずの
     * 1 フレーム分の回転が消えるので、伝え直すたびに車体の回転が一瞬止まる。乗っている人の視線は止まらずに
     * 回るため、短い間隔で伝え直すと、旋回中の車体が視線に対して細かく震えて見える。
     *
     * そこで、同じ調子で曲がり続けている間は、最長 [SWEEP_TICKS] tick 先の向きまでを 1 回で伝えて、伝え直す回数を減らす。
     * 「同じ調子」には、曲がる速さが一定の割合で変わり続けている間も含める。曲がる角度は車の速度に比例するので、
     * 加速している間も、アクセルを離して減速している間も、曲がる速さは毎 tick 同じだけ変わる。
     * クライアントは伝えた向きまで一定の速さで回すので、その間は、途中の向きが少しずれる。
     * ずれが [MAX_BEND] 度までに収まる長さで区切って伝える。
     * 計画から外れたら、すぐにいまの向きを伝え直す。車体はいつも [stanceTicks] tick 前の向きを描いているので、
     * 通信の遅れがそれより短ければ、伝え直しが届く前に車体が回りすぎることはない。
     *
     * クライアントは自分の時計で回し続けるので、サーバーの tick の間隔が乱れると、車体は実際の向きから
     * ずれていく。ずれが [MAX_AHEAD] tick 分を超えたら、いまの向きを伝え直し、tick の間隔が落ち着くまでは
     * まとめて回さない。
     *
     * ハンドルは車体と一緒に動かすので、ハンドルを切っている途中（前輪の切れ角が変わっている間）も、まとめて回さない。
     */
    private fun aimBody(due: Boolean, now: Boolean) {
        val turn = Location.normalizeYaw(heading - headingBefore)
        val steered = steering != null && lock != lockBefore
        val change = turn - turnBefore
        val steady = turn != 0f && abs(change - changeBefore) < STEADY_TURN && !steered
        headingBefore = heading
        turnBefore = turn
        changeBefore = change
        lockBefore = lock
        val nanos = System.nanoTime()
        calm = if (abs((nanos - tickNanos) / NANOS_PER_TICK - 1) < TICK_JITTER) calm + 1 else 0
        tickNanos = nanos

        val sweeping = sweep
        // 計画から外れたが、車体を止めずに、いまの曲がり方で先まで回し直すかどうか。
        var rerouted = false
        if (sweeping != null) {
            val drifted = abs(Location.normalizeYaw(heading - sweeping.headingAt(ticks))) >= MAX_DRIFT
            // 途中から見え始めた人には、先の向きがそのまま描かれている。いまの向きを伝え直して、合わせる。
            val upset = now || steered || abs(sweeping.ahead(ticks, nanos)) >= MAX_AHEAD || body.trackedBy.size != sweeping.viewers
            if (!drifted && !upset && ticks < sweeping.renewAt) return
            // 曲がる速さの変わり方だけが変わった（最高速度に届いた、アクセルを離した、など）。いまの向きを伝え直して
            // 回り切るのを待つと、その間、車体が止まって見える。まだ曲がっているなら、止めずに回し直す。
            // 曲がり方を確かめられないまま回し直した計画が、すぐにまた外れるようなら、曲がり方が落ち着いていない。
            // 毎 tick 伝え直すことにならないよう、やめておく。
            val unsettled = !steady && sweeping.guessed && ticks - sweeping.from < stanceTicks + RENEW_MARGIN
            rerouted = drifted && !upset && turn != 0f && !unsettled
            if (upset || (drifted && !rerouted) || (!drifted && !steady)) {
                sweep = null
                settledAt = ticks + stanceTicks
                turnBody(heading, stanceTicks)
                return
            }
        } else if (!due || (!now && ticks < settledAt)) {
            return
        }

        // 変わり方が続いているとは言えない間は、いまの速さのまま曲がるとみなす。
        // 向きの値の丸めで出る、ごく小さな変化も数えない。先まで延ばすと、その分だけ計画がずれていく。
        val bend = if (steady && abs(change) >= STEADY_TURN) change else 0f
        val length = sweepLength(turn, bend)
        if ((steady || rerouted) && calm >= CALM_TICKS && length >= (stanceTicks + RENEW_MARGIN) * 2) {
            // 回り切って止まる前に、次を伝える。
            val plan = Sweep(heading, turn, bend, !steady, ticks, nanos, ticks + length - stanceTicks - RENEW_MARGIN, body.trackedBy.size)
            sweep = plan
            turnBody(plan.headingAt(ticks + length - stanceTicks), length)
            return
        }
        if (sweeping != null) {
            // 続きをまとめて回せない。短い間隔で伝える、いつものやり方に戻す。
            sweep = null
            settledAt = ticks + stanceTicks
        }
        if (aimed != heading) turnBody(heading, stanceTicks)
    }

    /**
     * 1 tick に [turn] 度ずつ曲がっていて、その角度が 1 tick ごとに [bend] 度ずつ変わっていく車体を、
     * 何 tick 先の向きまでまとめて回すか。
     */
    private fun sweepLength(turn: Float, bend: Float): Int {
        var length = SWEEP_TICKS
        if (bend != 0f) {
            // クライアントは一定の速さで回すので、本当の向きとのずれは、まん中で「変わる量 × 長さの 2 乗 ÷ 8」になる。
            // 曲がる速さが上がっていく間は、その分だけ車体が先に回る。車の本当の向きを追い越さないよう、
            // 車体が遅れて描かれている角度（[stanceTicks] tick 分）までに抑える。
            val allowed = min(MAX_BEND, abs(turn) * stanceTicks)
            length = min(length, sqrt(8 * allowed / abs(bend)).toInt())
            // 曲がる速さが 0 になった先は、止まるだけで、逆には曲がらない。そこまでで区切る。
            if (turn * bend < 0) length = min(length, (abs(turn / bend)).toInt() + stanceTicks)
        }
        // 回す角度が半回転に近いと、クライアントは近いほう（逆回り）でつないでしまう。
        while (length > 0 && abs(swept(turn, bend, length - stanceTicks)) > MAX_SWEEP) length--
        return length
    }

    /** 車体と窓を、[ticks] tick かけて [to] の向きまで回す。ハンドルも、それに合わせて動かす。 */
    private fun turnBody(to: Float, ticks: Int) {
        aimed = to
        val transformation = bodyTransformation(model, to)
        for (display in listOfNotNull(body, glass)) {
            display.interpolationDuration = ticks
            // 前の動きの途中でも、いまからすぐ動かし始める。指定しないと、前の動きが終わるまで待ってしまう。
            display.interpolationDelay = 0
            display.transformation = transformation
        }
        turnSteering(to, ticks)
    }

    /** ハンドルを、[ticks] tick かけて、車体が [to] を向いたときの向きと、前輪のいまの切れ角に合う角度まで回す。 */
    private fun turnSteering(to: Float, ticks: Int) {
        val display = steering ?: return
        val spec = model.steering ?: return
        lockShown = lock
        display.interpolationDuration = ticks
        display.interpolationDelay = 0
        display.transformation = steeringTransformation(model, spec, to, lock)
    }

    /** 見た目を [look] に変える。点いているランプは点いたままにする。 */
    fun restyle(look: VehicleModel.Look) {
        this.look = look.body
        body.setItemStack(flagged(look.body, flags))
        wheels.forEach { it.display.setItemStack(look.wheel) }
        glass?.setItemStack(look.glass)
        steering?.setItemStack(look.steering)
    }

    /** いま座席に座らせている途中の人。座らせていなければ null。 */
    var seating: Player? = null
        private set

    /**
     * [player] を、空いている座席のうち一番近いものに座らせて、その座席を返す。座れる席がなければ null。
     * [mayDrive] でなければ、運転席には座らせない。
     */
    fun board(player: Player, mayDrive: Boolean): Seat? {
        val seat = nearestSeat(seats, player, location, heading, mayDrive) ?: return null
        if (seatsBehind) {
            moveSeat(seat)
            moveSteering()
        }
        seating = player
        try {
            return if (seat.carrier.addPassenger(player)) seat else null
        } finally {
            seating = null
        }
    }

    fun exitLocation(seat: Seat): Location? = exitLocation(model, seat, location, heading)

    fun unseat(seat: Seat) = unseat(model, seat, location, heading)

    /** 全員を降ろしてから、すべてのエンティティをワールドから消す。 */
    fun remove() {
        glow.clear()
        seats.forEach(::unseat)
        seats.forEach { it.carrier.remove() }
        wheels.forEach { it.display.remove() }
        glass?.remove()
        steering?.remove()
        hitbox.remove()
        body.remove()
    }

    // タイヤ・窓・ハンドルを別表示にしているかどうかは、車を出している間は変わらない。
    private fun flagsOf(braking: Boolean, headlights: Boolean): List<Boolean> =
        bodyFlags(braking, headlights, wheels.isNotEmpty(), glass != null, steering != null)

    companion object {
        /**
         * クライアントが新しい位置まで滑らかに動かすのにかける時間（tick）。
         * 更新が等間隔で届くなら 1 tick で足りるが、サーバーの tick が少し遅れるたびに「止まって、跳ぶ」ように見え、
         * 乗っている人にはカクつきとして感じられる。3 tick かけて追いつかせると目立たない（バニラのエンティティの動きと同じ）。
         */
        const val GLIDE_TICKS = 3

        // 走っている間、空席のエンティティを車に追いつかせる間隔（tick）。
        private const val EMPTY_SEAT_TICKS = 10

        // タイヤを別表示にしない車の、車体を描き直す間隔（tick）。クライアントが車体を回すのにかける時間でもある。
        // 「次の描き直しまでの時間」と「回すのにかける時間」が同じなら、毎 tick 送るのと変わらない滑らかさになる。
        private const val HEADING_TICKS = 2

        // 同じ速さで曲がり続けている車体を、最長で何 tick 先の向きまでまとめて回すか。
        private const val SWEEP_TICKS = 40

        // まとめて回す角度の上限（度）と、曲がる速さが同じとみなす差（度/tick）。
        private const val MAX_SWEEP = 150f
        private const val STEADY_TURN = 0.001f

        // 曲がる速さが変わっていく車体をまとめて回すとき、途中の向きが本当の向きから何度までずれてよいか。
        private const val MAX_BEND = 3f

        // まとめて回している間に、車の向きが計画から何度ずれたら、計画をやめて伝え直すか。
        private const val MAX_DRIFT = 0.05f

        // まとめて回している車体が回り切る何 tick 前に、次を伝えるか。通信が遅れても、車体が止まって待たないようにする。
        private const val RENEW_MARGIN = 2

        // まとめて回している車体が、サーバーの tick の間隔の乱れで、実際の向きから何 tick 分までずれてよいか。
        private const val MAX_AHEAD = 1.0
        private const val NANOS_PER_TICK = 50_000_000.0

        // tick の間隔が 50 ms からこの割合までの違いなら、乱れていないとみなす。これが [CALM_TICKS] 回続いたら、まとめて回し始める。
        private const val TICK_JITTER = 0.3
        private const val CALM_TICKS = 3

        // ハンドルを、車の向きより何 tick 分だけ先の向きでの位置に置くか。
        private const val STEERING_LEAD_TICKS = 1f

        // タイヤが 1 tick に転がって見える角度の上限（ラジアン）。速い車のタイヤは実際にはもっと回るが、
        // 2 つの姿勢が半回転以上離れると、クライアントは近いほう（逆回り）でつないでしまう。
        private const val MAX_ROLL = 0.6

        // 前輪が切れる角度の上限（度）。
        private const val MAX_LOCK = 28.0

        // 車の大きさより外側まで描画される範囲（ブロック）。ミラーやウイングなど、モデルからはみ出す部分のため。
        private const val CULLING_MARGIN = 1.0

        // 降りた人を、車の側面からどれだけ離して立たせるか（ブロック）。
        private const val EXIT_CLEARANCE = 0.6

        // ヘッドライトの明かりを並べる範囲。車の前端からこれだけ先に始まり、そこからこれだけ先まで続く（ブロック）。
        private const val HEAD_START = 1.0
        private const val HEAD_REACH = 10.0

        // ブレーキランプの明かりを、車の後端からどれだけ離して置くか（ブロック）。
        private const val BRAKE_START = 0.5

        // 置いた明かりを、車が進んでどれだけ後ろになるまで残すか（ブロック）。車のまわりの明るさを変えないために残す。
        private const val HEAD_TRAIL = 8.0
        private const val BRAKE_TRAIL = 6.0

        // 四隅を地面からわずかに持ち上げる高さ（ブロック）。ちょうどブロックの境目だと、下のブロックに入ることがある。
        private const val CORNER_LIFT = 0.01

        // モデルの前（北向きに作ってある）を車の向きに合わせるために、モデルを回す角度。
        private const val MODEL_YAW = 0f

        /** 1 tick 目に [turn] 度、その後は 1 tick ごとに [bend] 度ずつ多く曲がる車が、[ticks] tick の間に曲がる角度（度）。 */
        private fun swept(turn: Float, bend: Float, ticks: Int): Float = turn * ticks + bend * ticks * (ticks + 1) / 2

        /**
         * [model] の車を、見た目 [look] で [ground] に出す。前は [heading] を向く。
         * タイヤを別表示にする車種は、走っている間、車体とタイヤを [wheelTicks] tick ごとに描き直す。
         */
        fun spawn(model: VehicleModel, look: VehicleModel.Look, ground: Location, heading: Float, wheelTicks: Int): VehicleEntities {
            val base = ground.clone().apply {
                yaw = 0f
                pitch = 0f
            }
            val world = base.world
            val stanceTicks = if (model.wheels == null) HEADING_TICKS else wheelTicks
            // 出した直後は、ランプは点いていない。伝えるのは、タイヤ・窓・ハンドルを別表示にしているかどうかだけ。
            val steers = model.steering != null && look.steering != null
            val flags = bodyFlags(braking = false, headlights = false, model.wheels != null, look.glass != null, steers)
            val body = spawnBody(model, flagged(look.body, flags), base, heading)
            body.interpolationDuration = stanceTicks
            body.teleportDuration = GLIDE_TICKS
            val hitbox = spawnHitbox(model, body)
            val glass = look.glass?.let { spawnGlass(model, body, it, heading) }
            glass?.interpolationDuration = stanceTicks
            val steering = model.steering?.let { spec ->
                look.steering?.let { item ->
                    world.spawn(place(base, spec.right, spec.up, spec.forward, heading), ItemDisplay::class.java) { steering ->
                        steering.setItemStack(item)
                        steering.transformation = steeringTransformation(model, spec, heading, 0.0)
                        steering.interpolationDuration = stanceTicks
                        steering.teleportDuration = GLIDE_TICKS
                        steering.isPersistent = false
                    }
                }
            }
            val seats = spawnSeats(model, base, heading)
            // タイヤもエンティティとしては回転させない。位置も向きも、すべて transformation で表す。
            val pose = WheelPose(model, Stance(heading, 0.0, 0.0))
            val wheels = model.wheels?.places.orEmpty().map { place ->
                val display = world.spawn(base, ItemDisplay::class.java) { wheel ->
                    wheel.setItemStack(look.wheel)
                    wheel.transformation = pose.of(place)
                    wheel.interpolationDuration = stanceTicks
                    // タイヤは車体の位置を基準に描かれるので、描画範囲は車体と同じにする。
                    wheel.displayWidth = body.displayWidth
                    wheel.displayHeight = body.displayHeight
                    wheel.isPersistent = false
                }
                body.addPassenger(display)
                Wheel(place, display)
            }
            return VehicleEntities(model, body, hitbox, seats, wheels, glass, steering, stanceTicks, look.body, heading)
        }

        /** [model] の車体を、アイテム [item] で [ground] に出す。前は [heading] を向く。 */
        fun spawnBody(model: VehicleModel, item: ItemStack, ground: Location, heading: Float): ItemDisplay {
            val base = Location(ground.world, ground.x, ground.y, ground.z)
            return base.world.spawn(base, ItemDisplay::class.java) { body ->
                body.setItemStack(item)
                body.transformation = bodyTransformation(model, heading)
                // 描画範囲を指定しないと、クライアントは表示エンティティを、視界の外にあっても描画する。
                body.displayWidth = (hypot(model.width, model.length) + CULLING_MARGIN * 2).toFloat()
                body.displayHeight = (model.height + CULLING_MARGIN).toFloat()
                body.isPersistent = false
            }
        }

        /** [model] の車の窓を、アイテム [item] で車体 [body] に乗せる。車体と同じく、前は [heading] を向く。 */
        fun spawnGlass(model: VehicleModel, body: ItemDisplay, item: ItemStack, heading: Float): ItemDisplay {
            val glass = body.world.spawn(body.location, ItemDisplay::class.java) { glass ->
                glass.setItemStack(item)
                glass.transformation = bodyTransformation(model, heading)
                // 窓は車体の位置を基準に描かれるので、描画範囲は車体と同じにする。
                glass.displayWidth = body.displayWidth
                glass.displayHeight = body.displayHeight
                glass.isPersistent = false
            }
            body.addPassenger(glass)
            return glass
        }

        /** [model] の車の座席を、底面の中心が [ground]、前が [heading] を向いた車の、それぞれの位置に出す。 */
        fun spawnSeats(model: VehicleModel, ground: Location, heading: Float): List<Seat> = model.seats.map { seat ->
            val carrier = ground.world.spawn(seatLocation(ground, seat, heading), BlockDisplay::class.java) { carrier ->
                carrier.teleportDuration = GLIDE_TICKS
                carrier.isPersistent = false
            }
            Seat(seat, carrier)
        }

        /**
         * [seats] のうち、[player] に一番近い空席。座れる席がなければ null。[mayDrive] でなければ、運転席は数えない。
         * 空席のエンティティは車に追いついていないことがあるので、近さはエンティティではなく、底面の中心が [ground]、
         * 前が [heading] を向いた車の、座席のあるべき位置で比べる。
         */
        fun nearestSeat(seats: List<Seat>, player: Player, ground: Location, heading: Float, mayDrive: Boolean): Seat? {
            val from = player.location
            return seats.filter { it.rider == null && (mayDrive || it !== seats.first()) }
                .minByOrNull { seatLocation(ground, it.spec, heading).distanceSquared(from) }
        }

        /**
         * 底面の中心が [ground]、前が [heading] を向いた [model] の車の、[seat] から降りた人が立つ場所。
         * 座席のある側の、車のすぐ横の地面。そこが塞がっていれば null。
         */
        fun exitLocation(model: VehicleModel, seat: Seat, ground: Location, heading: Float): Location? {
            val beside = model.width / 2 + EXIT_CLEARANCE
            val exit = place(ground, if (seat.spec.right < 0) -beside else beside, 0.0, seat.spec.forward, heading)
            val feet = exit.block
            return if (feet.isPassable && feet.getRelative(BlockFace.UP).isPassable) exit else null
        }

        /**
         * [seat] に座っている人を降ろして、車の横に立たせる。横が塞がっていれば、座席の真下に立たせる。
         * 座席は立っている人の足元より低いので、ただ降ろすだけだと地面に埋まってしまう。
         */
        fun unseat(model: VehicleModel, seat: Seat, ground: Location, heading: Float) {
            val rider = seat.rider ?: return
            val to = exitLocation(model, seat, ground, heading) ?: place(ground, seat.spec.right, 0.0, seat.spec.forward, heading)
            rider.leaveVehicle()
            rider.teleport(to.setDirection(rider.location.direction))
        }

        /**
         * 点灯しているランプの明かり [glow] を、底面の中心が [ground]、前が [heading] を向いた [model] の車に合わせて、
         * [viewers] に見せる。明るさは [spec] のとおり。
         */
        fun showGlow(
            glow: LampGlow,
            viewers: Set<Player>,
            model: VehicleModel,
            ground: Location,
            heading: Float,
            braking: Boolean,
            headlights: Boolean,
            spec: LampGlowSpec,
        ) {
            val front = model.length / 2
            glow.show(
                viewers,
                ground,
                heading,
                if (headlights) LampGlow.Strip(front + HEAD_START, front + HEAD_START + HEAD_REACH, HEAD_TRAIL) else null,
                spec.headlights,
                if (braking) LampGlow.Strip(-(front + BRAKE_START), -(front + BRAKE_START), BRAKE_TRAIL) else null,
                spec.brake,
            )
        }

        /** 走らせずに置いておく車の、車体のアイテム。見た目は [look]。タイヤとハンドルは車体のモデルが描く。 */
        fun parkedBody(look: VehicleModel.Look, braking: Boolean, headlights: Boolean): ItemStack =
            flagged(look.body, bodyFlags(braking, headlights, wheelsApart = false, look.glass != null, steeringApart = false))

        /** 車体のアイテムモデルに渡すフラグ。並びは [VehicleModel.BRAKING] などの番号のとおり。 */
        private fun bodyFlags(
            braking: Boolean,
            headlights: Boolean,
            wheelsApart: Boolean,
            glassApart: Boolean,
            steeringApart: Boolean,
        ): List<Boolean> {
            val flags = MutableList(VehicleModel.STEERING_APART + 1) { false }
            flags[VehicleModel.BRAKING] = braking
            flags[VehicleModel.HEADLIGHTS] = headlights
            flags[VehicleModel.WHEELS_APART] = wheelsApart
            flags[VehicleModel.GLASS_APART] = glassApart
            flags[VehicleModel.STEERING_APART] = steeringApart
            return flags
        }

        /**
         * 前が [heading] を向いた [model] の車の、前輪の切れ角が [lock]（度、右が正）のときのハンドルを描くための
         * transformation。ハンドルのエンティティは、ハンドルの中心にいる。
         */
        private fun steeringTransformation(model: VehicleModel, spec: VehicleModel.Steering, heading: Float, lock: Double): Transformation {
            // ハンドルが回る軸。モデルの前後の向きの軸を、ハンドルを傾けた分だけ傾けたもの。
            val tilt = Math.toRadians(spec.tilt)
            val turned = Math.toRadians(lock * spec.turn / MAX_LOCK)
            return Transformation(
                Vector3f(),
                // 表示エンティティは、与えた yaw と逆向きに回して描かれる。
                Quaternionf()
                    .rotationY(-Math.toRadians(heading.toDouble()).toFloat())
                    .rotateAxis(turned.toFloat(), 0f, sin(tilt).toFloat(), cos(tilt).toFloat()),
                Vector3f(model.scale),
                Quaternionf(),
            )
        }

        /** [model] の車の当たり判定を出して、車体 [body] に乗せる。車と一緒に回転できないので、幅を車の長さに合わせる。 */
        fun spawnHitbox(model: VehicleModel, body: ItemDisplay): Interaction {
            val hitbox = body.world.spawn(body.location, Interaction::class.java) { hitbox ->
                hitbox.interactionWidth = max(model.width, model.length).toFloat()
                hitbox.interactionHeight = model.height.toFloat()
                hitbox.isPersistent = false
            }
            body.addPassenger(hitbox)
            return hitbox
        }

        /** 底面の中心が [ground]、前が [heading] を向いている [model] の車の、四隅の位置。地面のすぐ上の高さで返す。 */
        fun corners(model: VehicleModel, ground: Location, heading: Float): List<Location> =
            listOf(-1, 1).flatMap { side ->
                listOf(-1, 1).map { end -> place(ground, side * model.width / 2, CORNER_LIFT, end * model.length / 2, heading) }
            }

        /**
         * 車体のアイテム [look] に、[flags] を付けたものを返す。
         * フラグは custom_model_data の flags に入り、アイテムモデルがそれを読む。
         */
        private fun flagged(look: ItemStack, flags: List<Boolean>): ItemStack {
            val item = look.clone()
            item.editMeta { meta ->
                val data = meta.customModelDataComponent
                data.flags = flags
                meta.setCustomModelDataComponent(data)
            }
            return item
        }

        /** [model] の車体を、前を [heading] に向けて地面に立たせて描くための transformation。 */
        private fun bodyTransformation(model: VehicleModel, heading: Float): Transformation {
            // 表示エンティティは、与えた yaw と逆向きに回して描かれる。
            val turned = Quaternionf().rotationY(-Math.toRadians((heading + MODEL_YAW).toDouble()).toFloat())
            // アイテムはモデルの中心を基準に描かれる。車はモデルの底面で地面に立つので、半分の高さだけ持ち上げる。
            return Transformation(Vector3f(0f, model.scale / 2, 0f), turned, Vector3f(model.scale), Quaternionf())
        }

        private fun seatLocation(ground: Location, seat: VehicleModel.Seat, heading: Float): Location =
            place(ground, seat.right, seat.up, seat.forward, heading)

        /**
         * 底面の中心が [ground]、前が [heading] を向いているときの、
         * 中心から右に [right]、上に [up]、前に [forward] ブロックの位置。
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

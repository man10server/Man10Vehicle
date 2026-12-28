package red.man10.man10vehicle.vehicle

import io.papermc.paper.entity.TeleportFlag
import org.bukkit.Location
import org.bukkit.World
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
 * - 曲がるときに傾く車種では、どの部品も、底面の中心を通る前後の軸のまわりに、同じ角度だけ傾ける。
 *   傾いた車体の中心は底面の中心の真上から外れるので、車体の位置を transformation で表すと、上のハンドルと同じようにずれる。
 *   そのため、走っている車体と窓は、底面の中心を原点にして描く表示（[GROUNDED]）にして、回転だけで表す。
 * - 姿勢を決めた座席のある車種では、座った人の代わりに人形（[Doll]）を見せる。首から下は、車体と同じモデルの中の部品とみなして、
 *   車体と同じように回す。頭は座席に乗せる。
 *
 * どのエンティティもワールドには保存しない。
 */
internal class VehicleEntities private constructor(
    private val model: VehicleModel,
    private val body: ItemDisplay,
    val hitbox: Interaction,
    val seats: Seats,
    private val wheels: List<Wheel>,
    private val glass: ItemDisplay?,
    // ハンドルと、そのガラス。どちらも同じ位置で、同じように回す。
    private val steeringParts: List<ItemDisplay>,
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

    /** 車の姿勢。向き、タイヤが転がった角度、前輪が切れている角度、右に傾いている角度。 */
    private data class Stance(val heading: Float, val roll: Double, val lock: Double, val lean: Double)

    /**
     * 姿勢 [stance] の車体の下に、[model] の車のタイヤを描くための transformation を作る。
     * タイヤは車体の底面の中心に乗っていて、車体と一緒には回転しない。そのため、タイヤの位置への移動と、
     * 車の向きと傾きへの回転も transformation で指定する。回転はどのタイヤでも同じなので、ここで 1 回だけ計算する。
     */
    private class WheelPose(private val model: VehicleModel, private val stance: Stance) {
        private val facing = facing(stance.heading, stance.lean)

        private val straight = turned(0.0, flipped = false)
        private val steered = turned(stance.lock, flipped = false)

        // 左のタイヤ。タイヤのモデルは、右のタイヤとして、外側（+x）だけを作ってある。左では、裏返して外側を外に向ける。
        private val straightLeft = turned(0.0, flipped = true)
        private val steeredLeft = turned(stance.lock, flipped = true)

        /**
         * 右に [lock] 度だけ切れたタイヤの回転。タイヤの車軸は、モデルの x 軸。
         * [flipped] なら、縦の軸のまわりに半回転させて裏返す。車軸の向きも逆になるので、同じ向きに転がるよう、転がす角度を逆にする。
         */
        private fun turned(lock: Double, flipped: Boolean): Quaternionf {
            // 表示エンティティは、与えた yaw と逆向きに回して描かれる。
            val yaw = -Math.toRadians(lock)
            return if (flipped) {
                Quaternionf(facing).rotateY((yaw + Math.PI).toFloat()).rotateX(-stance.roll.toFloat())
            } else {
                Quaternionf(facing).rotateY(yaw.toFloat()).rotateX(stance.roll.toFloat())
            }
        }

        // タイヤの中心は、半径の分だけ地面から上にある。
        private val height = (model.wheels?.radius ?: 0.0).toFloat()

        // ハンドルが、切れ角の分だけ回った回転。
        private val turn = model.steering?.let { steeringTurn(it, stance.lock) }

        fun of(wheel: VehicleModel.Wheel): Transformation {
            if (wheel.forked && turn != null) return forked(wheel, model.steering!!, turn)
            return Transformation(
                centre(wheel).rotate(facing),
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

        /** タイヤ [wheel] の中心。車の前がワールドの yaw 0 を向いて、まっすぐ立っているときの位置で、右は -x、前は +z になる。 */
        private fun centre(wheel: VehicleModel.Wheel) = Vector3f(-wheel.right.toFloat(), height, wheel.forward.toFloat())

        /**
         * バイクの前輪 [wheel]。ハンドル [steering] から伸びるフォークに付いているので、縦の軸ではなくハンドルの軸のまわりに、
         * ハンドルと同じ角度 [turn] だけ回す。タイヤの中心が軸から外れていれば、中心もフォークと一緒に動く。
         */
        private fun forked(wheel: VehicleModel.Wheel, steering: VehicleModel.Steering, turn: Quaternionf): Transformation {
            val pivot = Vector3f(-steering.right.toFloat(), steering.up.toFloat(), steering.forward.toFloat())
            val hub = centre(wheel).sub(pivot).rotate(turn).add(pivot)
            return Transformation(hub.rotate(facing), Quaternionf(facing).mul(turn).rotateX(stance.roll.toFloat()), Vector3f(model.scale), Quaternionf())
        }
    }

    // 底面の中心の位置と、車の前が向いている方角（ワールドの yaw）、車体が右に傾いている角度（度）。
    private var x = body.location.x
    private var y = body.location.y
    private var z = body.location.z
    private var heading = heading
    private var lean = 0.0

    // タイヤが転がった角度（ラジアン）と、前輪が右に切れている角度（度）。
    private var roll = 0.0
    private var lock = 0.0

    // 最後に描いた姿勢と、動かし始めてからの tick 数。
    private var shown = Stance(heading, 0.0, 0.0, 0.0)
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

    // 1 つ前の tick の傾きと、車体に最後に伝えた傾き（度）。
    private var leanBefore = 0.0
    private var leanShown = 0.0

    // ハンドルと人形の座席を最後に置いたときに、車の向きより先へ進めておいた角度（度）。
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

    /**
     * 底面の中心を ([x], [y], [z]) に、向きを [heading] にして、右に [lean] 度だけ傾ける。変わっていなければ、車体は動かさない。
     *
     * 人が座っている座席は、車体と同じ tick に動かす。そうすれば、クライアントは車体と座席を同じように滑らかに動かす。
     * 空席は見えないので、毎 tick は動かさない（動かすたびに、見ている人全員へ位置を送ることになる）。
     * 車から離れすぎないように [EMPTY_SEAT_TICKS] tick ごとに追いつかせ、車が止まったらすべて正しい位置に戻す。
     * ハンドルは見えるので、だれも乗っていない車が惰性で走っている間も、毎 tick 動かす。
     */
    fun moveTo(x: Double, y: Double, z: Double, heading: Float, lean: Double) {
        if (x == this.x && y == this.y && z == this.z && heading == this.heading && lean == this.lean) {
            if (seatsBehind) seats.all.forEach(::moveSeat)
            if (steeringLead != 0f) {
                steeringLead = 0f
                moveSteering()
                for (seat in seats.all) if (seat.doll != null) moveSeat(seat)
            }
            seatsBehind = false
            return
        }
        // クライアントは、エンティティの位置を、transformation で伝えた車体の向きより 1 tick ほど遅れて描く。
        // 曲がっている間は、その分だけ先の向きでの位置にハンドルを置いて、車体の中の位置からずれないようにする。
        // 人形の頭を乗せた座席も、車体と一緒に描く首から下とずれないよう、同じようにする。
        steeringLead = Location.normalizeYaw(heading - this.heading) * STEERING_LEAD_TICKS
        this.x = x
        this.y = y
        this.z = z
        this.heading = heading
        this.lean = lean
        body.teleport(location, TeleportFlag.EntityState.RETAIN_PASSENGERS)
        val everySeat = ++moves % EMPTY_SEAT_TICKS == 0
        for (seat in seats.all) {
            if (everySeat || seat.rider != null) moveSeat(seat) else seatsBehind = true
        }
        if (everySeat) seatsBehind = false
        moveSteering()
    }

    /** ハンドルのエンティティを、車のいまの位置と、[steeringLead] だけ先の向きに合った場所へ動かす。 */
    private fun moveSteering() {
        val spec = model.steering ?: return
        val to = place(location, spec.right, spec.up, spec.forward, heading + steeringLead, lean)
        for (part in steeringParts) part.teleport(to)
    }

    /** [seat] のエンティティを、車のいまの位置・向き・傾きに合った場所へ動かす。 */
    private fun moveSeat(seat: Seat) {
        val lead = if (seat.doll == null) 0f else steeringLead
        seat.carrier.teleport(Seats.locationOf(model, seat.spec, location, heading + lead, lean), TeleportFlag.EntityState.RETAIN_PASSENGERS)
    }

    /** 姿勢を決めた座席に座っている人の代わりに、[skins] のスキンを写した人形を見せる。毎 tick 呼ぶ。 */
    fun dress(skins: Skins) {
        val added = seats.dress(skins, body, heading, lean) { drivenTransformation(model, heading, lean) }
        // 車体を先の向きまでまとめて回している途中なら、出したばかりの人形と向きが揃わない。いまの向きから回し直す。
        if (added && sweep != null) stopSweep()
    }

    /** 車が [by] 度だけ向きを変えたので、乗っている人の視線も同じだけ回す。 */
    fun turnRiders(by: Float) {
        val now = body.server.currentTick
        for (seat in seats.all) seat.rider?.let { seat.view.turn(it, by, now) }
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
     * [now] なら、間隔を待たずに合わせる。ヘッドライトは車の前の道を、ブレーキランプは車のすぐ後ろを照らす。
     */
    fun glow(spec: LampGlowSpec, now: Boolean) {
        if (glowTicks++ % spec.updateTicks != 0 && !now) return
        val (braking, headlights) = flags
        glow.show(body.trackedBy, model, location, heading, braking, headlights, spec)
    }

    /**
     * タイヤを 1 tick 分転がし、前輪をハンドルの切れ具合 [steering]（-1 から 1）に合わせてから、車体とタイヤをいまの姿勢で描き直す。
     * [speed] は車の速度。タイヤを描き直すのは [stanceTicks] tick ごとで、[now] ならすぐに描き直す。
     * 車体の向きは [aimBody] が決める。
     */
    fun animate(speed: Double, steering: Double, now: Boolean) {
        model.wheels?.let { spec ->
            roll = (roll + (speed / spec.radius).coerceIn(-MAX_ROLL, MAX_ROLL)) % (Math.PI * 2)
            // 傾いて曲がるバイクは、深く傾けるほど、ハンドルをあまり切らない。
            val straightened = if (model.lean == 0.0) 0.0 else LEANING_STRAIGHTENS * abs(lean) / model.lean
            lock = steering * MAX_LOCK * (1 - straightened)
        }
        val due = now || ++ticks % stanceTicks == 0
        aimBody(due, now)
        if (!due) return
        // ハンドルは、車体と同じ tick に、同じ時間をかけて動かす（turnBody）。車体が回っていない間に
        // 前輪の切れ角だけが変わったら、ここで動かす。
        if (steeringParts.isNotEmpty() && sweep == null && lock != lockShown) turnSteering(aimed, stanceTicks)
        val stance = Stance(heading, roll, lock, lean)
        if (stance == shown) return
        val turned = stance.heading != shown.heading || stance.lean != shown.lean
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
     * 車体の傾きが変わっている間も同じ。
     */
    private fun aimBody(due: Boolean, now: Boolean) {
        val turn = Location.normalizeYaw(heading - headingBefore)
        val steered = (steeringParts.isNotEmpty() && lock != lockBefore) || lean != leanBefore
        val change = turn - turnBefore
        val steady = turn != 0f && abs(change - changeBefore) < STEADY_TURN && !steered
        headingBefore = heading
        turnBefore = turn
        changeBefore = change
        lockBefore = lock
        leanBefore = lean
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
                stopSweep()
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
        if (aimed != heading || leanShown != lean) turnBody(heading, stanceTicks)
    }

    /** 先の向きまでまとめて回すのをやめて、いまの向きを伝え直す。 */
    private fun stopSweep() {
        sweep = null
        settledAt = ticks + stanceTicks
        turnBody(heading, stanceTicks)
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

    /** 車体と窓と人形を、[ticks] tick かけて [to] の向きまで回し、いまの傾きに合わせる。ハンドルも、それに合わせて動かす。 */
    private fun turnBody(to: Float, ticks: Int) {
        aimed = to
        leanShown = lean
        val transformation = drivenTransformation(model, to, lean)
        for (display in listOfNotNull(body, glass) + seats.dolls.map { it.body }) {
            display.interpolationDuration = ticks
            // 前の動きの途中でも、いまからすぐ動かし始める。指定しないと、前の動きが終わるまで待ってしまう。
            display.interpolationDelay = 0
            display.transformation = transformation
        }
        turnSteering(to, ticks)
    }

    /** ハンドルを、[ticks] tick かけて、車体が [to] を向いたときの向きと、前輪のいまの切れ角に合う角度まで回す。 */
    private fun turnSteering(to: Float, ticks: Int) {
        val spec = model.steering ?: return
        lockShown = lock
        val transformation = steeringTransformation(model, spec, to, lock, lean)
        for (part in steeringParts) {
            part.interpolationDuration = ticks
            part.interpolationDelay = 0
            part.transformation = transformation
        }
    }

    /** 見た目を [look] に変える。点いているランプは点いたままにする。 */
    fun restyle(look: VehicleModel.Look) {
        this.look = look.body
        body.setItemStack(flagged(look.body, flags))
        wheels.forEach { it.display.setItemStack(look.wheel) }
        glass?.setItemStack(drivenGlass(model, look))
        steeringParts.zip(steeringItems(look)) { part, item -> part.setItemStack(item) }
    }

    /**
     * [player] を、空いている座席のうち一番近いものに座らせて、その座席を返す。座れる席がなければ null。
     * [mayDrive] でなければ、運転席には座らせない。
     */
    fun board(player: Player, mayDrive: Boolean): Seat? {
        val seat = seats.nearest(player, mayDrive, location, heading) ?: return null
        if (seatsBehind) moveSeat(seat)
        return seat.takeIf { seats.sit(player, it) }
    }

    /** [player] を運転席に座らせる。ほかの人が座っているか、ほかのプラグインに止められたら false。 */
    fun seatDriver(player: Player): Boolean = seats.driver == null && seats.sit(player, seats.all.first())

    /** 全員を降ろしてから、すべてのエンティティをワールドから消す。 */
    fun remove() {
        glow.clear()
        seats.remove(location, heading)
        wheels.forEach { it.display.remove() }
        glass?.remove()
        steeringParts.forEach { it.remove() }
        hitbox.remove()
        body.remove()
    }

    // タイヤ・窓・ハンドルを別表示にしているかどうかは、車を出している間は変わらない。
    private fun flagsOf(braking: Boolean, headlights: Boolean): List<Boolean> =
        bodyFlags(braking, headlights, wheels.isNotEmpty(), glass != null, steeringParts.isNotEmpty())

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

        // 傾く車種が上限まで傾いたとき、前輪の切れ角を、立っているときよりどれだけ小さくするか（割合）。
        private const val LEANING_STRAIGHTENS = 0.6

        // 走っている間に傾く車種の、車体と窓の表示のしかた。使われることのない「左手に持った、ほかの人から見た姿」を借りていて、
        // リソースパックの側で、モデルの底面の中心が原点に来るようにずらしてある。
        private val GROUNDED = ItemDisplay.ItemDisplayTransform.THIRDPERSON_LEFTHAND

        // 車の大きさより外側まで描画される範囲（ブロック）。ミラーやウイングなど、モデルからはみ出す部分のため。
        private const val CULLING_MARGIN = 1.0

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
            val windows = drivenGlass(model, look)
            val flags = bodyFlags(braking = false, headlights = false, model.wheels != null, windows != null, model.steering != null)
            val body = spawnBody(model, flagged(look.body, flags), base, heading)
            body.interpolationDuration = stanceTicks
            body.teleportDuration = GLIDE_TICKS
            val hitbox = spawnHitbox(model, body)
            val glass = windows?.let { spawnGlass(model, body, it, heading) }
            glass?.interpolationDuration = stanceTicks
            if (model.lean != 0.0) {
                for (display in listOfNotNull(body, glass)) {
                    display.itemDisplayTransform = GROUNDED
                    display.transformation = leaningTransformation(model, heading, 0.0)
                }
            }
            val steeringParts = model.steering?.let { spec ->
                steeringItems(look).map { item ->
                    world.spawn(place(base, spec.right, spec.up, spec.forward, heading), ItemDisplay::class.java) { part ->
                        part.setItemStack(item)
                        part.transformation = steeringTransformation(model, spec, heading, 0.0, 0.0)
                        part.interpolationDuration = stanceTicks
                        part.teleportDuration = GLIDE_TICKS
                        part.isPersistent = false
                    }
                }
            }.orEmpty()
            val seats = Seats.spawn(model, base, heading)
            // タイヤもエンティティとしては回転させない。位置も向きも、すべて transformation で表す。
            val pose = WheelPose(model, Stance(heading, 0.0, 0.0, 0.0))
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
            return VehicleEntities(model, body, hitbox, seats, wheels, glass, steeringParts, stanceTicks, look.body, heading)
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

        /** 走る車の、窓のアイテム。見た目は [look]。車体に窓がなければ null。ハンドルのガラスは、ハンドルと一緒に別に表示するので外す。 */
        private fun drivenGlass(model: VehicleModel, look: VehicleModel.Look): ItemStack? {
            if (!model.glass) return null
            val flags = MutableList(VehicleModel.STEERING_APART + 1) { false }
            flags[VehicleModel.GLASS_ONLY] = true
            flags[VehicleModel.STEERING_APART] = model.steering != null
            return look.glass?.let { flagged(it, flags) }
        }

        /** 見た目が [look] の車の、ハンドルとそのガラスのアイテム。あるものだけを、この順に並べる。 */
        private fun steeringItems(look: VehicleModel.Look): List<ItemStack> = listOfNotNull(look.steering, look.steeringGlass)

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

        /** 前が [heading] を向いて、右に [lean] 度だけ傾いた車の回転。 */
        fun facing(heading: Float, lean: Double): Quaternionf =
            // 表示エンティティは、与えた yaw と逆向きに回して描かれる。
            Quaternionf().rotationY(-Math.toRadians(heading.toDouble()).toFloat()).rotateZ(Math.toRadians(lean).toFloat())

        /**
         * 前が [heading] を向いて、右に [lean] 度だけ傾いた [model] の車の、前輪の切れ角が [lock]（度、右が正）のときのハンドルを
         * 描くための transformation。ハンドルのエンティティは、ハンドルの中心にいる。
         */
        private fun steeringTransformation(model: VehicleModel, spec: VehicleModel.Steering, heading: Float, lock: Double, lean: Double): Transformation =
            Transformation(
                Vector3f(),
                facing(heading, lean).mul(steeringTurn(spec, lock)),
                Vector3f(model.scale),
                Quaternionf(),
            )

        /** 前輪の切れ角が [lock]（度、右が正）のときの、ハンドル [spec] の回転。車の前がワールドの yaw 0 を向いているときの向きで表す。 */
        private fun steeringTurn(spec: VehicleModel.Steering, lock: Double): Quaternionf {
            // ハンドルが回る軸。モデルの前後の向きの軸を、ハンドルを傾けた分だけ傾けたもの。
            val tilt = Math.toRadians(spec.tilt)
            val turned = Math.toRadians(lock * spec.turn / MAX_LOCK)
            return Quaternionf().rotationAxis(turned.toFloat(), 0f, sin(tilt).toFloat(), cos(tilt).toFloat())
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
        fun bodyTransformation(model: VehicleModel, heading: Float): Transformation {
            // 表示エンティティは、与えた yaw と逆向きに回して描かれる。
            val turned = Quaternionf().rotationY(-Math.toRadians((heading + MODEL_YAW).toDouble()).toFloat())
            // アイテムはモデルの中心を基準に描かれる。車はモデルの底面で地面に立つので、半分の高さだけ持ち上げる。
            return Transformation(Vector3f(0f, model.scale / 2, 0f), turned, Vector3f(model.scale), Quaternionf())
        }

        /** 走っている [model] の車体を、前を [heading] に向け、右に [lean] 度だけ傾けて描くための transformation。 */
        private fun drivenTransformation(model: VehicleModel, heading: Float, lean: Double): Transformation =
            if (model.lean == 0.0) bodyTransformation(model, heading) else leaningTransformation(model, heading, lean)

        /**
         * 傾く車種 [model] の走っている車体を、前を [heading] に向け、右に [lean] 度だけ傾けて描くための transformation。
         * 車体は [GROUNDED] で表示していて、底面の中心が原点にあるので、持ち上げなくてよい。
         */
        private fun leaningTransformation(model: VehicleModel, heading: Float, lean: Double): Transformation =
            Transformation(Vector3f(), facing(heading, lean), Vector3f(model.scale), Quaternionf())

        /**
         * 底面の中心が [ground]、前が [heading] を向いて、右に [lean] 度だけ傾いているときの、
         * 中心から右に [right]、上に [up]、前に [forward] ブロックの位置。
         */
        fun place(ground: Location, right: Double, up: Double, forward: Double, heading: Float, lean: Double = 0.0): Location {
            val radians = Math.toRadians(heading.toDouble())
            val tilt = Math.toRadians(lean)
            val aside = right * cos(tilt) + up * sin(tilt)
            return Location(
                ground.world,
                ground.x - aside * cos(radians) - forward * sin(radians),
                ground.y + up * cos(tilt) - right * sin(tilt),
                ground.z - aside * sin(radians) + forward * cos(radians),
            )
        }
    }
}

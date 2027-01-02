package red.man10.man10vehicle.vehicle

import io.papermc.paper.entity.TeleportFlag
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.entity.Interaction
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import red.man10.man10vehicle.model.VehicleModel
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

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
 * - 傾く車種では、どの部品も同じ角度だけ傾ける。曲がるときは、底面の中心を通る前後の軸のまわりに傾け、
 *   前輪を上げるときは、後輪の車軸のまわりに回す。前輪を上げると底面の中心が動くので、車体のエンティティをそこへ動かす。
 *   傾いた車体の中心は底面の中心の真上から外れるので、車体の位置を transformation で表すと、上のハンドルと同じようにずれる。
 *   そのため、走っている車体と窓は、底面の中心を原点にして描く表示（[GROUNDED]）にして、回転だけで表す。
 * - 姿勢を決めた座席のある車種では、座った人の代わりに人形（[Doll]）を見せる。首から下は、車体と同じモデルの中の部品とみなして、
 *   車体と同じように回す。頭は座席に乗せる。
 *
 * 部品をどこにどの向きで描くかの計算は、[VehicleGeometry] にある。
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
    // 車体をまとめて回すとき、途中の向きが何度までずれてよいか。
    private val maxBend: Float,
    // ランプがすべて消えているときの車体のアイテム。
    private var look: ItemStack,
    // 見た目の高さをならすもの。ならさずに、本当の高さのまま描くなら null。
    private val suspension: Suspension?,
    heading: Float,
) {
    /** 別表示のタイヤ 1 本。 */
    private class Wheel(val spec: VehicleModel.Wheel, val display: ItemDisplay)

    // 地面での中心の位置と、車の前が向いている方角（ワールドの yaw）、車体の傾き。
    private var x = body.location.x
    private var y = body.location.y
    private var z = body.location.z
    private var heading = heading
    private var tilt = Tilt.UPRIGHT

    // タイヤが転がった角度（ラジアン）と、前輪が右に切れている角度（度）。
    private var roll = 0.0
    private var lock = 0.0

    // 最後に描いた姿勢と、動かし始めてからの tick 数。
    private var shown = Stance(heading, 0.0, 0.0, Tilt.UPRIGHT)
    private var ticks = 0

    // 車体に最後に伝えた向きと、1 つ前の tick の車の向き。
    private var aimed = heading
    private var headingBefore = heading

    // 1 つ前の tick に、同じ操作が続けばこの tick に曲がるはずだった角度（度）。曲がっていなければ NaN。
    private var turnExpected = Float.NaN

    // 1 つ前の tick の前輪の切れ角と、ハンドルに最後に伝えた切れ角（度）。
    private var lockBefore = 0.0
    private var lockShown = 0.0

    // 1 つ前の tick の傾きと、車体に最後に伝えた傾き。
    private var tiltBefore = Tilt.UPRIGHT
    private var tiltShown = Tilt.UPRIGHT

    // ハンドルと人形の座席と、前輪を上げた車体を最後に置いたときに、車の向きより先へ進めておいた角度（度）。
    private var steeringLead = 0f

    // 先の向きまでまとめて回している間の、その計画。していなければ null。
    private var sweep: Sweep? = null

    // 車体のアイテムを変えたが、向きをまだ伝え直していないかどうか。
    private var itemChanged = false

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

    /** 地面での中心の位置。車が乗っている地面の高さにある。前輪を上げていなければ、底面の中心と同じ。 */
    val location: Location get() = Location(body.world, x, y, z)

    /** 車を描いている、地面での中心の位置。[location] との違いは、高さをならした分だけ。 */
    val drawn: Location get() = Location(body.world, x, suspension?.height ?: y, z)

    /**
     * 地面での中心を ([x], [y], [z]) に、向きを [heading] にして、[tilt] のとおりに傾ける。変わっていなければ、車体は動かさない。
     *
     * 人が座っている座席は、車体と同じ tick に動かす。そうすれば、クライアントは車体と座席を同じように滑らかに動かす。
     * 空席は見えないので、毎 tick は動かさない（動かすたびに、見ている人全員へ位置を送ることになる）。
     * 車から離れすぎないように [EMPTY_SEAT_TICKS] tick ごとに追いつかせ、車が止まったらすべて正しい位置に戻す。
     * ハンドルは見えるので、だれも乗っていない車が惰性で走っている間も、毎 tick 動かす。
     * 見た目の高さをならしている車は、止まった後も、本当の高さに合うまで動かす。
     */
    fun moveTo(x: Double, y: Double, z: Double, heading: Float, tilt: Tilt) {
        val heightBefore = suspension?.height
        suspension?.follow(y)
        val settled = suspension?.height == heightBefore
        if (settled && x == this.x && y == this.y && z == this.z && heading == this.heading && tilt == this.tilt) {
            if (seatsBehind) seats.all.forEach(::moveSeat)
            if (steeringLead != 0f) {
                steeringLead = 0f
                if (tilt.lift != 0.0) moveBody()
                moveSteering()
                for (seat in seats.all) if (seat.doll != null) moveSeat(seat)
            }
            seatsBehind = false
            return
        }
        // クライアントは、エンティティの位置を、transformation で伝えた車体の向きより 1 tick ほど遅れて描く。
        // 曲がっている間は、その分だけ先の向きでの位置にハンドルを置いて、車体の中の位置からずれないようにする。
        // 人形の頭を乗せた座席も、車体と一緒に描く首から下とずれないよう、同じようにする。
        // 前輪を上げた車体も、底面の中心が、回る中心から離れているので、同じようにする。
        steeringLead = Location.normalizeYaw(heading - this.heading) * STEERING_LEAD_TICKS
        this.x = x
        this.y = y
        this.z = z
        this.heading = heading
        this.tilt = tilt
        moveBody()
        val everySeat = ++moves % EMPTY_SEAT_TICKS == 0
        for (seat in seats.all) {
            if (everySeat || seat.rider != null) moveSeat(seat) else seatsBehind = true
        }
        if (everySeat) seatsBehind = false
        moveSteering()
    }

    /** 見た目の高さを、すぐに [y] に合わせる。離れた場所へ移したときに、そこから動いて見えないようにする。 */
    fun level(y: Double) {
        suspension?.reset(y)
    }

    /** 車の向きより [lead] 度だけ先の向きでの、車を描く底面の中心の位置。 */
    private fun base(lead: Float): Location = VehicleGeometry.base(model, drawn, heading + lead, tilt)

    /** 車体のエンティティを、底面の中心へ動かす。 */
    private fun moveBody() {
        body.teleport(base(steeringLead), TeleportFlag.EntityState.RETAIN_PASSENGERS)
    }

    /** ハンドルのエンティティを、車のいまの位置と、[steeringLead] だけ先の向きに合った場所へ動かす。 */
    private fun moveSteering() {
        val spec = model.steering ?: return
        val to = VehicleGeometry.place(base(steeringLead), spec.right, spec.up, spec.forward, heading + steeringLead, tilt)
        for (part in steeringParts) part.teleport(to)
    }

    /** [seat] のエンティティを、車のいまの位置・向き・傾きに合った場所へ動かす。 */
    private fun moveSeat(seat: Seat) {
        val lead = if (seat.doll == null) 0f else steeringLead
        seat.carrier.teleport(Seats.locationOf(model, seat.spec, base(lead), heading + lead, tilt), TeleportFlag.EntityState.RETAIN_PASSENGERS)
    }

    /** 姿勢を決めた座席に座っている人の代わりに、[skins] のスキンを写した人形を見せる。毎 tick 呼ぶ。 */
    fun dress(skins: Skins) {
        val added = seats.dress(skins, body, heading, tilt) { VehicleGeometry.drivenTransformation(model, heading, tilt) }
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
        itemChanged = true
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
     * 車体の向きは [aimBody] が決める。[turns] は、いまの操作が続いたときに、次の tick から 1 tick ごとに曲がる角度（度）。
     */
    fun animate(speed: Double, steering: Double, turns: Sequence<Float>, now: Boolean) {
        model.wheels?.let { spec ->
            roll = (roll + (speed / spec.radius).coerceIn(-MAX_ROLL, MAX_ROLL)) % (Math.PI * 2)
            // 傾いて曲がるバイクは、深く傾けるほど、ハンドルをあまり切らない。
            val straightened = if (model.lean == 0.0) 0.0 else LEANING_STRAIGHTENS * abs(tilt.lean) / model.lean
            lock = steering * VehicleGeometry.MAX_LOCK * (1 - straightened)
        }
        val due = now || ++ticks % stanceTicks == 0
        aimBody(turns, due, now)
        if (!due) return
        // ハンドルは、車体と同じ tick に、同じ時間をかけて動かす（turnBody）。車体が回っていない間に
        // 前輪の切れ角だけが変わったら、ここで動かす。
        if (steeringParts.isNotEmpty() && sweep == null && lock != lockShown) turnSteering(aimed, stanceTicks)
        val stance = Stance(heading, roll, lock, tilt)
        if (stance == shown) return
        val turned = stance.heading != shown.heading || stance.tilt != shown.tilt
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
     * 車体を、車のいまの向きに合わせて回す。毎 tick 呼ぶ。[turns] はこの先 1 tick ごとに曲がる角度（度）、
     * [due] は描き直す間隔が来た tick かどうか、[now] はすぐにいまの向きへ合わせるかどうか。
     *
     * クライアントは、向きを伝え直されるたびに、最後に描いた角度から回し直す。その間に進んでいたはずの
     * 1 フレーム分の回転が消えるので、伝え直すたびに車体の回転が一瞬止まる。乗っている人の視線は止まらずに
     * 回るため、短い間隔で伝え直すと、旋回中の車体が視線に対して細かく震えて見える。
     *
     * そこで、同じ操作で曲がり続けている間は、最長 [Sweep.MAX_TICKS] tick 先の向きまでを 1 回で伝えて、伝え直す回数を減らす。
     * 曲がる速さは車の速度で決まり、比例はしない。先の向きは、これまでの変わり方から見積もらず、[turns] を足して求める。
     * クライアントは伝えた向きまで一定の速さで回すので、加速や減速をしている間は、途中の向きが少しずれる。
     * ずれが [maxBend] 度までに収まる長さで区切って伝える。
     * 計画から外れたら、すぐにいまの向きを伝え直す。車体はいつも [stanceTicks] tick 前の向きを描いているので、
     * 通信の遅れがそれより短ければ、伝え直しが届く前に車体が回りすぎることはない。
     *
     * クライアントは自分の時計で回し続けるので、サーバーの tick の間隔が乱れると、車体は実際の向きから
     * ずれていく。ずれが [MAX_AHEAD] tick 分を超えたら、いまの向きを伝え直し、tick の間隔が落ち着くまでは
     * まとめて回さない。
     *
     * 車体のアイテムだけが変わると（ランプが点いた、塗り替えた）、クライアントは、描いている角度から伝えた向きまでを補間し直すのに、
     * 進み具合は途中のまま続ける。車体が一瞬で先へ跳ぶので、アイテムを変えた tick には、向きも必ず伝え直す。
     *
     * ハンドルは車体と一緒に動かすので、ハンドルを切っている途中（前輪の切れ角が変わっている間）も、まとめて回さない。
     * 車体の傾きが変わっている間も同じ。
     */
    private fun aimBody(turns: Sequence<Float>, due: Boolean, now: Boolean) {
        val turn = Location.normalizeYaw(heading - headingBefore)
        val steered = (steeringParts.isNotEmpty() && lock != lockBefore) || tilt != tiltBefore
        // 前の tick から、同じ操作のまま曲がっているか。
        val steady = abs(turn - turnExpected) < STEADY_TURN && !steered
        headingBefore = heading
        turnExpected = if (turn == 0f) Float.NaN else turns.firstOrNull() ?: Float.NaN
        lockBefore = lock
        tiltBefore = tilt
        val nanos = System.nanoTime()
        calm = if (abs((nanos - tickNanos) / Sweep.NANOS_PER_TICK - 1) < TICK_JITTER) calm + 1 else 0
        tickNanos = nanos
        val redrawn = itemChanged
        itemChanged = false

        val sweeping = sweep
        // 計画から外れたが、車体を止めずに、いまの曲がり方で先まで回し直すかどうか。
        var rerouted = false
        if (sweeping != null) {
            val drifted = redrawn || abs(Location.normalizeYaw(heading - sweeping.headingAt(ticks))) >= MAX_DRIFT
            // 途中から見え始めた人には、先の向きがそのまま描かれている。いまの向きを伝え直して、合わせる。
            val upset = now || steered || abs(sweeping.ahead(ticks, nanos)) >= MAX_AHEAD || body.trackedBy.size != sweeping.viewers
            if (!drifted && !upset && ticks < sweeping.renewAt) return
            // 曲がる速さの変わり方だけが変わった（アクセルを離した、ブレーキをかけた、など）。いまの向きを伝え直して
            // 回り切るのを待つと、その間、車体が止まって見える。まだ曲がっているなら、止めずに回し直す。
            // 曲がり方を確かめられないまま回し直した計画が、すぐにまた外れるようなら、曲がり方が落ち着いていない。
            // 毎 tick 伝え直すことにならないよう、やめておく。
            val unsettled = !steady && sweeping.guessed && ticks - sweeping.from < stanceTicks + RENEW_MARGIN
            rerouted = drifted && !upset && turn != 0f && !unsettled
            if (upset || (drifted && !rerouted) || (!drifted && !steady)) {
                stopSweep()
                return
            }
        } else if (!redrawn && (!due || (!now && ticks < settledAt))) {
            return
        }

        if ((steady || rerouted) && calm >= CALM_TICKS) {
            val path = Sweep.path(turns)
            val length = Sweep.length(turn, path, stanceTicks, maxBend)
            if (length >= (stanceTicks + RENEW_MARGIN) * 2) {
                // 回り切って止まる前に、次を伝える。
                val plan = Sweep(heading, path, !steady, ticks, nanos, ticks + length - stanceTicks - RENEW_MARGIN, body.trackedBy.size)
                sweep = plan
                turnBody(plan.headingAt(ticks + length - stanceTicks), length)
                return
            }
        }
        if (sweeping != null) {
            // 続きをまとめて回せない。短い間隔で伝える、いつものやり方に戻す。
            sweep = null
            settledAt = ticks + stanceTicks
        }
        if (aimed != heading || tiltShown != tilt) turnBody(heading, stanceTicks)
    }

    /** 先の向きまでまとめて回すのをやめて、いまの向きを伝え直す。 */
    private fun stopSweep() {
        sweep = null
        settledAt = ticks + stanceTicks
        turnBody(heading, stanceTicks)
    }

    /** 車体と窓と人形を、[ticks] tick かけて [to] の向きまで回し、いまの傾きに合わせる。ハンドルも、それに合わせて動かす。 */
    private fun turnBody(to: Float, ticks: Int) {
        aimed = to
        tiltShown = tilt
        val transformation = VehicleGeometry.drivenTransformation(model, to, tilt)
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
        val transformation = VehicleGeometry.steeringTransformation(model, spec, to, lock, tilt)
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
        itemChanged = true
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

        // 見込みどおりに曲がったとみなす差（度/tick）。
        private const val STEADY_TURN = 0.001f

        // まとめて回している間に、車の向きが計画から何度ずれたら、計画をやめて伝え直すか。
        private const val MAX_DRIFT = 0.05f

        // まとめて回している車体が回り切る何 tick 前に、次を伝えるか。通信が遅れても、車体が止まって待たないようにする。
        private const val RENEW_MARGIN = 2

        // まとめて回している車体が、サーバーの tick の間隔の乱れで、実際の向きから何 tick 分までずれてよいか。
        private const val MAX_AHEAD = 1.0

        // tick の間隔が 50 ms からこの割合までの違いなら、乱れていないとみなす。これが [CALM_TICKS] 回続いたら、まとめて回し始める。
        private const val TICK_JITTER = 0.3
        private const val CALM_TICKS = 3

        // ハンドルを、車の向きより何 tick 分だけ先の向きでの位置に置くか。
        private const val STEERING_LEAD_TICKS = 1f

        // タイヤが 1 tick に転がって見える角度の上限（ラジアン）。速い車のタイヤは実際にはもっと回るが、
        // 2 つの姿勢が半回転以上離れると、クライアントは近いほう（逆回り）でつないでしまう。
        private const val MAX_ROLL = 0.6

        // 傾く車種が上限まで傾いたとき、前輪の切れ角を、立っているときよりどれだけ小さくするか（割合）。
        private const val LEANING_STRAIGHTENS = 0.6

        // 走っている間に傾く車種の、車体と窓の表示のしかた。使われることのない「左手に持った、ほかの人から見た姿」を借りていて、
        // リソースパックの側で、モデルの底面の中心が原点に来るようにずらしてある。
        private val GROUNDED = ItemDisplay.ItemDisplayTransform.THIRDPERSON_LEFTHAND

        // 車の大きさより外側まで描画される範囲（ブロック）。ミラーやウイングなど、モデルからはみ出す部分のため。
        private const val CULLING_MARGIN = 1.0

        /**
         * [model] の車を、見た目 [look] で [ground] に出す。前は [heading] を向く。
         * タイヤを別表示にする車種は、走っている間、車体とタイヤを [wheelTicks] tick ごとに描き直す。
         * [circuit] なら、どの車種でも毎 tick 描き直し、段差で跳ねる高さもならして描く。切り返したときに車体の向きが遅れず、
         * 坂でも細かく揺れない。
         */
        fun spawn(
            model: VehicleModel,
            look: VehicleModel.Look,
            ground: Location,
            heading: Float,
            wheelTicks: Int,
            circuit: Boolean,
        ): VehicleEntities {
            val base = ground.clone().apply {
                yaw = 0f
                pitch = 0f
            }
            val world = base.world
            val stanceTicks = if (circuit) 1 else if (model.wheels == null) HEADING_TICKS else wheelTicks
            // 出した直後は、ランプは点いていない。伝えるのは、タイヤ・窓・ハンドルを別表示にしているかどうかだけ。
            val windows = drivenGlass(model, look)
            val flags = bodyFlags(braking = false, headlights = false, model.wheels != null, windows != null, model.steering != null)
            val body = spawnBody(model, flagged(look.body, flags), base, heading)
            body.interpolationDuration = stanceTicks
            body.teleportDuration = GLIDE_TICKS
            val hitbox = spawnHitbox(model, body)
            val glass = windows?.let { spawnGlass(model, body, it, heading) }
            glass?.interpolationDuration = stanceTicks
            if (model.tilts) {
                for (display in listOfNotNull(body, glass)) {
                    display.itemDisplayTransform = GROUNDED
                    display.transformation = VehicleGeometry.tiltedTransformation(model, heading, Tilt.UPRIGHT)
                }
            }
            val steeringParts = model.steering?.let { spec ->
                steeringItems(look).map { item ->
                    world.spawn(VehicleGeometry.place(base, spec.right, spec.up, spec.forward, heading), ItemDisplay::class.java) { part ->
                        part.setItemStack(item)
                        part.transformation = VehicleGeometry.steeringTransformation(model, spec, heading, 0.0, Tilt.UPRIGHT)
                        part.interpolationDuration = stanceTicks
                        part.teleportDuration = GLIDE_TICKS
                        part.isPersistent = false
                    }
                }
            }.orEmpty()
            val seats = Seats.spawn(model, base, heading)
            // タイヤもエンティティとしては回転させない。位置も向きも、すべて transformation で表す。
            val pose = WheelPose(model, Stance(heading, 0.0, 0.0, Tilt.UPRIGHT))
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
            val maxBend = if (circuit) Sweep.CIRCUIT_MAX_BEND else Sweep.MAX_BEND
            val suspension = if (circuit) Suspension(base.y) else null
            return VehicleEntities(model, body, hitbox, seats, wheels, glass, steeringParts, stanceTicks, maxBend, look.body, suspension, heading)
        }

        /** [model] の車体を、アイテム [item] で [ground] に出す。前は [heading] を向く。 */
        fun spawnBody(model: VehicleModel, item: ItemStack, ground: Location, heading: Float): ItemDisplay {
            val base = Location(ground.world, ground.x, ground.y, ground.z)
            return base.world.spawn(base, ItemDisplay::class.java) { body ->
                body.setItemStack(item)
                body.transformation = VehicleGeometry.bodyTransformation(model, heading)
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
                glass.transformation = VehicleGeometry.bodyTransformation(model, heading)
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
    }
}

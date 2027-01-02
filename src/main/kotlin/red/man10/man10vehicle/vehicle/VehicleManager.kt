package red.man10.man10vehicle.vehicle

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Location
import org.bukkit.Sound
import org.bukkit.World
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import red.man10.man10vehicle.api.EndReason
import red.man10.man10vehicle.api.VehicleMove
import red.man10.man10vehicle.config.Settings
import red.man10.man10vehicle.config.SettingsStore
import red.man10.man10vehicle.garage.KeyData
import red.man10.man10vehicle.garage.VehicleKeys
import red.man10.man10vehicle.hold.Hold
import red.man10.man10vehicle.hold.Holds
import red.man10.man10vehicle.message.Messages
import red.man10.man10vehicle.model.VehicleModel
import red.man10.man10vehicle.upgrade.Tuning
import java.util.UUID
import java.util.logging.Level
import kotlin.math.abs
import kotlin.math.min
import kotlin.random.Random

/**
 * 車体の傷み具合。[durability] の耐久力のうち、[damage] の分のダメージをすでに受けている。
 * [toughness] は、衝突してもダメージにならない確率。
 */
class Condition(val durability: Int, var damage: Int, var toughness: Double) {
    val isBroken: Boolean get() = damage >= durability
}

/**
 * ワールドに出ている車 1 台と、出している間だけ持つ情報。
 * [key] は運転に必要な鍵、[tuning] は強化のレベル（走行性能には反映済み）、[condition] は車体の傷み具合、
 * [idleLimit] はだれも乗らないまま置いておける秒数、[bringer] は、この車を出しているとみなすプレイヤー。出した人か、その後で運転席に座った人。
 */
internal class ActiveVehicle(
    val vehicle: Vehicle,
    val key: KeyData,
    var tuning: Tuning,
    val condition: Condition,
    val idleLimit: Int,
    var bringer: UUID,
) {
    // だれも乗っていない状態が続いている秒数。
    var idleSeconds = 0

    // 最後に車を出したか、運転席に座った人が使った合鍵。マスターキーを使ったなら null。
    var spare: UUID? = null

    // [Vehicle.drivenDistance] のうち、走った記録として伝え終えた分。
    var reportedDistance = 0.0

    // 出してから、衝突でダメージが入ることを乗っている人に伝えたかどうか。
    var warned = false

    // 最後に、ほかの車との衝突を数えた tick。まだなければ null。
    // 同じ衝突を、ぶつかった側とぶつけられた側の両方で数えないために覚えておく。
    var collidedAt: Int? = null

    // このサーバー tick までは、速度計を出さない（アクションバーに出したほかの文を読ませるため）。
    var meterHeldUntil = 0

    // 最後に出した速度計の内容と、それを出したサーバー tick。同じ内容を毎回送り直さないために覚えておく。
    var meterShown: MeterReading? = null
    var meterShownAt = 0
}

/**
 * ワールドに出ている車をまとめて管理する。車を出す・しまう、毎 tick 進める、衝突のダメージを与える、
 * だれも乗らないまま時間が経った車をしまう、までを受け持つ。
 * 設定で決めた速さ以上で何かにぶつかった車と、決めた高さ以上から落ちた車は、ダメージを受ける。
 * 車同士もぶつかる。ほかの車や展示している車は、壁と同じように行く手を塞ぐ。
 * 設定で決めた深さ以上の水や溶岩に浸かった車は、一度で廃車になる。
 * [areas] で走れない場所には、車を入れない。境界で止め、ダメージは与えない。
 * プレイヤーの操作（乗る、クラクションなど）は [VehicleListener] が受け取る。
 */
class VehicleManager(
    private val plugin: Plugin,
    keys: VehicleKeys,
    private val settings: SettingsStore,
    private val areas: DrivingAreas?,
) {

    /** 衝突で車にダメージが入るたびに、車の ID とダメージの大きさを伝える先。 */
    var onDamaged: (UUID, Int) -> Unit = { _, _ -> }

    /** 車が廃車になるたびに、その ID と耐久力を伝える先。 */
    var onWrecked: (UUID, Int) -> Unit = { _, _ -> }

    /** 登録された車が走ったときに、車の ID、前回伝えてからの距離（ブロック）、いま運転している人（いなければ null）を伝える先。 */
    var onDriven: (UUID, Double, UUID?) -> Unit = { _, _, _ -> }

    /** 出ている車が、その車の鍵を手に持った人にスニークしながら右クリックされるたびに、その人と鍵を伝える先。 */
    var onSneakClicked: (Player, KeyData) -> Unit = { _, _ -> }

    /** そのプレイヤーが持っている、その ID の車をいま運転できる合鍵を答える先。なければ null。 */
    var spareHeldBy: (Player, UUID) -> UUID? = { _, _ -> null }

    /** 出ている車の運転席に、合鍵を使って座ったたびに、その人と合鍵を伝える先。 */
    var onSpareDriven: (Player, UUID) -> Unit = { _, _ -> }

    /** 登録された車がワールドから消えるたびに、その ID を伝える先。 */
    var onPutAway: (UUID) -> Unit = {}

    /** ほかのプラグインが確保している車。 */
    val holds = Holds(plugin)

    /** 展示している車 1 台と、それが占める範囲。 */
    private class Fixture(val vehicle: ParkedVehicle, val outline: Outline)

    // 展示している車。車の ID から引く。走っている車の行く手を塞ぐ。
    private val fixtures = HashMap<UUID, Fixture>()

    // 出ている車。出した順に並び、1 台を外すのに全体を探さなくて済む。
    private val entries = LinkedHashSet<ActiveVehicle>()

    // 当たり判定と各座席のエンティティの UUID から、その車を引く。
    private val byEntity = HashMap<UUID, ActiveVehicle>()

    // 車自身の ID から引く。
    private val byId = HashMap<UUID, ActiveVehicle>()

    // 出しているとみなすプレイヤーの UUID から引く。1 人が同時に出せるのは 1 台。負荷測定用の車は入れない。
    private val byBringer = HashMap<UUID, ActiveVehicle>()

    private var ticks = 0

    // ログに出した例外の、種類と出た場所。毎 tick 出る例外で、ログを埋めないために覚えておく。
    private val reported = HashSet<String>()

    private val explosion = Explosion()

    // 姿勢を決めた座席に見せる人形に写す、プレイヤーのスキン。
    private val skins = Skins(plugin)

    private val listener = VehicleListener(plugin, keys, this)

    init {
        plugin.server.pluginManager.registerEvents(explosion, plugin)
        plugin.server.pluginManager.registerEvents(listener, plugin)
        plugin.server.scheduler.runTaskTimer(plugin, Runnable { tick() }, 1L, 1L)
    }

    /** 車 [id] を出すのに使われた鍵。その車が出ていなければ null。 */
    fun keyOf(id: UUID): KeyData? = byId[id]?.key

    /** 出ている車 [id]。その車が出ていなければ null。 */
    fun vehicleOf(id: UUID): Vehicle? = byId[id]?.vehicle

    /** 出ている車 [id] の運転席に座っている人。車が出ていないか、だれも座っていなければ null。 */
    fun driverOf(id: UUID): Player? = byId[id]?.vehicle?.seats?.first()?.rider

    /** 出ている、登録された車の ID。 */
    val outIds: List<UUID> get() = entries.filter { it.bringer != STRESS }.map { it.key.vehicleId }

    /** 出ている車 [id] を、最後に出したか運転した人が使った合鍵。マスターキーを使ったか、車が出ていなければ null。 */
    fun spareOf(id: UUID): UUID? = byId[id]?.spare

    /** 展示している車 [id] を [vehicle]、それが占める範囲を [outline] として覚える。走っている車は、そこを通れなくなる。 */
    internal fun addFixture(id: UUID, vehicle: ParkedVehicle, outline: Outline) {
        fixtures[id] = Fixture(vehicle, outline)
    }

    /** 展示している車 [id] を忘れる。 */
    fun removeFixture(id: UUID) {
        fixtures.remove(id)
    }

    /**
     * [model] の車を、中心を [ground]、前を [heading] に向けて出したときに、ほかの車と重ならないかどうか。
     * [bringer] が先に出している車は、新しい車を出すときにしまうので、数えない。すり抜ける車も数えない。
     * [throughCars] なら、展示している車のほかは、どの車も数えない。
     */
    fun isClear(model: VehicleModel, ground: Location, heading: Float, bringer: UUID, throughCars: Boolean = false): Boolean {
        val place = Outline(ground.world, ground.x, ground.z, heading, model, ground.y)
        if (fixtures.values.any { it.outline.overlaps(place) }) return false
        return throughCars ||
            entries.none { it.bringer != STRESS && it.bringer != bringer && !passesThrough(it) && it.vehicle.outline().overlaps(place) }
    }

    /** [model] の車を、中心を [ground]、前を [heading] に向けて置いたときに、車で入れない場所にかからないかどうか。 */
    fun isInArea(model: VehicleModel, ground: Location, heading: Float): Boolean {
        val border = AreaBorder(model, areas ?: return true)
        return !border.touches(ground.world, AreaBorder.Pose(ground.x, ground.y, ground.z, heading))
    }

    /**
     * [active] の近くにある、ほかの車と、展示している車の範囲。[active] が 1 tick の間に届く所にあるものだけを集める。
     * 負荷測定用の車は、重なった場所に出すので、数えない。すり抜ける車は、お互いに数えない。
     */
    private fun obstaclesNear(active: ActiveVehicle): List<Outline> {
        val self = active.vehicle
        val own = self.outline()
        val margin = own.reach + abs(self.velocity) + NEAR_MARGIN
        var near: ArrayList<Outline>? = null
        val cars = if (passesThrough(active)) emptySet() else entries
        for (other in cars) {
            val vehicle = other.vehicle
            if (vehicle === self || other.bringer == STRESS) continue
            if (!vehicle.isWithin(own.world, own.x, own.z, margin + MAX_REACH) || passesThrough(other)) continue
            (near ?: ArrayList<Outline>().also { near = it }) += vehicle.outline()
        }
        for (fixture in fixtures.values) {
            val outline = fixture.outline
            val reach = margin + outline.reach
            if (outline.world != own.world || outline.distanceSquared(own) >= reach * reach) continue
            (near ?: ArrayList<Outline>().also { near = it }) += outline
        }
        return near ?: emptyList()
    }

    /** [entity] が当たり判定か座席になっている車。どの車のものでもなければ null。 */
    internal fun activeOf(entity: Entity): ActiveVehicle? = byEntity[entity.uniqueId]

    /** [player] が運転している車。運転していなければ null。 */
    internal fun drivenBy(player: Player): ActiveVehicle? =
        player.vehicle?.let(::activeOf)?.takeIf { it.vehicle.seats.first().rider == player }

    /** [player] が運転している、ウィリーできる車。この人の右クリックは、ウィリーの切り替えになる。運転していなければ null。 */
    internal fun wheelieOf(player: Player): ActiveVehicle? =
        drivenBy(player)?.takeIf { it.vehicle.model.wheelie != 0.0 }

    /** [entity] が座席になっている車。展示している車も含む。どの車の座席でもなければ null。 */
    internal fun rideableOf(entity: Entity): Rideable? =
        activeOf(entity)?.vehicle?.takeIf { it.seatOn(entity) != null }
            ?: fixtures.values.find { it.vehicle.seatOn(entity) != null }?.vehicle

    /**
     * [key] の車を [ground] に出す。車種は [model]、見た目は [look]、走行性能は [performance]、傷み具合は [condition]。
     * 強化のレベル [tuning] は、[performance] に反映済みのものを、後で調べられるように渡す。
     * 前は [heading] を向き、[horn] があればそれがクラクションの音になる。
     * 運転できるのは [key] かその合鍵を持っている人だけで、だれも乗らないまま [idleSeconds] 秒経つとしまわれる。
     * 合鍵で出したなら、その ID を [spare] に渡す。
     * 1 人が同時に出せる車は 1 台なので、[bringer] が先に出していた車はしまう。しまった車があれば true を返す。
     */
    fun bringOut(
        bringer: UUID,
        key: KeyData,
        model: VehicleModel,
        look: VehicleModel.Look,
        horn: VehicleModel.Horn?,
        tuning: Tuning,
        performance: Performance,
        condition: Condition,
        ground: Location,
        heading: Float,
        idleSeconds: Int,
        spare: UUID? = null,
    ): Boolean {
        byId[key.vehicleId]?.let(::remove)
        val other = byBringer[bringer]
        other?.let(::remove)
        val vehicle = Vehicle.spawn(model, look, performance.inWorld(ground.world), ground, heading, settings.current.wheelUpdateTicks, settings.current.isCircuit(ground.world))
        vehicle.immobile = condition.isBroken
        vehicle.horn = horn
        val active = ActiveVehicle(vehicle, key, tuning, condition, idleSeconds, bringer).also { it.spare = spare }
        vehicle.obstacles = { obstaclesNear(active) }
        register(active)
        // 出した人は、このあとすぐに乗ることが多い。
        if (model.seats.any { it.neck != null }) plugin.server.getPlayer(bringer)?.let(skins::prepare)
        return other != null
    }

    /**
     * [player] が、出ている車 [active] の運転席に座った。ここからは、その人が出している車とみなす。
     * 出した人が次の車を出しても、ほかの人が運転中の車をしまわないようにするため。
     * 1 人が同時に出せる車は 1 台なので、[player] が先に出していた車はしまう。しまった車があれば true を返す。
     */
    internal fun takeOver(player: Player, active: ActiveVehicle): Boolean {
        val driver = player.uniqueId
        if (active.bringer == driver || active.bringer == STRESS) return false
        val other = byBringer[driver]
        other?.let(::remove)
        byBringer.remove(active.bringer, active)
        active.bringer = driver
        byBringer[driver] = active
        return other != null
    }

    /** 出ている車 [id] の運転席に [player] を座らせ、操作のしかたを伝える。車が出ていないか、座らせられなければ false。 */
    fun seatDriver(id: UUID, player: Player): Boolean {
        val active = byId[id] ?: return false
        return active.vehicle.seatDriver(player).also { seated -> if (seated) listener.greetDriver(player, active) }
    }

    /**
     * 負荷測定用の車を、[center] の周りに [count] 台出す。車種は [model]、見た目は [look]、走行性能は [performance]。
     * [autopilot] の操作で走り続け、null なら止まったままになる。
     * だれのものでもなく、ダメージも受けず、[stopStress] を呼ぶまで残る。
     */
    fun startStress(model: VehicleModel, look: VehicleModel.Look, performance: Performance, center: Location, count: Int, autopilot: Vehicle.Controls?) {
        // 毎回同じ場所に出す。そうすれば、測定の結果を前の回と比べられる。
        val places = Random(STRESS_SEED)
        repeat(count) {
            val ground = center.clone().add(places.nextDouble(-STRESS_SPREAD, STRESS_SPREAD), 0.0, places.nextDouble(-STRESS_SPREAD, STRESS_SPREAD))
            val heading = places.nextDouble(-180.0, 180.0).toFloat()
            val vehicle = Vehicle.spawn(model, look, performance.inWorld(ground.world), ground, heading, settings.current.wheelUpdateTicks, settings.current.isCircuit(ground.world))
            vehicle.autopilot = autopilot
            // toughness が 1 なら衝突は決してダメージにならない。登録のない車なので、合う鍵も存在しない。
            val untouchable = Condition(Int.MAX_VALUE, 0, toughness = 1.0)
            register(ActiveVehicle(vehicle, KeyData(UUID.randomUUID(), 0), Tuning.STOCK, untouchable, Int.MAX_VALUE, STRESS))
        }
    }

    /** [startStress] で出した車をすべてしまい、その台数を返す。 */
    fun stopStress(): Int {
        val stressed = entries.filter { it.bringer == STRESS }
        stressed.forEach(::remove)
        return stressed.size
    }

    /** 車 [id] が出ていれば、強化のレベルを [tuning] に、走行性能を [performance] に、衝突がダメージにならない確率を [toughness] に変える。 */
    fun retune(id: UUID, tuning: Tuning, performance: Performance, toughness: Double) {
        val active = byId[id] ?: return
        active.tuning = tuning
        active.vehicle.performance = performance.inWorld(active.vehicle.location.world)
        active.condition.toughness = toughness
    }

    /** この性能の車が、[world] で出せる性能。サーキットモードのワールドでは、最高速度が上がる。 */
    private fun Performance.inWorld(world: World): Performance = copy(boost = settings.current.boostIn(world))

    /** 車 [id] が出ていれば、見た目を [look] に、クラクションの音を [horn] に変える。 */
    fun restyle(id: UUID, look: VehicleModel.Look, horn: VehicleModel.Horn?) {
        val vehicle = byId[id]?.vehicle ?: return
        vehicle.restyle(look)
        vehicle.horn = horn
    }

    /** 出ている車 [id] が受けているダメージ。出ていなければ 0。 */
    fun damageOf(id: UUID): Int = byId[id]?.condition?.damage ?: 0

    /** 車 [id] が出ていれば、ダメージを [damage] だけ直す。修理を保存している間に受けたダメージは、残しておく。 */
    fun repair(id: UUID, damage: Int) {
        val active = byId[id] ?: return
        active.condition.damage -= damage
        active.vehicle.immobile = active.condition.isBroken
    }

    /** 車 [id] をしまう。出ていなければ false を返す。 */
    fun putAway(id: UUID): Boolean {
        remove(byId[id] ?: return false)
        return true
    }

    /** 確保されている車 [id] を、確保したまましまう。出ていなければ何もしない。 */
    internal fun withdraw(id: UUID) {
        remove(byId[id] ?: return, ending = null)
    }

    /** 出ている車をすべてしまう。 */
    fun removeAll() {
        entries.toList().forEach { guarded(it.key.vehicleId) { remove(it) } }
    }

    /** 車 [id] についての [work] を行う。例外が出ても、ほかの車の処理は続ける。同じ例外は 1 度だけログに出す。 */
    private inline fun guarded(id: UUID, work: () -> Unit) {
        try {
            work()
        } catch (e: Exception) {
            if (reported.add("${e.javaClass.name} ${e.stackTrace.firstOrNull()}")) {
                plugin.logger.log(Level.SEVERE, "車 $id の処理に失敗しました（同じ失敗は、もうログに出しません）", e)
            }
        }
    }

    /**
     * 車に乗っていた人の、大きさとカメラの距離を元に戻す。プラグインの無効化時に、車をすべてしまったあとで使う。
     * 無効になったプラグインには、降りたことが伝わらない。
     */
    fun restoreRiders() {
        plugin.server.onlinePlayers.forEach(listener::restore)
    }

    private fun tick() {
        val settings = settings.current
        // 走らせている途中で一覧を書き換えないように、廃車にする車は集めておいて、最後にまとめて消す。
        val wrecked = LinkedHashSet<ActiveVehicle>()
        val sunk = ArrayList<Pair<ActiveVehicle, Vehicle.Liquid>>()
        // 止まっている車は、水や溶岩のほうが後から来ることがある。こちらは 1 秒ごとに確かめる。
        val everyone = ticks % 20 == 0
        val depth = settings.sinkDepth
        for (active in entries) {
            guarded(active.key.vehicleId) {
                val vehicle = active.vehicle
                val hold = holds[active.key.vehicleId]
                vehicle.isFrozen = hold?.isFrozen == true
                val from = if (hold == null) null else vehicle.location
                val impact = vehicle.tick(settings.turnView, settings.steeringTicks)
                if (hold != null && from != null) report(hold, from, vehicle.location)
                val checksDepth = depth > 0.0 && (everyone || !vehicle.isStopped)
                val liquid = if (checksDepth) vehicle.sunkIn(depth) else null
                val unharmed = hold?.takeUnless { it.terms.takesDamage }
                if (unharmed != null && checksDepth) {
                    if (liquid != null && !unharmed.isSunk) holds.tell(unharmed) { it.onSunk(unharmed) }
                    unharmed.isSunk = liquid != null
                }
                when {
                    liquid != null && unharmed == null -> sunk += active to liquid
                    impact != null -> collide(active, impact, settings, wrecked)
                }
                if (vehicle.turnedAway) turnAway(active)
                vehicle.glow(settings.lampGlow)
                vehicle.dress(skins)
                vehicle.listen(plugin)
            }
        }
        for ((id, fixture) in fixtures) {
            guarded(id) {
                fixture.vehicle.tick(settings.lampGlow)
                fixture.vehicle.dress(skins)
            }
        }
        for (active in wrecked) guarded(active.key.vehicleId) { scrap(active, Sound.ENTITY_ITEM_BREAK, "車が壊れて廃車になった！") }
        for ((active, liquid) in sunk) {
            // 同じ tick に、ほかの車にぶつけられて廃車になっていることがある。
            if (active in wrecked) continue
            guarded(active.key.vehicleId) {
                when (liquid) {
                    Vehicle.Liquid.WATER -> scrap(active, Sound.ENTITY_GENERIC_SPLASH, "車が水没して廃車になった！")
                    Vehicle.Liquid.LAVA -> scrap(active, Sound.BLOCK_LAVA_EXTINGUISH, "車が溶岩に沈んで廃車になった！")
                }
            }
        }
        if (++ticks % 20 == 0) sweep()
        if (ticks % Speedometer.INTERVAL_TICKS == 0) for (active in entries) guarded(active.key.vehicleId) { Speedometer.show(active) }
        if (ticks % DamageSmoke.INTERVAL_TICKS == 0) {
            for (active in entries) guarded(active.key.vehicleId) { DamageSmoke.show(active.vehicle, active.condition) }
        }
        holds.deliver()
    }

    /** 確保 [hold] の車が、この tick に [from] から [to] へ動いたことと、参加者が運転席を離れたことを、確保したプラグインに知らせる。 */
    private fun report(hold: Hold, from: Location, to: Location) {
        val driven = hold.isDriven
        if (hold.wasDriven && !driven) holds.tell(hold) { it.onDriverLeft(hold) }
        hold.wasDriven = driven
        if (from == to) return
        val move = VehicleMove(plugin.server.currentTick, from.toVector(), to.toVector())
        holds.tell(hold) { it.onMove(hold, move) }
    }

    /**
     * [active] が [impact] の強さで何かにぶつかった。強さに応じて、ダメージを与えるか、音だけ鳴らす。
     * ダメージは、強く当たるほど大きい（[crashDamage]）。落下のダメージは、高さによらず 1 で、傷まない着地では音も鳴らさない。
     * このダメージで耐久力が尽きた車は、[wrecked] に足す。呼び出した側が廃車にする。
     *
     * ほかの車にぶつかったときは、ぶつかっていった車も、ぶつけられた車も、人が乗っていればダメージを受ける。
     * だれも乗っていない車は、どちらの側でもダメージを受けない。運転手が降りた後にひとりでに転がって当たった車や、
     * 停めてあるだけの車が、それで壊されないようにするため。展示している車と負荷測定用の車も、ダメージを受けない。
     */
    private fun collide(active: ActiveVehicle, impact: Vehicle.Impact, settings: Settings, wrecked: MutableSet<ActiveVehicle>) {
        val hard = impact.speed >= settings.crashSpeed
        val amount = crashDamage(impact.force, settings.crashSpeed)
        when {
            hard && impact.vehicle -> {
                val other = impact.struck?.let { byEntity[it.hitbox.uniqueId] }
                // 正面からぶつかった 2 台は、どちらも「ぶつかっていった側」になり、同じ衝突が 2 回届く。1 回だけ数える。
                val counted = justCollided(active) || (other != null && justCollided(other))
                active.collidedAt = ticks
                other?.collidedAt = ticks
                val at = active.vehicle.location
                when {
                    counted -> Unit
                    active.vehicle.hasRiders || other?.vehicle?.hasRiders == true -> {
                        if (active.vehicle.hasRiders && crashed(active, amount, "ほかの車にぶつかって車体にダメージが入った！")) wrecked += active
                        if (other != null && other.bringer != STRESS && other.vehicle.hasRiders &&
                            crashed(other, amount, "ほかの車にぶつけられて車体にダメージが入った！")
                        ) {
                            wrecked += other
                        }
                    }
                    else -> at.world.playSound(at, Sound.ENTITY_ZOMBIE_ATTACK_WOODEN_DOOR, BUMP_VOLUME, BUMP_PITCH)
                }
            }
            hard -> if (crashed(active, amount, "ぶつかって車体にダメージが入った！")) wrecked += active
            impact.fall >= settings.fallHeight -> if (crashed(active, 1, "落下の衝撃で車体にダメージが入った！", quiet = true)) wrecked += active
            impact.speed >= BUMP_SPEED -> {
                val at = active.vehicle.location
                at.world.playSound(at, Sound.ENTITY_ZOMBIE_ATTACK_WOODEN_DOOR, BUMP_VOLUME, BUMP_PITCH)
            }
        }
    }

    /** 車で入れない場所の手前で止められたことを、[active] の運転手に知らせる。押し続けている間は、読める間隔で出し直す。 */
    private fun turnAway(active: ActiveVehicle) {
        val driver = active.vehicle.seats.first().rider ?: return
        if (plugin.server.currentTick < active.meterHeldUntil) return
        driver.sendActionBar(Component.text("ここは車で入れません。", NamedTextColor.RED))
        Speedometer.hold(active, NOTICE_TICKS)
    }

    /** [active] が、傷まない決まりで確保されていれば、その確保。 */
    private fun unharmedHold(active: ActiveVehicle): Hold? = holds[active.key.vehicleId]?.takeUnless { it.terms.takesDamage }

    /** [active] が、走っているほかの車をすり抜ける決まりで確保されているかどうか。 */
    private fun passesThrough(active: ActiveVehicle): Boolean = holds[active.key.vehicleId]?.terms?.collides == false

    /** [active] が、ついさっき、ほかの車との衝突を数えたばかりかどうか。 */
    private fun justCollided(active: ActiveVehicle): Boolean = active.collidedAt?.let { ticks - it < COLLISION_TICKS } ?: false

    /**
     * [active] が、ダメージを受けるほど強くぶつかった。衝突の音を鳴らし、今回 toughness で防げなければ車体に [amount] のダメージを与える。
     * [quiet] なら、ダメージを受けなかったときは音を鳴らさない。
     * 車を出してから最初のダメージのときだけ、乗っている人に [warning] を伝える。
     * このダメージで耐久力が尽きたら true を返す。その車は、呼び出した側が廃車にする。
     */
    private fun crashed(active: ActiveVehicle, amount: Int, warning: String, quiet: Boolean = false): Boolean {
        val vehicle = active.vehicle
        val condition = active.condition
        val unhurt = condition.isBroken || unharmedHold(active) != null || Random.nextDouble() < condition.toughness
        if (!unhurt || !quiet) {
            val at = vehicle.location
            at.world.playSound(at, Sound.ENTITY_ZOMBIE_ATTACK_IRON_DOOR, CRASH_VOLUME, CRASH_PITCH)
        }
        if (unhurt) return false

        val taken = min(amount, condition.durability - condition.damage)
        condition.damage += taken
        onDamaged(active.key.vehicleId, taken)
        if (condition.isBroken) return true
        val riders = vehicle.seats.mapNotNull { it.rider }
        if (!active.warned) {
            active.warned = true
            riders.forEach { it.sendMessage(Messages.warn(warning)) }
        }
        val left = condition.durability - condition.damage
        riders.forEach {
            it.sendActionBar(Component.text("車体の耐久力 $left/${condition.durability}", NamedTextColor.YELLOW))
        }
        Speedometer.hold(active, NOTICE_TICKS)
        if (left <= LOW_DURABILITY) {
            val caution = Messages.warn("車体の耐久力が残り $left です。0 になると廃車になります。").append(Messages.note(" $BROKEN_HELP"))
            riders.forEach { it.sendMessage(caution) }
        }
        return false
    }

    /**
     * 耐久力が尽きたか、水や溶岩に沈んだ [active] を廃車にする。[sound] を鳴らし、乗っている人を降ろして、車をワールドから消す。
     * 車は爆発して、乗っていた人は全員死ぬ（[Explosion]）。
     * 廃車になった車は、耐久力が尽きた車として登録に残り、修理するまで出せない。
     * 乗っていた人と出した人には、[headline] で理由を知らせる。
     */
    private fun scrap(active: ActiveVehicle, sound: Sound, headline: String) {
        val vehicle = active.vehicle
        val at = vehicle.location
        val riders = vehicle.seats.mapNotNull { it.rider }
        at.world.playSound(at, sound, CRASH_VOLUME, BREAK_PITCH)
        // 水や溶岩に沈んだ車は、耐久力が残っていても、尽きたことにする。
        onWrecked(active.key.vehicleId, active.condition.durability)
        remove(active, EndReason.WRECKED)
        val news = Messages.error(headline).append(Messages.note(" 修理するまでこの車は出せません。$BROKEN_HELP"))
        riders.forEach { it.sendMessage(news) }
        explosion.at(at, riders)
        // 出した人が乗っていなければ、その人にも知らせる。
        val bringer = plugin.server.getPlayer(active.bringer)
        if (bringer != null && bringer !in riders) bringer.sendMessage(news)
    }

    /**
     * 1 秒ごとの見回り。走った距離を伝え、ワールドから消えた車を管理から外し、だれも乗らないまま時間が経った車と、
     * 車を使えなくなったワールドにいる車をしまう。時間の上限を過ぎた確保も、ここで終わらせる。
     */
    private fun sweep() {
        // 見回りの途中で一覧を書き換えないように、しまう車は集めておいて、最後にまとめてしまう。
        val leaving = ArrayList<ActiveVehicle>()
        for (active in entries) guarded(active.key.vehicleId) { if (shouldLeave(active)) leaving += active }
        for (active in leaving) guarded(active.key.vehicleId) { remove(active) }
        holds.expire()
    }

    /** 見回りで [active] を確かめる。走った分を伝え、もうしまうべきなら true を返す。 */
    private fun shouldLeave(active: ActiveVehicle): Boolean {
        logDrive(active)
        if (!active.vehicle.isValid) return true
        // 車を出した後で、そのワールドが「車を使えるワールド」から外されることがある。
        if (!settings.current.allows(active.vehicle.location.world)) {
            val news = Messages.warn("このワールドでは車を使えなくなったため車をしまいました。")
            active.vehicle.seats.mapNotNull { it.rider }.forEach { it.sendMessage(news) }
            return true
        }
        active.idleSeconds = if (active.vehicle.hasRiders || holds[active.key.vehicleId] != null) 0 else active.idleSeconds + 1
        return active.idleSeconds >= active.idleLimit
    }

    /** [active] が前回から走った分を [onDriven] に伝える。負荷測定用の車は登録がないので、伝えない。 */
    private fun logDrive(active: ActiveVehicle) {
        val distance = active.vehicle.drivenDistance - active.reportedDistance
        if (distance == 0.0 || active.bringer == STRESS) return
        active.reportedDistance = active.vehicle.drivenDistance
        onDriven(active.key.vehicleId, distance, active.vehicle.seats.first().rider?.uniqueId)
    }

    private fun register(active: ActiveVehicle) {
        active.vehicle.border = areas?.let { AreaBorder(active.vehicle.model, it) }
        entries += active
        byEntity[active.vehicle.hitbox.uniqueId] = active
        active.vehicle.seats.forEach { byEntity[it.carrier.uniqueId] = active }
        byId[active.key.vehicleId] = active
        if (active.bringer != STRESS) byBringer[active.bringer] = active
    }

    /**
     * [active] を管理から外して、ワールドから消す。どの索引も、登録したときのキーで直接外す。
     * 確保されていれば、[ending] を理由にして終わらせる。null なら、確保は続ける。
     */
    private fun remove(active: ActiveVehicle, ending: EndReason? = EndReason.REMOVED) {
        logDrive(active)
        entries.remove(active)
        byEntity.remove(active.vehicle.hitbox.uniqueId)
        active.vehicle.seats.forEach { byEntity.remove(it.carrier.uniqueId) }
        byId.remove(active.key.vehicleId, active)
        byBringer.remove(active.bringer, active)
        try {
            active.vehicle.remove()
        } finally {
            // もう管理から外したので、うまく消せなくても、ロックは外す。
            if (ending != null) holds.end(active.key.vehicleId, ending)
            if (active.bringer != STRESS) onPutAway(active.key.vehicleId)
        }
    }

    companion object {
        internal const val REPLACED = "先に出していた車はしまいました。"
        internal const val BROKEN_HELP = "鍵を持って /vehicle tune で修理できます。"

        /** 耐久力の残りがこれ以下になったら、乗っている人に廃車が近いことを知らせる。 */
        internal const val LOW_DURABILITY = 3

        /**
         * 強さ [force]（ふだんの最高速度に対する割合）で当たった車が受けるダメージ。強さに比例し、[crashSpeed] ごとに 1 増える。
         * ダメージを受ける速さで当たったのなら、相手が逃げていて弱く当たっても、1 は受ける。
         */
        internal fun crashDamage(force: Double, crashSpeed: Double): Int = (force / crashSpeed + ROUNDING).toInt().coerceAtLeast(1)

        // 割り算の丸めで、ちょうどの値が 1 つ小さく数えられないように足す、ごく小さな値。
        private const val ROUNDING = 1e-6

        // 近くの車を集めるときに、車の大きさと 1 tick の動きに足しておく余裕（ブロック）。
        private const val NEAR_MARGIN = 0.5

        // 車の中心から一番遠い角までの距離の上限（ブロック）。これより大きい車は、近づくまで相手として数えられない。
        private const val MAX_REACH = 8.0

        // 負荷測定用の車を「出した人」として記録する ID。
        private val STRESS = UUID(0L, 0L)

        // 負荷測定用の車を、中心からどれだけ離れた範囲に出すか（ブロック）と、場所を決める乱数の種。
        private const val STRESS_SPREAD = 15.0
        private const val STRESS_SEED = 611

        // ほかの車との衝突を、同じ 1 回の衝突として数える時間（tick）。
        private const val COLLISION_TICKS = 10

        // 衝突や、入れない場所の知らせを読ませておく時間（tick）。
        private const val NOTICE_TICKS = 40

        // これより遅く当たったときは音を鳴らさない速さ（最高速度に対する割合）。
        // 1 tick の加速で出る速さより大きくして、壁に押し付けられているだけの車が鳴り続けないようにしている。
        private const val BUMP_SPEED = 0.2

        private const val BUMP_VOLUME = 0.6f
        private const val BUMP_PITCH = 0.7f
        private const val CRASH_VOLUME = 1.0f
        private const val CRASH_PITCH = 0.8f
        private const val BREAK_PITCH = 0.6f
    }
}

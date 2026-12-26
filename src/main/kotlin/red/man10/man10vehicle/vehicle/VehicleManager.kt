package red.man10.man10vehicle.vehicle

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Location
import org.bukkit.Sound
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import red.man10.man10vehicle.config.Settings
import red.man10.man10vehicle.config.SettingsStore
import red.man10.man10vehicle.garage.KeyData
import red.man10.man10vehicle.garage.VehicleKeys
import red.man10.man10vehicle.message.Messages
import red.man10.man10vehicle.model.VehicleModel
import java.util.UUID
import kotlin.random.Random

/**
 * 車体の傷み具合。[durability] 回の衝突に耐えられるうち、[damage] 回のダメージをすでに受けている。
 * [toughness] は、衝突してもダメージにならない確率。
 */
class Condition(val durability: Int, var damage: Int, var toughness: Double) {
    val isBroken: Boolean get() = damage >= durability
}

/**
 * ワールドに出ている車 1 台と、出している間だけ持つ情報。
 * [key] は運転に必要な鍵、[condition] は車体の傷み具合、[idleLimit] はだれも乗らないまま置いておける秒数、
 * [bringer] は出したプレイヤー。
 */
internal class ActiveVehicle(
    val vehicle: Vehicle,
    val key: KeyData,
    val condition: Condition,
    val idleLimit: Int,
    val bringer: UUID,
) {
    // だれも乗っていない状態が続いている秒数。
    var idleSeconds = 0

    // [Vehicle.drivenDistance] のうち、走った記録として伝え終えた分。
    var reportedDistance = 0.0

    // 出してから、衝突でダメージが入ることを乗っている人に伝えたかどうか。
    var warned = false

    // 最後にクラクションを鳴らしたサーバー tick。
    var honked = 0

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
 * 設定で決めた深さ以上の水や溶岩に浸かった車は、一度で廃車になる。
 * プレイヤーの操作（乗る、クラクションなど）は [VehicleListener] が受け取る。
 */
class VehicleManager(
    private val plugin: Plugin,
    keys: VehicleKeys,
    private val settings: SettingsStore,
) {

    /** 衝突で車にダメージが入るたびに、車の ID と新しいダメージの数を伝える先。 */
    var onDamaged: (UUID, Int) -> Unit = { _, _ -> }

    /** 登録された車が走ったときに、車の ID、前回伝えてからの距離（ブロック）、いま運転している人（いなければ null）を伝える先。 */
    var onDriven: (UUID, Double, UUID?) -> Unit = { _, _, _ -> }

    /** 登録された車がワールドから消えるたびに、その ID を伝える先。 */
    var onPutAway: (UUID) -> Unit = {}

    /** 登録された車が、壊れるか、水や溶岩に沈んで廃車になるたびに、その ID を伝える先。 */
    var onScrapped: (UUID) -> Unit = {}

    // 出ている車。出した順に並び、1 台を外すのに全体を探さなくて済む。
    private val entries = LinkedHashSet<ActiveVehicle>()

    // 当たり判定と各座席のエンティティの UUID から、その車を引く。
    private val byEntity = HashMap<UUID, ActiveVehicle>()

    // 車自身の ID から引く。
    private val byId = HashMap<UUID, ActiveVehicle>()

    // 出したプレイヤーの UUID から引く。1 人が同時に出せるのは 1 台。負荷測定用の車は入れない。
    private val byBringer = HashMap<UUID, ActiveVehicle>()

    private var ticks = 0

    init {
        plugin.server.pluginManager.registerEvents(VehicleListener(plugin, keys, this), plugin)
        plugin.server.scheduler.runTaskTimer(plugin, Runnable { tick() }, 1L, 1L)
    }

    /** 車 [id] を出すのに使われた鍵。その車が出ていなければ null。 */
    fun keyOf(id: UUID): KeyData? = byId[id]?.key

    /** 出ている車 [id]。その車が出ていなければ null。 */
    fun vehicleOf(id: UUID): Vehicle? = byId[id]?.vehicle

    /** [entity] が当たり判定か座席になっている車。どの車のものでもなければ null。 */
    internal fun activeOf(entity: Entity): ActiveVehicle? = byEntity[entity.uniqueId]

    /**
     * [key] の車を [ground] に出す。車種は [model]、見た目は [look]、走行性能は [performance]、傷み具合は [condition]。
     * 前は [heading] を向き、[horn] があればそれがクラクションの音になる。
     * 運転できるのは [key] を持っている人だけで、だれも乗らないまま [idleSeconds] 秒経つとしまわれる。
     * 1 人が同時に出せる車は 1 台なので、[bringer] が先に出していた車はしまう。しまった車があれば true を返す。
     */
    fun bringOut(
        bringer: UUID,
        key: KeyData,
        model: VehicleModel,
        look: VehicleModel.Look,
        horn: String?,
        performance: Performance,
        condition: Condition,
        ground: Location,
        heading: Float,
        idleSeconds: Int,
    ): Boolean {
        byId[key.vehicleId]?.let(::remove)
        val other = byBringer[bringer]
        other?.let(::remove)
        val vehicle = Vehicle.spawn(model, look, performance, ground, heading, settings.current.wheelUpdateTicks)
        vehicle.immobile = condition.isBroken
        vehicle.horn = horn
        register(ActiveVehicle(vehicle, key, condition, idleSeconds, bringer))
        return other != null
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
            val vehicle = Vehicle.spawn(model, look, performance, ground, heading, settings.current.wheelUpdateTicks)
            vehicle.autopilot = autopilot
            // toughness が 1 なら衝突は決してダメージにならない。登録のない車なので、合う鍵も存在しない。
            val untouchable = Condition(Int.MAX_VALUE, 0, toughness = 1.0)
            register(ActiveVehicle(vehicle, KeyData(UUID.randomUUID(), 0), untouchable, Int.MAX_VALUE, STRESS))
        }
    }

    /** [startStress] で出した車をすべてしまい、その台数を返す。 */
    fun stopStress(): Int {
        val stressed = entries.filter { it.bringer == STRESS }
        stressed.forEach(::remove)
        return stressed.size
    }

    /** 車 [id] が出ていれば、走行性能を [performance] に、衝突がダメージにならない確率を [toughness] に変える。 */
    fun retune(id: UUID, performance: Performance, toughness: Double) {
        val active = byId[id] ?: return
        active.vehicle.performance = performance
        active.condition.toughness = toughness
    }

    /** 車 [id] が出ていれば、見た目を [look] に、クラクションの音を [horn] に変える。 */
    fun restyle(id: UUID, look: VehicleModel.Look, horn: String?) {
        val vehicle = byId[id]?.vehicle ?: return
        vehicle.restyle(look)
        vehicle.horn = horn
    }

    /** 車 [id] が出ていれば、ダメージをすべて直す。 */
    fun repair(id: UUID) {
        val active = byId[id] ?: return
        active.condition.damage = 0
        active.vehicle.immobile = false
    }

    /** 車 [id] をしまう。出ていなければ false を返す。 */
    fun putAway(id: UUID): Boolean {
        remove(byId[id] ?: return false)
        return true
    }

    /** 出ている車をすべてしまう。 */
    fun removeAll() {
        entries.toList().forEach(::remove)
    }

    private fun tick() {
        val settings = settings.current
        // 走らせている途中で一覧を書き換えないように、廃車にする車は集めておいて、最後にまとめて消す。
        val wrecked = ArrayList<ActiveVehicle>()
        val sunk = ArrayList<Pair<ActiveVehicle, Vehicle.Liquid>>()
        // 止まっている車は、水や溶岩のほうが後から来ることがある。こちらは 1 秒ごとに確かめる。
        val everyone = ticks % 20 == 0
        val depth = settings.sinkDepth
        for (active in entries) {
            val vehicle = active.vehicle
            val impact = vehicle.tick(settings.turnView)
            val liquid = if (depth > 0.0 && (everyone || !vehicle.isStopped)) vehicle.sunkIn(depth) else null
            when {
                liquid != null -> sunk += active to liquid
                impact != null && collide(active, impact, settings) -> wrecked += active
            }
            vehicle.glow(settings.lampGlow)
        }
        wrecked.forEach { scrap(it, Sound.ENTITY_ITEM_BREAK, "車が壊れて廃車になった！") }
        for ((active, liquid) in sunk) {
            when (liquid) {
                Vehicle.Liquid.WATER -> scrap(active, Sound.ENTITY_GENERIC_SPLASH, "車が水没して廃車になった！")
                Vehicle.Liquid.LAVA -> scrap(active, Sound.BLOCK_LAVA_EXTINGUISH, "車が溶岩に沈んで廃車になった！")
            }
        }
        if (++ticks % 20 == 0) sweep()
        if (ticks % Speedometer.INTERVAL_TICKS == 0) entries.forEach(Speedometer::show)
    }

    /**
     * [active] が [impact] の強さで何かにぶつかった。強さに応じて、ダメージを与えるか、音だけ鳴らす。
     * このダメージで耐久力が尽きたら true を返す。
     */
    private fun collide(active: ActiveVehicle, impact: Vehicle.Impact, settings: Settings): Boolean {
        when {
            impact.speed >= settings.crashSpeed -> return crashed(active, "ぶつかって車体にダメージが入った！")
            impact.fall >= settings.fallHeight -> return crashed(active, "落下の衝撃で車体にダメージが入った！")
            impact.speed >= BUMP_SPEED || impact.fall >= BUMP_FALL -> {
                val at = active.vehicle.location
                at.world.playSound(at, Sound.ENTITY_ZOMBIE_ATTACK_WOODEN_DOOR, BUMP_VOLUME, BUMP_PITCH)
            }
        }
        return false
    }

    /**
     * [active] が、ダメージを受けるほど強くぶつかった。衝突の音を鳴らし、今回 toughness で防げなければ車体にダメージを与える。
     * 車を出してから最初のダメージのときだけ、乗っている人に [warning] を伝える。
     * このダメージで耐久力が尽きたら true を返す。その車は、呼び出した側が廃車にする。
     */
    private fun crashed(active: ActiveVehicle, warning: String): Boolean {
        val vehicle = active.vehicle
        val at = vehicle.location
        at.world.playSound(at, Sound.ENTITY_ZOMBIE_ATTACK_IRON_DOOR, CRASH_VOLUME, CRASH_PITCH)
        val condition = active.condition
        if (condition.isBroken || Random.nextDouble() < condition.toughness) return false

        condition.damage++
        // 廃車になる車は、登録ごと消すので、ダメージは保存しない。
        if (condition.isBroken) return true
        onDamaged(active.key.vehicleId, condition.damage)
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
     * 耐久力が尽きたか、水や溶岩に沈んだ [active] を廃車にする。[sound] を鳴らし、乗っている人を降ろし、車をワールドから消して、
     * 登録を消すよう伝える。乗っていた人と出した人には、[headline] で理由を知らせる。
     */
    private fun scrap(active: ActiveVehicle, sound: Sound, headline: String) {
        val vehicle = active.vehicle
        val at = vehicle.location
        val riders = vehicle.seats.mapNotNull { it.rider }
        at.world.playSound(at, sound, CRASH_VOLUME, BREAK_PITCH)
        remove(active, scrapped = true)
        val news = Messages.error(headline).append(Messages.note(" この車は登録から消え、鍵も使えなくなります。"))
        riders.forEach { it.sendMessage(news) }
        // 出した人が乗っていなければ、その人にも知らせる。
        val bringer = plugin.server.getPlayer(active.bringer)
        if (bringer != null && bringer !in riders) bringer.sendMessage(news)
    }

    /**
     * 1 秒ごとの見回り。走った距離を伝え、ワールドから消えた車を管理から外し、だれも乗らないまま時間が経った車と、
     * 車を使えなくなったワールドにいる車をしまう。
     */
    private fun sweep() {
        // 見回りの途中で一覧を書き換えないように、しまう車は集めておいて、最後にまとめてしまう。
        val leaving = ArrayList<ActiveVehicle>()
        for (active in entries) {
            logDrive(active)
            if (!active.vehicle.isValid) {
                leaving += active
                continue
            }
            // 車を出した後で、そのワールドが「車を使えるワールド」から外されることがある。
            if (!settings.current.allows(active.vehicle.location.world)) {
                val news = Messages.warn("このワールドでは車を使えなくなったため、車をしまいました。")
                active.vehicle.seats.mapNotNull { it.rider }.forEach { it.sendMessage(news) }
                leaving += active
                continue
            }
            active.idleSeconds = if (active.vehicle.hasRiders) 0 else active.idleSeconds + 1
            if (active.idleSeconds >= active.idleLimit) leaving += active
        }
        leaving.forEach(::remove)
    }

    /** [active] が前回から走った分を [onDriven] に伝える。負荷測定用の車は登録がないので、伝えない。 */
    private fun logDrive(active: ActiveVehicle) {
        val distance = active.vehicle.drivenDistance - active.reportedDistance
        if (distance == 0.0 || active.bringer == STRESS) return
        active.reportedDistance = active.vehicle.drivenDistance
        onDriven(active.key.vehicleId, distance, active.vehicle.seats.first().rider?.uniqueId)
    }

    private fun register(active: ActiveVehicle) {
        entries += active
        byEntity[active.vehicle.hitbox.uniqueId] = active
        active.vehicle.seats.forEach { byEntity[it.carrier.uniqueId] = active }
        byId[active.key.vehicleId] = active
        if (active.bringer != STRESS) byBringer[active.bringer] = active
    }

    /** [active] を管理から外して、ワールドから消す。どの索引も、登録したときのキーで直接外す。 */
    /** [active] をワールドから消す。[scrapped] なら、廃車になった車として、走った記録を残さずに登録を消すよう伝える。 */
    private fun remove(active: ActiveVehicle, scrapped: Boolean = false) {
        // 廃車にした車の走った記録は、登録を消す処理と前後すると、消えた車に書き込もうとして失敗する。
        if (!scrapped) logDrive(active)
        entries.remove(active)
        byEntity.remove(active.vehicle.hitbox.uniqueId)
        active.vehicle.seats.forEach { byEntity.remove(it.carrier.uniqueId) }
        byId.remove(active.key.vehicleId, active)
        byBringer.remove(active.bringer, active)
        active.vehicle.remove()
        if (active.bringer == STRESS) return
        onPutAway(active.key.vehicleId)
        if (scrapped) onScrapped(active.key.vehicleId)
    }

    companion object {
        internal const val BROKEN_HELP = "鍵を持って /vehicle tune で修理できます。"

        /** 耐久力の残りがこれ以下になったら、乗っている人に廃車が近いことを知らせる。 */
        internal const val LOW_DURABILITY = 3

        // 負荷測定用の車を「出した人」として記録する ID。
        private val STRESS = UUID(0L, 0L)

        // 負荷測定用の車を、中心からどれだけ離れた範囲に出すか（ブロック）と、場所を決める乱数の種。
        private const val STRESS_SPREAD = 15.0
        private const val STRESS_SEED = 611

        // 衝突の知らせを読ませておく時間（tick）。
        private const val NOTICE_TICKS = 40

        // これより遅く当たったときは音を鳴らさない速さ（最高速度に対する割合）。
        // 1 tick の加速で出る速さより大きくして、壁に押し付けられているだけの車が鳴り続けないようにしている。
        private const val BUMP_SPEED = 0.2

        // これより低い落下では着地の音を鳴らさない高さ（ブロック）。ハーフブロックを下りる程度では鳴らさない。
        private const val BUMP_FALL = 1.0

        private const val BUMP_VOLUME = 0.6f
        private const val BUMP_PITCH = 0.7f
        private const val CRASH_VOLUME = 1.0f
        private const val CRASH_PITCH = 0.8f
        private const val BREAK_PITCH = 0.6f
    }
}

package red.man10.man10vehicle.garage

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickCallback
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Location
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerInteractAtEntityEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.plugin.Plugin
import red.man10.man10vehicle.command.Permissions
import red.man10.man10vehicle.config.Settings
import red.man10.man10vehicle.config.SettingsStore
import red.man10.man10vehicle.message.Messages
import red.man10.man10vehicle.model.VehicleModel
import red.man10.man10vehicle.storage.Background
import red.man10.man10vehicle.storage.ParkResult
import red.man10.man10vehicle.storage.ParkingSpot
import red.man10.man10vehicle.storage.VehicleRecord
import red.man10.man10vehicle.storage.VehicleRepository
import red.man10.man10vehicle.vehicle.LampSignal
import red.man10.man10vehicle.vehicle.Outline
import red.man10.man10vehicle.vehicle.ParkedVehicle
import red.man10.man10vehicle.vehicle.VehicleEntities
import red.man10.man10vehicle.vehicle.VehicleManager
import java.time.Duration
import java.time.LocalDateTime
import java.util.UUID
import java.util.logging.Level

/**
 * 車の展示。自分が建築できる土地に車を置いたままにして、だれでも見られるようにする。
 * 右クリックするとだれでも乗れて、運転席からランプとクラクションを操作できる。スニークしながらなら、車の情報が出る。
 * その車の鍵を手に持って右クリックすると、展示をやめて、そのまま走り出せる。
 *
 * 置いた場所は保存先に残し、車の表示は、その場所のチャンクが読み込まれている間だけ出す。
 * 展示中の車は鍵で出せず、展示をやめるとまた出せるようになる。やめられるのは、鍵を持っている人と、
 * その場所にいま建築できる人。土地の持ち主が変わっても、前の人の車が残り続けることはない。
 *
 * 運営（`man10vehicle.admin` を持つ人）は、展示できるワールド・建築できる土地・台数の決まりを受けずに展示できる。
 */
class Parking(
    private val plugin: Plugin,
    private val repository: VehicleRepository,
    private val background: Background,
    private val keys: VehicleKeys,
    private val lookup: VehicleLookup,
    private val vehicles: VehicleManager,
    private val locks: VehicleLocks,
    private val history: HistoryRecorder,
    private val store: SettingsStore,
) : Listener {

    /** このサーバーで展示している車 1 台。[display] は、ワールドに出していなければ null。 */
    private class Entry(var record: VehicleRecord, val spot: ParkingSpot) {
        var display: ParkedVehicle? = null
    }

    /** 展示中の車が、その車の鍵を手に持って右クリックされるたびに、その人と鍵を伝える先。 */
    var onKeyUsed: (Player, KeyData) -> Unit = { _, _ -> }

    private val settings: Settings get() = store.current

    private val entries = HashMap<UUID, Entry>()

    // 当たり判定のエンティティの UUID から、展示している車の ID を引く。
    private val byHitbox = HashMap<UUID, UUID>()

    // 展示の保存を待っているプレイヤー。続けて実行して、台数の上限を超えないようにする。
    private val saving = HashSet<UUID>()

    // プレイヤーごとの、最後に展示の車を右クリックしたか、車を展示しようとしたときのサーバーの tick。
    private val lastClick = HashMap<UUID, Int>()

    // このサーバーで展示を始めたかやめた回数。一覧を読んでいる間に変わったら、読んだ一覧は古い。
    private var changes = 0

    // 直前に一覧を読めなかったかどうか。データベースが落ちている間、同じ知らせを出し続けないために覚えておく。
    private var loadFailed = false

    init {
        vehicles.onSneakClicked = { player, key ->
            if (!isRepeated(player) && player.hasPermission(Permissions.USER)) park(player, key)
        }
        refresh()
        plugin.server.scheduler.runTaskTimer(plugin, Runnable { refresh() }, REFRESH_TICKS, REFRESH_TICKS)
        plugin.server.scheduler.runTaskTimer(plugin, Runnable { entries.values.forEach(::syncDisplay) }, SYNC_TICKS, SYNC_TICKS)
    }

    /** [player] が出している [key] の車を、いま停まっている場所に展示する。 */
    fun park(player: Player, key: KeyData) {
        val vehicle = vehicles.vehicleOf(key.vehicleId)
        if (vehicle == null) {
            lookup.lookUp(player, key) { record ->
                when {
                    record == null -> Unit
                    record.parkingSpot != null -> showParkedNotice(player, key, record)
                    else -> player.sendMessage(Messages.error("車を出して展示したい場所に停めてから実行してください。"))
                }
            }
            return
        }
        val at = vehicle.location
        val unrestricted = player.hasPermission(Permissions.ADMIN)
        val refusal = when {
            vehicles.keyOf(key.vehicleId) != key -> "この鍵は無効になっています。"
            !unrestricted && !settings.parking.allows(at.world) -> "このワールドでは車を展示できません。"
            player.world != at.world || player.location.distance(at) > REACH -> "車の近くで実行してください。"
            vehicle.hasRiders -> "全員が降りてから実行してください。"
            !vehicle.isStopped -> "車が止まってから実行してください。"
            !vehicles.isInArea(vehicle.model, at, vehicle.heading) -> "車が入れない場所には展示できません。"
            else -> null
        }
        if (refusal != null) {
            player.sendMessage(Messages.error(refusal))
            return
        }
        if (!unrestricted && !BuildCheck.allows(player, VehicleEntities.corners(vehicle.model, at, vehicle.heading))) {
            player.sendMessage(Messages.error("ここには車を展示できません。"))
            player.sendMessage(Messages.detail("車全体が自分の建築できる土地に入るように停めてください。"))
            return
        }
        if (!saving.add(player.uniqueId)) return
        val limit = settings.parking.limit.takeUnless { unrestricted }
        val spot = ParkingSpot(
            locks.serverId, at.world.name, at.x, at.y, at.z, vehicle.heading, player.uniqueId,
            // データベースには秒までしか入らない。
            LocalDateTime.now().withNano(0),
        )
        background.run(key.vehicleId, {
            val outcome = repository.park(key.vehicleId, spot, limit)
            outcome to if (outcome == ParkResult.PARKED) repository.find(key.vehicleId) else null
        }) { result ->
            saving.remove(player.uniqueId)
            val (outcome, record) = result.getOrElse { e ->
                plugin.logger.log(Level.SEVERE, "車 ${key.vehicleId} の展示を保存できませんでした", e)
                player.sendMessage(Messages.error(Messages.DATABASE_DOWN))
                return@run
            }
            when (outcome) {
                ParkResult.LIMIT -> player.sendMessage(Messages.error("展示できるのは 1 人 $limit 台までです。"))
                ParkResult.NOT_ACTIVE -> player.sendMessage(Messages.error("車がしまわれたため展示できませんでした。"))
                ParkResult.PARKED -> {
                    changes++
                    vehicles.putAway(key.vehicleId)
                    if (record != null) addOrUpdate(record)
                    entries[key.vehicleId]?.display?.signal(LampSignal.PARK)
                    player.sendMessage(Messages.success("「${record?.name}」を展示しました。"))
                    player.sendMessage(Messages.detail("また走るときは鍵を持って車を右クリック！"))
                }
            }
        }
    }

    /** [key] の車 [record] は展示中なので出せない、と [player] に伝える。展示をやめるボタンを付ける。 */
    fun showParkedNotice(player: Player, key: KeyData, record: VehicleRecord) {
        val spot = record.parkingSpot ?: return
        val place = listOf(spot.x, spot.y, spot.z).joinToString { Location.locToBlock(it).toString() }
        player.sendMessage(Messages.warn("「${record.name}」は展示中です。").append(Messages.note(" (${spot.world} $place)")))
        val unparkButton = buttonAction { clicker ->
            if (!keys.holds(clicker, key)) {
                clicker.sendMessage(Messages.error("展示をやめるにはこの車の鍵が必要です。"))
                return@buttonAction
            }
            // ボタンを出してから、鍵が再発行されているかもしれない。
            lookup.lookUp(clicker, key) { now -> if (now != null) unpark(clicker, now) }
        }
        player.sendMessage(Messages.line(Messages.button("展示をやめる", "また鍵で車を出せるようになります", unparkButton)))
    }

    /** 車 [id] を展示していれば、見た目を [look] に、クラクションの音を [horn] に変える。 */
    fun restyle(id: UUID, look: VehicleModel.Look, horn: VehicleModel.Horn?) {
        entries[id]?.display?.restyle(look, horn)
    }

    /** プラグインの無効化時に使う。展示の記録は残し、表示だけを消す。 */
    fun close() {
        entries.values.forEach(::removeDisplay)
        entries.clear()
    }

    // 展示している車へのクリックは、このプラグインだけが扱う。ほかのプラグインより先に受け取って、取り消しておく。
    // そうしないと、土地を守るプラグインが、クリックした人に「ここではエンティティを使えない」と断りの文を出す。
    @EventHandler(priority = EventPriority.LOWEST)
    fun onInteract(event: PlayerInteractEntityEvent) {
        val id = byHitbox[event.rightClicked.uniqueId] ?: return
        event.isCancelled = true
        if (event.hand != EquipmentSlot.HAND) return
        val player = event.player
        if (isRepeated(player) || player.vehicle != null) return
        // スニーク中は、座ってもすぐ降りてしまう。乗る代わりに、車の情報を見せる。
        if (!player.isSneaking) {
            val key = keys.read(player.inventory.itemInMainHand)
            if (key != null && key.vehicleId == id) onKeyUsed(player, key) else entries[id]?.display?.let { board(player, it) }
            return
        }
        background.run({ repository.find(id) }) { result ->
            val record = result.getOrElse { e ->
                plugin.logger.log(Level.SEVERE, "展示中の車 $id を読み込めませんでした", e)
                player.sendMessage(Messages.error(Messages.DATABASE_DOWN))
                return@run
            }
            if (record?.parkingSpot != null) showInfo(player, record, record.parkingSpot)
        }
    }

    // エンティティへのクリックは、クリックした位置つきの知らせも、別に届く。そちらも同じ理由で取り消す。
    @EventHandler(priority = EventPriority.LOWEST)
    fun onInteractAt(event: PlayerInteractAtEntityEvent) {
        if (event.rightClicked.uniqueId in byHitbox) event.isCancelled = true
    }

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        lastClick.remove(event.player.uniqueId)
    }

    /** [player] の右クリックが、押し続けたために続けて届いたものかどうか。右クリックを受け取るたびに呼ぶ。 */
    private fun isRepeated(player: Player): Boolean {
        val now = plugin.server.currentTick
        val last = lastClick.put(player.uniqueId, now)
        return last != null && now - last < CLICK_COOLDOWN_TICKS
    }

    /** [player] を、展示中の車 [display] の空いている座席に座らせる。運転席にも、だれでも座れる。 */
    private fun board(player: Player, display: ParkedVehicle) {
        val seat = display.board(player, mayDrive = true)
        when {
            seat == null -> {
                // 空席があるのに座れなかったのは、ほかのプラグインが最後の段階で止めたから。
                val vacant = display.seats.any { it.rider == null }
                player.sendMessage(Messages.error(if (vacant) "いまはこの車に乗れません。" else "空いている座席がありません。"))
            }
            seat === display.seats.first() -> player.sendActionBar(Component.text(DRIVER_HELP, NamedTextColor.GREEN, TextDecoration.BOLD))
        }
    }

    /** 展示中の車 [record] がどんな車かを [player] に見せる。 */
    private fun showInfo(player: Player, record: VehicleRecord, spot: ParkingSpot) {
        player.sendMessage(
            Messages.header("「${record.name}」").append(Messages.note(" (${lookup.modelName(record)} / ${record.plate})")),
        )
        val parker = plugin.server.getOfflinePlayer(spot.parkedBy).name ?: "不明"
        val lines = history.describe(record) + ("展示" to "$parker (${HistoryRecorder.DATE.format(spot.parkedAt)} から)")
        for ((label, value) in lines) player.sendMessage(Messages.info(label).append(Messages.note("  $value")))
        val removeButton = buttonAction { clicker -> removeByButton(clicker, record.id) }
        player.sendMessage(Messages.line(Messages.button("撤去", "鍵を持っている人かここに建築できる人が撤去できます", removeButton)))
    }

    /** [player] が、その場で展示中の車 [id] を撤去しようとした。 */
    private fun removeByButton(player: Player, id: UUID) {
        val entry = entries[id]
        val record = entry?.record
        if (entry == null || record == null) {
            player.sendMessage(Messages.warn(NOT_PARKED))
            return
        }
        if (!keys.holds(player, KeyData(id, record.keyVersion))) {
            val at = entry.spot.at()
            val model = settings.model(record.model)
            if (at == null || model == null || player.world != at.world || player.location.distance(at) > REACH) {
                player.sendMessage(Messages.error("車の近くで実行してください。"))
                return
            }
            if (!BuildCheck.allows(player, VehicleEntities.corners(model, at, entry.spot.yaw))) {
                player.sendMessage(Messages.error("撤去できるのは鍵を持っている人かここに建築できる人だけです。"))
                return
            }
        }
        unpark(player, record)
    }

    /** [player] の操作で、[record] の車の展示をやめる。 */
    private fun unpark(player: Player, record: VehicleRecord) {
        background.run(record.id, { repository.unpark(record.id) }) { result ->
            val ended = result.getOrElse { e ->
                plugin.logger.log(Level.SEVERE, "車 ${record.id} の展示をやめられませんでした", e)
                player.sendMessage(Messages.error(Messages.DATABASE_DOWN))
                return@run
            }
            if (!ended) {
                changes++
                remove(record.id)
                player.sendMessage(Messages.warn(NOT_PARKED))
                return@run
            }
            forget(player, record)
            player.sendMessage(Messages.success("「${record.name}」の展示をやめました。").append(Messages.note(" 鍵でまた出せます。")))
        }
    }

    /** 保存先で展示をやめた車 [record] を、ワールドから消す。[player] がほかの人の展示をやめたなら、展示した人に知らせる。 */
    fun forget(player: Player, record: VehicleRecord) {
        changes++
        remove(record.id)
        val parker = record.parkingSpot?.parkedBy?.takeIf { it != player.uniqueId }?.let(plugin.server::getPlayer) ?: return
        parker.sendMessage(Messages.warn("${player.name} が展示中の「${record.name}」を撤去しました。"))
        parker.sendMessage(Messages.detail("車は鍵でまた出せます。"))
    }

    /** 展示の一覧を読み直す。ほかのサーバーで展示をやめた車や見た目を変えた車も、これで反映される。 */
    private fun refresh() {
        val before = changes
        background.run({ repository.listParked(locks.serverId) }) { result ->
            val records = result.getOrElse { e ->
                if (!loadFailed) plugin.logger.log(Level.WARNING, "展示中の車の一覧を読めませんでした。読めるまで続けます", e)
                loadFailed = true
                return@run
            }
            loadFailed = false
            // 読んでいる間に展示が変わっていたら捨てて、次の機会に読み直す。
            if (changes != before) return@run
            val current = records.mapTo(HashSet()) { it.id }
            for (id in entries.keys - current) remove(id)
            records.forEach(::addOrUpdate)
        }
    }

    /** [record] の車を、保存されている場所に展示する。すでに同じ場所に展示していれば、見た目だけを合わせる。 */
    private fun addOrUpdate(record: VehicleRecord) {
        val spot = record.parkingSpot ?: return
        val existing = entries[record.id]
        if (existing?.spot == spot) {
            val repainted = existing.record.appearance.encodedColors != record.appearance.encodedColors ||
                existing.record.appearance.encodedChoices != record.appearance.encodedChoices
            existing.record = record
            if (repainted) settings.model(record.model)?.let { existing.display?.restyle(it.look(record.appearance), it.hornOf(record.appearance)) }
            return
        }
        remove(record.id)
        syncDisplay(Entry(record, spot).also { entries[record.id] = it })
    }

    private fun remove(id: UUID) {
        entries.remove(id)?.let(::removeDisplay)
    }

    /**
     * [entry] をワールドに出すか消すかを、いまの状態に合わせる。表示はワールドに保存しないので、
     * チャンクの読み込みが解除されると消える。次に読み込まれたときに出し直す。
     */
    private fun syncDisplay(entry: Entry) {
        val at = entry.spot.at()
        val model = settings.model(entry.record.model)
        // 運営は、展示できるワールドのほかにも展示できる。車を使えるワールドにある展示は、すべて出す。
        val shouldShow = at != null && model != null && settings.allows(at.world) && isReady(at)
        if (entry.display?.isValid == false || !shouldShow) removeDisplay(entry)
        if (entry.display != null || !shouldShow || at == null || model == null) return
        val display = ParkedVehicle.spawn(model, model.look(entry.record.appearance), model.hornOf(entry.record.appearance), at, entry.spot.yaw)
        entry.display = display
        byHitbox[display.hitbox.uniqueId] = entry.record.id
        // 展示している車は、走っている車の行く手を塞ぐ。
        vehicles.addFixture(entry.record.id, display, Outline(at.world, at.x, at.z, entry.spot.yaw, model, at.y))
    }

    private fun removeDisplay(entry: Entry) {
        val display = entry.display ?: return
        entry.display = null
        byHitbox.remove(display.hitbox.uniqueId)
        vehicles.removeFixture(entry.record.id)
        display.remove()
    }

    /** [at] のチャンクが、エンティティを置ける状態まで読み込まれているか。読み込まれていないチャンクを読み込むことはない。 */
    private fun isReady(at: Location): Boolean =
        at.world.isChunkLoaded(at.blockX shr 4, at.blockZ shr 4) && at.chunk.isEntitiesLoaded

    /** [spot] のワールドでの位置。ワールドが読み込まれていなければ null。 */
    fun locationOf(spot: ParkingSpot): Location? = spot.at()

    private fun ParkingSpot.at(): Location? = plugin.server.getWorld(world)?.let { Location(it, x, y, z) }

    /** チャットのボタンが押されたときに、押したプレイヤーで [action] を行う。 */
    private fun buttonAction(action: (Player) -> Unit): ClickEvent = ClickEvent.callback(
        { audience -> (audience as? Player)?.let(action) },
        ClickCallback.Options.builder().uses(ClickCallback.UNLIMITED_USES).lifetime(BUTTON_LIFETIME).build(),
    )

    companion object {
        const val NOT_PARKED = "この車はもう展示されていません。"

        // 展示する車・撤去する車から、どれだけ離れていてよいか（ブロック）。
        const val REACH = 16.0

        private const val DRIVER_HELP = "スペース ブレーキランプ・F ライト・左クリック ホーン・スニーク 降りる"

        // 展示の一覧を読み直す間隔と、表示を合わせる間隔（tick）。
        private const val REFRESH_TICKS = 20L * 60
        private const val SYNC_TICKS = 20L

        // 右クリックを押し続けると、クリックが何度も届く。
        private const val CLICK_COOLDOWN_TICKS = 10

        private val BUTTON_LIFETIME: Duration = Duration.ofMinutes(5)
    }
}

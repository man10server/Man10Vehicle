package red.man10.man10vehicle.garage

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import red.man10.man10vehicle.command.Permissions
import red.man10.man10vehicle.config.SettingsStore
import red.man10.man10vehicle.current
import red.man10.man10vehicle.giveOrDrop
import red.man10.man10vehicle.message.Messages
import red.man10.man10vehicle.storage.Background
import red.man10.man10vehicle.storage.SpareKey
import red.man10.man10vehicle.storage.SpareResult
import red.man10.man10vehicle.storage.VehicleRecord
import red.man10.man10vehicle.storage.VehicleRepository
import red.man10.man10vehicle.vehicle.VehicleManager
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.logging.Level

/**
 * 車の合鍵。マスターキー（車の鍵）を持っている人が作って人に貸し、いつでも有効・無効を切り替えられる。
 * 合鍵でできるのは、車を出す・しまう・運転することだけ。持っている人ならだれでも使える。
 *
 * 運転席に座れるかはその場で決めるので、このサーバーに出ている車の合鍵は [known] に覚えておき、[REFRESH_TICKS] ごとに読み直す。
 * 使われている合鍵の期限が切れるか無効にされたら、車をしまう。ほかのサーバーで無効にされたときは、次に読み直したときに気づく。
 * 確保されている車は、確保が終わってからしまう。レースの途中で車が消えないようにするため。
 */
class SpareKeys(
    private val plugin: Plugin,
    private val repository: VehicleRepository,
    private val background: Background,
    private val keys: VehicleKeys,
    private val lookup: VehicleLookup,
    private val vehicles: VehicleManager,
    private val store: SettingsStore,
) {

    private val limit: Int get() = store.current.spareLimit

    // このサーバーに出ている車の合鍵。車の ID から引く。
    private val known = HashMap<UUID, List<SpareKey>>()

    // 使われている合鍵のうち、期限が近いことを伝えたものと、そのとき伝えた段階（WARNING_MINUTES のどれか）。
    private val warned = HashMap<UUID, Long>()

    init {
        vehicles.spareHeldBy = { player, id -> usable(id, keys.heldSpares(player, id))?.id }
        vehicles.onSpareDriven = ::logUse
        plugin.server.scheduler.runTaskTimer(plugin, Runnable { refresh() }, REFRESH_TICKS, REFRESH_TICKS)
        plugin.server.scheduler.runTaskTimer(plugin, Runnable { vehicles.outIds.forEach(::watchDeadline) }, WATCH_TICKS, WATCH_TICKS)
    }

    /** このサーバーに出ている車 [id] の、いま使える合鍵のうち、[held] に入っているもの。 */
    private fun usable(id: UUID, held: Set<UUID>): SpareKey? =
        if (held.isEmpty()) null else known[id]?.find { it.id in held && it.isUsable }

    /** [player] が車 [id] を出した。合鍵を使ったなら [spare] に渡す。 */
    fun broughtOut(player: Player, id: UUID, spare: SpareKey?) {
        known[id] = listOfNotNull(spare)
        if (spare != null) logUse(player, spare.id)
        load(id)
    }

    /** [player] が合鍵 [spare] を使ったことを残す。マスターキーを持つ人が、一覧で見られるようにする。 */
    private fun logUse(player: Player, spare: UUID) {
        val user = player.uniqueId
        background.run({ repository.logSpareUse(spare, user) }) { result ->
            result.exceptionOrNull()?.let { e -> plugin.logger.log(Level.WARNING, "合鍵 $spare を使った人を保存できませんでした", e) }
        }
    }

    private fun refresh() {
        val out = vehicles.outIds
        known.keys.retainAll(out.toSet())
        warned.keys.retainAll(out.mapNotNullTo(HashSet(), vehicles::spareOf))
        out.forEach(::load)
    }

    /** このサーバーに出ている車 [id] の合鍵を読み直す。 */
    private fun load(id: UUID) {
        // 読めなければ、前に読んだものを使い続ける。データベースが落ちていることは、ロックの期限を延ばす側がログに出す。
        background.run(id, { repository.listSpares(id) }) { result -> result.getOrNull()?.let { accept(id, it) } }
    }

    /** 車 [id] の合鍵が、いまは [spares] だと分かった。車が出ていれば覚えておき、使われている合鍵がもう使えなければ、車をしまう。 */
    private fun accept(id: UUID, spares: List<SpareKey>) {
        if (vehicles.vehicleOf(id) == null || vehicles.holds[id] != null) return
        val before = known.put(id, spares)
        val using = vehicles.spareOf(id) ?: return
        if (spares.any { it.id == using && it.enabled }) return
        // 期限が切れた合鍵は、読み直した一覧に入っていない。
        val expired = before?.find { it.id == using }?.isExpired == true
        recall(id, if (expired) EXPIRED else "合鍵が無効になったため車をしまいました。")
    }

    /** 車 [id] に使われている合鍵の期限を確かめる。近づいたら運転している人に伝え、切れたら車をしまう。 */
    private fun watchDeadline(id: UUID) {
        if (vehicles.holds[id] != null) return
        val using = vehicles.spareOf(id) ?: return
        val deadline = known[id]?.find { it.id == using }?.expiresAt ?: return
        val left = Duration.between(Instant.now(), deadline)
        if (left <= Duration.ZERO) return recall(id, EXPIRED)
        val stage = WARNING_MINUTES.find { left <= Duration.ofMinutes(it) } ?: return
        val driver = vehicles.driverOf(id) ?: return
        if ((warned[using] ?: Long.MAX_VALUE) <= stage) return
        warned[using] = stage
        val minutes = (left.toSeconds() + 59) / 60
        driver.sendMessage(Messages.warn("合鍵の期限まであと $minutes 分です。").append(Messages.note(" 切れると車はしまわれます。")))
    }

    /** 車 [id] を、乗っている人に [reason] を伝えてからしまう。 */
    private fun recall(id: UUID, reason: String) {
        vehicles.vehicleOf(id)?.seats?.mapNotNull { it.rider }?.forEach { it.sendMessage(Messages.warn(reason)) }
        vehicles.putAway(id)
    }

    /** ほかのサーバーに出ている車 [id] を、合鍵を無効にして呼び戻せるなら、そのやり方をマスターキーを持つ [player] に伝える。 */
    fun adviseRecall(player: Player, id: UUID) {
        if (!player.hasPermission(Permissions.USER)) return
        background.run(id, { repository.listSpares(id) }) { result ->
            if (result.getOrDefault(emptyList()).none { it.isUsable }) return@run
            player.sendMessage(Messages.detail("合鍵で使われている車は /vehicle key list で無効にすると 1 分ほどで戻ります。"))
        }
    }

    /** [key] の車の合鍵を作って [player] に渡す。[hours] 時間で期限が切れ、null なら期限はない。 */
    fun create(player: Player, key: KeyData, hours: Int?) {
        val limit = limit
        if (limit == 0) {
            player.sendMessage(Messages.error("このサーバーでは合鍵を作れません。"))
            return
        }
        lookup.lookUp(player, key) { record ->
            if (record == null) return@lookUp
            val lifetime = hours?.let { Duration.ofHours(it.toLong()) }
            background.run(record.id, {
                repository.createSpare(UUID.randomUUID(), record.id, key.version, player.uniqueId, lifetime, limit)
            }) { result ->
                val owner = player.current()
                val outcome = result.getOrElse { e -> return@run fail(owner, record.id, e) }
                when (outcome) {
                    SpareResult.Limit -> refuseByLimit(owner, limit)
                    SpareResult.Outdated -> owner.sendMessage(Messages.error("この鍵は無効になっています。"))
                    is SpareResult.Created -> {
                        val spare = outcome.key
                        owner.giveOrDrop(keys.createSpare(record, lookup.modelName(record), spare, owner.name))
                        owner.sendMessage(
                            Messages.success("「${record.name}」の合鍵 No.${spare.number} を作りました。")
                                .append(Messages.note(" (${VehicleKeys.deadline(spare.expiresAt)})")),
                        )
                        load(record.id)
                        owner.sendMessage(Messages.detail("持っている人は誰でもこの車を使えます。/vehicle key list で無効にできます。"))
                    }
                }
            }
        }
    }

    /** [key] の車の合鍵の一覧を [player] に表示する。合鍵ごとに、有効と無効を切り替えるボタンを付ける。 */
    fun list(player: Player, key: KeyData) {
        lookup.lookUp(player, key) { record ->
            if (record == null) return@lookUp
            background.run(record.id, { repository.listSpares(record.id) }) { result ->
                show(player, key, record, result.getOrElse { e -> return@run fail(player, record.id, e) })
            }
        }
    }

    private fun show(player: Player, key: KeyData, record: VehicleRecord, spares: List<SpareKey>) {
        if (spares.isEmpty()) {
            player.sendMessage(Messages.warn("「${record.name}」の合鍵はありません。"))
            player.sendMessage(Messages.detail("/vehicle key create [時間] で作れます。"))
            return
        }
        val (enabled, disabled) = spares.partition { it.enabled }
        player.sendMessage(Messages.header("「${record.name}」の合鍵").append(Messages.note(" (有効 ${enabled.size}/$limit 本)")))
        // 無効にした合鍵は増え続けるので、新しいものだけを見せる。
        for (spare in (enabled + disabled.takeLast(DISABLED_SHOWN)).sortedBy { it.number }) {
            val user = spare.lastUsedBy?.let { plugin.server.getOfflinePlayer(it).name ?: "不明" }
            val notes = listOfNotNull("無効".takeUnless { spare.enabled }, VehicleKeys.deadline(spare.expiresAt), user?.let { "最後に使った人 $it" })
            player.sendMessage(
                Messages.line(switchButton(key, spare))
                    .append(Component.text(" No.${spare.number}", if (spare.enabled) NamedTextColor.WHITE else NamedTextColor.GRAY))
                    .append(Messages.note("  ${notes.joinToString(" / ")}")),
            )
        }
        if (enabled.size < 2) return
        val all = Messages.button("すべて無効にする", "この車の合鍵をすべて使えなくします") { clicker ->
            change(clicker, key, "合鍵をすべて無効にしました。") { repository.disableSpares(key.vehicleId); true }
        }
        player.sendMessage(Messages.line(all))
    }

    /** [key] の車の合鍵 [spare] の、有効と無効を切り替えるボタン。 */
    private fun switchButton(key: KeyData, spare: SpareKey): Component {
        val name = "合鍵 No.${spare.number} "
        if (spare.enabled) {
            return Messages.button("無効にする", "この合鍵を使えなくします") { clicker ->
                change(clicker, key, "${name}を無効にしました。") { repository.disableSpare(spare.id); true }
            }
        }
        return Messages.button("有効にする", "この合鍵をまた使えるようにします") { clicker ->
            if (spare.isExpired) {
                clicker.sendMessage(Messages.error("この合鍵は期限が切れています。"))
                return@button
            }
            val limit = limit
            change(clicker, key, "${name}を有効にしました。") { repository.enableSpare(spare.id, limit) }
        }
    }

    /**
     * [clicker] の操作で、[key] の車の合鍵を [save] で変え、できたら [news] を伝える。
     * [save] は、使える合鍵が上限まであって変えられなければ false を返す。
     */
    private fun change(clicker: Player, key: KeyData, news: String, save: () -> Boolean) {
        // ボタンを出してから、鍵を手放したり、鍵が再発行されたりしているかもしれない。
        if (!keys.holds(clicker, key)) {
            clicker.sendMessage(Messages.error("合鍵の設定を変えるにはこの車のマスターキーが必要です。"))
            return
        }
        lookup.lookUp(clicker, key) { record ->
            if (record == null) return@lookUp
            background.run(record.id, save) { result ->
                val saved = result.getOrElse { e -> return@run fail(clicker, record.id, e) }
                if (saved) clicker.sendMessage(Messages.success(news)) else refuseByLimit(clicker, limit)
                load(record.id)
            }
        }
    }

    private fun refuseByLimit(player: Player, limit: Int) {
        player.sendMessage(Messages.error("有効な合鍵は 1 台につき $limit 本までです。"))
        player.sendMessage(Messages.detail("/vehicle key list で使わない合鍵を無効にしてください。"))
    }

    private fun fail(player: Player, vehicle: UUID, e: Throwable) {
        plugin.logger.log(Level.SEVERE, "車 $vehicle の合鍵を読み書きできませんでした", e)
        player.sendMessage(Messages.error(Messages.DATABASE_DOWN))
    }

    private companion object {
        // 一覧に出す、無効にした合鍵の数。
        const val DISABLED_SHOWN = 10

        const val EXPIRED = "合鍵の期限が切れたため車をしまいました。"

        // 出ている車の合鍵を読み直す間隔と、期限を確かめる間隔（tick）。
        const val REFRESH_TICKS = 20L * 60
        const val WATCH_TICKS = 20L

        // 期限が近いことを伝えるとき（残りの分）。短い順。
        val WARNING_MINUTES = listOf(1L, 5L)
    }
}

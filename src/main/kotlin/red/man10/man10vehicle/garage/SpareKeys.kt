package red.man10.man10vehicle.garage

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import red.man10.man10vehicle.config.SettingsStore
import red.man10.man10vehicle.current
import red.man10.man10vehicle.giveOrDrop
import red.man10.man10vehicle.message.Messages
import red.man10.man10vehicle.storage.Background
import red.man10.man10vehicle.storage.SpareKey
import red.man10.man10vehicle.storage.SpareResult
import red.man10.man10vehicle.storage.VehicleRecord
import red.man10.man10vehicle.storage.VehicleRepository
import java.time.Duration
import java.util.UUID
import java.util.logging.Level

/**
 * 車の合鍵。マスターキー（車の鍵）を持っている人が作って人に貸し、いつでも有効・無効を切り替えられる。
 * 合鍵でできるのは、車を出す・しまう・運転することだけ。持っている人ならだれでも使える。
 */
class SpareKeys(
    private val plugin: Plugin,
    private val repository: VehicleRepository,
    private val background: Background,
    private val keys: VehicleKeys,
    private val lookup: VehicleLookup,
    private val store: SettingsStore,
) {

    private val limit: Int get() = store.current.spareLimit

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
    }
}

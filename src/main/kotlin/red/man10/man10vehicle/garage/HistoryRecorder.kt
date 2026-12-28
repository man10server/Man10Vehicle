package red.man10.man10vehicle.garage

import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.plugin.Plugin
import red.man10.man10vehicle.config.SettingsStore
import red.man10.man10vehicle.payment.Cost
import red.man10.man10vehicle.payment.Payments
import red.man10.man10vehicle.storage.Background
import red.man10.man10vehicle.storage.VehicleRecord
import red.man10.man10vehicle.storage.VehicleRepository
import red.man10.man10vehicle.vehicle.VehicleManager
import java.sql.SQLException
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import java.util.logging.Level

/**
 * 車歴（走行距離や運転した人数）を記録する。走った分を車ごとにためておき、[SAVE_TICKS] ごとにまとめて保存する。
 * 支払いはここでは扱わず、車の変更と一緒に [VehicleRepository] が記録する。
 * プレイヤーに見せるときの書き方も、ここで決める。
 */
class HistoryRecorder(
    private val plugin: Plugin,
    private val repository: VehicleRepository,
    private val background: Background,
    private val payments: Payments,
    private val store: SettingsStore,
    vehicles: VehicleManager,
) {
    /** 1 台の車の、まだ保存していない走り。 */
    private class Unsaved(var distance: Double = 0.0, val drivers: MutableSet<UUID> = HashSet())

    private val unsaved = HashMap<UUID, Unsaved>()

    init {
        vehicles.onDriven = { id, distance, driver -> add(id, distance, setOfNotNull(driver)) }
        plugin.server.scheduler.runTaskTimer(plugin, Runnable { save() }, SAVE_TICKS, SAVE_TICKS)
    }

    /** [record] の車歴。項目の名前と内容の組を、見せる順に並べる。まだ保存していない距離も含める。 */
    fun describe(record: VehicleRecord): List<Pair<String, String>> {
        val history = record.history
        val distance = history.distance + (unsaved[record.id]?.distance ?: 0.0)
        val settings = store.current
        // 車種が設定からなくなっていれば、費用も分からない。
        val custom = settings.model(record.model)?.let { settings.customCost(it, record.tuning, record.appearance) }
        return listOfNotNull(
            "走行距離" to if (distance < 1000) "${distance.toInt()} m" else String.format(Locale.ROOT, "%,.1f km", distance / 1000),
            "運転した人" to "${history.drivers} 人",
            // 履歴を残し始める前に払った分は分からないので、0 円とは書かない。
            "かけた金額" to if (history.spent.isFree) "記録なし" else describe(history.spent),
            custom?.let { "今のカスタム" to if (it.isFree) "なし" else "${describe(it)} 相当" },
            "登録者" to (plugin.server.getOfflinePlayer(record.registeredBy).name ?: "不明"),
            "登録日" to DATE.format(history.registeredAt),
        )
    }

    private fun describe(cost: Cost): String = PlainTextComponentSerializer.plainText().serialize(payments.describe(cost))

    /** プラグインの無効化時に使う。無効化のあとはバックグラウンドで処理を動かせないので、保存し終えてから戻る。 */
    fun close() {
        for ((id, entry) in unsaved) {
            try {
                repository.logDrive(id, entry.distance, entry.drivers)
            } catch (e: SQLException) {
                plugin.logger.log(Level.SEVERE, "車 $id の走行距離を保存できませんでした", e)
            }
        }
        unsaved.clear()
    }

    private fun add(id: UUID, distance: Double, drivers: Set<UUID>) {
        val entry = unsaved.getOrPut(id) { Unsaved() }
        entry.distance += distance
        entry.drivers += drivers
    }

    private fun save() {
        if (unsaved.isEmpty()) return
        val saving = HashMap(unsaved)
        unsaved.clear()
        background.run({ saving.mapValues { (id, entry) -> runCatching { repository.logDrive(id, entry.distance, entry.drivers) } } }) { result ->
            val failed = result.getOrThrow().filterValues { it.isFailure }
            // 保存できなかった分は戻しておき、次の機会に保存する。
            for (id in failed.keys) saving.getValue(id).let { add(id, it.distance, it.drivers) }
            failed.values.firstOrNull()?.exceptionOrNull()?.let { e ->
                plugin.logger.log(Level.WARNING, "${failed.size} 台の走行距離を保存できませんでした。あとでもう一度保存します", e)
            }
        }
    }

    companion object {
        // 走った分を保存する間隔（tick）。サーバーが落ちると、最後に保存してからの分は残らない。
        private const val SAVE_TICKS = 20L * 30

        /** 車歴に出てくる日付の書き方。 */
        internal val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy/MM/dd")
    }
}

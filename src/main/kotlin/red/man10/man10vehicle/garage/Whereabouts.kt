package red.man10.man10vehicle.garage

import org.bukkit.plugin.Plugin
import red.man10.man10vehicle.storage.Background
import red.man10.man10vehicle.storage.VehicleRecord
import red.man10.man10vehicle.storage.VehicleRepository
import red.man10.man10vehicle.vehicle.VehicleManager
import java.sql.SQLException
import java.util.UUID
import java.util.logging.Level

/**
 * 1 台の車が、同時に 2 つの場所に出ないようにする。
 *
 * 複数のサーバーが 1 つのデータベースを使うと、どのサーバーからも同じ車を出せてしまう。同じ車が 2 つ出ると、
 * トランクの中身を増やせる。そのため、車を出すサーバーは、先に保存先へ「このサーバーに出ている」と書き込む。
 * 書き込みには期限があり、出している間は [RENEW_TICKS] ごとに延ばす。サーバーが落ちて書き込みが残っても、
 * 期限が切れればほかのサーバーで出せる。同じサーバーからなら、期限を待たずに出せる。
 */
class Whereabouts(
    private val plugin: Plugin,
    private val repository: VehicleRepository,
    private val background: Background,
    private val vehicles: VehicleManager,
    private val trunks: Trunks,
) {
    // サーバーを見分ける ID。最初のワールドに固有の ID を借りるので、設定しなくてもサーバーごとに違い、再起動しても変わらない。
    private val server: UUID = plugin.server.worlds.first().uid

    // このサーバーに出ていると書き込んだ車。
    private val held = HashSet<UUID>()

    // しまったあとの片付けが終わっていない車と、終わったら続ける処理。
    private val leaving = HashMap<UUID, (() -> Unit)?>()

    init {
        vehicles.onPutAway = ::leave
        plugin.server.scheduler.runTaskTimer(plugin, Runnable { renew() }, RENEW_TICKS, RENEW_TICKS)
    }

    /**
     * 車 [id] をこのサーバーに出すと書き込み、その時点の車を [then] に渡す。ほかのサーバーに出ていれば null を渡す。
     * 受け取った側は、車を出すか、出さないなら [leave] を呼ぶ。
     */
    fun take(id: UUID, then: (Result<VehicleRecord?>) -> Unit) {
        // しまった直後の片付けと順序が入れ替わると、出ているのに「出ていない」と書き込まれてしまう。
        if (id in leaving) {
            leaving[id] = { take(id, then) }
            return
        }
        background.run({ repository.takeOut(id, server) }) { result ->
            if (result.getOrNull() != null) held += id
            then(result)
        }
    }

    /** 車 [id] がこのサーバーから出なくなった。トランクの中身を保存し終えてから、ほかのサーバーで出せるようにする。 */
    fun leave(id: UUID) {
        // プラグインの無効化中は、バックグラウンドで処理を動かせない。close がまとめて片付ける。
        if (!plugin.isEnabled || id !in held) return
        leaving[id] = null
        trunks.settle(id) { saved ->
            // 中身を保存できていないうちは、ほかのサーバーで古い中身を出させない。
            if (!saved) return@settle left(id)
            held -= id
            background.run({ repository.release(id, server) }) { result ->
                result.exceptionOrNull()?.let { e ->
                    plugin.logger.log(Level.WARNING, "車 $id をしまったことを保存できませんでした。期限が切れるまで、ほかのサーバーでは出せません", e)
                }
                left(id)
            }
        }
    }

    /** プラグインの無効化時に、トランクを保存して車をすべてしまったあとで使う。 */
    fun close() {
        for (id in held) {
            try {
                repository.release(id, server)
            } catch (e: SQLException) {
                plugin.logger.log(Level.WARNING, "車 $id をしまったことを保存できませんでした", e)
            }
        }
        held.clear()
    }

    private fun left(id: UUID) {
        leaving.remove(id)?.invoke()
    }

    /** 出している車の期限を延ばす。その間に期限が切れて、ほかのサーバーに出された車は、こちらではしまう。 */
    private fun renew() {
        if (held.isEmpty()) return
        val out = held.toSet()
        background.run({ repository.renew(out, server) }) { result ->
            val kept = result.getOrElse { e ->
                plugin.logger.log(Level.WARNING, "出ている車の期限を延ばせませんでした", e)
                return@run
            }
            for (id in out - kept) {
                // 調べている間にしまわれた車は、もう数えない。
                if (id !in held || id in leaving) continue
                plugin.logger.warning("車 $id がほかのサーバーに出ているため、このサーバーではしまいます")
                held -= id
                vehicles.putAway(id)
            }
        }
    }

    private companion object {
        // 期限（VehicleRepository.OUT_MINUTES）より十分に短くする。1 回失敗しても、次で間に合うように。
        const val RENEW_TICKS = 20L * 60
    }
}

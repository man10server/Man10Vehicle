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
 * 車のロック。1 台の車が、2 つのサーバーに同時に出ないようにする。
 *
 * 複数のサーバーが 1 つのデータベースを使うと、どのサーバーからも同じ車を出せてしまう。同じ車が 2 台出ると、
 * トランクの中身を増やせる。それを防ぐため、次の手順で扱う。
 * 1. 車を出す前に、データベースでその車をロックする。ほかのサーバーがロックしていれば、出さない。
 * 2. 出している間は、[EXTEND_TICKS] ごとにロックの期限を延ばす。
 * 3. 車をしまったら、トランクを保存し終えてからロックを外す。
 *
 * サーバーが落ちてロックが残っても、期限が切れればほかのサーバーで出せる。同じサーバーでなら、期限を待たずに出せる。
 */
class VehicleLocks(
    private val plugin: Plugin,
    private val repository: VehicleRepository,
    private val background: Background,
    private val vehicles: VehicleManager,
    private val trunks: Trunks,
) {
    /** このサーバーを見分ける ID。最初のワールドに固有の ID を借りるので、設定しなくてもサーバーごとに違い、再起動しても変わらない。 */
    val serverId: UUID = plugin.server.worlds.first().uid

    // このサーバーがロックしている車。
    private val locked = HashSet<UUID>()

    // ロックを外している途中の車と、外し終えたら続ける処理。
    private val unlocking = HashMap<UUID, (() -> Unit)?>()

    init {
        vehicles.onPutAway = ::unlock
        plugin.server.scheduler.runTaskTimer(plugin, Runnable { extend() }, EXTEND_TICKS, EXTEND_TICKS)
    }

    /**
     * 車 [id] をこのサーバーでロックし、その時点の車を [then] に渡す。ロックできなければ null を渡す。
     * 受け取った側は、車を出すか、出さないなら [unlock] を呼ぶ。
     */
    fun lock(id: UUID, then: (Result<VehicleRecord?>) -> Unit) {
        // 前のロックを外す処理と順序が入れ替わると、車が出ているのにロックが外れてしまう。外し終えるのを待つ。
        if (id in unlocking) {
            unlocking[id] = { lock(id, then) }
            return
        }
        background.run({ repository.lock(id, serverId) }) { result ->
            if (result.getOrNull() != null) locked += id
            then(result)
        }
    }

    /** 車 [id] のロックを外す。ほかのサーバーで古い中身が出ないように、トランクを保存し終えてから外す。 */
    fun unlock(id: UUID) {
        // プラグインの無効化中は、バックグラウンドで処理を動かせない。close がまとめて片付ける。
        if (!plugin.isEnabled || id !in locked) return
        unlocking[id] = null
        trunks.closeAndSave(id) { saved ->
            // 保存できなかったときは、ロックしたままにする。
            if (!saved) return@closeAndSave finishUnlock(id)
            locked -= id
            background.run({ repository.unlock(id, serverId) }) { result ->
                result.exceptionOrNull()?.let { e ->
                    plugin.logger.log(Level.WARNING, "車 $id のロックを外せませんでした。期限が切れるまで、ほかのサーバーでは出せません", e)
                }
                finishUnlock(id)
            }
        }
    }

    /** プラグインの無効化時に、トランクを保存して車をすべてしまったあとで使う。 */
    fun close() {
        for (id in locked) {
            try {
                repository.unlock(id, serverId)
            } catch (e: SQLException) {
                plugin.logger.log(Level.WARNING, "車 $id のロックを外せませんでした", e)
            }
        }
        locked.clear()
    }

    private fun finishUnlock(id: UUID) {
        unlocking.remove(id)?.invoke()
    }

    /** ロックの期限を延ばす。期限が切れて、ほかのサーバーにロックされていた車は、こちらではしまう。 */
    private fun extend() {
        if (locked.isEmpty()) return
        val targets = locked.toSet()
        background.run({ repository.extendLocks(targets, serverId) }) { result ->
            val kept = result.getOrElse { e ->
                plugin.logger.log(Level.WARNING, "車のロックの期限を延ばせませんでした", e)
                return@run
            }
            for (id in targets - kept) {
                // 期限を延ばしている間にしまわれた車は、対象から外す。
                if (id !in locked || id in unlocking) continue
                plugin.logger.warning("車 $id がほかのサーバーに出ているため、このサーバーではしまいます")
                locked -= id
                vehicles.putAway(id)
            }
        }
    }

    private companion object {
        // 期限（VehicleRepository.LOCK_MINUTES）より十分に短くする。1 回失敗しても、次で間に合うように。
        const val EXTEND_TICKS = 20L * 60
    }
}

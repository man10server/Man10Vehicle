package red.man10.man10vehicle.garage

import org.bukkit.plugin.Plugin
import red.man10.man10vehicle.api.EndReason
import red.man10.man10vehicle.message.Messages
import red.man10.man10vehicle.storage.Background
import red.man10.man10vehicle.storage.VehicleRecord
import red.man10.man10vehicle.storage.VehicleRepository
import red.man10.man10vehicle.vehicle.VehicleManager
import java.util.UUID
import java.util.logging.Level

/**
 * 車のロック。1 台の車が、2 つのサーバーに同時に出ないようにする。
 *
 * 複数のサーバーが 1 つのデータベースを使うと、どのサーバーからも同じ車を出せてしまう。
 * それを防ぐため、次の手順で扱う。
 * 1. 車を出す前に、データベースでその車をロックする。ほかのサーバーがロックしていれば、出さない。
 * 2. 出している間は、[EXTEND_TICKS] ごとにロックの期限を延ばす。
 * 3. 車をしまったら、ロックを外す。
 *
 * サーバーが落ちてロックが残っても、期限が切れればほかのサーバーで出せる。同じサーバーでなら、期限を待たずに出せる。
 */
class VehicleLocks(
    private val plugin: Plugin,
    private val repository: VehicleRepository,
    private val background: Background,
    private val vehicles: VehicleManager,
) {
    /** このサーバーを見分ける ID。最初のワールドに固有の ID を借りるので、設定しなくてもサーバーごとに違い、再起動しても変わらない。 */
    val serverId: UUID = plugin.server.worlds.first().uid

    // このサーバーがロックしている車。
    private val locked = HashSet<UUID>()

    init {
        vehicles.onPutAway = ::unlock
        vehicles.holds.onEnded = { id -> if (vehicles.vehicleOf(id) == null) unlock(id) }
        plugin.server.scheduler.runTaskTimer(plugin, Runnable { extend() }, EXTEND_TICKS, EXTEND_TICKS)
    }

    /**
     * 車 [id] をこのサーバーでロックし、その時点の車を [then] に渡す。ロックできなければ null を渡す。
     * 受け取った側は、車を出すか、出さないなら [unlock] を呼ぶ。[unpark] なら、展示中の車は展示をやめてからロックする。
     */
    fun lock(id: UUID, unpark: Boolean = false, then: (Result<VehicleRecord?>) -> Unit) {
        background.run(id, { repository.lock(id, serverId, unpark) }) { result ->
            if (result.getOrNull() != null) locked += id
            then(result)
        }
    }

    /** 車 [id] のロックを外す。確保されている間は、車が出ていなくても、ほかのサーバーで出せないように残しておく。 */
    fun unlock(id: UUID) {
        if (id !in locked || vehicles.holds[id] != null) return
        locked -= id
        background.run(id, { repository.unlock(id, serverId) }) { result ->
            result.exceptionOrNull()?.let { e ->
                plugin.logger.log(Level.WARNING, "車 $id のロックを外せませんでした。期限が切れるまで、ほかのサーバーでは出せません", e)
            }
        }
    }

    /**
     * ロックの期限を延ばす。期限が切れて、ほかのサーバーにロックされていた車は、こちらではしまう。
     * ほかのサーバーで鍵が再発行された車も、古い鍵で出したものなので、しまう。
     */
    private fun extend() {
        if (locked.isEmpty()) return
        val targets = locked.toSet()
        background.run({ repository.extendLocks(targets, serverId) }) { result ->
            val kept = result.getOrElse { e ->
                plugin.logger.log(Level.WARNING, "車のロックの期限を延ばせませんでした", e)
                return@run
            }
            for (id in targets - kept.keys) {
                // 期限を延ばしている間にしまわれた車は、対象から外す。
                if (id !in locked) continue
                plugin.logger.warning("車 $id がほかのサーバーに出ているため、このサーバーではしまいます")
                locked -= id
                discard(id)
            }
            for ((id, keyVersion) in kept) {
                // 期限を延ばしている間に、新しい鍵で出し直されていることもある。
                val used = vehicles.keyOf(id) ?: vehicles.holds[id]?.reserved?.key ?: continue
                if (used.version >= keyVersion) continue
                val news = Messages.warn("鍵が再発行されたため車をしまいました。")
                vehicles.vehicleOf(id)?.seats?.mapNotNull { it.rider }?.forEach { it.sendMessage(news) }
                discard(id)
            }
        }
    }

    /** もうこのサーバーのものではない車 [id] をしまう。確保されているだけで、まだ出ていなければ、確保を終わらせる。 */
    private fun discard(id: UUID) {
        if (!vehicles.putAway(id)) vehicles.holds.end(id, EndReason.REMOVED)
    }

    private companion object {
        // 期限（VehicleRepository.LOCK_MINUTES）より十分に短くする。1 回失敗しても、次で間に合うように。
        const val EXTEND_TICKS = 20L * 60
    }
}

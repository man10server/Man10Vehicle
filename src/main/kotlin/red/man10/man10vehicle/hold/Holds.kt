package red.man10.man10vehicle.hold

import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import red.man10.man10vehicle.api.EndReason
import red.man10.man10vehicle.api.HoldListener
import red.man10.man10vehicle.message.Messages
import java.util.UUID
import java.util.logging.Level

/**
 * ほかのプラグインが確保している車の一覧。確保するのは [HoldDesk] で、ここは、確保されているかを答え、終わらせて、起きたことを知らせる。
 * サーバーのメモリーにだけ置く。サーバーが落ちたら残らない。
 */
class Holds(private val plugin: Plugin) {

    /** [hold] の相手に、これから知らせること。 */
    private class News(val hold: Hold, val tell: (HoldListener) -> Unit)

    private val byVehicle = LinkedHashMap<UUID, Hold>()

    // 参加者の UUID から引く。1 人が同時に使えるのは 1 台。
    private val byDriver = HashMap<UUID, Hold>()

    private val news = ArrayList<News>()

    // ログに出した例外の、プラグインと種類と出た場所。毎 tick 出る例外で、ログを埋めないために覚えておく。
    private val reported = HashSet<String>()

    /** 確保が終わるたびに、その車の ID を伝える先。 */
    var onEnded: (UUID) -> Unit = {}

    internal val all: List<Hold> get() = byVehicle.values.toList()

    internal operator fun get(vehicle: UUID): Hold? = byVehicle[vehicle]

    internal fun ofDriver(player: UUID): Hold? = byDriver[player]

    internal fun add(hold: Hold) {
        byVehicle[hold.id] = hold
        byDriver[hold.driver] = hold
    }

    /** 車 [vehicle] が確保されていれば、[what]（「車をしまえません」など）と [player] に断って、true を返す。 */
    fun refuses(player: Player, vehicle: UUID, what: String): Boolean = refuse(player, byVehicle[vehicle], what)

    /** [player] の使う車が確保されていれば、ほかの車のことで [what] と [player] に断って、true を返す。 */
    fun refusesDriver(player: Player, what: String): Boolean = refuse(player, byDriver[player.uniqueId], what)

    private fun refuse(player: Player, hold: Hold?, what: String): Boolean {
        if (hold == null) return false
        player.sendMessage(Messages.error("${hold.terms.label}のため$what。"))
        return true
    }

    /** [hold] を終わらせる。[reason] は相手に知らせる理由で、相手が自分でやめたなら null。 */
    internal fun end(hold: Hold, reason: EndReason?) {
        if (!hold.isActive) return
        hold.close()
        byVehicle.remove(hold.id)
        byDriver.remove(hold.driver)
        onEnded(hold.id)
        // まだ渡していない確保のことは、確保できなかったと、渡す側が伝える。
        if (reason != null && hold.isReady) tell(hold) { it.onEnded(hold, reason) }
    }

    /** 車 [vehicle] が確保されていれば、[reason] で終わらせる。 */
    internal fun end(vehicle: UUID, reason: EndReason) {
        byVehicle[vehicle]?.let { end(it, reason) }
    }

    /** 時間の上限を過ぎた確保を終わらせる。 */
    fun expire() {
        if (byVehicle.isEmpty()) return
        for (hold in all.filter { it.isOverdue }) {
            plugin.logger.warning(
                "${hold.owner.name} が確保した ${hold.driverName} の車 ${hold.id}（${hold.terms.label}）を、" +
                    "${hold.terms.limit.toSeconds()} 秒を過ぎたため解放しました",
            )
            end(hold, EndReason.TIMED_OUT)
        }
    }

    /** すべての確保を、だれにも知らせずに終わらせる。プラグインの無効化時に使う。 */
    fun endAll() = all.forEach { end(it, null) }

    /** [hold] の相手に知らせることを積んでおく。次の [deliver] で届く。 */
    internal fun tell(hold: Hold, tell: (HoldListener) -> Unit) {
        news += News(hold, tell)
    }

    /**
     * 積んであることを、積んだ順に知らせる。毎 tick、すべての車が動き終わってから呼ぶ。
     * 知らされた相手は、その場で車を動かしたりしまったりするので、車を進めている途中には知らせない。
     */
    fun deliver() {
        if (news.isEmpty()) return
        val batch = news.toList()
        news.clear()
        for ((hold, tell) in batch.map { it.hold to it.tell }) {
            if (!hold.isReleased && hold.owner.isEnabled) attempt(hold.owner) { tell(hold.listener) }
        }
    }

    /**
     * プラグイン [owner] の処理 [work] を呼ぶ。失敗しても、車は動かし続ける。同じ失敗は 1 度だけログに出す。
     * 版の合わないプラグインでは、例外ではなくエラーになることもあるので、それも受け止める。最後まで終わったら true。
     */
    internal fun attempt(owner: Plugin, work: () -> Unit): Boolean = runCatching(work).onFailure { e ->
        if (reported.add("${owner.name} ${e.javaClass.name} ${e.stackTrace.firstOrNull()}")) {
            plugin.logger.log(Level.SEVERE, "${owner.name} に車のことを知らせましたが、失敗しました（同じ失敗は、もうログに出しません）", e)
        }
    }.isSuccess
}

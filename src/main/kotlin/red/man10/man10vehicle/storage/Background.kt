package red.man10.man10vehicle.storage

import org.bukkit.plugin.Plugin

/** データベースに触れる処理のように、ブロックする可能性のある処理を、サーバースレッドの外で実行する。 */
class Background(private val plugin: Plugin) {

    /** [work] をサーバースレッドの外で実行し、サーバースレッドに戻ってから、その結果を [then] に渡す。 */
    fun <T> run(work: () -> T, then: (Result<T>) -> Unit) {
        val scheduler = plugin.server.scheduler
        scheduler.runTaskAsynchronously(
            plugin,
            Runnable {
                val result = runCatching(work)
                scheduler.runTask(plugin, Runnable { then(result) })
            },
        )
    }
}

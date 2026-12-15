package red.man10.man10vehicle.storage

import org.bukkit.plugin.Plugin

/** Runs work that may block, as everything that touches the database does, off the server thread. */
class Background(private val plugin: Plugin) {

    /** Runs [work] off the server thread and hands its outcome to [then] back on it. */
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

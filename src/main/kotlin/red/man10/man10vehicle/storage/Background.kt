package red.man10.man10vehicle.storage

import org.bukkit.plugin.IllegalPluginAccessException
import org.bukkit.plugin.Plugin
import java.time.Duration
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.logging.Level

/**
 * データベースに触れる処理のように、ブロックする可能性のある処理を、サーバースレッドの外で実行する。
 *
 * Bukkit のスケジューラーは使わない。プラグインを無効にすると、スケジューラーは、まだ始めていない処理も、
 * 結果を受け取る処理も捨ててしまい、代金や納車券を受け取ったまま、鍵も返金も届かなくなる。
 */
class Background(private val plugin: Plugin) {

    // 数は絞らない。データベースに一度に届く数は接続プールが絞る。ここで絞ると、つながらない間、1 人の待ち時間がほかの人の分まで延びる。
    private val threads = AtomicInteger()
    private val executor = Executors.newCachedThreadPool { work ->
        Thread(work, "Man10Vehicle-${threads.incrementAndGet()}").apply { isDaemon = true }
    }

    // サーバースレッドの外での処理が終わり、結果を渡すのを待っているもの。
    private val finished = LinkedBlockingQueue<() -> Unit>()

    // 頼まれてから、結果を渡し終えていない処理の数。サーバースレッドだけが触る。
    private var unfinished = 0

    // 車ごとの、最後に頼まれた処理。サーバースレッドの外での処理が終わると、完了になる。サーバースレッドだけが触る。
    private val last = HashMap<UUID, CompletableFuture<Unit>>()

    /** [work] をサーバースレッドの外で実行し、サーバースレッドに戻ってから、その結果を [then] に渡す。サーバースレッドから呼ぶ。 */
    fun <T> run(work: () -> T, then: (Result<T>) -> Unit) {
        unfinished++
        executor.execute {
            val result = runCatching(work)
            deliver { then(result) }
        }
    }

    /**
     * 車 [vehicle] についての [work] を、同じ車について先に頼まれた処理が終わってから実行する。結果の渡し方は、もう 1 つの [run] と同じ。
     * 順番が入れ替わると、直したはずのダメージが戻ったり、ロックを外す前に次のロックを取りに行ったりする。
     */
    fun <T> run(vehicle: UUID, work: () -> T, then: (Result<T>) -> Unit) {
        unfinished++
        val done = CompletableFuture<Unit>()
        val start = Runnable {
            val result = runCatching(work)
            done.complete(Unit)
            deliver {
                last.remove(vehicle, done)
                then(result)
            }
        }
        val previous = last.put(vehicle, done)
        if (previous == null) executor.execute(start) else previous.thenRunAsync(start, executor)
    }

    /** 結果を渡す処理 [settlement] を、サーバースレッドに頼む。 */
    private fun deliver(settlement: () -> Unit) {
        finished += settlement
        // 無効になったプラグインは、サーバースレッドの処理を予約できない。残りは finish が受け取る。
        if (!plugin.isEnabled) return
        try {
            plugin.server.scheduler.runTask(plugin, Runnable { finished.poll()?.let(::settle) })
        } catch (e: IllegalPluginAccessException) {
            // 確かめた直後に無効になった。
        }
    }

    /**
     * プラグインの無効化時に使う。頼まれた処理がすべて終わり、結果を渡し終えるまで待つ。
     * [patience] を過ぎても終わらなければ、[giveUp] で待っている処理を失敗させてから、もう少しだけ待つ。
     */
    fun finish(patience: Duration = PATIENCE, giveUp: () -> Unit) {
        settleAll(patience)
        if (unfinished > 0) {
            plugin.logger.warning("$unfinished 件の処理が ${patience.toSeconds()} 秒待っても終わらないため、打ち切ります")
            giveUp()
            settleAll(LAST_PATIENCE)
        }
        if (unfinished > 0) plugin.logger.severe("$unfinished 件の処理が終わらないまま停止します。支払いや保存が途中のものがあるかもしれません")
        executor.shutdownNow()
    }

    private fun settleAll(patience: Duration) {
        val limit = System.nanoTime() + patience.toNanos()
        while (unfinished > 0) {
            val next = finished.poll(limit - System.nanoTime(), TimeUnit.NANOSECONDS) ?: return
            try {
                settle(next)
            } catch (e: Exception) {
                // 1 件の失敗で、残りの人の返金や鍵まで止めない。
                plugin.logger.log(Level.SEVERE, "停止中の処理に失敗しました", e)
            }
        }
    }

    private fun settle(next: () -> Unit) {
        unfinished--
        next()
    }

    private companion object {
        // 停止を待たせる時間。データベースにつながらないときに、接続を待つ処理が自分であきらめるまでの時間より長くする。
        val PATIENCE: Duration = Duration.ofSeconds(10)

        val LAST_PATIENCE: Duration = Duration.ofSeconds(3)
    }
}

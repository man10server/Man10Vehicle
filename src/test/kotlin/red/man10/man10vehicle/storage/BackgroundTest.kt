package red.man10.man10vehicle.storage

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockbukkit.mockbukkit.MockBukkit
import red.man10.man10vehicle.FakeServer
import red.man10.man10vehicle.FakeServer.Companion.server
import java.io.IOException
import java.time.Duration
import java.util.concurrent.CountDownLatch

@ExtendWith(FakeServer::class)
class BackgroundTest {

    private val plugin = MockBukkit.createMockPlugin()
    private val background = Background(plugin)
    private val results = ArrayList<String>()

    private fun run(name: String, work: () -> Unit = {}) =
        background.run(work) { results += if (it.isSuccess) name else "$name の失敗" }

    @Test
    fun `結果は、サーバーが次に進んだときに受け取る`() {
        run("保存")
        Thread.sleep(50)
        assertTrue(results.isEmpty())

        server.scheduler.performOneTick()
        assertEquals(listOf("保存"), results)
    }

    @Test
    fun `無効になった後でも、頼まれていた処理の結果と、そこから続けて頼まれた処理の結果を受け取る`() {
        run("終わっていた処理")
        background.run({ Thread.sleep(50) }) { run("続きの処理") }
        server.pluginManager.disablePlugin(plugin)

        background.finish { results += "打ち切り" }

        assertEquals(listOf("終わっていた処理", "続きの処理"), results)
    }

    @Test
    fun `結果を受け取る処理の 1 つが例外を投げても、残りは受け取る`() {
        background.run({ }) { error("テスト") }
        Thread.sleep(50)
        run("残り")
        server.pluginManager.disablePlugin(plugin)

        background.finish { }

        assertEquals(listOf("残り"), results)
    }

    @Test
    fun `待っても終わらない処理は、打ち切ってから、失敗として受け取る`() {
        val closed = CountDownLatch(1)
        run("保存") {
            closed.await()
            throw IOException("接続が閉じられました")
        }

        background.finish(Duration.ofMillis(100)) { closed.countDown() }

        assertEquals(listOf("保存 の失敗"), results)
    }
}

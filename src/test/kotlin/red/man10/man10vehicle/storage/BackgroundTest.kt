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
import java.util.Collections
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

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

    @Test
    fun `同じ車の処理は、頼んだ順に 1 つずつ行う`() {
        val vehicle = UUID.randomUUID()
        val done = Collections.synchronizedList(ArrayList<Int>())
        repeat(5) { turn ->
            background.run(vehicle, {
                Thread.sleep(20L * (5 - turn))
                done += turn
            }) { results += "$turn" }
        }

        background.finish { }

        assertEquals(listOf(0, 1, 2, 3, 4), done)
        assertEquals(listOf("0", "1", "2", "3", "4"), results)
    }

    @Test
    fun `先に頼んだ処理が失敗しても、同じ車の次の処理は行う`() {
        val vehicle = UUID.randomUUID()
        background.run(vehicle, { error("テスト") }) { results += "失敗" }
        background.run(vehicle, { }) { results += "次" }

        background.finish { }

        assertEquals(listOf("失敗", "次"), results)
    }

    @Test
    fun `別の車の処理は、待たせない`() {
        val other = CountDownLatch(1)
        background.run(UUID.randomUUID(), { check(other.await(5, TimeUnit.SECONDS)) }) { results += if (it.isSuccess) "待っていた車" else "失敗" }
        background.run(UUID.randomUUID(), { other.countDown() }) { results += "別の車" }

        background.finish { }

        assertEquals(setOf("待っていた車", "別の車"), results.toSet())
    }
}

package red.man10.man10vehicle.config

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import red.man10.man10vehicle.TestModels.yaml

class SettingsStoreTest {

    private fun rewritten(text: String, vararg worlds: String): String = SettingsStore.withList(text, "allowed_worlds", worlds.toList())

    private fun worldsIn(text: String): List<String> = yaml(text).getStringList("allowed_worlds")

    @Test
    fun `書き換えるのはリストだけで、コメントもほかの項目も残る`() {
        val before = """
            # 車を使えるワールド
            allowed_worlds:
              - world
              - old

            # ほかの設定
            idle_seconds: 300 # 5 分
        """.trimIndent()
        val after = """
            # 車を使えるワールド
            allowed_worlds:
              - world
              - city

            # ほかの設定
            idle_seconds: 300 # 5 分
        """.trimIndent()
        assertEquals(after, rewritten(before, "world", "city"))
    }

    @Test
    fun `空のリストとの間を行き来できる`() {
        val filled = rewritten("allowed_worlds: []\nidle_seconds: 300", "world")
        assertEquals(listOf("world"), worldsIn(filled))
        assertEquals("allowed_worlds: []\nidle_seconds: 300", rewritten(filled))
    }

    @Test
    fun `項目がなければ末尾に足す`() {
        val after = rewritten("idle_seconds: 300\n", "world")
        assertEquals(listOf("world"), worldsIn(after))
        assertEquals(300, yaml(after).getInt("idle_seconds"))
    }

    @Test
    fun `そのままでは YAML の書き方と重なる名前も、書いたとおりに読み戻せる`() {
        val names = arrayOf("world", "my world", "it's", "123", "a: b", "#1", "日本")
        assertEquals(names.toList(), worldsIn(rewritten("allowed_worlds: []", *names)))
    }
}

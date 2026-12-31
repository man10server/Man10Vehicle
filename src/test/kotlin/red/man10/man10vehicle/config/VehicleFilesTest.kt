package red.man10.man10vehicle.config

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import red.man10.man10vehicle.FakeServer
import red.man10.man10vehicle.PluginHarness
import red.man10.man10vehicle.TestModels
import java.io.File

/** vehicles フォルダの読み込み。 */
@ExtendWith(FakeServer::class)
class VehicleFilesTest {

    private val plugin = PluginHarness().plugin

    private fun put(name: String, content: ByteArray) = File(plugin.dataFolder, "vehicles/$name").writeBytes(content)

    @Test
    fun `ファイルの名前が、車種の名前になる`() {
        put("tofu2.yml", TestModels.YAML.toByteArray())
        put("memo.txt", "メモ".toByteArray())
        assertEquals(setOf("test", "tofu2"), SettingsStore.read(plugin).models.keys)
    }

    @Test
    fun `Mac が作る、「点」で始まるファイルは飛ばす`() {
        // Mac が付けるファイルの、先頭の部分。
        put("._test.yml", byteArrayOf(0, 5, 0x16, 7, 0, 2, 0, 0) + "Mac OS X        ".toByteArray())
        assertEquals(setOf("test"), SettingsStore.read(plugin).models.keys)
    }

    @Test
    fun `誤りのある車種だけを飛ばし、どのファイルのことか分かる理由を残す`() {
        put("broken.yml", "name: 車".toByteArray())
        put("no_yaml.yml", "name: [".toByteArray())
        val settings = SettingsStore.read(plugin)
        assertEquals(setOf("test"), settings.models.keys)
        assertEquals(setOf("broken", "no_yaml"), settings.broken.keys)
        for ((id, reason) in settings.broken) assertTrue(reason.startsWith("vehicles/$id.yml: ")) { reason }
    }

    @Test
    fun `強化のレベルの数が config_yml と合わない車種は、理由を残して飛ばす`() {
        put("short.yml", "${TestModels.YAML}\nupgrade_effects: { speed: [1.0, 1.1, 1.2, 1.3], braking: [1.0, 1.2] }".toByteArray())
        val settings = SettingsStore.read(plugin)
        assertEquals(setOf("test"), settings.models.keys)
        val reason = settings.broken.getValue("short")
        assertTrue(reason.startsWith("vehicles/short.yml: short.upgrade_effects.braking ")) { reason }
    }

    @Test
    fun `使えている車種のファイルを書き間違えて読み直しても、前の設定のまま動く`() {
        val store = SettingsStore(plugin, SettingsStore.read(plugin))
        val before = store.current
        put("test.yml", "name: 車".toByteArray())
        val error = assertThrows(IllegalArgumentException::class.java) { store.reload() }
        assertTrue(error.message!!.startsWith("vehicles/test.yml: "))
        assertSame(before, store.current)
    }

    @Test
    fun `飛ばした車種が残っていても読み直せて、直せば使えるようになる`() {
        put("broken.yml", "name: 車".toByteArray())
        val store = SettingsStore(plugin, SettingsStore.read(plugin))
        put("added.yml", TestModels.YAML.toByteArray())
        store.reload()
        assertEquals(setOf("added", "test"), store.current.models.keys)

        put("broken.yml", TestModels.YAML.toByteArray())
        store.reload()
        assertEquals(setOf("added", "broken", "test"), store.current.models.keys)
        assertTrue(store.current.broken.isEmpty())
    }
}

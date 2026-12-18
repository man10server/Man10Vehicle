package red.man10.man10vehicle.config

import org.bukkit.configuration.InvalidConfigurationException
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.plugin.java.JavaPlugin
import java.io.File
import java.io.IOException
import java.io.InputStreamReader

/**
 * 今使っている設定。再起動せずに config.yml を読み直せるように、設定が必要な処理は
 * 起動時に 1 度だけ読むのではなく、必要になるたびにここから読む。
 */
class SettingsStore(private val plugin: JavaPlugin, initial: Settings) {

    /** プラグインを有効にしたときの設定。データベースのように有効化のときにしか使わないものは、この設定のままになる。 */
    val atStartup: Settings = initial

    var current: Settings = initial
        private set

    /**
     * config.yml を読み直し、その内容を使い始める。ファイルを読めないときや内容が使えないときは、
     * 設定を前のままにして、理由の分かる [IllegalArgumentException] を投げる。
     */
    fun reload(): Settings {
        plugin.saveDefaultConfig()
        // JavaPlugin.reloadConfig は、解析できないファイルの代わりに同梱のデフォルトを返してしまうので使わない。
        val config = YamlConfiguration()
        try {
            config.load(file)
        } catch (e: IOException) {
            throw IllegalArgumentException(e.message, e)
        } catch (e: InvalidConfigurationException) {
            throw IllegalArgumentException(e.message, e)
        }
        plugin.getResource("config.yml")?.let { bundled ->
            config.setDefaults(YamlConfiguration.loadConfiguration(InputStreamReader(bundled, Charsets.UTF_8)))
        }
        return Settings.parse(config).also { current = it }
    }

    /**
     * 車を使えるワールドを [worlds] にする。config.yml に書き込んでから、そのファイルを使い始める。
     * 失敗したときは [reload] と同じように例外を投げ、ファイルは元の内容に戻す。
     */
    fun allowWorlds(worlds: List<String>): Settings {
        plugin.saveDefaultConfig()
        val before = try {
            file.readText().also { file.writeText(withList(it, "allowed_worlds", worlds)) }
        } catch (e: IOException) {
            throw IllegalArgumentException(e.message, e)
        }
        return try {
            reload()
        } catch (e: IllegalArgumentException) {
            file.writeText(before)
            throw e
        }
    }

    private val file: File get() = File(plugin.dataFolder, "config.yml")

    companion object {
        /**
         * config.yml の中身 [text] の、最上位の [key] の下のリストを [items] にしたもの。ほかの行は書かれたまま残す。
         * Bukkit を通して保存すると、ファイル全体が書き直されてしまうため。[key] がなければ追加する。
         */
        internal fun withList(text: String, key: String, items: List<String>): String {
            val written = if (items.isEmpty()) {
                listOf("$key: []")
            } else {
                listOf("$key:") + items.map { "  - " + if (PLAIN.matches(it)) it else "'" + it.replace("'", "''") + "'" }
            }
            val lines = text.lines()
            val start = lines.indexOfFirst { it.startsWith("$key:") }
            if (start < 0) return text.trimEnd('\n') + "\n\n" + written.joinToString("\n") + "\n"
            // キーの次の行から、リストの項目の行が続く間をリストとみなす。項目の字下げの深さは問わない。
            var end = start + 1
            while (end < lines.size && lines[end].trimStart().startsWith("-")) end++
            return (lines.subList(0, start) + written + lines.subList(end, lines.size)).joinToString("\n")
        }

        // 引用符で囲まなくても、YAML がそのままの文字列として読む名前。
        private val PLAIN = Regex("[A-Za-z_][A-Za-z0-9_-]*")
    }
}

package red.man10.man10vehicle.config

import org.bukkit.configuration.InvalidConfigurationException
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.plugin.java.JavaPlugin
import red.man10.man10vehicle.model.VehicleModel
import java.io.File
import java.io.IOException
import java.io.InputStreamReader

/**
 * 今使っている設定。再起動せずに設定のファイルを読み直せるように、設定が必要な処理は
 * 起動時に 1 度だけ読むのではなく、必要になるたびにここから読む。
 *
 * 設定のファイルは、全体の設定を書く config.yml と、車種を 1 つずつ書く [VEHICLES] フォルダのファイル（車種の名前.yml）。
 */
class SettingsStore(private val plugin: JavaPlugin, initial: Settings) {

    /** プラグインを有効にしたときの設定。データベースのように有効化のときにしか使わないものは、この設定のままになる。 */
    val atStartup: Settings = initial

    var current: Settings = initial
        private set

    init {
        logBroken(initial)
    }

    /**
     * 設定のファイルを読み直し、その内容を使い始める。ファイルを読めないときや内容が使えないときは、
     * 設定を前のままにして、理由の分かる [IllegalArgumentException] を投げる。
     * 今使っている車種のファイルに誤りがあるときも同じ。書き間違えただけで、その車種の車が使えなくなるのを防ぐ。
     */
    fun reload(): Settings {
        val next = read(plugin)
        next.broken.keys.find { it in current.models }?.let { throw IllegalArgumentException(next.broken[it]) }
        logBroken(next)
        return next.also { current = it }
    }

    private fun logBroken(settings: Settings) {
        for (reason in settings.broken.values) plugin.logger.severe("車種のファイルに誤りがあるため、この車種は使えません: $reason")
    }

    /** 車を使えるワールドを [worlds] にする。書き込み方と、失敗したときのことは [rewrite] のとおり。 */
    fun allowWorlds(worlds: List<String>): Settings = rewrite("allowed_worlds", worlds)

    /** サーキットモードにするワールドを [worlds] にする。書き込み方と、失敗したときのことは [rewrite] のとおり。 */
    fun setCircuits(worlds: List<String>): Settings = rewrite("circuit_worlds", worlds)

    /**
     * config.yml の [key] のリストを [items] に書き換えてから、そのファイルを使い始める。
     * 失敗したときは [reload] と同じように例外を投げ、ファイルは元の内容に戻す。
     */
    private fun rewrite(key: String, items: List<String>): Settings {
        plugin.saveDefaultConfig()
        val before = try {
            file.readText().also { file.writeText(withList(it, key, items)) }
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
        /** 車種のファイルを置くフォルダ。プラグインのフォルダの中にある。 */
        const val VEHICLES = "vehicles"

        // プラグインに同梱の車種。フォルダの中身は一覧できないので、ここに並べる。
        private val BUNDLED = listOf("tofu")

        /**
         * [plugin] の設定のファイルを読む。ファイルがなければ、同梱のものを置いてから読む。
         * config.yml を読めないときや内容が使えないときは、理由の分かる [IllegalArgumentException] を投げる。
         * 車種のファイルの誤りでは投げない。その車種だけを飛ばして、[Settings.broken] に入れる。
         */
        fun read(plugin: JavaPlugin): Settings {
            plugin.saveDefaultConfig()
            // JavaPlugin.reloadConfig は、解析できないファイルの代わりに同梱のデフォルトを返してしまうので使わない。
            val config = try {
                load(File(plugin.dataFolder, "config.yml"))
            } catch (e: IllegalArgumentException) {
                throw IllegalArgumentException("config.yml: ${e.message}", e)
            }
            plugin.getResource("config.yml")?.let { bundled ->
                config.setDefaults(YamlConfiguration.loadConfiguration(InputStreamReader(bundled, Charsets.UTF_8)))
            }
            if (config.isSet("models")) {
                plugin.logger.warning("config.yml の models は使われません。車種は $VEHICLES フォルダに、車種ごとのファイル（車種の名前.yml）で書いてください。")
            }
            val folder = File(plugin.dataFolder, VEHICLES)
            // フォルダがないのは、初めて動かしたとき。空のフォルダは、車種をすべて外した状態として、そのままにする。
            if (!folder.exists()) {
                for (id in BUNDLED) plugin.saveResource("$VEHICLES/$id.yml", false)
            }
            // Mac から外付けの記憶装置などを通して置くと、中身が車種ではない「._tofu.yml」のようなファイルも一緒にできる。
            val (hidden, files) = folder.listFiles { file -> file.isFile && file.extension == "yml" }.orEmpty().sortedBy { it.name }
                .partition { it.name.startsWith(".") }
            if (hidden.isNotEmpty()) {
                plugin.logger.warning("$VEHICLES フォルダの、「.」で始まるファイルは車種として読みません: ${hidden.joinToString { it.name }}")
            }
            val models = LinkedHashMap<String, VehicleModel>()
            val broken = LinkedHashMap<String, String>()
            for (file in files) {
                val id = file.nameWithoutExtension
                try {
                    models[id] = VehicleModel.parse(id, load(file), id)
                } catch (e: IllegalArgumentException) {
                    broken[id] = "$VEHICLES/${file.name}: ${e.message}"
                }
            }
            return Settings.parse(config, models, broken)
        }

        private fun load(file: File): YamlConfiguration {
            val loaded = YamlConfiguration()
            try {
                loaded.load(file)
            } catch (e: IOException) {
                throw IllegalArgumentException(e.message, e)
            } catch (e: InvalidConfigurationException) {
                throw IllegalArgumentException(e.message, e)
            }
            return loaded
        }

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

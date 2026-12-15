package red.man10.man10vehicle.config

import org.bukkit.configuration.InvalidConfigurationException
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.plugin.java.JavaPlugin
import java.io.File
import java.io.IOException
import java.io.InputStreamReader

/**
 * The settings in use. Whatever needs one reads it from here at the time, not once at startup,
 * so that config.yml can be read again without a restart.
 */
class SettingsStore(private val plugin: JavaPlugin, initial: Settings) {

    /** The settings the plugin was enabled with. What is only used then, like the database, stays as these say. */
    val atStartup: Settings = initial

    var current: Settings = initial
        private set

    /**
     * Reads config.yml again and puts what it says to use. Throws [IllegalArgumentException] with a readable
     * reason, leaving the settings as they were, when the file cannot be read or says something unusable.
     */
    fun reload(): Settings {
        plugin.saveDefaultConfig()
        // Not JavaPlugin.reloadConfig, which answers a file it cannot parse with the bundled defaults.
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
     * Makes [worlds] the worlds vehicles may be used in: writes them to config.yml and puts the file to use.
     * Throws like [reload], and then leaves the file as it was.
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
         * [text], a config.yml, with [items] as the list under its top-level [key], and every other line as it was
         * written: saving the file through Bukkit would lay the whole of it out anew. Without the key, it is added.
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
            // The list goes on over the lines after the key that are its items, however they are indented.
            var end = start + 1
            while (end < lines.size && lines[end].trimStart().startsWith("-")) end++
            return (lines.subList(0, start) + written + lines.subList(end, lines.size)).joinToString("\n")
        }

        // Names YAML reads as the text they are without quotes around them.
        private val PLAIN = Regex("[A-Za-z_][A-Za-z0-9_-]*")
    }
}

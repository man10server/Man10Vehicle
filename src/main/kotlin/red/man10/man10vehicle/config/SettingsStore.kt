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
            config.load(File(plugin.dataFolder, "config.yml"))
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
}

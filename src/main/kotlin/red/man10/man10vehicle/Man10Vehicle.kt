package red.man10.man10vehicle

import org.bukkit.plugin.java.JavaPlugin
import red.man10.man10vehicle.config.Settings

class Man10Vehicle : JavaPlugin() {

    override fun onEnable() {
        saveDefaultConfig()
        val settings = try {
            Settings.parse(config)
        } catch (e: IllegalArgumentException) {
            logger.severe("Invalid config.yml: ${e.message}")
            server.pluginManager.disablePlugin(this)
            return
        }
    }
}

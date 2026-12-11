package red.man10.man10vehicle

import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents
import org.bukkit.plugin.java.JavaPlugin
import red.man10.man10vehicle.body.PreviewManager
import red.man10.man10vehicle.command.VehicleCommand
import red.man10.man10vehicle.config.Settings
import red.man10.man10vehicle.selection.SelectionManager

class Man10Vehicle : JavaPlugin() {

    private val previews = PreviewManager(this)

    override fun onEnable() {
        saveDefaultConfig()
        val settings = try {
            Settings.parse(config)
        } catch (e: IllegalArgumentException) {
            logger.severe("Invalid config.yml: ${e.message}")
            server.pluginManager.disablePlugin(this)
            return
        }

        val selections = SelectionManager(this)
        server.pluginManager.registerEvents(selections, this)
        server.pluginManager.registerEvents(previews, this)

        lifecycleManager.registerEventHandler(LifecycleEvents.COMMANDS) { event ->
            event.registrar().register(
                VehicleCommand.create(selections, previews, settings),
                VehicleCommand.DESCRIPTION,
            )
        }
    }

    override fun onDisable() {
        previews.clearAll()
    }
}

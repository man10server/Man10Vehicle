package red.man10.man10vehicle

import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents
import org.bukkit.plugin.java.JavaPlugin
import red.man10.man10vehicle.body.PreviewManager
import red.man10.man10vehicle.command.VehicleCommand
import red.man10.man10vehicle.config.Settings
import red.man10.man10vehicle.config.SettingsStore
import red.man10.man10vehicle.garage.Garage
import red.man10.man10vehicle.garage.TuningMenus
import red.man10.man10vehicle.garage.VehicleKeys
import red.man10.man10vehicle.selection.SeatManager
import red.man10.man10vehicle.selection.SelectionManager
import red.man10.man10vehicle.storage.Database
import red.man10.man10vehicle.storage.VehicleRepository
import red.man10.man10vehicle.payment.Payments
import red.man10.man10vehicle.payment.Tickets
import red.man10.man10vehicle.vehicle.VehicleManager

class Man10Vehicle : JavaPlugin() {

    private val previews = PreviewManager(this)
    private val database = Database(logger)

    // Created on enable because it starts a task, which a plugin cannot do before then.
    private var vehicles: VehicleManager? = null

    override fun onEnable() {
        saveDefaultConfig()
        val initial = try {
            Settings.parse(config)
        } catch (e: IllegalArgumentException) {
            logger.severe("Invalid config.yml: ${e.message}")
            server.pluginManager.disablePlugin(this)
            return
        }

        database.connect(initial.mysql)
        val settings = SettingsStore(this, initial)

        val selections = SelectionManager(this)
        val seats = SeatManager(this) { settings.current.maxSeats }
        val keys = VehicleKeys(this)
        val vehicles = VehicleManager(this, keys, settings).also { vehicles = it }
        val tickets = Tickets(this) { settings.current.ticket }
        val payments = Payments(this, tickets)
        val garage = Garage(this, VehicleRepository(database), keys, vehicles, payments, settings)
        val menus = TuningMenus(this, garage, keys, payments, settings)
        server.pluginManager.registerEvents(selections, this)
        server.pluginManager.registerEvents(seats, this)
        server.pluginManager.registerEvents(previews, this)
        server.pluginManager.registerEvents(vehicles, this)
        server.pluginManager.registerEvents(garage, this)
        server.pluginManager.registerEvents(menus, this)

        val command = VehicleCommand(selections, seats, previews, vehicles, garage, menus, tickets, settings)
        lifecycleManager.registerEventHandler(LifecycleEvents.COMMANDS) { event ->
            event.registrar().register(command.build(), VehicleCommand.DESCRIPTION)
        }
    }

    override fun onDisable() {
        previews.clearAll()
        vehicles?.removeAll()
        database.close()
    }
}

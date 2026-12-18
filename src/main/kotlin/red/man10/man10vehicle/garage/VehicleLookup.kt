package red.man10.man10vehicle.garage

import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import red.man10.man10vehicle.config.SettingsStore
import red.man10.man10vehicle.message.Messages
import red.man10.man10vehicle.model.VehicleModel
import red.man10.man10vehicle.storage.Background
import red.man10.man10vehicle.storage.VehicleRecord
import red.man10.man10vehicle.storage.VehicleRepository
import java.util.logging.Level

/** Finds the vehicle a key stands for, telling the player who asked why when it stands for none. */
class VehicleLookup(
    private val plugin: Plugin,
    private val repository: VehicleRepository,
    private val background: Background,
    private val keys: VehicleKeys,
    private val settings: SettingsStore,
) {

    /** The key [player] holds in their main hand, or null after telling them to hold one. */
    fun heldKey(player: Player): KeyData? {
        val key = keys.read(player.inventory.itemInMainHand)
        if (key == null) {
            player.sendMessage(Messages.error("車の鍵を手に持って実行してください。"))
        }
        return key
    }

    /**
     * Loads the vehicle [key] opens and hands it to [then], or hands it null after telling [player]
     * why the key opens nothing. [then] gets null as well when [player] has left meanwhile: callers
     * mark vehicles as being worked on, and have to hear back to unmark them.
     */
    fun lookUp(player: Player, key: KeyData, then: (VehicleRecord?) -> Unit) {
        background.run({ repository.find(key.vehicleId) }) { result ->
            if (!player.isOnline) return@run then(null)
            val problem = when {
                result.isFailure -> {
                    plugin.logger.log(Level.SEVERE, "could not load vehicle ${key.vehicleId}", result.exceptionOrNull())
                    Messages.DATABASE_DOWN
                }
                result.getOrNull() == null -> "この鍵の車は登録されていません。"
                result.getOrNull()?.keyVersion != key.version -> "この鍵は無効になっています。"
                else -> null
            }
            if (problem != null) player.sendMessage(Messages.error(problem))
            then(if (problem == null) result.getOrNull() else null)
        }
    }

    /** The model of [record], or null after telling [player] that config.yml no longer lists it. */
    fun modelOf(player: Player, record: VehicleRecord): VehicleModel? {
        val model = settings.current.model(record.model)
        if (model == null) {
            plugin.logger.warning("vehicle ${record.id} is of model ${record.model}, which config.yml does not list")
            player.sendMessage(Messages.error("この車の車種は、現在このサーバーで使えません。"))
        }
        return model
    }

    /** What the model of [record] is called, or its name in config.yml when that no longer lists it. */
    fun modelName(record: VehicleRecord): String = modelName(record.model)

    fun modelName(model: String): String = settings.current.model(model)?.displayName ?: model
}

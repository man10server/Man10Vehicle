package red.man10.man10vehicle.garage

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin
import red.man10.man10vehicle.storage.VehicleRecord
import java.util.UUID

/** What a key item says it opens. Whether it still does is for the vehicle's record to tell. */
data class KeyData(val vehicleId: UUID, val version: Int)

/** Makes and reads the key items of registered vehicles. Whoever holds a vehicle's key owns the vehicle. */
class VehicleKeys(plugin: Plugin) {

    private val idKey = NamespacedKey(plugin, "vehicle_id")
    private val versionKey = NamespacedKey(plugin, "key_version")

    /**
     * The key of [record]. [modelName] is what its model is called and [registrantName] whom it was registered for,
     * as players know them. With [glint] the key glints like an enchanted item.
     */
    fun create(record: VehicleRecord, modelName: String, registrantName: String, glint: Boolean): ItemStack {
        val key = ItemStack(Material.TRIPWIRE_HOOK)
        key.editMeta { meta ->
            meta.displayName(plain("車の鍵: ${record.name}", NamedTextColor.GOLD))
            meta.lore(
                listOf(
                    plain("$modelName / ${record.plate}", NamedTextColor.GRAY),
                    plain("登録者 $registrantName", NamedTextColor.GRAY),
                ),
            )
            meta.setMaxStackSize(1)
            if (glint) meta.setEnchantmentGlintOverride(true)
            val data = meta.persistentDataContainer
            data.set(idKey, PersistentDataType.STRING, record.id.toString())
            data.set(versionKey, PersistentDataType.INTEGER, record.keyVersion)
        }
        return key
    }

    /** What [item] opens, or null when it is not a key. */
    fun read(item: ItemStack?): KeyData? {
        if (item == null || item.isEmpty) return null
        val data = item.persistentDataContainer
        val id = data.get(idKey, PersistentDataType.STRING) ?: return null
        val version = data.get(versionKey, PersistentDataType.INTEGER) ?: return null
        return try {
            KeyData(UUID.fromString(id), version)
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    /** Makes every copy of [key] that [player] carries glint like an enchanted item. */
    fun glint(player: Player, key: KeyData) {
        for (item in player.inventory.contents) {
            if (read(item) == key) item?.editMeta { it.setEnchantmentGlintOverride(true) }
        }
    }

    /** Whether [player] carries the key [key] anywhere on them. */
    fun holds(player: Player, key: KeyData): Boolean = player.inventory.contents.any { read(it) == key }

    // Item names and lore are italic unless told otherwise.
    private fun plain(text: String, color: NamedTextColor): Component =
        Component.text(text, color).decoration(TextDecoration.ITALIC, false)
}

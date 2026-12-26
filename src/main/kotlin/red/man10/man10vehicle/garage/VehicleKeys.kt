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

/** 鍵のアイテムに書かれた、開けられるはずの車。今も開けられるかどうかは、車の登録情報を見て判断する。 */
data class KeyData(val vehicleId: UUID, val version: Int)

/** 登録された車の鍵のアイテムを作り、読み取る。車の鍵を持っている人が、その車の持ち主になる。 */
class VehicleKeys(plugin: Plugin) {

    private val idKey = NamespacedKey(plugin, "vehicle_id")
    private val versionKey = NamespacedKey(plugin, "key_version")

    /**
     * [record] の鍵を作る。[modelName] は車種の名前、[registrantName] は登録者の名前で、どちらもプレイヤーに見せる呼び名。
     * [glint] なら、鍵をエンチャントされたアイテムのように光らせる。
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

    /** [item] で開けられる車の情報。鍵でなければ null を返す。 */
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

    /** [player] が持っている [key] の鍵をすべて、エンチャントされたアイテムのように光らせる。[on] でなければ、光らせるのをやめる。 */
    fun glint(player: Player, key: KeyData, on: Boolean = true) {
        for (item in player.inventory.contents) {
            if (read(item) == key) item?.editMeta { it.setEnchantmentGlintOverride(if (on) true else null) }
        }
    }

    /** [player] が鍵 [key] を持ち物のどこかに持っているか。 */
    fun holds(player: Player, key: KeyData): Boolean = player.inventory.contents.any { read(it) == key }

    // アイテムの名前と説明文は、指定しないと斜体になる。
    private fun plain(text: String, color: NamedTextColor): Component =
        Component.text(text, color).decoration(TextDecoration.ITALIC, false)
}

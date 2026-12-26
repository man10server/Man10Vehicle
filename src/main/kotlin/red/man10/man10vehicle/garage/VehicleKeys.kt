package red.man10.man10vehicle.garage

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemFlag
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.ItemMeta
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin
import red.man10.man10vehicle.storage.VehicleRecord
import java.util.UUID

/** 鍵のアイテムに書かれた、開けられるはずの車。今も開けられるかどうかは、車の登録情報を見て判断する。 */
data class KeyData(val vehicleId: UUID, val version: Int)

/**
 * 鍵にするアイテム。[customModelData] でリソースパックのモデルを選ぶ。0 ならアイテムの見た目を変えない。
 * [material] は、ブロックとして置けないもの。置けるアイテムの鍵は、このプラグインのないサーバーで右クリックすると、
 * 置かれて、ただのブロックになってしまう。
 */
data class KeySpec(val material: Material, val customModelData: Int)

/**
 * 登録された車の鍵のアイテムを作り、読み取る。車の鍵を持っている人が、その車の持ち主になる。
 * 鍵かどうかは、アイテムに書き込んだ車の情報で見分ける。アイテムの種類や見た目では見分けない。
 */
class VehicleKeys(plugin: Plugin, private val spec: () -> KeySpec) {

    private val idKey = NamespacedKey(plugin, "vehicle_id")
    private val versionKey = NamespacedKey(plugin, "key_version")

    /**
     * [record] の鍵を作る。[modelName] は車種の名前、[registrantName] は登録者の名前で、どちらもプレイヤーに見せる呼び名。
     * [glint] なら、鍵をエンチャントされたアイテムのように光らせる。
     */
    fun create(record: VehicleRecord, modelName: String, registrantName: String, glint: Boolean): ItemStack {
        val spec = spec()
        val key = ItemStack(spec.material)
        key.editMeta { meta ->
            dress(meta, spec)
            meta.displayName(plain("車の鍵: ${record.name}", NamedTextColor.GOLD))
            meta.lore(
                listOf(
                    plain("$modelName / ${record.plate}", NamedTextColor.GRAY),
                    plain("登録者 $registrantName", NamedTextColor.GRAY),
                ),
            )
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

    /**
     * [player] の持ち物にある鍵のうち、いまの設定と違うアイテムのものを、いまの設定のアイテムに置き換える。
     * 鍵のアイテムを変える前に配った鍵を、そのまま使い続けられるようにする。名前や車の情報は変えない。
     */
    fun renew(player: Player) {
        val spec = spec()
        val inventory = player.inventory
        for (slot in 0 until inventory.size) {
            val item = inventory.getItem(slot)
            if (read(item) == null || item == null || isCurrent(item, spec)) continue
            inventory.setItem(slot, item.withType(spec.material).apply { editMeta { dress(it, spec) } })
        }
    }

    private fun isCurrent(item: ItemStack, spec: KeySpec): Boolean {
        val meta = item.itemMeta
        val model = if (meta.hasCustomModelDataComponent()) meta.customModelDataComponent.floats.firstOrNull() ?: 0f else 0f
        return item.type == spec.material && model == spec.customModelData.toFloat()
    }

    /** [player] が持っている [key] の鍵をすべて、エンチャントされたアイテムのように光らせる。[on] でなければ、光らせるのをやめる。 */
    fun glint(player: Player, key: KeyData, on: Boolean = true) {
        for (item in player.inventory.contents) {
            if (read(item) == key) item?.editMeta { it.setEnchantmentGlintOverride(if (on) true else null) }
        }
    }

    /** [player] が鍵 [key] を持ち物のどこかに持っているか。 */
    fun holds(player: Player, key: KeyData): Boolean = player.inventory.contents.any { read(it) == key }

    /** 鍵の、[spec] で決まる見た目を [meta] に付ける。 */
    private fun dress(meta: ItemMeta, spec: KeySpec) {
        // 同じ車の鍵は中身が同じなので、重ねられるアイテムだと 1 つに重なってしまう。
        meta.setMaxStackSize(1)
        if (spec.customModelData != 0) {
            // リソースパックが昔から照合に使ってきた番号は、このコンポーネントの最初の float にあたる。
            val model = meta.customModelDataComponent
            model.floats = listOf(spec.customModelData.toFloat())
            meta.setCustomModelDataComponent(model)
        } else {
            meta.setCustomModelDataComponent(null)
        }
        // 道具を鍵にしても、使って壊れることがないようにする。道具としての説明は出さない。
        meta.isUnbreakable = true
        meta.addItemFlags(ItemFlag.HIDE_UNBREAKABLE, ItemFlag.HIDE_ATTRIBUTES)
    }

    // アイテムの名前と説明文は、指定しないと斜体になる。
    private fun plain(text: String, color: NamedTextColor): Component =
        Component.text(text, color).decoration(TextDecoration.ITALIC, false)
}

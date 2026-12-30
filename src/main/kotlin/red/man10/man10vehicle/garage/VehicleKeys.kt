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
import red.man10.man10vehicle.setModelNumber
import red.man10.man10vehicle.storage.SpareKey
import red.man10.man10vehicle.storage.VehicleRecord
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

/** 鍵（マスターキー）のアイテムに書かれた、開けられるはずの車。今も開けられるかどうかは、車の登録情報を見て判断する。 */
data class KeyData(val vehicleId: UUID, val version: Int)

/** 合鍵のアイテムに書かれた、車と合鍵の ID。今も使えるかどうかは、合鍵の登録情報を見て判断する。 */
data class SpareData(val vehicleId: UUID, val spareId: UUID)

/**
 * 鍵にするアイテム。[customModelData] でリソースパックのモデルを選ぶ。[spareModelData] は合鍵のモデル。
 * どちらも、0 ならアイテムの見た目を変えない。
 * [material] は、ブロックとして置けないもの。置けるアイテムの鍵は、このプラグインのないサーバーで右クリックすると、
 * 置かれて、ただのブロックになってしまう。
 */
data class KeySpec(val material: Material, val customModelData: Int, val spareModelData: Int)

/**
 * 登録された車の鍵のアイテムを作り、読み取る。車の鍵を持っている人が、その車の持ち主になる。
 * 鍵かどうかは、アイテムに書き込んだ車の情報で見分ける。アイテムの種類や見た目では見分けない。
 *
 * 合鍵は、鍵とは別の名前で書き込む。[read] は合鍵を鍵とみなさないので、合鍵でもできることだけが [readSpare] で合鍵を調べる。
 * 合鍵のない版のプラグインが動いているサーバーでも、合鍵が鍵として通ってしまうことはない。
 */
class VehicleKeys(plugin: Plugin, private val spec: () -> KeySpec) {

    private val idKey = NamespacedKey(plugin, "vehicle_id")
    private val versionKey = NamespacedKey(plugin, "key_version")
    private val spareVehicleKey = NamespacedKey(plugin, "spare_vehicle_id")
    private val spareIdKey = NamespacedKey(plugin, "spare_key_id")

    /**
     * [record] の鍵を作る。[modelName] は車種の名前、[registrantName] は登録者の名前で、どちらもプレイヤーに見せる呼び名。
     * [glint] なら、鍵をエンチャントされたアイテムのように光らせる。
     */
    fun create(record: VehicleRecord, modelName: String, registrantName: String, glint: Boolean): ItemStack {
        val spec = spec()
        val key = ItemStack(spec.material)
        key.editMeta { meta ->
            dress(meta, spec.customModelData)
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

    /** [record] の合鍵 [spare] を作る。[modelName] は車種の名前、[creatorName] は作った人の名前。 */
    fun createSpare(record: VehicleRecord, modelName: String, spare: SpareKey, creatorName: String): ItemStack {
        val spec = spec()
        val key = ItemStack(spec.material)
        key.editMeta { meta ->
            dress(meta, spec.spareModelData)
            meta.displayName(plain("合鍵 No.${spare.number}: ${record.name}", NamedTextColor.AQUA))
            meta.lore(
                listOf(
                    plain("$modelName / ${record.plate}", NamedTextColor.GRAY),
                    plain(deadline(spare.expiresAt), NamedTextColor.YELLOW),
                    plain("作成者 $creatorName", NamedTextColor.GRAY),
                    plain("車の出し入れと運転だけできます", NamedTextColor.DARK_GRAY),
                ),
            )
            val data = meta.persistentDataContainer
            data.set(spareVehicleKey, PersistentDataType.STRING, spare.vehicleId.toString())
            data.set(spareIdKey, PersistentDataType.STRING, spare.id.toString())
        }
        return key
    }

    /** [item] で開けられる車の情報。鍵でなければ null を返す。合鍵にも null を返す。 */
    fun read(item: ItemStack?): KeyData? {
        if (item == null || item.isEmpty) return null
        val data = item.persistentDataContainer
        val id = uuid(data.get(idKey, PersistentDataType.STRING)) ?: return null
        val version = data.get(versionKey, PersistentDataType.INTEGER) ?: return null
        return KeyData(id, version)
    }

    /** [item] に書かれた合鍵の情報。合鍵でなければ null を返す。 */
    fun readSpare(item: ItemStack?): SpareData? {
        if (item == null || item.isEmpty) return null
        val data = item.persistentDataContainer
        val vehicle = uuid(data.get(spareVehicleKey, PersistentDataType.STRING)) ?: return null
        val id = uuid(data.get(spareIdKey, PersistentDataType.STRING)) ?: return null
        return SpareData(vehicle, id)
    }

    private fun uuid(text: String?): UUID? = try {
        text?.let(UUID::fromString)
    } catch (e: IllegalArgumentException) {
        null
    }

    /**
     * [player] の持ち物にある鍵のうち、いまの設定と違うアイテムのものを、いまの設定のアイテムに置き換える。
     * 鍵のアイテムを変える前に配った鍵を、そのまま使い続けられるようにする。名前や車の情報は変えない。合鍵も同じようにする。
     */
    fun renew(player: Player) {
        val spec = spec()
        val inventory = player.inventory
        for (slot in 0 until inventory.size) {
            val item = inventory.getItem(slot)
            val model = when {
                read(item) != null -> spec.customModelData
                readSpare(item) != null -> spec.spareModelData
                else -> continue
            }
            if (item == null || item.type == spec.material && modelOf(item) == model.toFloat()) continue
            inventory.setItem(slot, item.withType(spec.material).apply { editMeta { dress(it, model) } })
        }
    }

    private fun modelOf(item: ItemStack): Float {
        val meta = item.itemMeta
        return if (meta.hasCustomModelDataComponent()) meta.customModelDataComponent.floats.firstOrNull() ?: 0f else 0f
    }

    /** [player] が持っている [key] の鍵をすべて、エンチャントされたアイテムのように光らせる。[on] でなければ、光らせるのをやめる。 */
    fun glint(player: Player, key: KeyData, on: Boolean = true) {
        for (item in player.inventory.contents) {
            if (read(item) == key) item?.editMeta { it.setEnchantmentGlintOverride(if (on) true else null) }
        }
    }

    /** [player] が鍵 [key] を持ち物のどこかに持っているか。 */
    fun holds(player: Player, key: KeyData): Boolean = player.inventory.contents.any { read(it) == key }

    /** [player] が持ち物のどこかに持っている、車 [vehicle] の合鍵の ID。 */
    fun heldSpares(player: Player, vehicle: UUID): Set<UUID> =
        player.inventory.contents.mapNotNullTo(HashSet()) { item -> readSpare(item)?.takeIf { it.vehicleId == vehicle }?.spareId }

    /** 鍵と合鍵に共通の性質と、リソースパックのモデルの番号 [model] を [meta] に付ける。 */
    private fun dress(meta: ItemMeta, model: Int) {
        // 同じ車の鍵は中身が同じなので、重ねられるアイテムだと 1 つに重なってしまう。
        meta.setMaxStackSize(1)
        meta.setModelNumber(model)
        // 道具を鍵にしても、使って壊れることがないようにする。道具としての説明は出さない。
        meta.isUnbreakable = true
        meta.addItemFlags(ItemFlag.HIDE_UNBREAKABLE, ItemFlag.HIDE_ATTRIBUTES)
    }

    // アイテムの名前と説明文は、指定しないと斜体になる。
    private fun plain(text: String, color: NamedTextColor): Component =
        Component.text(text, color).decoration(TextDecoration.ITALIC, false)

    companion object {
        private val DEADLINE: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm")

        /** 合鍵の期限 [expiresAt] を、プレイヤーに見せる形にしたもの。 */
        fun deadline(expiresAt: Instant?): String =
            if (expiresAt == null) "期限なし" else "${DEADLINE.format(expiresAt.atZone(ZoneId.systemDefault()))} まで"
    }
}

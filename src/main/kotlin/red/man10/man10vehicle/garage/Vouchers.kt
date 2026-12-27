package red.man10.man10vehicle.garage

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin
import red.man10.man10vehicle.itemText
import red.man10.man10vehicle.model.VehicleModel
import red.man10.man10vehicle.setModelNumber
import red.man10.man10vehicle.storage.VehicleRecord
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * 納車券の見た目。[name] と [lore] は使う前、[usedName] と [usedLore] は使った後の文で、どれも MiniMessage で書く。
 * 文の中の `<car>` は車種の名前になる。使った後の文では、`<player>`・`<date>`・`<plate>` が、使った人・日付・ナンバーになる。
 * [customModelData] でリソースパックのモデルを選ぶ。0 ならアイテムの見た目を変えない。
 */
data class VoucherSpec(
    val material: Material,
    val name: String,
    val lore: List<String>,
    val usedName: String,
    val usedLore: List<String>,
    val customModelData: Int,
)

/**
 * 納車券。決まった車種の車 1 台と交換できるアイテム。どの車種の納車券かは、アイテムに書き込んだ車種の名前で見分ける。
 * 使用済みの納車券は記念に残すだけのもので、車種を書き込まないので、もう交換できない。
 */
class Vouchers(plugin: Plugin, private val spec: () -> VoucherSpec) {

    private val modelKey = NamespacedKey(plugin, "voucher_model")

    /** [model] の納車券を [amount] 枚。1 スタックに収まる枚数でなければならない。 */
    fun create(model: VehicleModel, amount: Int): ItemStack {
        val spec = spec()
        val item = dressed(model, spec.name, spec.lore) { itemText(it, car(model)) }
        item.editPersistentDataContainer { it.set(modelKey, PersistentDataType.STRING, model.id) }
        item.amount = amount
        return item
    }

    /** [playerName] が [model] の納車券を使い、[record] の車を受け取った後に残る、使用済みの納車券。 */
    fun used(model: VehicleModel, record: VehicleRecord, playerName: String): ItemStack {
        val spec = spec()
        val placeholders = arrayOf(
            car(model),
            Placeholder.unparsed("player", playerName),
            Placeholder.unparsed("date", LocalDate.now().format(DATE)),
            Placeholder.unparsed("plate", record.plate),
        )
        return dressed(model, spec.usedName, spec.usedLore) { itemText(it, *placeholders) }
    }

    /** [item] と交換できる車種の名前（[VehicleModel.id]）。使える納車券でなければ null。 */
    fun read(item: ItemStack?): String? {
        if (item == null || item.isEmpty) return null
        return item.persistentDataContainer.get(modelKey, PersistentDataType.STRING)
    }

    /** メッセージで使う、[model] の納車券の呼び名。アイテム名の色は外す。 */
    fun nameOf(model: VehicleModel): String = PlainTextComponentSerializer.plainText().serialize(itemText(spec().name, car(model)))

    /** 1 スタックに重ねられる枚数。 */
    val stackSize: Int get() = spec().material.maxStackSize

    /** [name] と [lore] を [text] で文にして付けたアイテム。車種に一言があれば、説明文の最初に入れる。 */
    private fun dressed(model: VehicleModel, name: String, lore: List<String>, text: (String) -> Component): ItemStack {
        val spec = spec()
        val item = ItemStack(spec.material)
        item.editMeta { meta ->
            meta.displayName(text(name))
            meta.lore((listOfNotNull(model.voucherNote) + lore).map(text))
            meta.setModelNumber(spec.customModelData)
        }
        return item
    }

    private fun car(model: VehicleModel) = Placeholder.unparsed("car", model.displayName)

    private companion object {
        val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy/MM/dd")
    }
}

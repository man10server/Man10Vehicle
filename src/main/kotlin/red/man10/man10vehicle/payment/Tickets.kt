package red.man10.man10vehicle.payment

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin
import red.man10.man10vehicle.giveOrDrop

/**
 * カーチケットの見た目。色を付けられるように、[name] と [lore] は MiniMessage で書く。
 * [customModelData] でリソースパックのモデルを選ぶ。0 ならアイテムの見た目を変えない。
 */
data class TicketSpec(val material: Material, val name: String, val lore: List<String>, val customModelData: Int)

/**
 * カーチケット。費用の単位に使える、このプラグイン独自のアイテム。カーチケットかどうかは、このプラグインだけが
 * 付ける目印で見分ける。そのため、見た目が似ているだけのアイテムには価値がなく、見た目を変える前に配った
 * カーチケットも価値を失わない。
 */
class Tickets(plugin: Plugin, private val spec: () -> TicketSpec) {

    private val markKey = NamespacedKey(plugin, "ticket")

    private val displayName: Component get() = styled(spec().name)

    /** メッセージで使うカーチケットの呼び名。アイテム名の色は外す。 */
    val name: String get() = PlainTextComponentSerializer.plainText().serialize(displayName)

    /** [amount] 枚のカーチケットを 1 スタックにしたもの。[amount] は 1 スタックに収まる数でなければならない。 */
    private fun stack(amount: Int): ItemStack {
        val spec = spec()
        val ticket = ItemStack(spec.material, amount)
        ticket.editMeta { meta ->
            meta.displayName(displayName)
            meta.lore(spec.lore.map(::styled))
            if (spec.customModelData != 0) {
                // リソースパックが昔から照合に使ってきた番号は、このコンポーネントの最初の float にあたる。
                val model = meta.customModelDataComponent
                model.floats = listOf(spec.customModelData.toFloat())
                meta.setCustomModelDataComponent(model)
            }
            meta.persistentDataContainer.set(markKey, PersistentDataType.BYTE, 1)
        }
        return ticket
    }

    fun isTicket(item: ItemStack?): Boolean =
        item != null && !item.isEmpty && item.persistentDataContainer.has(markKey)

    /** [player] が持っているカーチケットの枚数。 */
    fun count(player: Player): Int = player.inventory.contents.sumOf { if (isTicket(it)) it!!.amount else 0 }

    /** [player] にカーチケットを [amount] 枚渡す。持ちきれない分は足元に落とす。 */
    fun give(player: Player, amount: Int) {
        var left = amount
        while (left > 0) {
            val size = minOf(left, spec().material.maxStackSize)
            player.giveOrDrop(stack(size))
            left -= size
        }
    }

    /** [player] からカーチケットを [amount] 枚取る。持っている枚数が足りなければ false を返し、1 枚も取らない。 */
    fun take(player: Player, amount: Int): Boolean {
        if (count(player) < amount) return false
        var left = amount
        for (item in player.inventory.contents) {
            if (left == 0) break
            if (!isTicket(item)) continue
            val taken = minOf(left, item!!.amount)
            item.amount -= taken
            left -= taken
        }
        return true
    }

    // アイテム名と説明文は、指定しないと斜体になる。斜体について何も書いていない行は、斜体を望んでいるわけではない。
    private fun styled(text: String): Component =
        MiniMessage.miniMessage().deserialize(text).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE)
}

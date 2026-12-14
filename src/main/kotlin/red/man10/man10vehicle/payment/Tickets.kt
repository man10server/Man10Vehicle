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

/**
 * What a car ticket looks like. [name] and [lore] are MiniMessage, so that they can be coloured.
 * [customModelData] picks a model from a resource pack, and 0 leaves the item as it is.
 */
data class TicketSpec(val material: Material, val name: String, val lore: List<String>, val customModelData: Int)

/**
 * Car tickets: the item of this plugin's own that prices can be set in. A ticket is known by a mark only
 * this plugin puts on it, so an item that merely looks like one is worth nothing, and tickets handed out
 * before their looks were changed keep their worth.
 */
class Tickets(plugin: Plugin, private val spec: () -> TicketSpec) {

    private val markKey = NamespacedKey(plugin, "ticket")

    private val displayName: Component get() = styled(spec().name)

    /** What tickets are called in messages, without the colours of the item's name. */
    val name: String get() = PlainTextComponentSerializer.plainText().serialize(displayName)

    /** One stack of [amount] tickets, which must fit in a stack. */
    private fun stack(amount: Int): ItemStack {
        val spec = spec()
        val ticket = ItemStack(spec.material, amount)
        ticket.editMeta { meta ->
            meta.displayName(displayName)
            meta.lore(spec.lore.map(::styled))
            if (spec.customModelData != 0) {
                // The number resource packs have always matched on is the first float of the component.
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

    /** How many tickets [player] carries. */
    fun count(player: Player): Int = player.inventory.contents.sumOf { if (isTicket(it)) it!!.amount else 0 }

    /** Gives [player] [amount] tickets, dropping at their feet what they cannot carry. */
    fun give(player: Player, amount: Int) {
        var left = amount
        while (left > 0) {
            val size = minOf(left, spec().material.maxStackSize)
            player.inventory.addItem(stack(size)).values.forEach { player.world.dropItem(player.location, it) }
            left -= size
        }
    }

    /** Takes [amount] tickets from [player]. False when they carry fewer, and then none is taken. */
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

    // Item names and lore are italic unless told otherwise, which a line that says nothing about it does not mean.
    private fun styled(text: String): Component =
        MiniMessage.miniMessage().deserialize(text).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE)
}

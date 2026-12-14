package red.man10.man10vehicle.payment

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin

/**
 * Car tickets: the item of this plugin's own that prices can be set in. A ticket is known by a mark only
 * this plugin puts on it, so paper that is merely named like one is worth nothing. [name] is what players see.
 */
class Tickets(plugin: Plugin, val name: String) {

    private val markKey = NamespacedKey(plugin, "ticket")

    /** One stack of [amount] tickets, which must fit in a stack. */
    private fun stack(amount: Int): ItemStack {
        val ticket = ItemStack(Material.PAPER, amount)
        ticket.editMeta { meta ->
            // Item names and lore are italic unless told otherwise.
            meta.displayName(Component.text(name, NamedTextColor.GOLD).decoration(TextDecoration.ITALIC, false))
            meta.lore(
                listOf(
                    Component.text("車の登録やカスタマイズの支払いに使えます", NamedTextColor.GRAY)
                        .decoration(TextDecoration.ITALIC, false),
                ),
            )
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
            val size = minOf(left, Material.PAPER.maxStackSize)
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
}

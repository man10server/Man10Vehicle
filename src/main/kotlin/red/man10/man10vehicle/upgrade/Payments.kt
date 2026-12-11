package red.man10.man10vehicle.upgrade

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.JoinConfiguration
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import java.text.DecimalFormat

/** Takes what things cost from players: money through Vault where there is an economy, and items from their inventory. */
class Payments(private val plugin: Plugin) {

    // Looked up on each use, because an economy plugin may register itself after this plugin is enabled.
    private val money: Money?
        get() = if (plugin.server.pluginManager.isPluginEnabled("Vault")) VaultMoney.find(plugin.server) else null

    /** [cost] the way players read it, such as "$1,000 と ダイヤモンド x8". */
    fun describe(cost: Cost): Component {
        val parts = ArrayList<Component>()
        if (cost.money > 0.0) {
            // Without an economy there is nobody to say what the currency is called.
            parts += money?.format(cost.money) ?: Component.text(DecimalFormat("#,##0.##").format(cost.money) + " (お金)")
        }
        if (cost.item != null) {
            parts += Component.translatable(cost.item.translationKey()).append(Component.text(" x${cost.amount}"))
        }
        return Component.join(JoinConfiguration.separator(Component.text(" と ")), parts)
    }

    /** Why [player] cannot pay [cost], or null when they can. */
    fun refusal(player: Player, cost: Cost): Component? {
        if (cost.money > 0.0) {
            val money = money
                ?: return Component.text("このサーバーではお金での支払いが使えません。", NamedTextColor.RED)
            if (!money.has(player, cost.money)) return Component.text("お金が足りません。", NamedTextColor.RED)
        }
        if (cost.item != null && !player.inventory.containsAtLeast(ItemStack(cost.item), cost.amount)) {
            return Component.text("アイテムが足りません。", NamedTextColor.RED)
        }
        return null
    }

    /** Takes [cost] from [player]. False when it could not be taken in full, and then nothing was. */
    fun charge(player: Player, cost: Cost): Boolean {
        if (refusal(player, cost) != null) return false
        if (cost.money > 0.0 && money?.take(player, cost.money) != true) return false
        if (cost.item != null) player.inventory.removeItem(ItemStack(cost.item, cost.amount))
        return true
    }

    /** Gives [cost] back to [player], dropping at their feet what they cannot carry. */
    fun refund(player: Player, cost: Cost) {
        if (cost.money > 0.0) money?.give(player, cost.money)
        if (cost.item != null) {
            player.inventory.addItem(ItemStack(cost.item, cost.amount)).values
                .forEach { player.world.dropItem(player.location, it) }
        }
    }
}

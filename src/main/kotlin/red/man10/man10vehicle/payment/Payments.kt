package red.man10.man10vehicle.payment

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.JoinConfiguration
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import red.man10.man10vehicle.message.Messages
import java.text.DecimalFormat

/** Takes what things cost from players: money through Vault where there is an economy, and car tickets from their inventory. */
class Payments(private val plugin: Plugin, private val tickets: Tickets) {

    // Looked up on each use, because an economy plugin may register itself after this plugin is enabled.
    private val money: Money?
        get() = if (plugin.server.pluginManager.isPluginEnabled("Vault")) VaultMoney.find(plugin.server) else null

    /** [cost] the way players read it, such as "$1,000 と カーチケット x2". */
    fun describe(cost: Cost): Component {
        if (cost.isFree) return Component.text("無料")
        val parts = ArrayList<Component>()
        if (cost.money > 0.0) {
            // Without an economy there is nobody to say what the currency is called.
            parts += money?.format(cost.money) ?: Component.text(DecimalFormat("#,##0.##").format(cost.money) + " (お金)")
        }
        if (cost.tickets > 0) parts += Component.text("${tickets.name} x${cost.tickets}")
        return Component.join(JoinConfiguration.separator(Component.text(" と ")), parts)
    }

    /** Why [player] cannot pay [cost], or null when they can. */
    fun refusal(player: Player, cost: Cost): Component? {
        if (cost.money > 0.0) {
            val money = money
                ?: return Messages.error("このサーバーではお金での支払いが使えません。")
            if (!money.has(player, cost.money)) return Messages.error("お金が足りません。")
        }
        if (tickets.count(player) < cost.tickets) {
            return Messages.error("${tickets.name}が足りません。")
        }
        return null
    }

    /** Why [player] cannot pay [cost], followed by the price itself; or null when they can. */
    fun shortfall(player: Player, cost: Cost): Component? =
        refusal(player, cost)?.append(Messages.note(" 必要: "))?.append(Messages.price(describe(cost)))

    /** Takes [cost] from [player]. False when it could not be taken in full, and then nothing was. */
    fun charge(player: Player, cost: Cost): Boolean {
        if (refusal(player, cost) != null) return false
        if (cost.money > 0.0 && money?.take(player, cost.money) != true) return false
        if (cost.tickets > 0) tickets.take(player, cost.tickets)
        return true
    }

    /** Gives [cost] back to [player], dropping at their feet the tickets they cannot carry. */
    fun refund(player: Player, cost: Cost) {
        if (cost.money > 0.0) money?.give(player, cost.money)
        if (cost.tickets > 0) tickets.give(player, cost.tickets)
    }
}

package red.man10.man10vehicle.payment

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.JoinConfiguration
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import red.man10.man10vehicle.message.Messages
import java.text.DecimalFormat
import java.time.LocalDateTime
import java.util.logging.Level

/** プレイヤーから費用を取る。お金は経済プラグインがあれば Vault を通して、カーチケットは持ち物から取る。 */
class Payments(private val plugin: Plugin, private val tickets: Tickets) {

    // 経済プラグインは、このプラグインの有効化より後に登録されることがあるので、使うたびに探す。
    private val money: Money?
        get() = if (plugin.server.pluginManager.isPluginEnabled("Vault")) VaultMoney.find(plugin.server) else null

    /** プレイヤーが読む形で表した [cost]。例: "$1,000 と カーチケット x2"。 */
    fun describe(cost: Cost): Component {
        if (cost.isFree) return Component.text("無料")
        val parts = ArrayList<Component>()
        if (cost.money > 0.0) {
            // 経済プラグインがなければ、通貨の呼び名を教えてくれるものがない。
            parts += money?.format(cost.money) ?: Component.text(DecimalFormat("#,##0.##").format(cost.money) + " (お金)")
        }
        if (cost.tickets > 0) parts += Component.text("${tickets.name} x${cost.tickets}")
        return Component.join(JoinConfiguration.separator(Component.text(" と ")), parts)
    }

    /** [player] が [cost] を払えない理由。払えるなら null。 */
    fun refusal(player: Player, cost: Cost): Component? {
        if (cost.money > 0.0) {
            val money = money
                ?: return Messages.error("このサーバーではお金で支払えません。")
            if (!money.has(player, cost.money)) return Messages.error("お金が足りません。")
        }
        if (tickets.count(player) < cost.tickets) {
            return Messages.error("${tickets.name}が足りません。")
        }
        return null
    }

    /** [player] が [cost] を払えない理由の後ろに、費用そのものを続けたもの。払えるなら null。 */
    fun shortfall(player: Player, cost: Cost): Component? =
        refusal(player, cost)?.append(Messages.note(" 必要: "))?.append(Messages.price(describe(cost)))

    /**
     * [player] から [kind] の代金として [cost] を取り、その支払いを返す。
     * 全額を取れなかったときは null を返し、そのときは何も取っていない。
     */
    fun charge(player: Player, kind: PaymentKind, cost: Cost): Payment? {
        if (refusal(player, cost) != null) return null
        if (cost.money > 0.0 && money?.take(player, cost.money) != true) {
            plugin.logger.warning("${player.name}（${player.uniqueId}）から ${cost.money} を引き落とせませんでした")
            return null
        }
        if (cost.tickets > 0) tickets.take(player, cost.tickets)
        return Payment(kind, cost, player.uniqueId, LocalDateTime.now())
    }

    /**
     * [cost] を [player] に返す。持ちきれないカーチケットは足元に落とす。
     * お金を返せなかったときは、運営が後から返せるようにログに残して、false を返す。
     */
    fun refund(player: Player, cost: Cost): Boolean {
        if (cost.tickets > 0) tickets.give(player, cost.tickets)
        if (cost.money <= 0.0) return true
        val given = runCatching { money?.give(player, cost.money) ?: false }
        if (given.getOrDefault(false)) return true
        plugin.logger.log(Level.SEVERE, "${player.name}（${player.uniqueId}）に ${cost.money} を返金できませんでした", given.exceptionOrNull())
        return false
    }
}

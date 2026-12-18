package red.man10.man10vehicle.command

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.event.HoverEvent
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.command.CommandSender
import red.man10.man10vehicle.message.Messages
import red.man10.man10vehicle.payment.Tickets

/** What `/vehicle` by itself answers: the subcommands the sender may use, each with what it does. */
class Help(private val tickets: Tickets) {

    fun show(sender: CommandSender) {
        sender.sendMessage(Messages.header("コマンド一覧"))
        if (sender.hasPermission(Permissions.BUY)) {
            section(
                sender,
                "車を買う",
                "buy" to "販売中の車の一覧",
                "buy <車種> [名前]" to "車を購入する",
            )
        }
        section(
            sender,
            "車を使う (鍵を手に持って実行)",
            "tune" to "強化・修理・カスタムの画面を開く",
            "status" to "車の状態を見る",
        )
        if (sender.hasPermission(Permissions.ADMIN)) {
            section(
                sender,
                "管理",
                "admin give <プレイヤー> <車種>" to "車を渡す",
                "admin list <登録者>" to "登録されている車の一覧",
                "admin rekey <登録者> <ナンバー>" to "鍵を再発行",
                "admin ticket <プレイヤー> [枚数]" to "${tickets.name}を渡す",
                "admin reload" to "config.yml を読み直す",
                "admin stress start <台数> [車種] [straight|idle]" to "負荷測定用の車を出す",
                "admin stress stop" to "負荷測定用の車をしまう",
                "admin world [add|remove <ワールド>]" to "使えるワールド",
            )
        }
    }

    /**
     * Lines of help under [title]: each entry is a subcommand with its arguments, and what it does.
     * They go without the prefix, which would leave too little of a chat line for them.
     */
    private fun section(sender: CommandSender, title: String, vararg entries: Pair<String, String>) {
        sender.sendMessage(Component.text(" $title", NamedTextColor.YELLOW))
        for ((usage, description) in entries) {
            // Clicking a line puts the command in the chat box, up to where its arguments begin.
            val typed = "/vehicle " + usage.takeWhile { it != '<' && it != '[' }
            sender.sendMessage(
                Component.text(" /vehicle $usage", NamedTextColor.WHITE)
                    .clickEvent(ClickEvent.suggestCommand(typed))
                    .hoverEvent(HoverEvent.showText(Component.text("クリックで入力", NamedTextColor.GRAY)))
                    .append(Messages.note(" $description")),
            )
        }
    }
}

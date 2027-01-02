package red.man10.man10vehicle.command

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.event.HoverEvent
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.command.CommandSender
import red.man10.man10vehicle.message.Messages
import red.man10.man10vehicle.payment.Tickets

/** 引数なしの `/vehicle` で表示するヘルプ。実行者が使えるサブコマンドを、それぞれの説明とともに並べる。 */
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
        if (sender.hasPermission(Permissions.USER)) {
            section(
                sender,
                "車を使う (鍵を手に持って実行)",
                "tune" to "強化・修理・カスタムの画面を開く",
                "status" to "車の状態を見る",
                "key create [時間]" to "合鍵を作る (時間を省くと期限なし)",
                "key list" to "合鍵の一覧を見る・有効と無効を切り替える",
                "park" to "停めた車を自分の土地に展示する (スニーク右クリックでも可)",
            )
        }
        if (sender.hasPermission(Permissions.ADMIN)) {
            section(
                sender,
                "管理",
                "admin give <プレイヤー> <車種>" to "車を渡す",
                "admin list <登録者>" to "登録されている車の一覧",
                "admin rekey <登録者> <ナンバー>" to "鍵を再発行",
                "admin release <プレイヤー>" to "レースなどで固定されたままの車を使えるようにする",
                "admin ticket <プレイヤー> [枚数]" to "${tickets.name}を渡す",
                "admin voucher <プレイヤー> <車種> [枚数]" to "納車券を渡す",
                "admin reload" to "config.yml を読み直す",
                "admin stress start <台数> [車種] [straight|idle]" to "負荷測定用の車を出す",
                "admin stress stop" to "負荷測定用の車をしまう",
                "admin world [add|remove <ワールド>]" to "車を使えるワールドの設定",
                "admin circuit [add|remove <ワールド>]" to "最高速度が上がるサーキットモードの設定",
            )
        }
    }

    /**
     * 見出し [title] の下に並べるヘルプの行。各項目は、引数つきのサブコマンドとその説明。
     * プレフィックスを付けるとチャットの 1 行に収まりきらなくなるので、付けずに送る。
     */
    private fun section(sender: CommandSender, title: String, vararg entries: Pair<String, String>) {
        sender.sendMessage(Component.text(" $title", NamedTextColor.YELLOW))
        for ((usage, description) in entries) {
            // 行をクリックすると、コマンドのうち引数の手前までをチャット欄に入力する。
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

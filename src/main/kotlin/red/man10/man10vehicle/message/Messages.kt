package red.man10.man10vehicle.message

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickCallback
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.event.HoverEvent
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.entity.Player
import java.time.Duration

/**
 * プラグインがチャットでプレイヤーに伝える文の書き方。どの行にも同じプレフィックスを付け、知らせの種類で色を変える。
 * 行の後ろに付け足した部分は、自分の色を持っていなければ、その行の色になる。
 */
object Messages {

    /** プレイヤーに頼まれたことにデータベースが必要で、そのデータベースに接続できないときに伝える文。 */
    const val DATABASE_DOWN = "データベースに接続できません。"

    private val BUTTON_LIFETIME: Duration = Duration.ofMinutes(5)

    private val PREFIX: Component = Component.empty()
        .append(Component.text("[", NamedTextColor.DARK_GRAY, TextDecoration.BOLD))
        .append(Component.text("MVehicle", NamedTextColor.GRAY, TextDecoration.BOLD))
        .append(Component.text("]", NamedTextColor.DARK_GRAY, TextDecoration.BOLD))
        // ノーブレークスペース。普通の空白の後ろだと、クライアントは日本語の文のように空白を含まない長い文を
        // まるごと次の行に送り、プレフィックスだけが 1 行に取り残される。
        .append(Component.text("\u00a0"))

    /** ただの事実の知らせ。 */
    fun info(text: String): Component = line(text, NamedTextColor.WHITE)

    /** プレイヤーに頼まれたことができたという知らせ。 */
    fun success(text: String): Component = line(text, NamedTextColor.GREEN)

    /** プレイヤーが先へ進む前に知っておくべきこと。 */
    fun warn(text: String): Component = line(text, NamedTextColor.YELLOW)

    /** プレイヤーに頼まれたことができなかったという知らせ。 */
    fun error(text: String): Component = line(text, NamedTextColor.RED)

    /** 別の行の下に添える詳細の行。知らせそのものより目立たせない。 */
    fun detail(text: String): Component = line(text, NamedTextColor.GRAY)

    /** 1 つの話題について何行か送るときの、最初の行。 */
    fun header(text: String): Component = line(Component.text(text, NamedTextColor.WHITE, TextDecoration.BOLD))

    /** ボタンの並びのように、1 つの文字列ではない行。 */
    fun line(body: Component): Component = Component.empty().append(PREFIX).append(body)

    /** 行の後ろに付け足す詳細。知らせそのものより目立たせない。 */
    fun note(text: String): Component = Component.text(text, NamedTextColor.GRAY)

    /** 行の後ろに付け足す費用。[red.man10.man10vehicle.payment.Payments] が書き表したものを渡す。 */
    fun price(cost: Component): Component = cost.color(NamedTextColor.YELLOW)

    /** 角かっこで囲んだ文字列。クリックすると [command] を実行し、ポインタを重ねると [hover] を表示する。 */
    fun button(label: String, command: String, hover: String): Component = button(label, hover, ClickEvent.runCommand(command))

    /** 角かっこで囲んだ文字列。クリックすると [action] が起き、ポインタを重ねると [hover] を表示する。 */
    fun button(label: String, hover: String, action: ClickEvent): Component =
        Component.text("[$label]", NamedTextColor.AQUA, TextDecoration.BOLD)
            .clickEvent(action)
            .hoverEvent(HoverEvent.showText(Component.text(hover, NamedTextColor.GRAY)))

    /** 角かっこで囲んだ文字列。クリックすると、押したプレイヤーで [action] を行う。出してから [BUTTON_LIFETIME] の間だけ、何度でも押せる。 */
    fun button(label: String, hover: String, action: (Player) -> Unit): Component = button(
        label,
        hover,
        ClickEvent.callback(
            { audience -> (audience as? Player)?.let(action) },
            ClickCallback.Options.builder().uses(ClickCallback.UNLIMITED_USES).lifetime(BUTTON_LIFETIME).build(),
        ),
    )

    private fun line(text: String, color: NamedTextColor): Component =
        Component.text().color(color).append(PREFIX).append(Component.text(text)).build()
}

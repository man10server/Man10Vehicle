package red.man10.man10vehicle.message

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.event.HoverEvent
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration

/**
 * How the plugin writes what it tells players in chat: every line behind the same prefix, and coloured
 * by what kind of news it is. What is appended to a line takes the colour of the line unless it has its own.
 */
object Messages {

    /** What players are told when something they asked for needs the database and it cannot be reached. */
    const val DATABASE_DOWN = "データベースに接続できません。"

    private val PREFIX: Component = Component.empty()
        .append(Component.text("[", NamedTextColor.DARK_GRAY, TextDecoration.BOLD))
        .append(Component.text("MVehicle", NamedTextColor.GRAY, TextDecoration.BOLD))
        .append(Component.text("]", NamedTextColor.DARK_GRAY, TextDecoration.BOLD))
        // A no-break space: after an ordinary one, the client moves a long sentence without spaces of its own,
        // as Japanese ones are, to the next line whole and leaves the prefix alone on its line.
        .append(Component.text("\u00a0"))

    /** Something that is simply so. */
    fun info(text: String): Component = line(text, NamedTextColor.WHITE)

    /** Something the player asked for was done. */
    fun success(text: String): Component = line(text, NamedTextColor.GREEN)

    /** Something the player should know before they go on. */
    fun warn(text: String): Component = line(text, NamedTextColor.YELLOW)

    /** Something the player asked for was not done. */
    fun error(text: String): Component = line(text, NamedTextColor.RED)

    /** A line of detail under another: quieter than the news itself. */
    fun detail(text: String): Component = line(text, NamedTextColor.GRAY)

    /** The first of several lines about one thing. */
    fun header(text: String): Component = line(Component.text(text, NamedTextColor.WHITE, TextDecoration.BOLD))

    /** A line that is not one piece of text, such as a row of buttons. */
    fun line(body: Component): Component = Component.empty().append(PREFIX).append(body)

    /** Detail to append to a line: quieter than the news itself. */
    fun note(text: String): Component = Component.text(text, NamedTextColor.GRAY)

    /** A price, as [red.man10.man10vehicle.payment.Payments] describes it, to append to a line. */
    fun price(cost: Component): Component = cost.color(NamedTextColor.YELLOW)

    /** Text in brackets that runs [command] when clicked and shows [hover] under the pointer. */
    fun button(label: String, command: String, hover: String, color: NamedTextColor = NamedTextColor.AQUA): Component =
        Component.text("[$label]", color, TextDecoration.BOLD)
            .clickEvent(ClickEvent.runCommand(command))
            .hoverEvent(HoverEvent.showText(Component.text(hover, NamedTextColor.GRAY)))

    private fun line(text: String, color: NamedTextColor): Component =
        Component.text().color(color).append(PREFIX).append(Component.text(text)).build()
}

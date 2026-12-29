package red.man10.man10vehicle

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.ItemMeta

/**
 * この人の、いまの [Player]。抜けて入り直した人の前の [Player] は、[Player.isOnline] が true でも、
 * 持ち物は保存されず、文も届かない。サーバーにいなければ、この [Player] をそのまま返す。
 */
internal fun Player.current(): Player = server.getPlayer(uniqueId) ?: this

/** サーバーに入ったままかどうか。抜けて入り直した人の前の [Player] なら false。 */
internal val Player.isCurrent: Boolean get() = server.getPlayer(uniqueId) === this

/**
 * [item] をプレイヤーの持ち物に入れる。入りきらない分は足元に落とす。
 * すでにサーバーを抜けている場合は、最後にいた場所にすべて落とす。落としたものがあれば true を返す。
 */
internal fun Player.giveOrDrop(item: ItemStack): Boolean {
    val receiver = current()
    val left = if (receiver.isCurrent) receiver.inventory.addItem(item).values else listOf(item)
    left.forEach { receiver.world.dropItem(receiver.location, it) }
    return left.isNotEmpty()
}

/** リソースパックでの見た目を選ぶ番号を [number] にする。0 なら番号を付けない。 */
internal fun ItemMeta.setModelNumber(number: Int) {
    if (number == 0) {
        setCustomModelDataComponent(null)
        return
    }
    // リソースパックが昔から照合に使ってきた番号は、このコンポーネントの最初の float にあたる。
    val model = customModelDataComponent
    model.floats = listOf(number.toFloat())
    setCustomModelDataComponent(model)
}

/**
 * MiniMessage で書かれた [text] を、アイテムの名前や説明文にしたもの。[placeholders] は、文の中で置き換えるもの。
 * アイテムの名前と説明文は、指定しないと斜体になる。斜体について何も書いていない行は、斜体を望んでいるわけではない。
 */
internal fun itemText(text: String, vararg placeholders: TagResolver): Component =
    MiniMessage.miniMessage().deserialize(text, *placeholders).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE)

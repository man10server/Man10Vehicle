package red.man10.man10vehicle

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.ItemMeta

/**
 * [item] をプレイヤーの持ち物に入れる。入りきらない分は足元に落とす。
 * すでにサーバーを抜けている場合は、最後にいた場所にすべて落とす。落としたものがあれば true を返す。
 */
internal fun Player.giveOrDrop(item: ItemStack): Boolean {
    val left = if (isOnline) inventory.addItem(item).values else listOf(item)
    left.forEach { world.dropItem(location, it) }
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

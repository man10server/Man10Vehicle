package red.man10.man10vehicle

import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack

/**
 * [item] をプレイヤーの持ち物に入れる。入りきらない分は足元に落とす。
 * すでにサーバーを抜けている場合は、最後にいた場所にすべて落とす。落としたものがあれば true を返す。
 */
internal fun Player.giveOrDrop(item: ItemStack): Boolean {
    val left = if (isOnline) inventory.addItem(item).values else listOf(item)
    left.forEach { world.dropItem(location, it) }
    return left.isNotEmpty()
}

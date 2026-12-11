package red.man10.man10vehicle.upgrade

import net.kyori.adventure.text.Component
import org.bukkit.Material
import org.bukkit.entity.Player
import kotlin.math.ceil

/** A price: money, an amount of an item, or both. */
data class Cost(val money: Double, val item: Material?, val amount: Int) {

    /** This price [multiplier] times over, rounded up to whole money and whole items. */
    operator fun times(multiplier: Double): Cost = Cost(ceil(money * multiplier), item, ceil(amount * multiplier).toInt())

    companion object {
        /**
         * Reads a price written as `{ money: 1000 }`, `{ item: DIAMOND, amount: 8 }` or both together.
         * Throws [IllegalArgumentException], naming [path], when it is neither.
         */
        fun parse(map: Map<*, *>, path: String): Cost {
            val money = (map["money"] as? Number)?.toDouble() ?: 0.0
            require(money >= 0.0) { "$path.money must not be negative, got $money" }
            val item = (map["item"] as? String)?.let { name ->
                requireNotNull(Material.matchMaterial(name)?.takeIf { it.isItem }) { "$path.item: $name is not an item" }
            }
            val amount = (map["amount"] as? Number)?.toInt() ?: 1
            require(amount >= 1) { "$path.amount must be 1 or more, got $amount" }
            require(money > 0.0 || item != null) { "$path must name money, an item, or both" }
            return Cost(money, item, amount)
        }
    }
}

/** A way of paying the money part of a [Cost]. */
interface Money {
    fun has(player: Player, amount: Double): Boolean

    /** Takes [amount] from [player]. False when it could not be taken, and then nothing was. */
    fun take(player: Player, amount: Double): Boolean

    fun give(player: Player, amount: Double)

    /** [amount] the way the server's economy writes it. */
    fun format(amount: Double): Component
}

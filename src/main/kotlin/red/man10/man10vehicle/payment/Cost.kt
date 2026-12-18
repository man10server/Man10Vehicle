package red.man10.man10vehicle.payment

import net.kyori.adventure.text.Component
import org.bukkit.entity.Player
import kotlin.math.ceil

/**
 * A price: money, car tickets, or both. With neither, the thing is free.
 * Prices are whole numbers: wherever one would come out with a fraction, it is rounded up.
 */
data class Cost(val money: Double, val tickets: Int) {

    val isFree: Boolean get() = money <= 0.0 && tickets <= 0

    /** This price [multiplier] times over, rounded up to whole money and whole tickets. */
    operator fun times(multiplier: Double): Cost = Cost(ceil(money * multiplier), ceil(tickets * multiplier).toInt())

    companion object {
        val FREE = Cost(0.0, 0)

        /**
         * Reads a price written as `{ money: 1000 }`, `{ ticket: 2 }` or both together, rounding fractions up.
         * Throws [IllegalArgumentException], naming [path], when it is written any other way.
         */
        fun parse(map: Map<*, *>, path: String): Cost {
            val unknown = map.keys.map { it.toString() } - setOf("money", "ticket")
            require(unknown.isEmpty()) { "$path: a price is written with money and ticket, not ${unknown.joinToString()}" }
            val money = (map["money"] as? Number)?.toDouble() ?: 0.0
            require(money >= 0.0) { "$path.money must not be negative, got $money" }
            val tickets = (map["ticket"] as? Number)?.toDouble() ?: 0.0
            require(tickets >= 0.0) { "$path.ticket must not be negative, got $tickets" }
            return Cost(ceil(money), ceil(tickets).toInt())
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

package red.man10.man10vehicle.payment

import net.kyori.adventure.text.Component
import org.bukkit.entity.Player
import kotlin.math.ceil

/**
 * 費用。お金、カーチケット、またはその両方で表す。どちらもなければ無料。
 * 費用は整数で、計算で端数が出るところはすべて切り上げる。
 */
data class Cost(val money: Double, val tickets: Int) {

    val isFree: Boolean get() = money <= 0.0 && tickets <= 0

    /** この費用の [multiplier] 倍。お金もカーチケットも整数に切り上げる。 */
    operator fun times(multiplier: Double): Cost = Cost(ceil(money * multiplier), ceil(tickets * multiplier).toInt())

    operator fun plus(other: Cost): Cost = Cost(money + other.money, tickets + other.tickets)

    companion object {
        val FREE = Cost(0.0, 0)

        /**
         * `{ money: 1000 }`、`{ ticket: 2 }`、またはその両方を合わせた形で書かれた費用を読む。端数は切り上げる。
         * それ以外の書き方なら、[path] を示して [IllegalArgumentException] を投げる。
         */
        fun parse(map: Map<*, *>, path: String): Cost {
            val unknown = map.keys.map { it.toString() } - setOf("money", "ticket")
            require(unknown.isEmpty()) { "$path: 費用は money と ticket で書きます（${unknown.joinToString()} は使えません）" }
            val money = (map["money"] as? Number)?.toDouble() ?: 0.0
            require(money >= 0.0) { "$path.money は 0 以上にしてください（現在の値: $money）" }
            val tickets = (map["ticket"] as? Number)?.toDouble() ?: 0.0
            require(tickets >= 0.0) { "$path.ticket は 0 以上にしてください（現在の値: $tickets）" }
            return Cost(ceil(money), ceil(tickets).toInt())
        }
    }
}

/** [Cost] のうち、お金の分を支払う手段。 */
interface Money {
    fun has(player: Player, amount: Double): Boolean

    /** [player] から [amount] を取る。取れなかったときは false を返し、そのときは何も取っていない。 */
    fun take(player: Player, amount: Double): Boolean

    /** [player] に [amount] を渡す。渡せなかったときは false を返す。 */
    fun give(player: Player, amount: Double): Boolean

    /** サーバーの経済プラグインの書き方で表した [amount]。 */
    fun format(amount: Double): Component
}

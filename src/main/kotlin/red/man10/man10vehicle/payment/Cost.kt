package red.man10.man10vehicle.payment

import net.kyori.adventure.text.Component
import org.bukkit.entity.Player
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.ceil

/**
 * 費用。お金、カーチケット、またはその両方で表す。どちらもなければ無料。
 * 費用は整数で、計算で端数が出るところはすべて切り上げる。
 */
data class Cost(val money: Double, val tickets: Int) {

    val isFree: Boolean get() = money <= 0.0 && tickets <= 0

    /** この費用の [multiplier] 倍。お金もカーチケットも整数に切り上げる。 */
    operator fun times(multiplier: Double): Cost = Cost(scaled(money, multiplier), scaled(tickets.toDouble(), multiplier).toInt())

    operator fun plus(other: Cost): Cost = Cost(money + other.money, tickets + other.tickets)

    // 小数のまま掛けると、100 × 1.1 が 110 よりわずかに大きくなり、切り上げで 111 になる。書いてあるとおりの 10 進数で掛ける。
    private fun scaled(amount: Double, multiplier: Double): Double =
        (BigDecimal.valueOf(amount) * BigDecimal.valueOf(multiplier)).setScale(0, RoundingMode.CEILING).toDouble()

    companion object {
        val FREE = Cost(0.0, 0)

        /**
         * `{ money: 1000 }`、`{ ticket: 2 }`、またはその両方を合わせた形で書かれた費用を読む。端数は切り上げる。
         * それ以外の書き方なら、[path] を示して [IllegalArgumentException] を投げる。
         */
        fun parse(map: Map<*, *>, path: String): Cost {
            val unknown = map.keys.map { it.toString() } - setOf("money", "ticket")
            require(unknown.isEmpty()) { "$path: 費用は money と ticket で書きます（${unknown.joinToString()} は使えません）" }
            return Cost(ceil(amount(map, "money", path)), ceil(amount(map, "ticket", path)).toInt())
        }

        /** [map] の [key] に書かれた数。書かれていなければ 0。数でないものを 0 と読むと、書き間違えただけで無料になってしまう。 */
        private fun amount(map: Map<*, *>, key: String, path: String): Double {
            if (key !in map) return 0.0
            val amount = (map[key] as? Number)?.toDouble()
            require(amount != null && amount.isFinite()) { "$path.$key には数を書いてください（現在の値: ${map[key]}）" }
            require(amount >= 0.0) { "$path.$key は 0 以上にしてください（現在の値: $amount）" }
            return amount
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

package red.man10.man10vehicle.vehicle

import org.bukkit.Location
import org.bukkit.entity.Player
import java.util.UUID
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * 座席に座っている人の視線を、車の旋回と同じだけ回す。座席 1 つにつき 1 つ持つ。
 *
 * 乗り物に乗っている人の視線は、サーバーからは「この向きにする」としか指定できない（「あと何度回す」とは指定できない）。
 * 指定が届くまでの間にも、その人はマウスで視線を動かすし、前に送った指定がまだ届いていないこともある。
 * そこで、その人が最後に知らせてきた向きに、まだ届いていないはずの旋回の分を足した向きを指定する。
 * こうすると、通信の遅い人でも、視線は車が曲がった分だけ回り、マウスで動かした分も残る。
 */
internal class RiderView {
    /** 送った指定 1 つ。送った tick、指定した向き、そのときの旋回の角度。 */
    private class Turn(val tick: Int, val yaw: Float, val by: Float)

    private var rider: UUID? = null

    // 送ったが、その人の知らせてくる向きにはまだ表れていない指定。古い順。
    private val pending = ArrayDeque<Turn>()

    // 指定を送ってから、それがその人の知らせてくる向きに表れるまでの tick 数。
    private var lag = 1

    // 前回、その人が知らせてきていた向き。
    private var seen = Float.NaN

    /** 車が [by] 度だけ向きを変えたので、[player] の視線も同じだけ回す。[now] はサーバーの現在の tick。 */
    fun turn(player: Player, by: Float, now: Int) {
        if (player.uniqueId != rider) {
            rider = player.uniqueId
            pending.clear()
            lag = max(1, ceil(player.ping / MS_PER_TICK).toInt())
            seen = Float.NaN
        }
        // 届かなかった指定を、いつまでも数え続けないようにする。
        while (pending.isNotEmpty() && now - pending.first().tick > MAX_LAG_TICKS) pending.removeFirst()

        val reported = player.location
        val yaw = Location.normalizeYaw(reported.yaw)
        // クライアントは、指定を受け取るとすぐに、その向きをそのまま知らせ返す。知らせてきた向きが送った指定の
        // どれかと同じなら、そこまでは届いていて、その人はそれからマウスを動かしていない。
        val applied = pending.indexOfLast { it.yaw == yaw }
        when {
            applied >= 0 -> {
                val next = pending.getOrNull(applied + 1)
                // 次の指定はまだ表れていないのだから、表れるまでには、それを送ってからいままでより長くかかる。
                lag = if (next != null) now - next.tick + 1 else min(lag, max(1, now - pending[applied].tick))
                repeat(applied + 1) { pending.removeFirst() }
            }
            // 前回と同じ向きのままなら、新しく届いた指定はない。どれもまだ届いていないものとして数える。
            yaw == seen -> pending.firstOrNull()?.let { lag = max(lag, now - it.tick + 1) }
            // どれとも違うのは、マウスを動かしているから。どこまで届いたかは、最後に測った時間から見積もる。
            else -> while (pending.isNotEmpty() && now - pending.first().tick >= lag) pending.removeFirst()
        }
        seen = yaw
        val target = Location.normalizeYaw(yaw + pending.sumOf { it.by.toDouble() }.toFloat() + by)
        player.setRotation(target, reported.pitch)
        pending.addLast(Turn(now, target, by))
    }

    private companion object {
        const val MS_PER_TICK = 50.0

        // これより前に送った指定は、届いたものとして扱う（2 秒）。
        const val MAX_LAG_TICKS = 40
    }
}

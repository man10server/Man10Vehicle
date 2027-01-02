package red.man10.man10vehicle.api

import java.time.Duration
import java.util.UUID

/** 確保している間の決まり。 */
class HoldTerms(
    /** 操作を断る文に使う呼び名。「レース中」なら、「レース中のため車をしまえません。」になる。 */
    val label: String,
    /** 衝突・落下・水没で傷むかどうか。false なら、廃車にもならない。 */
    val takesDamage: Boolean,
    /** 走っているほかの車とぶつかるかどうか。false なら、お互いにすり抜ける。壁や、展示している車にはぶつかる。 */
    val collides: Boolean,
    /** 確保していられる時間の上限。過ぎたら解放する。解放し忘れた車が、ずっと使えなくなるのを防ぐ。 */
    val limit: Duration,
)

/** 確保している車 1 台。 */
interface VehicleHold {

    /** 確保したときの車の状態。 */
    val vehicle: VehicleInfo

    /** 参加者。この人だけが運転できる。 */
    val driver: UUID

    /** 確保が続いているかどうか。 */
    val isActive: Boolean

    /** 確保をやめる。[putAway] なら車もしまう。そうでなければ、出ている車はその場に残り、ふだんの決まりに戻る。 */
    fun release(putAway: Boolean)
}

/** 確保している車に起きたことを受け取る。どれも、その tick に出ている車がすべて動き終わってから届く。 */
interface HoldListener {

    /** [HoldTerms.takesDamage] が false の車が、ふつうなら廃車になる深さの水か溶岩に沈んだ。沈むたびに 1 回だけ届く。 */
    fun onSunk(hold: VehicleHold) {}

    /** [VehicleHold.release] を呼んでいないのに、確保が終わった。 */
    fun onEnded(hold: VehicleHold, reason: EndReason) {}
}

/** 確保が終わった理由。 */
enum class EndReason {
    /** 廃車になった。 */
    WRECKED,

    /** 車がしまわれた。管理者が鍵を再発行したときなど。 */
    REMOVED,

    /** [HoldTerms.limit] を過ぎた。 */
    TIMED_OUT,

    /** 管理者がコマンドで解放した。 */
    BY_ADMIN,
}

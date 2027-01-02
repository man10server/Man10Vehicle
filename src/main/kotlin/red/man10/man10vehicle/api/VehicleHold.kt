package red.man10.man10vehicle.api

import org.bukkit.Location
import org.bukkit.util.Vector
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

    /** 参加者が、いま運転席にいるかどうか。 */
    val isDriven: Boolean

    /** 車の底面の中心。車が出ていなければ null。 */
    val location: Location?

    /** 車の速度（ブロック/tick）。後退中はマイナスで、車が出ていなければ 0。 */
    val speed: Double

    /** true の間、車はその場から動かない。スタートを待つ間に使う。 */
    var isFrozen: Boolean

    /**
     * 車を、底面の中心が [ground]、前が [heading]（ワールドの yaw）を向くように置いて止め、参加者を運転席に座らせる。
     * 出ていなければ出し、出ていれば動かす。[ground] のチャンクは、読み込まれていなければ読み込む。
     *
     * 置けなければ、車はそのままにして false を返す。参加者がいないか死んでいる、場所が塞がっている、
     * 車を使えないワールドや車で入れない場所である、出ている車を別のワールドに置こうとした、のどれか。
     */
    fun place(ground: Location, heading: Float): Boolean

    /** 確保をやめる。[putAway] なら車もしまう。そうでなければ、出ている車はその場に残り、ふだんの決まりに戻る。 */
    fun release(putAway: Boolean)
}

/** 確保している車に起きたことを受け取る。どれも、その tick に出ている車がすべて動き終わってから届く。 */
interface HoldListener {

    /** 参加者が運転席を離れた（降りた、死んだ、ログアウトした）。確保は続く。やめさせるか待つかは、受け取る側が決める。 */
    fun onDriverLeft(hold: VehicleHold) {}

    /** 車が動いた。動いた tick ごとに届く。[VehicleHold.place] で動かした分は含まない。 */
    fun onMove(hold: VehicleHold, move: VehicleMove) {}

    /** [HoldTerms.takesDamage] が false の車が、ふつうなら廃車になる深さの水か溶岩に沈んだ。沈むたびに 1 回だけ届く。 */
    fun onSunk(hold: VehicleHold) {}

    /** [VehicleHold.release] を呼んでいないのに、確保が終わった。 */
    fun onEnded(hold: VehicleHold, reason: EndReason) {}
}

/**
 * サーバー tick [tick] の間の車の動き。車は、1 tick の間は向きを変えずに [from] から [to] へまっすぐ進む。どちらも底面の中心。
 * ゲートを通った瞬間は、2 つを結んだ線がゲートと交わる割合から、1 tick より細かく求められる。
 */
class VehicleMove(val tick: Int, val from: Vector, val to: Vector)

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

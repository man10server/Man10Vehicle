package red.man10.man10vehicle.storage

import red.man10.man10vehicle.model.Appearance
import red.man10.man10vehicle.payment.Cost
import red.man10.man10vehicle.payment.Payment
import red.man10.man10vehicle.upgrade.Tuning
import red.man10.man10vehicle.upgrade.Upgrade
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.util.UUID

/** 登録された車。 */
class VehicleRecord(
    val id: UUID,
    /** 登録者と組み合わせて、プレイヤーが車を見分けるためのナンバー。0〜9999 で、同じプレイヤーの車どうしでは重ならない。 */
    val number: Int,
    val name: String,
    /** 車の車種。config.yml での名前で持つ。 */
    val model: String,
    /** 車に発行した鍵はこの数を持ち、今もこの数と一致する鍵だけが使える。 */
    val keyVersion: Int,
    /** 車の登録者。車が買われたとき、または渡されたときに、その人の車として登録される。 */
    val registeredBy: UUID,
    val tuning: Tuning,
    /** 最後に修理してから、車体がダメージを受けた衝突の回数。 */
    val damage: Int,
    val appearance: Appearance,
    val history: History,
    /** 展示している場所。展示していなければ null。 */
    val parkingSpot: ParkingSpot? = null,
) {
    /** プレイヤーに見せる形の [number]。常に 4 桁。 */
    val plate: String get() = formatPlate(number)
}

/**
 * 車がこれまでどう使われてきたか。[distance] は走った距離（ブロック）、[drivers] は運転したことのある人の数、
 * [spent] は記録に残っている支払いの合計。
 */
class History(val registeredAt: LocalDateTime, val distance: Double, val drivers: Int, val spent: Cost)

/**
 * 車を展示している場所。[serverId] はそのサーバーの ID、[x]・[y]・[z] は車の底面の中心、[yaw] は車の前が向いている方角。
 * [parkedBy] は展示した人で、1 人が展示できる台数はこの人で数える。
 */
data class ParkingSpot(
    val serverId: UUID,
    val world: String,
    val x: Double,
    val y: Double,
    val z: Double,
    val yaw: Float,
    val parkedBy: UUID,
    val parkedAt: LocalDateTime,
)

/** 車を展示しようとした結果。 */
enum class ParkResult {
    PARKED,

    /** 展示しようとした人が、もう上限まで展示している。 */
    LIMIT,

    /** 車が、展示しようとしたサーバーに出ていない。 */
    NOT_ACTIVE,
}

/**
 * 車の合鍵。マスターキー（車の鍵）を持つ人が作る。車を出す・しまう・運転することだけができる。
 * [number] は車ごとに 1 から数え、使わなくなっても使い回さない。[enabled] はマスターキーで切り替える。
 * [expiresAt] を過ぎると使えなくなり、null なら期限がない。[lastUsedBy] は最後に車を出したか運転した人。
 */
data class SpareKey(
    val id: UUID,
    val vehicleId: UUID,
    val number: Int,
    val enabled: Boolean,
    val expiresAt: Instant?,
    val createdBy: UUID,
    val lastUsedBy: UUID?,
) {
    val isExpired: Boolean get() = expiresAt != null && !Instant.now().isBefore(expiresAt)

    val isUsable: Boolean get() = enabled && !isExpired
}

/** 合鍵を作ろうとした結果。 */
sealed interface SpareResult {
    class Created(val key: SpareKey) : SpareResult

    /** 使える合鍵が、もう上限まである。 */
    data object Limit : SpareResult

    /** 作ろうとしている間に、マスターキーが再発行された。 */
    data object Outdated : SpareResult
}

/** 登録された車の一覧で、1 台ごとに表示する内容。 */
class VehicleSummary(val number: Int, val name: String, val model: String, val keyVersion: Int) {
    val plate: String get() = formatPlate(number)
}

private fun formatPlate(number: Int): String = number.toString().padStart(4, '0')

/**
 * 登録された車の保存先。どの呼び出しも、保存先を待ってブロックすることがある。サーバースレッドから呼んではいけない。
 * 保存先に届かなかったときは、例外を投げる。
 *
 * [Payment] を受け取る操作は、車の変更と支払いの記録を、両方とも残すか、どちらも残さない。無料の支払いは記録しない。
 */
interface VehicleRepository {

    /**
     * [model] の車を新しく保存し、割り当てたナンバーとともに返す。ナンバーは、[registeredBy] の車がまだ
     * 使っていないものから無作為に選ぶ。空いているナンバーがなければ例外を投げる。
     * 買った車なら、その支払いを [payment] に渡す。
     */
    fun insert(id: UUID, name: String, model: String, registeredBy: UUID, registeredAt: LocalDateTime, payment: Payment?): VehicleRecord

    fun find(id: UUID): VehicleRecord?

    /** 登録者 [registrant] の車。登録の古い順に並べる。 */
    fun listByRegistrant(registrant: UUID): List<VehicleSummary>

    /**
     * 登録者 [registrant] のナンバー [number] の車について、これまでに発行した鍵を、合鍵も含めてすべて使えなくする。
     * 新しい鍵を作れるように、今の状態の車を返す。そのような車がなければ null。
     */
    fun reissueKey(registrant: UUID, number: Int): VehicleRecord?

    /**
     * 車 [id] の [upgrade] を、レベル [from] から次のレベルに上げる。車がもうそのレベルでなければ false を返す
     * （同じ強化が同時に 2 回買われたときなど）。
     */
    fun raise(id: UUID, upgrade: Upgrade, from: Int, payment: Payment): Boolean

    /**
     * 車 [id] の [upgrade] を、レベル [from] から 1 つ下のレベルに下げる。車がもうそのレベルでなければ false を返す。
     */
    fun lower(id: UUID, upgrade: Upgrade, from: Int, payment: Payment): Boolean

    /** 車 [id] が、[amount] のダメージを受けた。 */
    fun addDamage(id: UUID, amount: Int)

    /** 車 [id] が廃車になった。受けたダメージが、車種の耐久力 [durability] に届いていなければ、そこまで増やす。 */
    fun wreck(id: UUID, durability: Int)

    /** 車 [id] のダメージをなくす。 */
    fun repair(id: UUID, payment: Payment)

    fun setAppearance(id: UUID, appearance: Appearance, payment: Payment)

    /** 車 [id] の走った距離に [distance] ブロックを足し、[drivers] を運転したことのある人に加える。 */
    fun logDrive(id: UUID, distance: Double, drivers: Set<UUID>)

    /**
     * 車 [id] を [server] でロックし、その時点の車を返す。ほかのサーバーがロックしているか、展示中なら、
     * 何もせずに null を返す。ロックは [LOCK_MINUTES] 分で期限が切れる。
     * [unpark] なら、展示中の車は展示をやめてからロックする。
     */
    fun lock(id: UUID, server: UUID, unpark: Boolean = false): VehicleRecord?

    /** [server] がロックしている車 [ids] の期限を延ばし、いまも [server] がロックしているものと、その有効な鍵の番号を返す。 */
    fun extendLocks(ids: Set<UUID>, server: UUID): Map<UUID, Int>

    /** [server] による車 [id] のロックを外す。ほかのサーバーがロックしていれば何もしない。 */
    fun unlock(id: UUID, server: UUID)

    /**
     * 車 [id] を [spot] に展示する。[spot] のサーバーに出ている車だけを展示でき、1 人が展示できるのは [limit] 台まで。
     * [limit] が null なら、何台でも展示できる。
     */
    fun park(id: UUID, spot: ParkingSpot, limit: Int?): ParkResult

    /** 車 [id] の展示をやめる。展示していなければ false を返す。 */
    fun unpark(id: UUID): Boolean

    /** [server] で展示している車。 */
    fun listParked(server: UUID): List<VehicleRecord>

    /**
     * 車 [vehicle] の合鍵を [id] として作る。[lifetime] が過ぎると使えなくなり、null なら期限はない。
     * 使える合鍵は 1 台につき [limit] 本まで。[keyVersion] がいまの鍵の番号でなければ作らない。
     */
    fun createSpare(id: UUID, vehicle: UUID, keyVersion: Int, createdBy: UUID, lifetime: Duration?, limit: Int): SpareResult

    /** 合鍵 [id]。期限が切れたものや、無効にされたものも返す。ないか、作った後で鍵が再発行されていれば null。 */
    fun findSpare(id: UUID): SpareKey?

    /** 車 [vehicle] の合鍵。番号の順に並べる。無効にされたものは含み、期限が切れたものと、鍵の再発行より前のものは含まない。 */
    fun listSpares(vehicle: UUID): List<SpareKey>

    /** 無効にした合鍵 [id] を、また使えるようにする。その車の使える合鍵がもう [limit] 本あれば、何もせずに false を返す。 */
    fun enableSpare(id: UUID, limit: Int): Boolean

    fun disableSpare(id: UUID)

    /** 車 [vehicle] の合鍵をすべて無効にする。 */
    fun disableSpares(vehicle: UUID)

    /** 合鍵 [id] を [player] が使った。 */
    fun logSpareUse(id: UUID, player: UUID)

    companion object {
        /** 車のナンバーは、0 からこの数より 1 小さい数まで。 */
        const val NUMBERS = 10_000

        /** 登録したばかりの車の、鍵のバージョン。 */
        const val FIRST_KEY_VERSION = 1

        /** 車のロックの期限（分）。サーバーが落ちたとき、ほかのサーバーで出せるようになるまでの時間になる。 */
        const val LOCK_MINUTES = 5
    }
}

package red.man10.man10vehicle.hold

import org.bukkit.Location
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import red.man10.man10vehicle.api.HoldListener
import red.man10.man10vehicle.api.HoldTerms
import red.man10.man10vehicle.api.VehicleHold
import red.man10.man10vehicle.api.VehicleInfo
import red.man10.man10vehicle.garage.KeyData
import red.man10.man10vehicle.model.VehicleModel
import red.man10.man10vehicle.storage.SpareKey
import red.man10.man10vehicle.storage.VehicleRecord
import java.util.UUID

/**
 * プラグイン [owner] が確保している車 [id]。
 * 鍵で確保するときは、データベースで確かめ終わって [ready] を呼ぶまで、相手には渡さない。その間も、ほかの操作は断る。
 */
internal class Hold(
    val owner: Plugin,
    player: Player,
    val id: UUID,
    val terms: HoldTerms,
    val listener: HoldListener,
    private val desk: HoldDesk,
) : VehicleHold {

    override val driver: UUID = player.uniqueId
    val driverName: String = player.name

    private val startedAt = System.nanoTime()

    private var info: VehicleInfo? = null

    /** 鍵で確保した車を出すのに使うもの。運転中の車を確保したなら null。 */
    var reserved: Reserved? = null
        private set

    /** 相手に渡せるようになったかどうか。 */
    val isReady: Boolean get() = info != null

    override val vehicle: VehicleInfo get() = checkNotNull(info)

    override var isActive = true
        private set

    /** 前の tick に、参加者が運転席にいたかどうか。離れたことを 1 回だけ知らせるために覚えておく。 */
    var wasDriven = false

    /** 傷まない決まりの車が、いま水か溶岩に沈んでいるかどうか。沈んだことを 1 回だけ知らせるために覚えておく。 */
    var isSunk = false

    /** 相手が [release] を呼んだかどうか。呼んだ後は、何も知らせない。 */
    var isReleased = false

    override var isFrozen = false

    override val isDriven: Boolean
        get() = desk.vehicleOf(this)?.seats?.first()?.rider?.let { it.uniqueId == driver && !it.isDead } ?: false

    override val location: Location? get() = desk.vehicleOf(this)?.location

    override val speed: Double get() = desk.vehicleOf(this)?.velocity ?: 0.0

    val isOverdue: Boolean get() = System.nanoTime() - startedAt >= terms.limit.toNanos()

    fun ready(info: VehicleInfo, reserved: Reserved?) {
        this.info = info
        this.reserved = reserved
    }

    /** 終わった印を付ける。一覧から外す [Holds.end] だけが呼ぶ。 */
    fun close() {
        isActive = false
    }

    override fun place(ground: Location, heading: Float): Boolean = desk.place(this, ground, heading)

    override fun release(putAway: Boolean) = desk.release(this, putAway)
}

/** 鍵 [key] で確保した、このサーバーでロック済みの車 [record]。合鍵を使ったなら [spare] に入る。 */
internal class Reserved(val key: KeyData, val record: VehicleRecord, val model: VehicleModel, val spare: SpareKey?)

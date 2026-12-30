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

/**
 * データベースを使わず、サーバーのメモリーに車を置く保存先。サーバーを止めると、車はすべて消える。
 * データベースを持たない人が、自分のサーバーで車モデルを試すためのもの。
 */
class MemoryVehicleRepository : VehicleRepository {

    private class Entry(var record: VehicleRecord) {
        val drivers = HashSet<UUID>()
    }

    /** 合鍵と、それを作ったときの鍵の番号。 */
    private class Spare(var key: SpareKey, val keyVersion: Int)

    // 登録した順に並ぶ。バックグラウンドの処理とサーバースレッドの両方から触るので、どの操作も同期する。
    private val entries = LinkedHashMap<UUID, Entry>()

    // 作った順に並ぶので、車ごとに見れば番号の順になる。
    private val spares = LinkedHashMap<UUID, Spare>()

    @Synchronized
    override fun insert(id: UUID, name: String, model: String, registeredBy: UUID, registeredAt: LocalDateTime, payment: Payment?): VehicleRecord {
        val taken = entries.values.filter { it.record.registeredBy == registeredBy }.mapTo(HashSet()) { it.record.number }
        val free = (0 until VehicleRepository.NUMBERS).filter { it !in taken }
        check(free.isNotEmpty()) { "$registeredBy の車がすべてのナンバーを使い切っています" }
        val record = VehicleRecord(
            id, free.random(), name, model, VehicleRepository.FIRST_KEY_VERSION, registeredBy, Tuning.STOCK, damage = 0, Appearance.STOCK,
            History(registeredAt, distance = 0.0, drivers = 0, spent = payment?.cost ?: Cost.FREE),
        )
        entries[id] = Entry(record)
        return record
    }

    @Synchronized
    override fun find(id: UUID): VehicleRecord? = entries[id]?.record

    @Synchronized
    override fun listByRegistrant(registrant: UUID): List<VehicleSummary> =
        entries.values.map { it.record }.filter { it.registeredBy == registrant }
            .map { VehicleSummary(it.number, it.name, it.model, it.keyVersion) }

    @Synchronized
    override fun reissueKey(registrant: UUID, number: Int): VehicleRecord? {
        val entry = entries.values.find { it.record.registeredBy == registrant && it.record.number == number } ?: return null
        entry.record = entry.record.with(keyVersion = entry.record.keyVersion + 1)
        return entry.record
    }

    override fun raise(id: UUID, upgrade: Upgrade, from: Int, payment: Payment): Boolean =
        moveLevel(id, upgrade, from, from + 1, payment)

    override fun lower(id: UUID, upgrade: Upgrade, from: Int, payment: Payment): Boolean =
        moveLevel(id, upgrade, from, from - 1, payment)

    /** 車 [id] の [upgrade] を、レベル [from] から [to] にする。車がもう [from] でなければ false を返す。 */
    @Synchronized
    private fun moveLevel(id: UUID, upgrade: Upgrade, from: Int, to: Int, payment: Payment): Boolean {
        val entry = entries[id] ?: return false
        if (entry.record.tuning.level(upgrade) != from) return false
        entry.record = entry.record.with(tuning = entry.record.tuning.with(upgrade, to), history = entry.record.history.paid(payment))
        return true
    }

    @Synchronized
    override fun addDamage(id: UUID, amount: Int) {
        val entry = entries[id] ?: return
        entry.record = entry.record.with(damage = entry.record.damage + amount)
    }

    @Synchronized
    override fun wreck(id: UUID, durability: Int) {
        val entry = entries[id] ?: return
        entry.record = entry.record.with(damage = maxOf(entry.record.damage, durability))
    }

    @Synchronized
    override fun repair(id: UUID, payment: Payment) {
        val entry = entries[id] ?: return
        entry.record = entry.record.with(damage = 0, history = entry.record.history.paid(payment))
    }

    @Synchronized
    override fun setAppearance(id: UUID, appearance: Appearance, payment: Payment) {
        val entry = entries[id] ?: return
        entry.record = entry.record.with(appearance = appearance, history = entry.record.history.paid(payment))
    }

    @Synchronized
    override fun logDrive(id: UUID, distance: Double, drivers: Set<UUID>) {
        val entry = entries[id] ?: return
        entry.drivers += drivers
        val before = entry.record.history
        entry.record = entry.record.with(history = History(before.registeredAt, before.distance + distance, entry.drivers.size, before.spent))
    }

    // メモリーの車はほかのサーバーから見えないので、ロックは要らない。
    @Synchronized
    override fun lock(id: UUID, server: UUID, unpark: Boolean): VehicleRecord? {
        if (unpark) unpark(id)
        return find(id)?.takeIf { it.parkingSpot == null }
    }

    @Synchronized
    override fun extendLocks(ids: Set<UUID>, server: UUID): Map<UUID, Int> =
        ids.mapNotNull { id -> entries[id]?.let { id to it.record.keyVersion } }.toMap()

    override fun unlock(id: UUID, server: UUID) = Unit

    @Synchronized
    override fun park(id: UUID, spot: ParkingSpot, limit: Int?): ParkResult {
        if (limit != null && entries.values.count { it.record.parkingSpot?.parkedBy == spot.parkedBy } >= limit) return ParkResult.LIMIT
        val entry = entries[id] ?: return ParkResult.NOT_ACTIVE
        entry.record = entry.record.with(parkingSpot = spot)
        return ParkResult.PARKED
    }

    @Synchronized
    override fun unpark(id: UUID): Boolean {
        val entry = entries[id]?.takeIf { it.record.parkingSpot != null } ?: return false
        entry.record = entry.record.with(parkingSpot = null)
        return true
    }

    @Synchronized
    override fun listParked(server: UUID): List<VehicleRecord> = entries.values.map { it.record }.filter { it.parkingSpot?.serverId == server }

    @Synchronized
    override fun createSpare(id: UUID, vehicle: UUID, keyVersion: Int, createdBy: UUID, lifetime: Duration?, limit: Int): SpareResult {
        if (entries[vehicle]?.record?.keyVersion != keyVersion) return SpareResult.Outdated
        if (listSpares(vehicle).count { it.isUsable } >= limit) return SpareResult.Limit
        val number = spares.values.count { it.key.vehicleId == vehicle } + 1
        val key = SpareKey(id, vehicle, number, enabled = true, lifetime?.let(Instant.now()::plus), createdBy, lastUsedBy = null)
        spares[id] = Spare(key, keyVersion)
        return SpareResult.Created(key)
    }

    @Synchronized
    override fun findSpare(id: UUID): SpareKey? =
        spares[id]?.takeIf { it.keyVersion == entries[it.key.vehicleId]?.record?.keyVersion }?.key

    @Synchronized
    override fun listSpares(vehicle: UUID): List<SpareKey> =
        spares.keys.mapNotNull(::findSpare).filter { it.vehicleId == vehicle && !it.isExpired }

    @Synchronized
    override fun enableSpare(id: UUID, limit: Int): Boolean {
        val key = findSpare(id) ?: return false
        if (listSpares(key.vehicleId).count { it.isUsable && it.id != id } >= limit) return false
        change(id) { it.copy(enabled = true) }
        return true
    }

    @Synchronized
    override fun disableSpare(id: UUID) = change(id) { it.copy(enabled = false) }

    @Synchronized
    override fun disableSpares(vehicle: UUID) =
        spares.values.filter { it.key.vehicleId == vehicle }.forEach { disableSpare(it.key.id) }

    @Synchronized
    override fun logSpareUse(id: UUID, player: UUID) = change(id) { it.copy(lastUsedBy = player) }

    private fun change(id: UUID, change: (SpareKey) -> SpareKey) {
        spares[id]?.let { it.key = change(it.key) }
    }

    // メモリーの車で要るのは車歴に出す合計だけなので、1 回ごとの支払いは残さない。
    private fun History.paid(payment: Payment) = History(registeredAt, distance, drivers, spent + payment.cost)

    private fun VehicleRecord.with(
        keyVersion: Int = this.keyVersion,
        tuning: Tuning = this.tuning,
        damage: Int = this.damage,
        appearance: Appearance = this.appearance,
        history: History = this.history,
        parkingSpot: ParkingSpot? = this.parkingSpot,
    ) = VehicleRecord(id, number, name, model, keyVersion, registeredBy, tuning, damage, appearance, history, parkingSpot)
}

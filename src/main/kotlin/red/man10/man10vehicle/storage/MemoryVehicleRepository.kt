package red.man10.man10vehicle.storage

import red.man10.man10vehicle.model.Appearance
import red.man10.man10vehicle.upgrade.Tuning
import red.man10.man10vehicle.upgrade.Upgrade
import java.time.LocalDateTime
import java.util.UUID

/**
 * データベースを使わず、サーバーのメモリーに車を置く保存先。サーバーを止めると、車はすべて消える。
 * データベースを持たない人が、自分のサーバーで車モデルを試すためのもの。
 */
class MemoryVehicleRepository : VehicleRepository {

    private class Entry(var record: VehicleRecord, var trunk: ByteArray? = null) {
        val drivers = HashSet<UUID>()
    }

    // 登録した順に並ぶ。バックグラウンドの処理とサーバースレッドの両方から触るので、どの操作も同期する。
    private val entries = LinkedHashMap<UUID, Entry>()

    @Synchronized
    override fun insert(id: UUID, name: String, model: String, registeredBy: UUID, registeredAt: LocalDateTime): VehicleRecord {
        val taken = entries.values.filter { it.record.registeredBy == registeredBy }.mapTo(HashSet()) { it.record.number }
        val free = (0 until VehicleRepository.NUMBERS).filter { it !in taken }
        check(free.isNotEmpty()) { "$registeredBy の車がすべてのナンバーを使い切っています" }
        val record = VehicleRecord(
            id, free.random(), name, model, VehicleRepository.FIRST_KEY_VERSION, registeredBy, Tuning.STOCK, damage = 0, Appearance.STOCK,
            History(registeredAt, distance = 0.0, drivers = 0),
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

    @Synchronized
    override fun raise(id: UUID, upgrade: Upgrade, from: Int): Boolean {
        val entry = entries[id] ?: return false
        if (entry.record.tuning.level(upgrade) != from) return false
        entry.record = entry.record.with(tuning = entry.record.tuning.with(upgrade, from + 1))
        return true
    }

    @Synchronized
    override fun setDamage(id: UUID, damage: Int) {
        val entry = entries[id] ?: return
        entry.record = entry.record.with(damage = damage)
    }

    @Synchronized
    override fun setAppearance(id: UUID, appearance: Appearance) {
        val entry = entries[id] ?: return
        entry.record = entry.record.with(appearance = appearance)
    }

    @Synchronized
    override fun logDrive(id: UUID, distance: Double, drivers: Set<UUID>) {
        val entry = entries[id] ?: return
        entry.drivers += drivers
        val before = entry.record.history
        entry.record = entry.record.with(history = History(before.registeredAt, before.distance + distance, entry.drivers.size))
    }

    // メモリーの車はほかのサーバーから見えないので、二重に出ることがない。
    override fun takeOut(id: UUID, server: UUID): VehicleRecord? = find(id)?.takeIf { it.parked == null }

    override fun renew(ids: Set<UUID>, server: UUID): Set<UUID> = ids

    override fun release(id: UUID, server: UUID) = Unit

    @Synchronized
    override fun park(id: UUID, spot: ParkingSpot, limit: Int): ParkOutcome {
        if (entries.values.count { it.record.parked?.parkedBy == spot.parkedBy } >= limit) return ParkOutcome.LIMIT
        val entry = entries[id] ?: return ParkOutcome.NOT_OUT
        entry.record = entry.record.with(parked = spot)
        return ParkOutcome.PARKED
    }

    @Synchronized
    override fun unpark(id: UUID): Boolean {
        val entry = entries[id]?.takeIf { it.record.parked != null } ?: return false
        entry.record = entry.record.with(parked = null)
        return true
    }

    @Synchronized
    override fun listParked(server: UUID): List<VehicleRecord> = entries.values.map { it.record }.filter { it.parked?.server == server }

    @Synchronized
    override fun trunk(id: UUID): ByteArray? = entries[id]?.trunk

    @Synchronized
    override fun setTrunk(id: UUID, packed: ByteArray) {
        entries[id]?.trunk = packed
    }

    private fun VehicleRecord.with(
        keyVersion: Int = this.keyVersion,
        tuning: Tuning = this.tuning,
        damage: Int = this.damage,
        appearance: Appearance = this.appearance,
        history: History = this.history,
        parked: ParkingSpot? = this.parked,
    ) = VehicleRecord(id, number, name, model, keyVersion, registeredBy, tuning, damage, appearance, history, parked)
}

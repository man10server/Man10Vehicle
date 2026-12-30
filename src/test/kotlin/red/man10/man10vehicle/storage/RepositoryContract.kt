package red.man10.man10vehicle.storage

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import red.man10.man10vehicle.model.Appearance
import red.man10.man10vehicle.payment.Cost
import red.man10.man10vehicle.payment.Payment
import red.man10.man10vehicle.payment.PaymentKind
import red.man10.man10vehicle.upgrade.Upgrade
import java.time.LocalDateTime
import java.util.UUID

/** どの保存先でも守る決まり。同じ試験を、保存先ごとに流す。 */
abstract class RepositoryContract {

    abstract val repository: VehicleRepository

    protected val owner: UUID = UUID.randomUUID()
    protected val server: UUID = UUID.randomUUID()

    // データベースには秒までしか入らない。
    private val now: LocalDateTime = LocalDateTime.now().withNano(0)

    protected fun payment(cost: Cost, kind: PaymentKind = PaymentKind.UPGRADE) = Payment(kind, cost, owner, now)

    protected fun register(registrant: UUID = owner, payment: Payment? = null): UUID =
        repository.insert(UUID.randomUUID(), "愛車", "tofu", registrant, now, payment).id

    protected fun record(id: UUID): VehicleRecord = checkNotNull(repository.find(id))

    protected fun spot(server: UUID = this.server, parkedBy: UUID = owner) = ParkingSpot(server, "world", 1.5, 64.0, -2.5, 90f, parkedBy, now)

    @Test
    fun `登録した車を、そのまま読み戻せる`() {
        val id = register(payment = payment(Cost(1000.0, 2), PaymentKind.PURCHASE))
        val record = record(id)
        assertEquals("愛車", record.name)
        assertEquals("tofu", record.model)
        assertEquals(owner, record.registeredBy)
        assertEquals(VehicleRepository.FIRST_KEY_VERSION, record.keyVersion)
        assertEquals(0, record.damage)
        assertNull(record.parkingSpot)
        assertTrue(Upgrade.entries.all { record.tuning.level(it) == 0 })
        assertEquals(now, record.history.registeredAt)
        assertEquals(Cost(1000.0, 2), record.history.spent)
        assertNull(repository.find(UUID.randomUUID()))
    }

    @Test
    fun `同じ人の車は、ナンバーが重ならず、登録の古い順に並ぶ`() {
        val ids = List(30) { register() }
        register(registrant = UUID.randomUUID())
        val list = repository.listByRegistrant(owner)
        assertEquals(30, list.size)
        assertEquals(30, list.map { it.number }.distinct().size)
        assertEquals(ids.map { record(it).number }.toSet(), list.map { it.number }.toSet())
    }

    @Test
    fun `強化は、読んだときのレベルのままのときだけ上がる`() {
        val id = register()
        assertTrue(repository.raise(id, Upgrade.SPEED, 0, payment(Cost(100.0, 0))))
        // 同時に買われた 2 回目。何も変えず、支払いも記録しない。
        assertFalse(repository.raise(id, Upgrade.SPEED, 0, payment(Cost(100.0, 0))))
        assertEquals(1, record(id).tuning.level(Upgrade.SPEED))
        assertEquals(0, record(id).tuning.level(Upgrade.BRAKING))
        assertEquals(Cost(100.0, 0), record(id).history.spent)

        assertFalse(repository.lower(id, Upgrade.SPEED, 2, payment(Cost(10.0, 0))))
        assertTrue(repository.lower(id, Upgrade.SPEED, 1, payment(Cost(10.0, 0))))
        assertEquals(0, record(id).tuning.level(Upgrade.SPEED))
        assertEquals(Cost(110.0, 0), record(id).history.spent)
    }

    @Test
    fun `修理すると、ダメージがなくなり、支払いが残る`() {
        val id = register()
        repository.addDamage(id, 1)
        repository.addDamage(id, 2)
        assertEquals(3, record(id).damage)
        repository.repair(id, payment(Cost(0.0, 2), PaymentKind.REPAIR))
        assertEquals(0, record(id).damage)
        assertEquals(Cost(0.0, 2), record(id).history.spent)
    }

    @Test
    fun `廃車になると、受けたダメージが耐久力まで増える。もう届いていれば変わらない`() {
        val id = register()
        repository.addDamage(id, 1)
        repository.wreck(id, 10)
        assertEquals(10, record(id).damage)
        repository.wreck(id, 5)
        assertEquals(10, record(id).damage)
    }

    @Test
    fun `見た目を保存できる`() {
        val id = register()
        repository.setAppearance(id, Appearance.STOCK.withColor(1, 0xFF8800).withChoice(0, "drift"), payment(Cost(5.0, 0), PaymentKind.PAINT))
        val saved = record(id).appearance
        assertNull(saved.color(0))
        assertEquals(0xFF8800, saved.color(1))
        assertEquals("drift", saved.choice(0))
    }

    @Test
    fun `走った距離は足されていき、運転した人は 1 人 1 回だけ数える`() {
        val id = register()
        repository.logDrive(id, 100.5, setOf(owner))
        repository.logDrive(id, 50.0, setOf(owner, UUID.randomUUID()))
        repository.logDrive(id, 1.0, emptySet())
        assertEquals(151.5, record(id).history.distance, 1e-9)
        assertEquals(2, record(id).history.drivers)
    }

    @Test
    fun `鍵を再発行すると、鍵の番号が 1 増える`() {
        val id = register()
        val number = record(id).number
        assertEquals(2, repository.reissueKey(owner, number)?.keyVersion)
        assertEquals(2, record(id).keyVersion)
        assertNull(repository.reissueKey(UUID.randomUUID(), number))
    }

    @Test
    fun `展示した車は、展示をやめるまでロックできない`() {
        val id = register()
        assertNotNull(repository.lock(id, server))
        assertEquals(ParkResult.PARKED, repository.park(id, spot(), limit = 3))
        repository.unlock(id, server)

        assertEquals(spot(), record(id).parkingSpot)
        assertEquals(listOf(id), repository.listParked(server).map { it.id })
        assertTrue(repository.listParked(UUID.randomUUID()).isEmpty())
        assertNull(repository.lock(id, server))

        assertTrue(repository.unpark(id))
        assertFalse(repository.unpark(id))
        assertNull(record(id).parkingSpot)
        assertNotNull(repository.lock(id, server))
    }

    @Test
    fun `展示をやめるのとロックを、一度にできる`() {
        val id = register()
        repository.lock(id, server)
        repository.park(id, spot(), limit = null)
        repository.unlock(id, server)
        assertNull(repository.lock(id, server, unpark = true)!!.parkingSpot)
        assertNull(record(id).parkingSpot)
    }

    @Test
    fun `展示できる台数は、展示した人ごとに数える`() {
        val ids = List(3) { register().also { id -> repository.lock(id, server) } }
        assertEquals(ParkResult.PARKED, repository.park(ids[0], spot(), limit = 1))
        assertEquals(ParkResult.LIMIT, repository.park(ids[1], spot(), limit = 1))
        assertEquals(ParkResult.PARKED, repository.park(ids[1], spot(), limit = null))
        assertEquals(ParkResult.PARKED, repository.park(ids[2], spot(parkedBy = UUID.randomUUID()), limit = 1))
        assertEquals(3, repository.listParked(server).size)
    }
}

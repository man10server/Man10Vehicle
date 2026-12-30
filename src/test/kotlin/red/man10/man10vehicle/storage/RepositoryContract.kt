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
import java.time.Duration
import java.time.Instant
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

    protected fun createSpare(vehicle: UUID, lifetime: Duration? = null, limit: Int = 5, keyVersion: Int = 1): SpareResult =
        repository.createSpare(UUID.randomUUID(), vehicle, keyVersion, owner, lifetime, limit)

    protected fun spare(vehicle: UUID, lifetime: Duration? = null): SpareKey = (createSpare(vehicle, lifetime) as SpareResult.Created).key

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

    @Test
    fun `合鍵は、車ごとに 1 から番号が付き、読み戻せる`() {
        val id = register()
        val forever = spare(id)
        val daily = spare(id, Duration.ofHours(24))
        assertEquals(1, spare(register()).number)

        assertEquals(SpareKey(forever.id, id, 1, enabled = true, expiresAt = null, createdBy = owner, lastUsedBy = null), forever)
        assertEquals(forever, repository.findSpare(forever.id))
        assertEquals(listOf(1, 2), repository.listSpares(id).map { it.number })
        val left = Duration.between(Instant.now(), daily.expiresAt)
        assertTrue(left > Duration.ofHours(23) && left <= Duration.ofHours(24)) { "$left" }
        assertNull(repository.findSpare(UUID.randomUUID()))
    }

    @Test
    fun `期限が切れた合鍵は使えず、一覧にも上限にも入らないが、番号は使い回さない`() {
        val id = register()
        val expired = spare(id, Duration.ZERO)
        assertTrue(expired.isExpired)
        assertFalse(expired.isUsable)
        assertTrue(repository.findSpare(expired.id)!!.isExpired)
        assertTrue(repository.listSpares(id).isEmpty())
        assertEquals(2, (createSpare(id, limit = 1) as SpareResult.Created).key.number)
    }

    @Test
    fun `使える合鍵は上限まで。無効にすると空きができ、空きがなければ有効に戻せない`() {
        val id = register()
        val first = spare(id)
        assertEquals(SpareResult.Limit, createSpare(id, limit = 1))
        repository.disableSpare(first.id)
        assertFalse(repository.findSpare(first.id)!!.isUsable)
        assertEquals(1, repository.listSpares(id).size)

        val second = (createSpare(id, limit = 1) as SpareResult.Created).key
        assertFalse(repository.enableSpare(first.id, limit = 1))
        assertFalse(repository.findSpare(first.id)!!.enabled)
        assertTrue(repository.enableSpare(first.id, limit = 2))
        assertTrue(repository.findSpare(first.id)!!.enabled)
        // もう有効なものを有効にしても、自分の分は数えない。
        assertTrue(repository.enableSpare(second.id, limit = 2))
    }

    @Test
    fun `合鍵をまとめて無効にしても、ほかの車の合鍵は変わらない`() {
        val id = register()
        repeat(3) { spare(id) }
        val other = spare(register())
        repository.disableSpares(id)
        assertEquals(listOf(false, false, false), repository.listSpares(id).map { it.enabled })
        assertTrue(repository.findSpare(other.id)!!.enabled)
    }

    @Test
    fun `鍵を再発行すると、それまでの合鍵は使えなくなり、古い鍵では作れない`() {
        val id = register()
        val old = spare(id)
        repository.reissueKey(owner, record(id).number)
        assertNull(repository.findSpare(old.id))
        assertTrue(repository.listSpares(id).isEmpty())
        assertFalse(repository.enableSpare(old.id, limit = 5))
        assertEquals(SpareResult.Outdated, createSpare(id, keyVersion = 1))
        assertEquals(2, (createSpare(id, keyVersion = 2) as SpareResult.Created).key.number)
    }

    @Test
    fun `合鍵を最後に使った人が残る`() {
        val key = spare(register())
        val borrower = UUID.randomUUID()
        repository.logSpareUse(key.id, owner)
        repository.logSpareUse(key.id, borrower)
        assertEquals(borrower, repository.findSpare(key.id)!!.lastUsedBy)
    }
}

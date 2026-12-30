package red.man10.man10vehicle.storage

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import red.man10.man10vehicle.payment.Cost
import red.man10.man10vehicle.upgrade.Upgrade
import java.util.UUID
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors

/** 複数のサーバーが 1 つのデータベースを使うときの決まりは、本物の MySQL でだけ試せる。 */
@EnabledIfEnvironmentVariable(named = TestMysql.VARIABLE, matches = ".+")
class MysqlRepositoryTest : RepositoryContract() {

    override val repository = MysqlVehicleRepository(TestMysql.database)

    private val other: UUID = UUID.randomUUID()

    @BeforeEach
    fun clear() = TestMysql.clear()

    /** [tasks] を、できるだけ同時に実行した結果。 */
    private fun <T> together(tasks: List<() -> T>): List<T> {
        val barrier = CyclicBarrier(tasks.size)
        return Executors.newFixedThreadPool(tasks.size).use { pool ->
            tasks.map { task -> pool.submit<T> { barrier.await(); task() } }.map { it.get() }
        }
    }

    private fun expire(id: UUID) = TestMysql.run("UPDATE vehicle SET lock_expires_at = NOW() - INTERVAL 1 SECOND WHERE id = '$id'")

    @Test
    fun `ロックは、外すか期限が切れるまで、ほかのサーバーには取れない`() {
        val id = register()
        assertNotNull(repository.lock(id, server))
        assertNull(repository.lock(id, other))
        // 同じサーバーは、落ちて残った自分のロックを取り直せる。
        assertNotNull(repository.lock(id, server))
        // ほかのサーバーのロックは外せない。
        repository.unlock(id, other)
        assertNull(repository.lock(id, other))

        repository.unlock(id, server)
        assertNotNull(repository.lock(id, other))
        expire(id)
        assertNotNull(repository.lock(id, server))
    }

    @Test
    fun `同時にロックしても、取れるのは 1 つのサーバーだけ`() {
        repeat(20) {
            val id = register()
            val taken = together(List(4) { { repository.lock(id, UUID.randomUUID()) != null } })
            assertEquals(1, taken.count { it })
        }
    }

    @Test
    fun `期限を延ばせるのは、いまもロックしている車だけ`() {
        val (mine, stolen, released) = List(3) { register().also { id -> repository.lock(id, server) } }
        expire(stolen)
        repository.lock(stolen, other)
        repository.unlock(released, server)
        // 期限が切れても、ほかのサーバーに取られていなければ、延ばして使い続けられる。
        expire(mine)
        assertEquals(mapOf(mine to 1), repository.extendLocks(setOf(mine, stolen, released), server))
        assertNull(repository.lock(mine, other))
    }

    @Test
    fun `ほかのサーバーで鍵が再発行されたことが、期限を延ばすときに分かる`() {
        val id = register()
        repository.lock(id, server)
        repository.reissueKey(record(id).registeredBy, record(id).number)
        assertEquals(mapOf(id to 2), repository.extendLocks(setOf(id), server))
    }

    @Test
    fun `同じ強化を同時に買っても、上がるのは 1 回で、支払いも 1 回だけ残る`() {
        repeat(10) {
            val id = register()
            val raised = together(List(4) { { repository.raise(id, Upgrade.SPEED, 0, payment(Cost(100.0, 0))) } })
            assertEquals(1, raised.count { it })
            assertEquals(1, record(id).tuning.level(Upgrade.SPEED))
            assertEquals(Cost(100.0, 0), record(id).history.spent)
        }
    }

    @Test
    fun `そのサーバーに出ている車だけを展示できる`() {
        val id = register()
        assertEquals(ParkResult.NOT_ACTIVE, repository.park(id, spot(), limit = null))
        repository.lock(id, other)
        assertEquals(ParkResult.NOT_ACTIVE, repository.park(id, spot(), limit = null))
        assertTrue(repository.listParked(server).isEmpty())
    }

    @Test
    fun `鍵を同時に再発行しても、番号は飛ばず、重ならない`() {
        val id = register()
        val number = record(id).number
        together(List(4) { { repository.reissueKey(owner, number) } })
        assertEquals(VehicleRepository.FIRST_KEY_VERSION + 4, record(id).keyVersion)
    }

    @Test
    fun `合鍵を同時に作っても有効に戻しても、上限を超えず、番号も重ならない`() {
        repeat(10) {
            val id = register()
            val made = together(List(4) { { createSpare(id, limit = 2) } }).filterIsInstance<SpareResult.Created>()
            assertEquals(listOf(1, 2), made.map { it.key.number }.sorted())

            repository.disableSpares(id)
            val both = repository.listSpares(id).map { it.id }
            val enabled = together(both.map { key -> { repository.enableSpare(key, limit = 1) } })
            assertEquals(1, enabled.count { it })
        }
    }

    @Test
    fun `無料の支払いは記録しない`() {
        val id = register(payment = payment(Cost.FREE))
        assertEquals(0, TestMysql.count("SELECT COUNT(*) FROM vehicle_payment WHERE vehicle_id = '$id'"))
    }
}

package red.man10.man10vehicle.garage

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import red.man10.man10vehicle.FakeServer
import red.man10.man10vehicle.PluginHarness
import red.man10.man10vehicle.TestPlayer
import red.man10.man10vehicle.storage.MemoryVehicleRepository
import red.man10.man10vehicle.storage.VehicleRepository
import java.util.concurrent.CountDownLatch

/** 車を出したまま修理している間に、車がダメージを受けたとき。 */
@ExtendWith(FakeServer::class)
open class RepairTest {

    /** 車の保存先。同じ試験を MySQL にも流せるように、差し替えられるようにする。 */
    protected open fun repository(): VehicleRepository = MemoryVehicleRepository()

    private val harness = PluginHarness(repository())
    private val player = TestPlayer()
    private val key = harness.deliver(player)

    init {
        harness.bringOut(player, key)
        harness.crash(key)
        harness.until("ダメージの保存") { savedDamage() == 1 }
        harness.tickets.give(player, 2)
    }

    private fun savedDamage() = harness.repository.find(key.vehicleId)!!.damage

    private fun repair(): () -> Boolean? {
        var outcome: Boolean? = null
        harness.workshop.repair(player, key) { outcome = it }
        return { outcome }
    }

    @Test
    fun `前に受けたダメージの保存が遅れても、修理した後にダメージが戻らない`() {
        harness.beforeStorage = { if ("amage" in it) Thread.sleep(200) }
        harness.crash(key)
        val outcome = repair()
        harness.until("修理") { outcome() != null }
        Thread.sleep(300)

        assertTrue(outcome()!!)
        assertEquals(0, savedDamage())
        assertEquals(0, harness.damageOf(key))
        assertEquals(1, harness.tickets.count(player))
    }

    @Test
    fun `修理を保存している間に受けたダメージは、修理の後に残る`() {
        val repairing = CountDownLatch(1)
        val crashed = CountDownLatch(1)
        harness.beforeStorage = {
            if (it == "repair") {
                repairing.countDown()
                crashed.await()
            }
        }
        val outcome = repair()
        harness.until("修理の保存") { repairing.count == 0L }
        harness.crash(key)
        crashed.countDown()
        harness.until("修理") { outcome() != null }

        assertEquals(1, harness.damageOf(key))
        harness.until("ダメージの保存") { savedDamage() == 1 }
    }
}

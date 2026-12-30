package red.man10.man10vehicle.vehicle

import org.bukkit.Material
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import red.man10.man10vehicle.FakeServer
import red.man10.man10vehicle.FlatWorld
import red.man10.man10vehicle.PluginHarness
import red.man10.man10vehicle.TestPlayer
import red.man10.man10vehicle.garage.KeyData
import kotlin.math.floor

/** 衝突のダメージ。テスト車のふだんの最高速度は 1 ブロック/tick、耐久力は 10。 */
@ExtendWith(FakeServer::class)
class CrashTest {

    private val harness = PluginHarness()

    init {
        // 長く走れるように、前と後ろのチャンクも読み込んでおく。
        for (x in -1..0) for (z in -4..12) harness.world.loadChunk(x, z)
    }

    private inner class Ride(name: String, z: Double, boost: Double) {
        private val player = TestPlayer(name).also { it.teleport(it.location.apply { this.z = z }) }
        val key: KeyData = harness.deliver(player).also { harness.bringOut(player, it) }
        val vehicle = checkNotNull(harness.vehicle(key))

        init {
            assertTrue(vehicle.seatDriver(player))
            vehicle.performance = vehicle.performance.copy(acceleration = 0.5, boost = boost)
        }

        val damage: Int get() = harness.damageOf(key)

        fun go() {
            player.input = TestPlayer.Keys(forward = true)
        }

        /** 前に壁を立てて、最高速度でぶつける。 */
        fun hitWall() {
            val front = floor(vehicle.location.z).toInt() + 40
            for (x in -8..8) for (y in FlatWorld.GROUND..FlatWorld.GROUND + 3) harness.world.getBlockAt(x, y, front).type = Material.STONE
            go()
            var top = 0.0
            repeat(100) {
                harness.tick()
                val now = harness.vehicle(key)?.velocity ?: return
                if (now < top) return assertEquals(vehicle.performance.topSpeed, top, 1e-9)
                top = now
            }
            error("壁にぶつかりません")
        }
    }

    @Test
    fun `ふだんの最高速度でぶつかると、1 のダメージを受ける`() {
        val ride = Ride("a", 0.0, boost = 1.0)
        ride.hitWall()
        assertEquals(1, ride.damage)
    }

    @Test
    fun `サーキットモードの速さでぶつかると、速さに比例したダメージを受け、その分が保存される`() {
        val ride = Ride("a", 0.0, boost = 4.0)
        ride.hitWall()
        assertEquals(5, ride.damage)
        harness.until("保存") { harness.repository.find(ride.key.vehicleId)!!.damage == 5 }
    }

    @Test
    fun `残りの耐久力より大きいダメージを受けると、ちょうど耐久力が尽きて廃車になる`() {
        val ride = Ride("a", 0.0, boost = 4.0)
        harness.crash(ride.key, 8)
        ride.hitWall()
        assertNull(harness.vehicle(ride.key))
        harness.until("保存") { harness.repository.find(ride.key.vehicleId)!!.damage == 10 }
    }

    @Test
    fun `ダメージは、damage_speed の速さごとに 1 増える`() {
        assertEquals(listOf(1, 1, 1, 2, 3, 5), listOf(0.1, 0.8, 1.5, 1.6, 2.4, 4.0).map { VehicleManager.crashDamage(it, crashSpeed = 0.8) })
    }

    /** 後ろの車を [rear] 倍、前の車を [front] 倍の最高速度で走らせ（0 なら止めたまま）、追いついて当たったときの 2 台のダメージ。 */
    private fun rearEnd(rear: Double, front: Double): List<Int> {
        val behind = Ride("a", -40.0, boost = rear)
        val ahead = Ride("b", 0.0, boost = maxOf(front, 1.0))
        if (front > 0.0) ahead.go()
        behind.go()
        repeat(100) {
            harness.tick()
            if (behind.damage > 0) return listOf(behind.damage, ahead.damage)
        }
        error("追いつきません")
    }

    @Test
    fun `止まっている車に当たると、どちらも速さに比例したダメージを受ける`() {
        assertEquals(listOf(5, 5), rearEnd(rear = 4.0, front = 0.0))
    }

    @Test
    fun `前を走る車に追いついて当たると、速さの差の分だけのダメージで済む`() {
        assertEquals(listOf(1, 1), rearEnd(rear = 4.0, front = 3.0))
    }
}

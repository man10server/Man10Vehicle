package red.man10.man10vehicle.vehicle

import org.bukkit.Particle
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import red.man10.man10vehicle.FakeServer
import red.man10.man10vehicle.PluginHarness
import red.man10.man10vehicle.TestPlayer
import red.man10.man10vehicle.garage.KeyData
import red.man10.man10vehicle.vehicle.DamageSmoke.Level

/** 傷んだ車から出る煙と火の粉。テスト車の耐久力は 10。 */
@ExtendWith(FakeServer::class)
class DamageSmokeTest {

    /** 上限が [durability] の車の、耐久力の残りが上限から 1 まで減っていく間の見た目。 */
    private fun levels(durability: Int): List<Level> =
        (0 until durability).map { DamageSmoke.levelOf(Condition(durability, it, 0.0)) }

    private fun expected(none: Int, smoke: Int, embers: Int): List<Level> =
        List(none) { Level.NONE } + List(smoke) { Level.SMOKE } + List(embers) { Level.EMBERS }

    @Test
    fun `残りが 5 以下で煙が、3 以下で火の粉が出る`() {
        assertEquals(expected(none = 5, smoke = 2, embers = 3), levels(10))
        assertEquals(expected(none = 25, smoke = 2, embers = 3), levels(30))
    }

    @Test
    fun `耐久力の低い車は、半分を切るまで煙を出さない`() {
        assertEquals(expected(none = 3, smoke = 1, embers = 1), levels(5))
        assertEquals(expected(none = 2, smoke = 1, embers = 0), levels(3))
        assertEquals(expected(none = 1, smoke = 0, embers = 0), levels(1))
    }

    @Test
    fun `負荷測定用の車のように、耐久力がとても高くても煙を出さない`() {
        assertEquals(Level.NONE, DamageSmoke.levelOf(Condition(Int.MAX_VALUE, 0, 1.0)))
    }

    @Test
    fun `傷むと煙と火の粉が出て、直すと止まる`() {
        val harness = PluginHarness()
        val player = TestPlayer()
        val key: KeyData = harness.deliver(player)
        harness.bringOut(player, key)

        fun shown(): Set<Particle> {
            harness.world.particles.clear()
            harness.tick(10)
            return harness.world.particles.map { it.first }.toSet()
        }

        assertEquals(emptySet<Particle>(), shown())
        harness.crash(key, 5)
        assertEquals(setOf(Particle.LARGE_SMOKE), shown())
        harness.crash(key, 2)
        assertEquals(setOf(Particle.LARGE_SMOKE, Particle.LAVA), shown())
        harness.vehicles.repair(key.vehicleId, 7)
        assertEquals(emptySet<Particle>(), shown())
    }
}

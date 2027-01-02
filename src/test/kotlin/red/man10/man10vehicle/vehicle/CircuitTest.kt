package red.man10.man10vehicle.vehicle

import org.bukkit.Location
import org.bukkit.Material
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import red.man10.man10vehicle.FakeServer
import red.man10.man10vehicle.FlatWorld
import red.man10.man10vehicle.PluginHarness
import red.man10.man10vehicle.TestPlayer
import red.man10.man10vehicle.config.CircuitSpec
import red.man10.man10vehicle.config.SettingsStore
import red.man10.man10vehicle.upgrade.Tuning

/** サーキットモードのワールドに出した車。 */
@ExtendWith(FakeServer::class)
class CircuitTest {

    // ワールド名の大文字と小文字は区別しない。
    private val harness = PluginHarness { it.set("circuit_worlds", listOf("WORLD")) }
    private val player = TestPlayer()
    private val key = harness.deliver(player).also { harness.bringOut(player, it) }
    private val vehicle = checkNotNull(harness.vehicle(key))

    @Test
    fun `最高速度が上がり、強化しても上がったままになる`() {
        val stock = harness.model.performance
        assertEquals(stock.copy(boost = 4.0), vehicle.performance)

        val tuned = stock.copy(maxSpeed = stock.maxSpeed * 1.5)
        harness.vehicles.retune(key.vehicleId, Tuning.STOCK, tuned, toughness = 0.0)
        assertEquals(stock.maxSpeed * 6, vehicle.performance.topSpeed, 1e-9)
    }

    @Test
    fun `ワールドの一覧を書き換えると、config_yml に残り、ほかの設定は変わらない`() {
        val store = SettingsStore(harness.plugin, SettingsStore.read(harness.plugin))
        val before = store.current
        store.setCircuits(listOf("world", "race"))
        for (settings in listOf(store.current, SettingsStore.read(harness.plugin))) {
            assertEquals(CircuitSpec(listOf("world", "race"), 4.0), settings.circuit)
            assertEquals(before.allowedWorlds, settings.allowedWorlds)
        }
        store.setCircuits(emptyList())
        assertEquals(1.0, store.current.boostIn(harness.world))
    }

    @Test
    fun `曲がっている間、車体を毎 tick 描き直す`() {
        assertTrue(vehicle.seatDriver(player))
        player.input = TestPlayer.Keys(forward = true, right = true)
        harness.tick(20)
        repeat(6) {
            harness.tick()
            assertEquals(0f, bodyLag(vehicle), 0.01f, "$it")
        }
    }

    /** 高さ [STAIRS] から、4 ブロック進むごとに [drop] ブロックずつ下がる坂を、全速力で下りきるまでの、1 tick ごとの車の高さ。 */
    private fun descend(drop: Int): List<Double> {
        val heights = (-30..47).associateWith { z -> (STAIRS - ((z + 20).coerceAtLeast(0) / 4) * drop).coerceAtLeast(0) }
        for ((z, height) in heights) for (x in -4..4) for (y in 0 until height) {
            harness.world.getBlockAt(x, FlatWorld.GROUND + y, z).type = Material.STONE
        }
        for (x in -1..0) for (z in 3..6) harness.world.loadChunk(x, z)
        assertTrue(vehicle.seatDriver(player))
        vehicle.performance = vehicle.performance.copy(acceleration = 4.0)
        vehicle.moveTo(Location(harness.world, 0.5, FlatWorld.GROUND + STAIRS.toDouble(), -27.0), 0f)
        player.input = TestPlayer.Keys(forward = true)
        return List(25) {
            harness.tick()
            vehicle.location.y - FlatWorld.GROUND
        }.also { assertEquals(0.0, it.last(), 1e-9) }
    }

    @Test
    fun `下り坂では、地面から離れずに走る`() {
        // 落ちている間の高さには、端数が出る。
        val heights = descend(drop = 1)
        assertTrue(heights.all { it % 1.0 == 0.0 }, "$heights")
    }

    @Test
    fun `地面が急に大きく下がったら、落ちる`() {
        val heights = descend(drop = 4)
        assertTrue(heights.any { it % 1.0 != 0.0 }, "$heights")
    }

    @Test
    fun `車体の高さをならして描き、止まったら本当の高さに合わせる`() {
        val body = checkNotNull(vehicle.hitbox.vehicle)
        val flat = body.location.y - vehicle.location.y
        /** 本当の高さより、どれだけ上に描いているか。 */
        fun rise() = body.location.y - vehicle.location.y - flat
        for (x in -4..4) for (z in 4..9) harness.world.getBlockAt(x, FlatWorld.GROUND, z).type = Material.STONE
        assertTrue(vehicle.seatDriver(player))
        vehicle.performance = vehicle.performance.copy(acceleration = 0.5, boost = 1.0)
        vehicle.moveTo(Location(harness.world, 0.5, FlatWorld.GROUND.toDouble(), 0.5), 0f)
        player.input = TestPlayer.Keys(forward = true)
        val rises = List(20) {
            harness.tick()
            rise()
        }
        assertTrue(rises.any { it < -0.1 } && rises.any { it > 0.1 }, "$rises")
        player.input = TestPlayer.Keys(jump = true)
        harness.tick(60)
        assertTrue(vehicle.isStopped)
        assertEquals(0.0, rise(), 1e-9)
    }

    private companion object {
        const val STAIRS = 8
    }
}

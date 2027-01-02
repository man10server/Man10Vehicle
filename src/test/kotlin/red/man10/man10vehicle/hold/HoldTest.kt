package red.man10.man10vehicle.hold

import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockbukkit.mockbukkit.MockBukkit
import red.man10.man10vehicle.FakeServer
import red.man10.man10vehicle.FakeServer.Companion.server
import red.man10.man10vehicle.FlatWorld
import red.man10.man10vehicle.PluginHarness
import red.man10.man10vehicle.TestPlayer
import red.man10.man10vehicle.api.EndReason
import red.man10.man10vehicle.api.HoldListener
import red.man10.man10vehicle.api.HoldTerms
import red.man10.man10vehicle.api.VehicleApi
import red.man10.man10vehicle.api.VehicleHold
import red.man10.man10vehicle.command.Permissions
import red.man10.man10vehicle.garage.KeyData
import red.man10.man10vehicle.storage.SpareKey
import red.man10.man10vehicle.storage.SpareResult
import java.time.Duration
import java.util.Collections
import java.util.UUID

/** ほかのプラグインが車を確保して、解放するまで。 */
@ExtendWith(FakeServer::class)
class HoldTest {

    private val harness = PluginHarness {
        it.set("idle_seconds", 10)
        it.set("parking.worlds", listOf("world"))
        it.set("key.spare_limit", 2)
    }
    private val api = checkNotNull(server.servicesManager.load(VehicleApi::class.java))
    private val race: Plugin = MockBukkit.createMockPlugin("Race")
    private val owner = player("owner")
    private val other = player("other")
    private val key = harness.deliver(owner)

    private val ended = ArrayList<EndReason>()
    private val listener = object : HoldListener {
        override fun onEnded(hold: VehicleHold, reason: EndReason) {
            assertFalse(hold.isActive)
            ended += reason
        }
    }

    private fun player(name: String) = TestPlayer(name).also { it.addAttachment(harness.plugin, Permissions.USER, true) }

    private fun terms(limit: Duration = Duration.ofMinutes(10)) = HoldTerms("レース中", takesDamage = true, collides = true, limit)

    /** [player] が [item] を手に持って、レースに参加する。確保できなければ null。 */
    private fun enter(player: Player = owner, item: ItemStack? = harness.keyItem(owner, key), terms: HoldTerms = terms()): VehicleHold? {
        player.inventory.setItemInMainHand(item)
        val answers = ArrayList<VehicleHold?>()
        api.holdByKey(race, player, terms, listener) { answers += it }
        harness.until("確保の返事") { answers.isNotEmpty() }
        assertEquals(1, answers.size)
        return answers.single()
    }

    /** [player] が、[key] の車の運転席に座る。 */
    private fun drive(player: Player, key: KeyData = this.key) = assertTrue(harness.vehicles.seatDriver(key.vehicleId, player))

    private fun holdDriven(player: Player = owner, terms: HoldTerms = terms()) = api.holdDriven(race, player, terms, listener)

    private fun useMaster() = harness.use(owner, harness.keyItem(owner, key))

    private fun heard(player: TestPlayer, text: String) = harness.until("「$text」が届く") { harness.messages(player).any { text in it } }

    private fun clickCar(player: Player, key: KeyData = this.key) {
        harness.tick(20)
        server.pluginManager.callEvent(PlayerInteractEntityEvent(player, harness.vehicle(key)!!.hitbox, EquipmentSlot.HAND))
    }

    /** [player] に、残り [lifetime] で期限が切れる合鍵を渡す。 */
    private fun lend(player: Player, lifetime: Duration = Duration.ofHours(1)): SpareKey {
        val made = harness.repository.createSpare(UUID.randomUUID(), key.vehicleId, key.version, owner.uniqueId, lifetime, 5) as SpareResult.Created
        player.inventory.addItem(harness.keys.createSpare(harness.repository.find(key.vehicleId)!!, "テスト車", made.key, owner.name))
        return made.key
    }

    private fun spareItem(player: Player) = player.inventory.contents.first { harness.keys.readSpare(it) != null }!!

    @Test
    fun `鍵で確保すると車の状態が分かり、解放するまで、車を出すことも修理もできない`() {
        val hold = checkNotNull(enter())
        assertEquals(key.vehicleId, hold.vehicle.id)
        assertEquals("test", hold.vehicle.model.id)
        assertEquals(0, hold.vehicle.upgrades["speed"])
        assertEquals(10, hold.vehicle.durability)
        assertEquals(owner.uniqueId, hold.driver)

        useMaster()
        heard(owner, "レース中のためこの車は出せません。")
        val repaired = ArrayList<Boolean>()
        harness.workshop.repair(owner, key) { repaired += it }
        heard(owner, "レース中のため強化・修理・カスタムはできません。")
        assertEquals(listOf(false), repaired)

        hold.release(putAway = true)
        assertFalse(hold.isActive)
        harness.bringOut(owner, key)
        harness.tick()
        assertTrue(ended.isEmpty())
    }

    @Test
    fun `出ている車を鍵で確保すると、ロックを外さずにしまう`() {
        harness.bringOut(owner, key)
        drive(owner)
        val used = Collections.synchronizedList(ArrayList<String>())
        harness.beforeStorage = { used += it }
        val hold = checkNotNull(enter())
        assertNull(harness.vehicle(key))
        assertNull(owner.vehicle)
        assertTrue("unlock" !in used)

        hold.release(putAway = false)
        harness.until("ロックを外す") { "unlock" in used }
    }

    @Test
    fun `合鍵でも確保できる。ほかの人が運転中なら、断る`() {
        lend(other)
        harness.bringOut(owner, key)
        drive(owner)
        assertNull(enter(other, spareItem(other)))
        heard(other, "owner が運転中のためこの車は使えません。")
        assertEquals(owner, harness.vehicles.driverOf(key.vehicleId))

        owner.leaveVehicle()
        assertEquals(other.uniqueId, enter(other, spareItem(other))?.driver)
    }

    @Test
    fun `鍵でないもの、無効な鍵、展示中の車、廃車では、確保できない`() {
        assertNull(enter(item = null))
        heard(owner, "車の鍵か合鍵を手に持って")

        harness.bringOut(owner, key)
        harness.vehicles.onSneakClicked(owner, key)
        harness.until("展示の保存") { harness.repository.find(key.vehicleId)!!.parkingSpot != null }
        // 展示が終わった知らせは、まだ届いていない。確かめている間に、車がしまわれる。
        assertNull(enter())
        heard(owner, "この車は使えなくなりました。")
        assertNull(harness.vehicle(key))
        assertNull(enter())
        heard(owner, "展示中の車は使えません。")
        harness.repository.unpark(key.vehicleId)

        harness.repository.wreck(key.vehicleId, 10)
        assertNull(enter())
        heard(owner, "この車は廃車になっています。")

        harness.repository.reissueKey(owner.uniqueId, harness.repository.find(key.vehicleId)!!.number)
        assertNull(enter())
        heard(owner, "この鍵は無効になっています。")
        assertTrue(harness.vehicles.holds.all.isEmpty())
    }

    @Test
    fun `同じ車も、同じ人の 2 台目も、確保できない`() {
        lend(other)
        val hold = checkNotNull(enter())
        assertNull(enter(other, spareItem(other)))
        heard(other, "レース中のためこの車は使えません。")
        assertNull(enter())
        heard(owner, "レース中のため実行できません。")
        assertTrue(hold.isActive)
    }

    @Test
    fun `確かめている間に鍵を使っても、車は出ない`() {
        harness.beforeStorage = { if (it == "find") Thread.sleep(100) }
        val item = harness.keyItem(owner, key)
        owner.inventory.setItemInMainHand(item)
        var hold: VehicleHold? = null
        api.holdByKey(race, owner, terms(), listener) { hold = it }
        harness.use(owner, item)
        harness.until("確保の返事") { hold != null }
        assertNull(harness.vehicle(key))
        assertEquals(1, harness.messages(owner).count { it == "レース中のためこの車は出せません。" })
    }

    @Test
    fun `運転中の車を確保すると、しまうことも展示もできず、放っておいても残る`() {
        assertNull(holdDriven())
        heard(owner, "車を運転しながら実行してください。")
        harness.bringOut(owner, key)
        drive(owner)
        assertEquals(key.vehicleId, api.drivenBy(owner)?.id)
        val hold = checkNotNull(holdDriven())

        owner.leaveVehicle()
        useMaster()
        heard(owner, "レース中のため車をしまえません。")
        harness.vehicles.onSneakClicked(owner, key)
        heard(owner, "レース中のため展示できません。")
        harness.tick(20 * 30)
        assertNotNull(harness.vehicle(key))

        hold.release(putAway = false)
        assertNotNull(harness.vehicle(key))
        harness.tick(20 * 12)
        assertNull(harness.vehicle(key))
    }

    @Test
    fun `確保されている車は、参加者だけが運転できる`() {
        lend(other)
        harness.bringOut(owner, key)
        drive(owner)
        checkNotNull(holdDriven())
        owner.leaveVehicle()
        harness.tick(5)
        other.inventory.setItemInMainHand(spareItem(other))
        clickCar(other)
        heard(other, "レース中のため運転席には座れません。")
        // 参加者は、鍵を手放していても、また乗れる。
        owner.inventory.clear()
        clickCar(owner)
        assertEquals(owner, harness.vehicles.driverOf(key.vehicleId))
    }

    @Test
    fun `確保されている人は、ほかの車を出すことも運転することもできない`() {
        harness.bringOut(owner, key)
        drive(owner)
        checkNotNull(holdDriven())
        owner.leaveVehicle()
        harness.use(owner, harness.voucher())
        harness.until("2 台目") { owner.inventory.contents.count { harness.keys.read(it) != null } == 2 }
        val second = owner.inventory.contents.firstNotNullOf { item -> harness.keys.read(item)?.takeIf { it != key } }
        harness.messages(owner)
        owner.teleport(owner.location.add(20.0, 0.0, 0.0))
        harness.use(owner, harness.keyItem(owner, second))
        heard(owner, "レース中のため別の車は出せません。")

        other.inventory.addItem(harness.keyItem(owner, second))
        other.teleport(owner.location)
        harness.bringOut(other, second)
        clickCar(owner, second)
        heard(owner, "レース中のため別の車は運転できません。")
        assertNotNull(harness.vehicle(key))
    }

    @Test
    fun `合鍵の期限が切れても走り切れて、解放するとしまわれる`() {
        lend(other, Duration.ofMillis(1500))
        other.inventory.setItemInMainHand(spareItem(other))
        harness.use(other, spareItem(other))
        harness.until("車が出る") { harness.vehicle(key) != null }
        drive(other)
        val hold = checkNotNull(holdDriven(other))
        Thread.sleep(1600)
        harness.tick(1300)
        Thread.sleep(50)
        harness.tick(40)
        assertEquals(other, harness.vehicles.driverOf(key.vehicleId))

        hold.release(putAway = false)
        harness.until("車をしまう") { harness.tick(20); harness.vehicle(key) == null }
        heard(other, "合鍵の期限が切れたため")
    }

    @Test
    fun `鍵を再発行すると、出ている車も、確保しただけの車も、確保が終わる`() {
        val number = harness.repository.find(key.vehicleId)!!.number
        checkNotNull(enter())
        reissue(number)
        harness.until("終わった知らせ") { ended.size == 1 }

        val renewed = harness.keyOf(other)!!
        harness.use(other, harness.keyItem(other, renewed))
        harness.until("車が出る") { harness.vehicle(renewed) != null }
        drive(other, renewed)
        checkNotNull(holdDriven(other))
        reissue(number)
        harness.until("終わった知らせ") { ended.size == 2 }
        assertEquals(listOf(EndReason.REMOVED, EndReason.REMOVED), ended)
        assertTrue(harness.vehicles.holds.all.isEmpty())
    }

    /** [owner] のナンバー [number] の車の鍵を再発行して、[other] に渡す。 */
    private fun reissue(number: Int) {
        other.inventory.clear()
        harness.garage.reissueKey(other, owner, number)
        harness.until("鍵") { harness.keyOf(other) != null }
    }

    @Test
    fun `廃車になると、確保が終わる`() {
        harness.bringOut(owner, key)
        drive(owner)
        val hold = checkNotNull(holdDriven())
        harness.crash(key, 9)
        ramWall()
        harness.tick()
        assertEquals(listOf(EndReason.WRECKED), ended)
        assertFalse(hold.isActive)
    }

    /** [owner] の運転する車を、前の壁にぶつける。 */
    private fun ramWall() {
        val front = harness.vehicle(key)!!.location.blockZ + 20
        for (x in -8..8) for (y in FlatWorld.GROUND..FlatWorld.GROUND + 3) harness.world.getBlockAt(x, y, front).type = Material.STONE
        harness.vehicle(key)!!.performance = harness.model.performance.copy(acceleration = 0.5)
        owner.input = TestPlayer.Keys(forward = true)
        harness.tick(30)
    }

    @Test
    fun `時間を過ぎるか、管理者が解放すると、確保が終わって、車がまた使える`() {
        checkNotNull(enter(terms = terms(Duration.ZERO)))
        harness.until("時間切れ") { ended.isNotEmpty() }
        harness.bringOut(owner, key)
        drive(owner)
        checkNotNull(holdDriven())
        harness.vehicles.holds.end(key.vehicleId, EndReason.BY_ADMIN)
        harness.tick()
        assertEquals(listOf(EndReason.TIMED_OUT, EndReason.BY_ADMIN), ended)
        assertNotNull(harness.vehicle(key))
        owner.leaveVehicle()
        useMaster()
        assertNull(harness.vehicle(key))
    }

    @Test
    fun `確保したプラグインが無効になると、確保が終わって、何も知らせない`() {
        val used = Collections.synchronizedList(ArrayList<String>())
        harness.beforeStorage = { used += it }
        val hold = checkNotNull(enter())
        server.pluginManager.disablePlugin(race)
        assertFalse(hold.isActive)
        harness.until("ロックを外す") { "unlock" in used }
        harness.tick(5)
        assertTrue(ended.isEmpty())
    }

    @Test
    fun `車のプラグインが無効になると、確保しただけの車のロックも外す`() {
        val used = Collections.synchronizedList(ArrayList<String>())
        checkNotNull(enter())
        harness.beforeStorage = { used += it }
        server.pluginManager.disablePlugin(harness.plugin)
        assertEquals(listOf("unlock"), used)
    }

    @Test
    fun `渡した処理で例外が出たら、解放する`() {
        owner.inventory.setItemInMainHand(harness.keyItem(owner, key))
        var given = false
        api.holdByKey(race, owner, terms(), listener) { given = true; error("テスト") }
        harness.until("返事") { given }
        assertTrue(harness.vehicles.holds.all.isEmpty())
        harness.bringOut(owner, key)
    }
}

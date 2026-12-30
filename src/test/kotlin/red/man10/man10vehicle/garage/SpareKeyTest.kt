package red.man10.man10vehicle.garage

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.entity.Player
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import red.man10.man10vehicle.FakeClickCallbacks
import red.man10.man10vehicle.FakeServer
import red.man10.man10vehicle.FakeServer.Companion.server
import red.man10.man10vehicle.PluginHarness
import red.man10.man10vehicle.TestPlayer
import red.man10.man10vehicle.command.Permissions
import red.man10.man10vehicle.storage.MemoryVehicleRepository
import red.man10.man10vehicle.storage.SpareKey
import red.man10.man10vehicle.storage.SpareResult
import red.man10.man10vehicle.storage.VehicleRepository
import java.time.Duration
import java.util.UUID

/** 合鍵を貸して、使って、取り上げるまで。 */
@ExtendWith(FakeServer::class)
open class SpareKeyTest {

    /** 車の保存先。同じ試験を MySQL にも流せるように、差し替えられるようにする。 */
    protected open fun repository(): VehicleRepository = MemoryVehicleRepository()

    private val harness = PluginHarness(repository()) {
        it.set("idle_seconds", 600)
        it.set("parking.worlds", listOf("world"))
        it.set("key.spare_limit", 2)
    }
    private val owner = TestPlayer("owner").also { it.addAttachment(harness.plugin, Permissions.USER, true) }
    private val borrower = TestPlayer("borrower").also { it.addAttachment(harness.plugin, Permissions.USER, true) }
    private val key = harness.deliver(owner)

    private fun heard(player: TestPlayer, text: String) = harness.until("「$text」が届く") { harness.messages(player).any { text in it } }

    private fun listed(): List<SpareKey> = harness.repository.listSpares(key.vehicleId)

    private fun spareItem(player: Player): ItemStack? = player.inventory.contents.firstOrNull { harness.keys.readSpare(it) != null }

    /** 持ち主がコマンドで合鍵を作り、[borrower] に渡す。 */
    private fun lend(hours: Int? = null): SpareKey {
        harness.spares.create(owner, key, hours)
        harness.until("合鍵") { spareItem(owner) != null }
        val item = spareItem(owner)!!
        owner.inventory.removeItem(item)
        borrower.inventory.addItem(item)
        return harness.repository.findSpare(harness.keys.readSpare(item)!!.spareId)!!
    }

    /** 残り [lifetime] で期限が切れる合鍵を [borrower] に渡す。 */
    private fun lendFor(lifetime: Duration): SpareKey {
        val made = harness.repository.createSpare(UUID.randomUUID(), key.vehicleId, key.version, owner.uniqueId, lifetime, 5) as SpareResult.Created
        borrower.inventory.addItem(harness.keys.createSpare(harness.repository.find(key.vehicleId)!!, "テスト車", made.key, owner.name))
        return made.key
    }

    private fun useSpare() = harness.use(borrower, spareItem(borrower)!!)

    private fun useMaster() = harness.use(owner, harness.keyItem(owner, key))

    private fun bringOutBySpare() {
        useSpare()
        harness.until("車が出る") { harness.vehicle(key) != null }
    }

    /** [player] が、出ている車を右クリックする。 */
    private fun clickCar(player: Player) {
        val vehicle = harness.vehicle(key)!!
        player.teleport(vehicle.seats.first().carrier.location)
        harness.tick(20)
        server.pluginManager.callEvent(PlayerInteractEntityEvent(player, vehicle.hitbox, EquipmentSlot.HAND))
    }

    private fun drive(player: Player) {
        clickCar(player)
        assertEquals(player, harness.vehicles.driverOf(key.vehicleId))
    }

    @Test
    fun `合鍵で車を出して、運転して、しまえる。使った人が残る`() {
        val spare = lend()
        bringOutBySpare()
        drive(borrower)
        borrower.leaveVehicle()
        harness.until("使った人") { harness.repository.findSpare(spare.id)!!.lastUsedBy == borrower.uniqueId }
        useSpare()
        harness.until("車をしまう") { harness.vehicle(key) == null }
    }

    @Test
    fun `合鍵で出した車をマスターキーでしまえて、その逆もできる`() {
        lend()
        bringOutBySpare()
        useMaster()
        assertNull(harness.vehicle(key))
        harness.bringOut(owner, key)
        useSpare()
        harness.until("車をしまう") { harness.vehicle(key) == null }
    }

    @Test
    fun `マスターキーで出した車も、合鍵で運転できる。合鍵がなければできない`() {
        val stranger = TestPlayer("stranger")
        lend()
        harness.bringOut(owner, key)
        harness.until("合鍵を読む") { harness.vehicles.spareHeldBy(borrower, key.vehicleId) != null }
        clickCar(stranger)
        assertNull(harness.vehicles.driverOf(key.vehicleId))
        drive(borrower)
    }

    @Test
    fun `持ち主が運転中の車は、合鍵ではしまえない`() {
        lend()
        bringOutBySpare()
        drive(owner)
        useSpare()
        heard(borrower, "owner が運転中のため")
        assertNotNull(harness.vehicle(key))
    }

    @Test
    fun `貸した車は、マスターキーを 2 回使うとしまえて、運転していた人に伝わる`() {
        lend()
        bringOutBySpare()
        drive(borrower)
        useMaster()
        assertTrue(harness.messages(owner).any { it.startsWith("borrower が運転中です") })
        assertNotNull(harness.vehicle(key))
        useMaster()
        assertNull(harness.vehicle(key))
        assertTrue(harness.messages(borrower).any { it == "owner が車をしまいました。" })
    }

    @Test
    fun `確かめてから時間が経つと、また確かめる`() {
        lend()
        bringOutBySpare()
        drive(borrower)
        repeat(2) {
            useMaster()
            harness.tick(200)
        }
        assertNotNull(harness.vehicle(key))
    }

    @Test
    fun `貸した車を運転されている間に、持ち主がほかの車を出しても、貸した車は残る`() {
        lend()
        harness.bringOut(owner, key)
        harness.until("合鍵を読む") { harness.vehicles.spareHeldBy(borrower, key.vehicleId) != null }
        drive(borrower)
        harness.use(owner, harness.voucher())
        harness.until("2 台目") { owner.inventory.contents.count { harness.keys.read(it) != null } == 2 }
        val second = owner.inventory.contents.firstNotNullOf { item -> harness.keys.read(item)?.takeIf { it != key } }
        owner.teleport(owner.location.add(20.0, 0.0, 0.0))
        harness.bringOut(owner, second)
        assertEquals(borrower, harness.vehicles.driverOf(key.vehicleId))
    }

    @Test
    fun `無効にすると、合鍵で使われている車はしまわれて、もう出せない`() {
        lend()
        bringOutBySpare()
        drive(borrower)
        press(owner, "無効にする")
        harness.until("車をしまう") { harness.vehicle(key) == null }
        heard(borrower, "合鍵が無効になったため")
        useSpare()
        heard(borrower, "この合鍵は無効になっています。")

        press(owner, "有効にする")
        harness.until("有効") { listed().single().enabled }
        bringOutBySpare()
    }

    @Test
    fun `ほかのサーバーで無効にされても、1 分のうちにしまわれる`() {
        val spare = lend()
        bringOutBySpare()
        drive(borrower)
        harness.repository.disableSpare(spare.id)
        harness.tick(1300)
        harness.until("車をしまう") { harness.vehicle(key) == null }
    }

    @Test
    fun `持ち主が運転している車は、合鍵を無効にしても残る`() {
        val spare = lend()
        bringOutBySpare()
        drive(owner)
        harness.repository.disableSpare(spare.id)
        harness.tick(1300)
        harness.until("合鍵を読む") { harness.vehicles.spareHeldBy(borrower, key.vehicleId) == null }
        harness.tick(20)
        assertEquals(owner, harness.vehicles.driverOf(key.vehicleId))
    }

    @Test
    fun `期限が近づくと運転している人に伝わり、切れると車がしまわれて、もう出せない`() {
        lendFor(Duration.ofSeconds(3))
        bringOutBySpare()
        drive(borrower)
        heard(borrower, "合鍵の期限まであと 1 分です。")
        harness.until("車をしまう") { harness.vehicle(key) == null }
        heard(borrower, "合鍵の期限が切れたため")
        useSpare()
        heard(borrower, "この合鍵は期限が切れています。")
    }

    @Test
    fun `合鍵では、画面を開けず、展示もできない`() {
        lend()
        borrower.isSneaking = true
        useSpare()
        heard(borrower, "合鍵ではガレージを開けません。")
        assertFalse(borrower.openInventory.topInventory.holder is Menu)
        borrower.isSneaking = false

        bringOutBySpare()
        borrower.isSneaking = true
        clickCar(borrower)
        heard(borrower, "合鍵では車を展示できません。")
        assertNull(harness.repository.find(key.vehicleId)!!.parkingSpot)
    }

    @Test
    fun `展示中の車と廃車になった車は、合鍵では出せない`() {
        lend()
        harness.bringOut(owner, key)
        harness.vehicles.onSneakClicked(owner, key)
        harness.until("展示") { harness.repository.find(key.vehicleId)!!.parkingSpot != null }
        useSpare()
        heard(borrower, "この車は展示中です。")

        harness.repository.unpark(key.vehicleId)
        harness.repository.wreck(key.vehicleId, 100)
        useSpare()
        heard(borrower, "修理にはマスターキーが必要です。")
        assertFalse(borrower.openInventory.topInventory.holder is Menu)
        assertNull(harness.vehicle(key))
    }

    @Test
    fun `鍵を再発行すると、合鍵も使えなくなる`() {
        lend()
        harness.repository.reissueKey(owner.uniqueId, harness.repository.find(key.vehicleId)!!.number)
        useSpare()
        heard(borrower, "この合鍵は無効になっています。")
    }

    @Test
    fun `合鍵は上限まで作れて、使える数が車の状態に出る`() {
        lend()
        lend(hours = 24)
        harness.spares.create(owner, key, null)
        heard(owner, "有効な合鍵は 1 台につき 2 本までです。")
        harness.workshop.status(owner, key)
        heard(owner, "合鍵  有効 2 本")

        press(owner, "すべて無効にする")
        harness.until("すべて無効") { listed().none { it.enabled } }
        harness.workshop.status(owner, key)
        heard(owner, "合鍵  なし")
        lend()
        assertEquals(3, listed().single { it.enabled }.number)
    }

    @Test
    fun `一覧のボタンは、鍵を手放した後では効かない`() {
        lend()
        val buttons = buttons(owner)
        owner.inventory.clear()
        click(owner, buttons.getValue("無効にする"))
        heard(owner, "マスターキーが必要です。")
        assertTrue(listed().single().enabled)
    }

    /** [player] が合鍵の一覧を開き、[label] のボタンを押す。 */
    private fun press(player: TestPlayer, label: String) = click(player, buttons(player).getValue(label))

    /** 合鍵の一覧に出たボタン。書かれている文から引く。 */
    private fun buttons(player: TestPlayer): Map<String, Component> {
        harness.messages(player)
        harness.spares.list(player, key)
        val lines = ArrayList<Component>()
        harness.until("一覧") {
            lines += generateSequence { player.nextComponentMessage() }
            lines.isNotEmpty()
        }
        fun flat(component: Component): List<Component> = listOf(component) + component.children().flatMap(::flat)
        return lines.flatMap(::flat).filter { it.clickEvent() != null }
            .associateBy { PlainTextComponentSerializer.plainText().serialize(it).trim('[', ']') }
    }

    private fun click(player: Player, button: Component) = FakeClickCallbacks.click(player, button.clickEvent()!!)
}

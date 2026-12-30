package red.man10.man10vehicle.garage

import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import red.man10.man10vehicle.FakeServer
import red.man10.man10vehicle.PluginHarness
import red.man10.man10vehicle.TestPlayer
import red.man10.man10vehicle.storage.SpareKey
import java.time.Instant
import java.util.UUID

/** 合鍵のアイテム。 */
@ExtendWith(FakeServer::class)
class SpareItemTest {

    private val harness = PluginHarness()
    private val player = TestPlayer()
    private val key = harness.deliver(player)

    private fun spare(expiresAt: Instant? = null) =
        SpareKey(UUID.randomUUID(), key.vehicleId, number = 3, enabled = true, expiresAt, player.uniqueId, lastUsedBy = null)

    private fun item(spare: SpareKey, keys: VehicleKeys = harness.keys): ItemStack =
        keys.createSpare(harness.repository.find(key.vehicleId)!!, "テスト車", spare, "tester")

    @Test
    fun `合鍵は鍵とみなされず、鍵は合鍵とみなされない`() {
        val spare = spare()
        assertEquals(SpareData(key.vehicleId, spare.id), harness.keys.readSpare(item(spare)))
        assertNull(harness.keys.read(item(spare)))
        assertNull(harness.keys.readSpare(harness.keyItem(player, key)))

        player.inventory.clear()
        player.inventory.addItem(item(spare))
        assertFalse(harness.keys.holds(player, key))
    }

    @Test
    fun `合鍵のない版が鍵を見分ける名前では、何も書き込まない`() {
        val data = item(spare()).itemMeta.persistentDataContainer
        for (name in listOf("vehicle_id", "key_version")) assertFalse(NamespacedKey(harness.plugin, name) in data.keys) { name }
    }

    @Test
    fun `名前と説明文で、合鍵だと分かる`() {
        fun textOf(item: ItemStack) = (listOf(item.itemMeta.displayName()!!) + item.itemMeta.lore()!!).map(PlainTextComponentSerializer.plainText()::serialize)
        val forever = textOf(item(spare()))
        assertTrue(forever.first().startsWith("合鍵 No.3: "))
        assertTrue("期限なし" in forever)
        assertTrue(textOf(item(spare(Instant.now().plusSeconds(3600)))).any { it.endsWith(" まで") })
    }

    @Test
    fun `鍵のアイテムの設定を変えると、合鍵も合鍵の番号で置き換わる`() {
        player.inventory.clear()
        val spare = spare()
        player.inventory.addItem(item(spare))
        val changed = VehicleKeys(harness.plugin) { KeySpec(Material.PAPER, customModelData = 5, spareModelData = 6) }
        changed.renew(player)
        val renewed = player.inventory.contents.single { it != null }!!
        assertEquals(Material.PAPER, renewed.type)
        assertEquals(listOf(6f), renewed.itemMeta.customModelDataComponent.floats)
        assertEquals(spare.id, changed.readSpare(renewed)?.spareId)
    }
}

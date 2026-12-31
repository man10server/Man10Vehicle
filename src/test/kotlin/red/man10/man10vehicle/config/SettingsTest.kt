package red.man10.man10vehicle.config

import org.bukkit.Material
import org.bukkit.configuration.file.YamlConfiguration
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import red.man10.man10vehicle.FakeServer
import red.man10.man10vehicle.TestModels
import red.man10.man10vehicle.TestModels.yaml
import red.man10.man10vehicle.garage.KeySpec
import red.man10.man10vehicle.model.VehicleModel
import red.man10.man10vehicle.payment.Cost
import red.man10.man10vehicle.upgrade.Tuning
import red.man10.man10vehicle.upgrade.Upgrade

@ExtendWith(FakeServer::class)
class SettingsTest {

    private val bundled = resource("/config.yml")

    private fun resource(path: String): String = checkNotNull(javaClass.getResource(path)) { path }.readText()

    /** 同梱の config.yml を既定の値として、[config] を読む。サーバーで読むときと同じ組み合わせ。 */
    private fun parse(config: String, vehicles: Map<String, String> = emptyMap()): Settings =
        Settings.parse(yaml(config).apply { setDefaults(yaml(bundled)) }, vehicles.mapValues { (id, text) -> VehicleModel.parse(id, yaml(text), id) })

    private fun errorOf(config: String): String = assertThrows<IllegalArgumentException> { parse(config) }.message!!

    @Test
    fun `同梱の設定と車種をそのまま読める`() {
        val settings = parse(bundled, mapOf("tofu" to resource("/vehicles/tofu.yml")))
        val tofu = settings.model("tofu")!!
        assertEquals("トフ", tofu.displayName)
        assertEquals(Cost(0.0, 16), tofu.price)
        assertEquals(2, tofu.seats.size)
        assertEquals(Material.GOLDEN_HOE, settings.key.material)
        assertEquals(3, settings.upgrade(Upgrade.SPEED).maxLevel)
        assertEquals(1, settings.upgrade(Upgrade.KEY_GLINT).maxLevel)
    }

    @Test
    fun `0_1_14 の設定と車種を、書き直さずに読める`() {
        val old = parse(resource("/v0.1.14/config.yml"), mapOf("tofu" to resource("/v0.1.14/vehicles/tofu.yml")))
        val tofu = old.model("tofu")!!
        // 後から増えた項目は、書いていなければ働かない。
        assertTrue(tofu.seats.all { it.neck == null })
        assertEquals(0.0, tofu.lean)
        assertFalse(tofu.steering!!.glass)
    }

    @Test
    fun `古い config_yml にない項目は、決めておいた値になる`() {
        val settings = Settings.parse(
            YamlConfiguration().apply {
                loadFromString(bundled)
                for (key in listOf("mysql.enabled", "upgrades.downgrade_rate", "steering_ticks", "turn_view", "key", "crash.sink_depth", "repair.scrap_rate", "circuit_worlds", "circuit_speed")) set(key, null)
            },
            emptyMap(),
        )
        assertTrue(settings.mysql.enabled)
        assertEquals(KeySpec(Material.GOLDEN_HOE, 38, spareModelData = 38), settings.key)
        assertEquals(5, settings.spareLimit)
        assertEquals(1.0, settings.sinkDepth)
        assertEquals(CircuitSpec(emptyList(), 4.0), settings.circuit)
        assertEquals(Cost(0.0, 2), settings.scrapCost(TestModels.model()))
    }

    @Test
    fun `書き間違いは、項目の場所を示して断る`() {
        assertTrue(errorOf("idle_seconds: 0").startsWith("idle_seconds"))
        assertTrue(errorOf("key: { material: STONE }").startsWith("key.material"))
        assertTrue(errorOf("key: { material: NO_SUCH_ITEM }").contains("NO_SUCH_ITEM"))
        assertTrue(errorOf("key: { spare_custom_model_data: -1 }").startsWith("key.spare_custom_model_data"))
        assertTrue(errorOf("key: { spare_limit: -1 }").startsWith("key.spare_limit"))
        assertTrue(errorOf("paint: { cost: { gold: 1 } }").startsWith("paint.cost"))
        assertTrue(errorOf("upgrades: { speed: { effects: [1.0, 1.1], costs: [] } }").startsWith("upgrades.speed.costs"))
        assertTrue(errorOf("upgrades: { toughness: { effects: [0.0, 1.5] } }").startsWith("upgrades.toughness.effects"))
        assertTrue(errorOf("circuit_speed: 0.5").startsWith("circuit_speed"))
        assertTrue(errorOf("circuit_speed: 40").startsWith("circuit_speed"))
    }

    @Test
    fun `合鍵の番号を書いていなければ、鍵と同じ番号になる`() {
        assertEquals(12, parse("key: { custom_model_data: 12 }").key.spareModelData)
        assertEquals(7, parse("key: { custom_model_data: 12, spare_custom_model_data: 7 }").key.spareModelData)
    }

    @Test
    fun `チケットで決めた費用に、同梱の設定のお金が足されない`() {
        assertEquals(Cost(0.0, 1), parse("paint: { cost: { ticket: 1 } }").paintCost(TestModels.model()))
    }

    @Test
    fun `強化と下げる費用は、車種の倍率と割合を掛けた額になる`() {
        val settings = parse(bundled)
        val model = TestModels.model("price_multiplier: 2.0")
        assertEquals(Cost(200_000.0, 0), settings.upgradeCost(model, Upgrade.SPEED, level = 0))
        assertEquals(Cost(2_000_000.0, 0), settings.upgradeCost(model, Upgrade.SPEED, level = 2))
        // レベル 1 から下げる費用は、レベル 1 に上げた費用の 1 割。
        assertEquals(Cost(20_000.0, 0), settings.downgradeCost(model, Upgrade.SPEED, level = 1))
    }

    @Test
    fun `修理の費用は、廃車かどうかで変わる`() {
        val settings = parse(bundled)
        val model = TestModels.model()
        assertEquals(Cost(10_000.0, 0), settings.repairCost(model, damage = 9))
        assertEquals(Cost(0.0, 2), settings.repairCost(model, damage = 10))
        assertEquals(Cost(5.0, 0), settings.repairCost(TestModels.model("scrap_repair: { money: 5 }"), damage = 10))
    }

    @Test
    fun `性能には、強化の効果が掛かる`() {
        val settings = parse(bundled)
        val model = TestModels.model()
        val tuned = settings.performance(model, Tuning.STOCK.with(Upgrade.SPEED, 3))
        assertEquals(model.performance.maxSpeed * 1.5, tuned.maxSpeed, 1e-9)
        assertEquals(model.performance.braking, tuned.braking, 1e-9)
        assertEquals(model.performance, settings.performance(model, Tuning.STOCK))
    }

    @Test
    fun `強化の効果を車種で決めると、書いた強化だけが変わり、費用は変わらない`() {
        val settings = parse(bundled)
        val common = TestModels.model()
        val own = TestModels.model("upgrade_effects: { acceleration: [1.0, 1.2, 1.4, 1.6], braking: [1, 1.2, 1.5, 2] }")
        val tuning = Tuning.STOCK.with(Upgrade.SPEED, 3).with(Upgrade.ACCELERATION, 3).with(Upgrade.BRAKING, 2)
        val stock = own.performance
        val tuned = settings.performance(own, tuning)
        assertEquals(stock.acceleration * 1.6, tuned.acceleration, 1e-9)
        assertEquals(stock.braking * 1.5, tuned.braking, 1e-9)
        assertEquals(stock.maxSpeed * 1.5, tuned.maxSpeed, 1e-9)
        assertEquals(stock, settings.performance(own, Tuning.STOCK))
        assertEquals(stock.acceleration * 2.0, settings.performance(common, tuning).acceleration, 1e-9)
        assertEquals(settings.upgradeCost(common, Upgrade.BRAKING, level = 1), settings.upgradeCost(own, Upgrade.BRAKING, level = 1))
        // 設定のレベルを減らすと、車のレベルのほうが高いことがある。最高レベルの効果になる。
        assertEquals(1.6, settings.effect(own, Upgrade.ACCELERATION, level = 9), 1e-9)
    }

    @Test
    fun `曲がりやすさを強化すると、ふくらむ分だけが小さくなり、最小回転半径は変わらない`() {
        val settings = parse(bundled)
        val model = TestModels.model()
        val top = model.performance.maxSpeed
        // 最小回転半径は 5 m。最高速度での半径は、書いていないのでその 2.5 倍。
        assertEquals(12.5, model.performance.turningRadiusAt(top), 1e-9)

        val handling = settings.performance(model, Tuning.STOCK.with(Upgrade.HANDLING, 3))
        assertEquals(5.0, handling.turningRadius, 1e-9)
        assertEquals(5 + 7.5 / 3, handling.turningRadiusAt(top), 1e-9)

        // 最高速度を強化しても、同じ速さでの曲がり方は変わらない。もっと速く走れば、その分ふくらむ。
        val speed = settings.performance(model, Tuning.STOCK.with(Upgrade.SPEED, 3))
        assertEquals(12.5, speed.turningRadiusAt(top), 1e-9)
        assertEquals(5 + 7.5 * 1.5 * 1.5, speed.turningRadiusAt(speed.maxSpeed), 1e-9)
    }
}

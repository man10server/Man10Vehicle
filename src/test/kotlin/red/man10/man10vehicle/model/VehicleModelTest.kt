package red.man10.man10vehicle.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import red.man10.man10vehicle.FakeServer
import red.man10.man10vehicle.TestModels
import red.man10.man10vehicle.TestModels.yaml
import red.man10.man10vehicle.payment.Cost

@ExtendWith(FakeServer::class)
class VehicleModelTest {

    private fun errorOf(yaml: String, id: String = "test"): String =
        assertThrows<IllegalArgumentException> { VehicleModel.parse(id, yaml(yaml), id) }.message!!

    @Test
    fun `書かなくてよい項目は、決めておいた値になる`() {
        val model = TestModels.model()
        assertTrue(model.forSale)
        assertEquals(1.0, model.priceMultiplier)
        assertNull(model.wheels)
        assertNull(model.steering)
        assertNull(model.paintCost)
        assertTrue(model.upgradeEffects.isEmpty())
        assertEquals(0.0, model.lean)
        assertEquals(0.0, model.wheelie)
    }

    /** 最高速度で曲がったときの回転半径を [radius] と書いた車種。最小回転半径は 5。 */
    private fun widening(radius: String): String = TestModels.YAML.replace("turning_radius: 5", "turning_radius: 5\n  turning_radius_at_max_speed: $radius")

    @Test
    fun `最高速度で曲がったときの回転半径を、車種ごとに書ける`() {
        val performance = VehicleModel.parse("test", TestModels.yaml(widening("8")), "test").performance
        assertEquals(5.0, performance.turningRadius)
        assertEquals(8.0, performance.turningRadiusAt(performance.maxSpeed), 1e-9)
    }

    @Test
    fun `書き間違いは、項目の場所を示して断る`() {
        assertTrue(errorOf(TestModels.YAML, id = "GT-R").startsWith("GT-R"))
        assertTrue(errorOf(TestModels.YAML.replace("durability: 10", "durability: 0")).startsWith("test.durability"))
        assertTrue(errorOf(TestModels.YAML.replace("scale: 1.0", "scale: big")).startsWith("test.scale"))
        assertTrue(errorOf(TestModels.YAML.replace("custom_model_data: 5", "custom_model_data: 0")).startsWith("test.custom_model_data"))
        assertTrue(errorOf(TestModels.YAML.replace("right: 0.4, ", "")).startsWith("test.seats[0].right"))
        assertTrue(errorOf(widening("4.9")).startsWith("test.performance.turning_radius_at_max_speed"))
        assertTrue(errorOf(widening("wide")).startsWith("test.performance.turning_radius_at_max_speed"))
        assertTrue(errorOf(TestModels.YAML.replace("price: { ticket: 16 }", "")).startsWith("test.price"))
        assertTrue(errorOf(TestModels.YAML + "\ncolors: [{ name: 色, default: red }]").startsWith("test.colors[0].default"))
        fun effects(yaml: String) = errorOf("${TestModels.YAML}\nupgrade_effects: $yaml")
        assertTrue(effects("2.0").startsWith("test.upgrade_effects "))
        assertTrue(effects("{ toughness: [0.0, 0.5, 0.6, 0.7] }").startsWith("test.upgrade_effects.toughness "))
        assertTrue(effects("{ speed: [1.0, 0, 1.2, 1.5] }").startsWith("test.upgrade_effects.speed "))
        assertTrue(effects("{ speed: [1.0, fast, 1.2, 1.5] }").startsWith("test.upgrade_effects.speed "))
    }

    @Test
    fun `傾くのは、タイヤが真ん中に並ぶ車種だけ`() {
        val bike = "lean: 40\n${TestModels.BIKE_WHEELS}"
        assertEquals(40.0, TestModels.model(bike).lean)
        assertTrue(errorOf(TestModels.YAML + "\n" + bike.replaceFirst("right: 0,", "right: 0.5,")).startsWith("test.lean"))
        assertTrue(errorOf(TestModels.YAML + "\nlean: 40").startsWith("test.lean"))
    }

    @Test
    fun `ウィリーできるのは、角度を書いた、タイヤが真ん中に並ぶ車種だけ`() {
        assertEquals(35.0, TestModels.model("wheelie: 35\n${TestModels.BIKE_WHEELS}").wheelie)
        assertEquals(0.0, TestModels.model(TestModels.BIKE_WHEELS).wheelie)
        assertTrue(errorOf(TestModels.YAML + "\nwheelie: 35").startsWith("test.wheelie"))
        assertTrue(errorOf(TestModels.YAML + "\nwheelie: 61\n${TestModels.BIKE_WHEELS}").startsWith("test.wheelie"))
        assertTrue(errorOf(TestModels.YAML + "\nwheelie: high\n${TestModels.BIKE_WHEELS}").startsWith("test.wheelie"))
    }

    @Test
    fun `選んでいないパーツと、なくなった選択肢は、最初の選択肢になる`() {
        val model = TestModels.model("options: [{ name: 羽, choices: [{ id: none, name: なし }, { id: big, name: 大, cost: { money: 5 } }] }]")
        assertEquals("none", model.choiceOf(Appearance.STOCK, 0).id)
        assertEquals("big", model.choiceOf(Appearance.STOCK.withChoice(0, "big"), 0).id)
        assertEquals("none", model.choiceOf(Appearance.STOCK.withChoice(0, "gone"), 0).id)
        assertEquals(Cost(5.0, 0), model.options[0].choices[1].cost)
    }
}

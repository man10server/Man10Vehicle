package red.man10.man10vehicle.upgrade

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import red.man10.man10vehicle.payment.Cost

class UpgradeTest {

    private val spec = UpgradeSpec(listOf(1.0, 1.2, 1.5), listOf(Cost(100.0, 0), Cost(200.0, 0)))

    @Test
    fun `費用は、いまのレベルから次へ上げる額`() {
        assertEquals(2, spec.maxLevel)
        assertEquals(Cost(100.0, 0), spec.costAfter(0))
        assertEquals(Cost(200.0, 0), spec.costAfter(1))
    }

    @Test
    fun `設定で最高レベルを下げた後の車は、最高レベルの効果になる`() {
        assertEquals(1.5, spec.effect(3))
    }

    @Test
    fun `強化は 1 つずつ別に数える`() {
        val tuning = Tuning.STOCK.with(Upgrade.SPEED, 2).with(Upgrade.BRAKING, 1)
        assertEquals(2, tuning.level(Upgrade.SPEED))
        assertEquals(1, tuning.level(Upgrade.BRAKING))
        assertEquals(0, tuning.level(Upgrade.TOUGHNESS))
        assertEquals(0, Tuning.STOCK.level(Upgrade.SPEED))
    }

    @Test
    fun `設定と DB で使う名前は変わらない`() {
        assertEquals(listOf("speed", "acceleration", "handling", "braking", "toughness", "key_glint"), Upgrade.entries.map { it.key })
    }
}

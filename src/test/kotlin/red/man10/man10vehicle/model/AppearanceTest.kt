package red.man10.man10vehicle.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class AppearanceTest {

    private fun Appearance.saved(): Appearance = Appearance.decode(encodedColors, encodedChoices)

    @Test
    fun `保存した見た目は、同じ見た目に読み戻せる`() {
        val saved = Appearance.STOCK.withColor(2, 0x00000F).withColor(0, 0xFFFFFF).withChoice(1, "big").saved()
        assertEquals(0xFFFFFF, saved.color(0))
        assertNull(saved.color(1))
        assertEquals(0x00000F, saved.color(2))
        assertNull(saved.choice(0))
        assertEquals("big", saved.choice(1))
    }

    @Test
    fun `買ったままの車は、空の文字列になる`() {
        assertEquals("", Appearance.STOCK.encodedColors)
        assertEquals("", Appearance.STOCK.encodedChoices)
        assertNull(Appearance.decode("", "").color(0))
        assertNull(Appearance.decode("", "").choice(0))
    }

    @Test
    fun `DB の書き方は変わらない`() {
        val appearance = Appearance.STOCK.withColor(1, 0x0F5A2D).withChoice(1, "air")
        assertEquals(",0F5A2D", appearance.encodedColors)
        assertEquals(",air", appearance.encodedChoices)
    }

    @Test
    fun `読めない色だけが、手を加えていないものになる`() {
        val appearance = Appearance.decode("zzz,FF0000", "")
        assertNull(appearance.color(0))
        assertEquals(0xFF0000, appearance.color(1))
    }

    @Test
    fun `1 か所を変えても、ほかは変わらない`() {
        val before = Appearance.STOCK.withColor(0, 1).withColor(1, 2).withChoice(0, "a")
        val after = before.withColor(0, 3)
        assertEquals(listOf(3, 2, "a"), listOf(after.color(0), after.color(1), after.choice(0)))
        assertEquals(1, before.color(0))
    }
}

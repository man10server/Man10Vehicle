package red.man10.man10vehicle.payment

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class CostTest {

    @Test
    fun `お金とチケットは、片方だけでも両方でも書ける`() {
        assertEquals(Cost(1000.0, 0), Cost.parse(mapOf("money" to 1000), "price"))
        assertEquals(Cost(0.0, 2), Cost.parse(mapOf("ticket" to 2), "price"))
        assertEquals(Cost(1000.0, 2), Cost.parse(mapOf("money" to 1000, "ticket" to 2), "price"))
    }

    @Test
    fun `0 と書けば無料`() {
        assertTrue(Cost.parse(mapOf("money" to 0), "price").isFree)
        assertFalse(Cost.parse(mapOf("ticket" to 1), "price").isFree)
    }

    @Test
    fun `小数で書いた費用は切り上げる`() {
        assertEquals(Cost(11.0, 2), Cost.parse(mapOf("money" to 10.1, "ticket" to 1.5), "price"))
    }

    @Test
    fun `知らない項目と負の数は、場所を示して断る`() {
        assertTrue(assertThrows<IllegalArgumentException> { Cost.parse(mapOf("tickets" to 2), "vip.price") }.message!!.startsWith("vip.price"))
        assertTrue(assertThrows<IllegalArgumentException> { Cost.parse(mapOf("money" to -1), "vip.price") }.message!!.startsWith("vip.price.money"))
        assertTrue(assertThrows<IllegalArgumentException> { Cost.parse(mapOf("ticket" to -1), "vip.price") }.message!!.startsWith("vip.price.ticket"))
    }

    @Test
    fun `数でないものは、無料とは読まずに、場所を示して断る`() {
        for (value in listOf("1000", "10万", "", true, null, Double.NaN, Double.POSITIVE_INFINITY)) {
            assertTrue(assertThrows<IllegalArgumentException> { Cost.parse(mapOf("money" to value), "vip.price") }.message!!.startsWith("vip.price.money には数を"))
        }
        assertTrue(assertThrows<IllegalArgumentException> { Cost.parse(mapOf("money" to 1, "ticket" to "3"), "vip.price") }.message!!.startsWith("vip.price.ticket には数を"))
    }

    @Test
    fun `倍にして端数が出たら切り上げる`() {
        // トフの廃車の修理。16 枚の 1 割は 1.6 枚で、2 枚になる。
        assertEquals(Cost(0.0, 2), Cost(0.0, 16) * 0.1)
        assertEquals(Cost(151.0, 0), Cost(100.0, 0) * 1.505)
        assertTrue((Cost(100.0, 3) * 0.0).isFree)
    }

    @Test
    fun `ちょうどの倍率では、小数の誤差で切り上がらない`() {
        for ((money, expected) in listOf(50.0 to 55.0, 100.0 to 110.0, 3000.0 to 3300.0, 50000.0 to 55000.0, 100000.0 to 110000.0)) {
            assertEquals(Cost(expected, 0), Cost(money, 0) * 1.1)
        }
        assertEquals(Cost(0.0, 11), Cost(0.0, 10) * 1.1)
    }

    @Test
    fun `足すと、お金とチケットが別々に足される`() {
        assertEquals(Cost(300.0, 3), Cost(100.0, 3) + Cost(200.0, 0))
    }
}

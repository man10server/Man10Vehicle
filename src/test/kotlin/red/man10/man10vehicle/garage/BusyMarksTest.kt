package red.man10.man10vehicle.garage

import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.util.UUID

class BusyMarksTest {

    private val marks = BusyMarks()
    private val id = UUID.randomUUID()

    @Test
    fun `結果を受け取り終えるまで、同じ ID の処理だけを断る`() {
        val then = marks.begin(id)!!.during<Unit> { assertNull(marks.begin(id)) }
        assertNull(marks.begin(id))
        assertNotNull(marks.begin(UUID.randomUUID()))
        then(Unit)
        assertNotNull(marks.begin(id))
    }

    @Test
    fun `続けて待つ処理があれば、それが終わるまで残る`() {
        val mark = marks.begin(id)!!
        lateinit var second: (Unit) -> Unit
        mark.during<Unit> { second = mark.during { } }(Unit)
        assertNull(marks.begin(id))
        second(Unit)
        assertNotNull(marks.begin(id))
    }

    @Test
    fun `例外が出たら、続けて待つ処理を包んだ後でも外れる`() {
        val mark = marks.begin(id)!!
        lateinit var second: (Unit) -> Unit
        val first = mark.during<Unit> {
            second = mark.during { }
            error("テスト")
        }
        assertThrows(IllegalStateException::class.java) { first(Unit) }
        // 残っていた処理が後で終わっても、次の処理の印は外さない。
        assertNotNull(marks.begin(id))
        second(Unit)
        assertNull(marks.begin(id))
    }
}

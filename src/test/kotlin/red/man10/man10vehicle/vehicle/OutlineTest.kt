package red.man10.man10vehicle.vehicle

import org.bukkit.World
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import red.man10.man10vehicle.FakeServer
import red.man10.man10vehicle.FakeServer.Companion.server
import red.man10.man10vehicle.TestModels

@ExtendWith(FakeServer::class)
class OutlineTest {

    private val world: World = server.addSimpleWorld("world")

    // 幅 2、長さ 4、高さ 1.5。
    private val model = TestModels.model()

    private fun at(x: Double, z: Double, heading: Float = 0f, y: Double = 64.0, world: World = this.world) = Outline(world, x, z, heading, model, y)

    private fun check(expected: Boolean, a: Outline, b: Outline) {
        assertEquals(expected, a.overlaps(b))
        assertEquals(expected, b.overlaps(a))
    }

    @Test
    fun `横は幅、前後は長さの分だけ離れれば、重ならない`() {
        check(true, at(0.0, 0.0), at(1.9, 0.0))
        check(false, at(0.0, 0.0), at(2.1, 0.0))
        check(true, at(0.0, 0.0), at(0.0, 3.9))
        check(false, at(0.0, 0.0), at(0.0, 4.1))
    }

    @Test
    fun `触れているだけなら、重ならない`() {
        check(false, at(0.0, 0.0), at(2.0, 0.0))
        check(false, at(0.0, 0.0), at(0.0, 0.0, y = 65.5))
    }

    @Test
    fun `横を向いた車とは、向きに合わせて判定する`() {
        // 縦の車の半分の幅 1 と、横を向いた車の半分の長さ 2 で、3 まで届く。
        check(true, at(0.0, 0.0), at(2.9, 0.0, heading = 90f))
        check(false, at(0.0, 0.0), at(3.1, 0.0, heading = 90f))
    }

    @Test
    fun `斜めの車どうしは、角の円が重なっていても、隙間があれば重ならない`() {
        val a = at(0.0, 0.0, heading = 45f)
        // 前が (-1, 1) を向くので、横は (1, 1) の向き。
        check(false, a, at(1.5, 1.5, heading = 45f))
        check(true, a, at(1.3, 1.3, heading = 45f))
    }

    @Test
    fun `上下に離れた車と、ほかのワールドの車とは重ならない`() {
        check(true, at(0.0, 0.0), at(0.0, 0.0, y = 65.4))
        check(false, at(0.0, 0.0), at(0.0, 0.0, y = 66.0))
        check(false, at(0.0, 0.0), at(0.0, 0.0, world = server.addSimpleWorld("other")))
    }
}

package red.man10.man10vehicle.vehicle

import org.bukkit.World
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import red.man10.man10vehicle.FakeServer
import red.man10.man10vehicle.FakeServer.Companion.server
import red.man10.man10vehicle.TestModels
import red.man10.man10vehicle.vehicle.AreaBorder.Pose

@ExtendWith(FakeServer::class)
class AreaBorderTest {

    private val world: World = server.addSimpleWorld("world")

    // 幅 2、長さ 4。z が 10 以上のブロックには入れない。
    private val border = AreaBorder(TestModels.model()) { _, _, _, z -> z < 10 }

    private fun at(z: Double, heading: Float = 0f) = Pose(0.5, 64.0, z, heading)

    @Test
    fun `前の端が境界を越える動きで止める`() {
        // heading 0 の前は z の増える向きで、前の端は中心から 2 先。
        assertFalse(border.crosses(world, at(7.5), at(7.9)))
        assertTrue(border.crosses(world, at(7.9), at(8.1)))
    }

    @Test
    fun `横を向いていれば、幅の分まで近づける`() {
        assertFalse(border.crosses(world, at(8.5, 90f), at(8.9, 90f)))
        assertTrue(border.crosses(world, at(8.9, 90f), at(9.1, 90f)))
    }

    @Test
    fun `向きを変えて端が入るのも止める`() {
        assertTrue(border.crosses(world, at(8.5, 90f), at(8.5, 0f)))
    }

    @Test
    fun `はじめから入れない場所にいる車は、どこへでも動ける`() {
        assertFalse(border.crosses(world, at(20.0), at(19.0)))
        assertFalse(border.crosses(world, at(20.0), at(21.0)))
        // 出ていく途中で、後ろの端だけが中に残っていても動ける。
        assertFalse(border.crosses(world, at(11.5, 180f), at(11.0, 180f)))
    }

    @Test
    fun `少しでもかかっていれば、触れている`() {
        assertFalse(border.touches(world, at(7.9)))
        assertTrue(border.touches(world, at(8.1)))
    }

    @Test
    fun `地面ちょうどの高さは、誤差があっても地面の上のブロックとみなす`() {
        val floor = AreaBorder(TestModels.model()) { _, _, y, _ -> y == 64 }
        assertFalse(floor.touches(world, Pose(0.5, 64.0, 0.5, 0f)))
        assertFalse(floor.touches(world, Pose(0.5, 63.99999, 0.5, 0f)))
        assertTrue(floor.touches(world, Pose(0.5, 63.5, 0.5, 0f)))
    }
}

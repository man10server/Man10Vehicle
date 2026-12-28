package red.man10.man10vehicle

import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.Entity
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import org.bukkit.event.entity.CreatureSpawnEvent
import org.bukkit.util.BoundingBox
import org.bukkit.util.VoxelShape
import org.mockbukkit.mockbukkit.block.BlockMock
import org.mockbukkit.mockbukkit.entity.EntityMock
import org.mockbukkit.mockbukkit.entity.ItemDisplayMock
import org.mockbukkit.mockbukkit.world.Coordinate
import org.mockbukkit.mockbukkit.world.WorldMock
import java.util.UUID
import java.util.function.Consumer

/** 地面が [GROUND] まで平らな石のワールド。MockBukkit のブロックには当たり判定の形がないので、車が乗れるように立方体の形を付ける。 */
class FlatWorld(name: String) : WorldMock() {

    private val blocks = HashMap<Coordinate, BlockMock>()

    /** 読み込まれているチャンクを調べる直前と、エンティティを出す直前に呼ぶ。例外を投げて失敗させられる。 */
    var beforeChunkCheck: () -> Unit = {}
    var beforeSpawn: () -> Unit = {}

    init {
        setName(name)
        // 車は、読み込まれているチャンクにだけ出せる。
        for (x in -2..2) for (z in -2..2) loadChunk(x, z)
    }

    override fun isChunkLoaded(x: Int, z: Int): Boolean {
        beforeChunkCheck()
        return super.isChunkLoaded(x, z)
    }

    override fun getBlockAt(coordinate: Coordinate): BlockMock = blocks.getOrPut(coordinate) {
        CubeBlock(if (coordinate.y < GROUND) Material.STONE else Material.AIR, Location(this, coordinate.x.toDouble(), coordinate.y.toDouble(), coordinate.z.toDouble()))
    }

    override fun <T : Entity> spawn(
        location: Location?,
        type: Class<T>?,
        prepare: Consumer<in T>?,
        reason: CreatureSpawnEvent.SpawnReason,
        randomizeData: Boolean,
        callSpawnEvent: Boolean,
    ): T {
        beforeSpawn()
        if (type != ItemDisplay::class.java) return super.spawn(location, type, prepare, reason, randomizeData, callSpawnEvent)
        val display = UnseenDisplay()
        display.setLocation(checkNotNull(location))
        val spawned = checkNotNull(type.cast(display))
        prepare?.accept(spawned)
        FakeServer.server.registerEntity(display)
        return spawned
    }

    /** だれからも見えていない表示エンティティ。MockBukkit のものは、見ている人を尋ねると例外になる。 */
    private class UnseenDisplay : ItemDisplayMock(FakeServer.server, UUID.randomUUID()) {
        override fun getTrackedBy(): Set<Player> = emptySet()
    }

    private class CubeBlock(material: Material, location: Location) : BlockMock(material, location) {
        override fun isPassable(): Boolean = isEmpty

        override fun getCollisionShape(): VoxelShape = CubeShape(if (isEmpty) emptyList() else listOf(BoundingBox(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)))
    }

    private class CubeShape(private val boxes: List<BoundingBox>) : VoxelShape {
        override fun getBoundingBoxes(): Collection<BoundingBox> = boxes
        override fun overlaps(other: BoundingBox): Boolean = boxes.any { it.overlaps(other) }
    }

    companion object {
        /** 地面の高さ。 */
        const val GROUND = 5
    }
}

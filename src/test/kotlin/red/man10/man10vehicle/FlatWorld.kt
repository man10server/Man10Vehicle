package red.man10.man10vehicle

import io.papermc.paper.block.fluid.FluidData
import io.papermc.paper.entity.TeleportFlag
import org.bukkit.Fluid
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.Entity
import org.bukkit.entity.Interaction
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import org.bukkit.event.entity.CreatureSpawnEvent
import org.bukkit.event.player.PlayerTeleportEvent
import org.bukkit.util.BoundingBox
import org.bukkit.util.Transformation
import org.bukkit.util.VoxelShape
import org.joml.Quaternionf
import org.joml.Vector3f
import org.mockbukkit.mockbukkit.block.BlockMock
import org.mockbukkit.mockbukkit.entity.EntityMock
import org.mockbukkit.mockbukkit.entity.InteractionMock
import org.mockbukkit.mockbukkit.entity.ItemDisplayMock
import org.mockbukkit.mockbukkit.world.Coordinate
import org.mockbukkit.mockbukkit.world.WorldMock
import java.lang.reflect.Proxy
import java.util.UUID
import java.util.function.Consumer

/** 地面が [GROUND] まで平らな石のワールド。MockBukkit のブロックには当たり判定の形がないので、車が乗れるように立方体の形を付ける。 */
class FlatWorld(name: String) : WorldMock() {

    private val blocks = HashMap<Coordinate, BlockMock>()

    /** 読み込まれているチャンクを調べる直前と、エンティティを出す直前に呼ぶ。例外を投げて失敗させられる。 */
    var beforeChunkCheck: () -> Unit = {}
    var beforeSpawn: () -> Unit = {}

    /** 地面の上に、この深さ（ブロック）まで水を張る。 */
    var waterDepth = 0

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

    /** MockBukkit のワールドには、水や溶岩の深さがない。水源か、何もないかだけを返す。 */
    override fun getFluidData(x: Int, y: Int, z: Int): FluidData {
        val top = GROUND + waterDepth
        val wet = y in GROUND until top
        return Proxy.newProxyInstance(javaClass.classLoader, arrayOf(FluidData::class.java)) { _, method, _ ->
            when (method.name) {
                "getFluidType" -> if (wet) Fluid.WATER else Fluid.EMPTY
                "computeHeight" -> if (!wet) 0f else if (y == top - 1) 8f / 9f else 1f
                else -> throw UnsupportedOperationException(method.name)
            }
        } as FluidData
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
        val entity = when (type) {
            ItemDisplay::class.java -> UnseenDisplay()
            Interaction::class.java -> HideableInteraction()
            else -> return super.spawn(location, type, prepare, reason, randomizeData, callSpawnEvent)
        }
        entity.setLocation(checkNotNull(location))
        val spawned = checkNotNull(type.cast(entity))
        prepare?.accept(spawned)
        FakeServer.server.registerEntity(entity)
        return spawned
    }

    /**
     * だれからも見えていない表示エンティティ。MockBukkit のものは、見ている人を尋ねると例外になる。
     * また、伝えた回転が逆向きになって返り、ほかのエンティティを乗せたままでは動かせない。
     */
    private class UnseenDisplay : ItemDisplayMock(FakeServer.server, UUID.randomUUID()) {
        private var shape = Transformation(Vector3f(), Quaternionf(), Vector3f(1f), Quaternionf())

        override fun getTrackedBy(): Set<Player> = emptySet()

        override fun getTransformation(): Transformation = shape

        override fun setTransformation(transformation: Transformation) {
            shape = transformation
        }

        override fun teleport(location: Location, cause: PlayerTeleportEvent.TeleportCause, vararg flags: TeleportFlag): Boolean {
            setLocation(location)
            return true
        }
    }

    /** 決めた人にだけ見せられる当たり判定。MockBukkit のものは、だれにも見せないようにすると例外になる。 */
    private class HideableInteraction : InteractionMock(FakeServer.server, UUID.randomUUID()) {
        private var visible = true

        override fun isVisibleByDefault(): Boolean = visible

        override fun setVisibleByDefault(visible: Boolean) {
            this.visible = visible
        }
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

package red.man10.man10vehicle.selection

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Color
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.Particle
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin
import java.util.UUID

/** A seat marked on a build: the block sat on and the world height of the surface that was clicked. */
class SeatMark(val block: Block, val y: Double)

/**
 * Tracks the seats each player marks on their build by clicking with the seat tool.
 * Marks keep the order they were made in, and the first one is the driver's seat.
 */
class SeatManager(private val plugin: Plugin, private val maxSeats: Int) : Listener {

    private val toolKey = NamespacedKey(plugin, "seat_tool")
    private val marks = HashMap<UUID, MutableList<SeatMark>>()

    init {
        plugin.server.scheduler.runTaskTimer(plugin, Runnable { showMarks() }, SHOW_INTERVAL, SHOW_INTERVAL)
    }

    fun createTool(): ItemStack {
        val tool = ItemStack(Material.SADDLE)
        tool.editMeta { meta ->
            meta.displayName(Component.text("座席ツール", NamedTextColor.GOLD))
            meta.lore(
                listOf(
                    Component.text("右クリック: 座らせたい面を座席にする", NamedTextColor.GRAY),
                    Component.text("左クリック: そのブロックの座席を取り消す", NamedTextColor.GRAY),
                    Component.text("最初に指定した座席が運転席", NamedTextColor.GRAY),
                ),
            )
            meta.persistentDataContainer.set(toolKey, PersistentDataType.BYTE, 1)
        }
        return tool
    }

    fun marksOf(player: Player): List<SeatMark> = marks[player.uniqueId].orEmpty()

    /** Forgets every seat [player] marked and returns how many there were. */
    fun clear(player: Player): Int = marks.remove(player.uniqueId)?.size ?: 0

    @EventHandler
    fun onInteract(event: PlayerInteractEvent) {
        if (event.hand != EquipmentSlot.HAND) return
        val item = event.item ?: return
        if (!isTool(item)) return
        val block = event.clickedBlock ?: return
        when (event.action) {
            Action.RIGHT_CLICK_BLOCK -> mark(event.player, block, event.blockFace, event.interactionPoint)
            Action.LEFT_CLICK_BLOCK -> unmark(event.player, block)
            else -> return
        }
        event.isCancelled = true
    }

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        marks.remove(event.player.uniqueId)
    }

    private fun mark(player: Player, block: Block, face: BlockFace, point: Location?) {
        // Only a click on a top face tells how high the player is meant to sit.
        if (face != BlockFace.UP || point == null) {
            player.sendMessage(Component.text("座らせたい面を上からクリックしてください。", NamedTextColor.RED))
            return
        }
        val own = marks.getOrPut(player.uniqueId) { ArrayList() }
        val mark = SeatMark(block, point.y)
        var index = own.indexOfFirst { it.block == block }
        if (index >= 0) {
            own[index] = mark
        } else {
            if (own.size >= maxSeats) {
                player.sendMessage(
                    Component.text(
                        "座席は $maxSeats 席までです。左クリックで取り消すか、/vehicle seat clear ですべて消せます。",
                        NamedTextColor.RED,
                    ),
                )
                return
            }
            own += mark
            index = own.lastIndex
        }
        val name = if (index == 0) "運転席" else " ${index + 1} 番目の座席"
        player.sendMessage(
            Component.text("(${block.x}, ${block.y}, ${block.z}) を${name}に設定しました。", NamedTextColor.GREEN),
        )
    }

    private fun unmark(player: Player, block: Block) {
        val own = marks[player.uniqueId]
        if (own == null || !own.removeIf { it.block == block }) {
            player.sendMessage(Component.text("そのブロックに座席はありません。", NamedTextColor.RED))
            return
        }
        player.sendMessage(Component.text("座席を取り消しました。(残り ${own.size} 席)", NamedTextColor.GREEN))
    }

    /** Shows each player holding the seat tool where their seats are. */
    private fun showMarks() {
        for ((playerId, own) in marks) {
            val player = plugin.server.getPlayer(playerId) ?: continue
            val held = player.inventory.itemInMainHand
            if (held.isEmpty || !isTool(held)) continue
            own.forEachIndexed { index, mark ->
                if (mark.block.world != player.world) return@forEachIndexed
                player.spawnParticle(
                    Particle.DUST,
                    mark.block.x + 0.5,
                    mark.y + PARTICLE_LIFT,
                    mark.block.z + 0.5,
                    PARTICLE_COUNT,
                    PARTICLE_SPREAD,
                    0.0,
                    PARTICLE_SPREAD,
                    if (index == 0) DRIVER_DUST else PASSENGER_DUST,
                )
            }
        }
    }

    private fun isTool(item: ItemStack): Boolean = item.persistentDataContainer.has(toolKey)

    companion object {
        private const val SHOW_INTERVAL = 10L
        private const val PARTICLE_COUNT = 4
        private const val PARTICLE_SPREAD = 0.15
        private const val PARTICLE_LIFT = 0.1
        private val DRIVER_DUST = Particle.DustOptions(Color.ORANGE, 1.2f)
        private val PASSENGER_DUST = Particle.DustOptions(Color.AQUA, 1.2f)
    }
}

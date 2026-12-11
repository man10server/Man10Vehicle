package red.man10.man10vehicle.body

import org.bukkit.Color
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.BlockDisplay
import org.bukkit.entity.Display
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.plugin.Plugin
import org.bukkit.scheduler.BukkitTask
import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f
import java.util.UUID

/** Shows a body to the player building it. Each player has one preview at a time, and it expires by itself. */
class PreviewManager(private val plugin: Plugin) : Listener {

    private class Preview(val displays: List<Display>, val expiry: BukkitTask)

    private val previews = HashMap<UUID, Preview>()

    /**
     * Shows [design] where [player] stands, facing the way it was built and with every seat marked,
     * replacing their previous preview.
     */
    fun show(player: Player, design: BodyDesign, scale: Float) {
        val playerId = player.uniqueId
        clear(playerId)
        val ground = player.location
        val displays = BodySpawner.spawn(design, scale, ground, design.front) +
            design.seats.mapIndexed { index, seat ->
                markSeat(BodySpawner.seatLocation(design, seat, scale, ground, design.front), driver = index == 0)
            }
        val expiry = plugin.server.scheduler.runTaskLater(plugin, Runnable { clear(playerId) }, DURATION_SECONDS * 20L)
        previews[playerId] = Preview(displays, expiry)
    }

    fun clearAll() {
        previews.keys.toList().forEach(::clear)
    }

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        clear(event.player.uniqueId)
    }

    /**
     * A small cube resting on the seat at [at]. Its glow shows through the body, which text would not:
     * seats are usually tucked under a roof and behind their own backrest.
     */
    private fun markSeat(at: Location, driver: Boolean): Display =
        at.world.spawn(at, BlockDisplay::class.java) { cube ->
            cube.block = (if (driver) Material.GOLD_BLOCK else Material.DIAMOND_BLOCK).createBlockData()
            cube.transformation = Transformation(
                Vector3f(-MARKER_SIZE / 2f, 0f, -MARKER_SIZE / 2f),
                Quaternionf(),
                Vector3f(MARKER_SIZE),
                Quaternionf(),
            )
            cube.isGlowing = true
            cube.glowColorOverride = if (driver) Color.ORANGE else Color.AQUA
            cube.isPersistent = false
        }

    private fun clear(playerId: UUID) {
        val preview = previews.remove(playerId) ?: return
        preview.expiry.cancel()
        preview.displays.forEach { it.remove() }
    }

    companion object {
        const val DURATION_SECONDS = 60

        private const val MARKER_SIZE = 0.15f
    }
}

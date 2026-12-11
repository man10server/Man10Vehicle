package red.man10.man10vehicle.body

import org.bukkit.entity.BlockDisplay
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.plugin.Plugin
import org.bukkit.scheduler.BukkitTask
import java.util.UUID

/** Shows a body to the player building it. Each player has one preview at a time, and it expires by itself. */
class PreviewManager(private val plugin: Plugin) : Listener {

    private class Preview(val displays: List<BlockDisplay>, val expiry: BukkitTask)

    private val previews = HashMap<UUID, Preview>()

    /** Shows [design] where [player] stands, facing the way it was built, replacing their previous preview. */
    fun show(player: Player, design: BodyDesign, scale: Float) {
        val playerId = player.uniqueId
        clear(playerId)
        val displays = BodySpawner.spawn(design, scale, player.location, design.front)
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

    private fun clear(playerId: UUID) {
        val preview = previews.remove(playerId) ?: return
        preview.expiry.cancel()
        preview.displays.forEach { it.remove() }
    }

    companion object {
        const val DURATION_SECONDS = 60
    }
}

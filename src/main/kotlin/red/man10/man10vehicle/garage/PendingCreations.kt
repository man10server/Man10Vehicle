package red.man10.man10vehicle.garage

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.block.data.BlockData
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.plugin.Plugin
import org.bukkit.scheduler.BukkitTask
import red.man10.man10vehicle.body.BodyDesign
import red.man10.man10vehicle.body.BodySpec
import red.man10.man10vehicle.selection.Region
import red.man10.man10vehicle.vehicle.VehicleManager
import java.util.UUID

/**
 * Builds whose builder has yet to confirm that they are to become vehicles. Proposing one shows the builder
 * the vehicle it would be. It is registered when they confirm, and forgotten when they cancel, leave
 * or let [TIMEOUT_SECONDS] pass.
 */
class PendingCreations(
    private val plugin: Plugin,
    private val vehicles: VehicleManager,
    private val garage: Garage,
) : Listener {

    /** A build waiting to be confirmed. [blocks] are those of [region] as they were when it was previewed. */
    private class Pending(
        val region: Region,
        val design: BodyDesign,
        val name: String,
        val blocks: List<BlockData>,
        val onRegistered: () -> Unit,
        val timeout: BukkitTask,
    )

    private val pending = HashMap<UUID, Pending>()

    /**
     * Shows [player] the vehicle that [design], built in [region], would be as a body of [spec], and waits for
     * them to confirm that it is to be registered as [name]. It replaces what they were asked to confirm before.
     * [onRegistered] runs once the vehicle is registered.
     */
    fun propose(player: Player, region: Region, design: BodyDesign, spec: BodySpec, name: String, onRegistered: () -> Unit) {
        val playerId = player.uniqueId
        pending.remove(playerId)?.timeout?.cancel()
        vehicles.preview(player, design, spec)
        val timeout = plugin.server.scheduler.runTaskLater(plugin, Runnable { expire(playerId) }, TIMEOUT_SECONDS * 20L)
        pending[playerId] = Pending(region, design, name, blocksOf(region), onRegistered, timeout)
    }

    /** Registers what [player] was asked to confirm, for what registering it costs. */
    fun confirm(player: Player) {
        val waiting = pending[player.uniqueId]
        if (waiting == null) {
            player.sendMessage(Component.text(NOTHING_PENDING, NamedTextColor.RED))
            return
        }
        // What is registered must be what was previewed, and what is taken in exchange what was captured.
        if (blocksOf(waiting.region) != waiting.blocks) {
            drop(player.uniqueId)
            player.sendMessage(
                Component.text(
                    "プレビューのあとで建築が変わったため、作成を取り消しました。もう一度 /vehicle create を実行してください。",
                    NamedTextColor.RED,
                ),
            )
            return
        }
        // Someone who cannot pay keeps the time that is left to find the price.
        if (garage.register(player, waiting.region, waiting.design, waiting.name, waiting.onRegistered)) {
            drop(player.uniqueId)
        }
    }

    fun cancel(player: Player) {
        if (drop(player.uniqueId)) {
            player.sendMessage(Component.text("車の作成を取り消しました。", NamedTextColor.YELLOW))
        } else {
            player.sendMessage(Component.text(NOTHING_PENDING, NamedTextColor.RED))
        }
    }

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        drop(event.player.uniqueId)
    }

    private fun expire(playerId: UUID) {
        if (!drop(playerId)) return
        plugin.server.getPlayer(playerId)?.sendMessage(
            Component.text("$TIMEOUT_SECONDS 秒以内に確定されなかったため、車の作成を取り消しました。", NamedTextColor.YELLOW),
        )
    }

    /** Forgets what the player [playerId] was asked to confirm and takes its preview away. False when there was nothing. */
    private fun drop(playerId: UUID): Boolean {
        val waiting = pending.remove(playerId) ?: return false
        waiting.timeout.cancel()
        vehicles.endPreview(playerId)
        return true
    }

    private fun blocksOf(region: Region): List<BlockData> {
        val blocks = ArrayList<BlockData>(region.sizeX * region.sizeY * region.sizeZ)
        for (x in region.minX..region.maxX) for (y in region.minY..region.maxY) for (z in region.minZ..region.maxZ) {
            blocks += region.world.getBlockAt(x, y, z).blockData
        }
        return blocks
    }

    companion object {
        /** How long a build waits to be confirmed. */
        const val TIMEOUT_SECONDS = 60

        private const val NOTHING_PENDING = "確定待ちの車はありません。先に /vehicle create を実行してください。"
    }
}

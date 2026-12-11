package red.man10.man10vehicle.garage

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import red.man10.man10vehicle.body.BodyDesign
import red.man10.man10vehicle.selection.Region
import red.man10.man10vehicle.storage.VehicleRecord
import red.man10.man10vehicle.storage.VehicleRepository
import java.time.LocalDateTime
import java.util.UUID
import java.util.logging.Level

/** Registered vehicles: turning a build into one, and handing out the key that stands for it. */
class Garage(
    private val plugin: Plugin,
    private val repository: VehicleRepository,
    private val keys: VehicleKeys,
) {

    /**
     * Registers [design], built in [region], as a vehicle called [name] and gives [player] its key.
     * The blocks of the build are taken in exchange, once the vehicle is safely stored.
     * [onRegistered] runs after that, and not at all when the vehicle could not be stored.
     */
    fun register(player: Player, region: Region, design: BodyDesign, name: String, onRegistered: () -> Unit) {
        val record = VehicleRecord(
            id = UUID.randomUUID(),
            name = name,
            type = design.type,
            design = design.toBytes(),
            keyVersion = 1,
            createdBy = player.uniqueId,
        )
        inBackground({ repository.insert(record, LocalDateTime.now()) }) { result ->
            result.onFailure { e ->
                plugin.logger.log(Level.SEVERE, "could not store vehicle ${record.id}", e)
                player.sendMessage(
                    Component.text("データベースに保存できなかったため、車は登録されていません。", NamedTextColor.RED),
                )
                return@inBackground
            }
            clear(region)
            give(player, region, record)
            player.sendMessage(
                Component.text(
                    "「${record.name}」を登録し、鍵を渡しました。鍵を持って右クリックすると車が出ます。",
                    NamedTextColor.GREEN,
                ),
            )
            onRegistered()
        }
    }

    /** Takes the build away. Nothing drops, and neighbouring blocks are left as they are. */
    private fun clear(region: Region) {
        for (x in region.minX..region.maxX) for (y in region.minY..region.maxY) for (z in region.minZ..region.maxZ) {
            region.world.getBlockAt(x, y, z).setType(Material.AIR, false)
        }
    }

    /** Hands [player] the key, or leaves it where the build stood when they cannot take it. */
    private fun give(player: Player, region: Region, record: VehicleRecord) {
        val key = keys.create(record)
        val left = if (player.isOnline) player.inventory.addItem(key).values else listOf(key)
        if (left.isEmpty()) return
        val site = Location(
            region.world,
            (region.minX + region.maxX + 1) / 2.0,
            region.minY.toDouble(),
            (region.minZ + region.maxZ + 1) / 2.0,
        )
        left.forEach { region.world.dropItem(site, it) }
        if (player.isOnline) {
            player.sendMessage(Component.text("持ち物がいっぱいなので、鍵は建築のあった場所に落としました。", NamedTextColor.YELLOW))
        }
    }

    /** Runs [work] off the server thread and hands its outcome to [then] back on it. */
    private fun <T> inBackground(work: () -> T, then: (Result<T>) -> Unit) {
        val scheduler = plugin.server.scheduler
        scheduler.runTaskAsynchronously(
            plugin,
            Runnable {
                val result = runCatching(work)
                scheduler.runTask(plugin, Runnable { then(result) })
            },
        )
    }
}

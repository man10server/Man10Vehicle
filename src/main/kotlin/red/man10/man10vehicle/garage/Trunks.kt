package red.man10.man10vehicle.garage

import net.kyori.adventure.text.Component
import org.bukkit.Sound
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.inventory.InventoryCloseEvent
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.InventoryHolder
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import red.man10.man10vehicle.message.Messages
import red.man10.man10vehicle.model.VehicleModel
import red.man10.man10vehicle.storage.Background
import red.man10.man10vehicle.storage.VehicleRepository
import red.man10.man10vehicle.vehicle.VehicleManager
import java.sql.SQLException
import java.util.UUID
import java.util.logging.Level

/**
 * The trunks of vehicles: a chest as large as the model says, which whoever carries the key opens at
 * the vehicle. What is in it stays with the vehicle wherever it is brought out next, and is saved
 * each time the last of those looking into it closes it.
 */
class Trunks(
    private val plugin: Plugin,
    private val repository: VehicleRepository,
    private val background: Background,
    private val keys: VehicleKeys,
    vehicles: VehicleManager,
) : Listener {

    /** The trunk of the vehicle [vehicle] while it is open, and after that until what is in it has been saved. */
    private class Trunk(val vehicle: UUID, plugin: Plugin, size: Int, title: Component, stored: List<ItemStack?>) : InventoryHolder {
        private val chest = plugin.server.createInventory(this, size, title)

        // What it holds beyond the slots it now has, as when its model had more of them once: kept, though not shown.
        private val beyond = stored.drop(size)

        // How many times its contents are on their way to the database.
        var saving = 0

        init {
            stored.take(size).forEachIndexed { slot, item -> chest.setItem(slot, item) }
        }

        override fun getInventory(): Inventory = chest

        /** Everything in it, as the database keeps it. */
        fun packed(): ByteArray = ItemStack.serializeItemsAsBytes((chest.contents.toList() + beyond).toTypedArray())
    }

    // By the id of the vehicle. There is one chest for everyone who looks into the same trunk.
    private val trunks = HashMap<UUID, Trunk>()

    // Players whose trunk is being loaded, so that a second click does not load it twice.
    private val opening = HashSet<UUID>()

    init {
        vehicles.onTrunk = ::open
    }

    /** Opens the trunk of the vehicle [id], which is one of [model], for [player]. */
    fun open(player: Player, id: UUID, model: VehicleModel) {
        trunks[id]?.let { trunk ->
            show(player, trunk)
            return
        }
        if (!opening.add(player.uniqueId)) return
        background.run({ repository.trunk(id) }) { result ->
            opening.remove(player.uniqueId)
            val packed = result.getOrElse { e ->
                plugin.logger.log(Level.SEVERE, "could not load the trunk of vehicle $id", e)
                player.sendMessage(Messages.error(Messages.DATABASE_DOWN))
                return@run
            }
            if (!player.isOnline) return@run
            // Someone else may have opened it while this was loading.
            val trunk = trunks[id] ?: try {
                val stored = packed?.let { ItemStack.deserializeItemsFromBytes(it).toList() }.orEmpty()
                Trunk(id, plugin, model.trunk, Menu.title("トランク", model.displayName), stored).also { trunks[id] = it }
            } catch (e: RuntimeException) {
                // Left closed, so that nothing is saved over what could not be read.
                plugin.logger.log(Level.SEVERE, "could not read what is in the trunk of vehicle $id", e)
                player.sendMessage(Messages.error("トランクの中身を読み込めませんでした。管理者に連絡してください。"))
                return@run
            }
            show(player, trunk)
        }
    }

    @EventHandler
    fun onClose(event: InventoryCloseEvent) {
        val trunk = event.inventory.holder as? Trunk ?: return
        val player = event.player as? Player ?: return
        returnKeys(trunk, player)
        // Whoever is closing it still counts among those looking in.
        if (trunk.inventory.viewers.all { it == player }) save(trunk, player)
        // What the player carries is saved with the trunk, so that a crash cannot bring back what they put in it.
        player.saveData()
    }

    /**
     * Closes every trunk and saves what is in it before returning, for when the plugin is disabled:
     * no event tells of a screen closed from then on, and nothing can be run in the background.
     */
    fun close() {
        for (trunk in trunks.values) {
            for (viewer in trunk.inventory.viewers.toList()) {
                (viewer as? Player)?.let { returnKeys(trunk, it) }
                viewer.closeInventory()
            }
            try {
                repository.setTrunk(trunk.vehicle, trunk.packed())
            } catch (e: SQLException) {
                plugin.logger.log(Level.SEVERE, "could not store the trunk of vehicle ${trunk.vehicle}", e)
            }
        }
        trunks.clear()
    }

    private fun show(player: Player, trunk: Trunk) {
        player.openInventory(trunk.inventory)
        player.playSound(player.location, Sound.BLOCK_CHEST_OPEN, OPEN_VOLUME, OPEN_PITCH)
    }

    /**
     * Takes the keys of the vehicle itself out of [trunk] and hands them to [player]:
     * with its key locked in it, nobody could open the trunk again.
     */
    private fun returnKeys(trunk: Trunk, player: Player) {
        val chest = trunk.inventory
        var returned = false
        for (slot in 0 until chest.size) {
            val item = chest.getItem(slot) ?: continue
            if (keys.read(item)?.vehicleId != trunk.vehicle) continue
            chest.setItem(slot, null)
            player.inventory.addItem(item).values.forEach { player.world.dropItem(player.location, it) }
            returned = true
        }
        if (returned) player.sendMessage(Messages.warn("この車の鍵はトランクにしまえないので、お返ししました。"))
    }

    /** Saves what is in [trunk], which [player] was the last to close. */
    private fun save(trunk: Trunk, player: Player) {
        val packed = trunk.packed()
        trunk.saving++
        background.run({ repository.setTrunk(trunk.vehicle, packed) }) { result ->
            trunk.saving--
            val failure = result.exceptionOrNull()
            if (failure != null) {
                // Kept here, where it is whole, to be saved the next time it is closed or when the server stops.
                plugin.logger.log(Level.SEVERE, "could not store the trunk of vehicle ${trunk.vehicle}", failure)
                player.sendMessage(Messages.error("トランクの中身を保存できませんでした。管理者に連絡してください。"))
            } else if (trunk.saving == 0 && trunk.inventory.viewers.isEmpty()) {
                trunks.remove(trunk.vehicle, trunk)
            }
        }
    }

    private companion object {
        const val OPEN_VOLUME = 0.5f
        const val OPEN_PITCH = 1.2f
    }
}

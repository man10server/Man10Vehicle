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
import red.man10.man10vehicle.giveOrDrop
import red.man10.man10vehicle.message.Messages
import red.man10.man10vehicle.model.VehicleModel
import red.man10.man10vehicle.storage.Background
import red.man10.man10vehicle.storage.VehicleRepository
import red.man10.man10vehicle.vehicle.VehicleManager
import java.sql.SQLException
import java.util.UUID
import java.util.logging.Level

/**
 * 車のトランク。車種で決まった大きさのチェストで、鍵を持っている人が車のところで開ける。
 * 中身は車についていき、次にどこで出しても同じものが入っている。中を見ている最後の 1 人が閉じるたびに保存する。
 */
class Trunks(
    private val plugin: Plugin,
    private val repository: VehicleRepository,
    private val background: Background,
    private val keys: VehicleKeys,
    private val vehicles: VehicleManager,
) : Listener {

    /** 車 [vehicle] のトランク。開いている間と、閉じてから中身を保存し終えるまでの間だけ使う。 */
    private class Trunk(val vehicle: UUID, plugin: Plugin, size: Int, title: Component, stored: List<ItemStack?>) : InventoryHolder {
        private val chest = plugin.server.createInventory(this, size, title)

        // 今のスロット数を超える分の中身（以前は車種のスロットが多かった場合など）。表示はしないが、捨てずに残す。
        private val beyond = stored.drop(size)

        // 中身のデータベースへの保存が、いま何件進行中か。
        var saving = 0

        // 保存がすべて済んだら、最後の保存ができたかどうかを伝える先。
        var onSaved: ((Boolean) -> Unit)? = null

        init {
            stored.take(size).forEachIndexed { slot, item -> chest.setItem(slot, item) }
        }

        override fun getInventory(): Inventory = chest

        /** 中身すべてを、データベースに保存する形にしたもの。 */
        fun packed(): ByteArray = ItemStack.serializeItemsAsBytes((chest.contents.toList() + beyond).toTypedArray())
    }

    // 車の ID ごとのトランク。同じトランクを見る人は全員、1 つのチェストを共有する。
    private val trunks = HashMap<UUID, Trunk>()

    // トランクを読み込み中のプレイヤー。2 回目のクリックで二重に読み込まないようにする。
    private val opening = HashSet<UUID>()

    init {
        vehicles.onTrunk = ::open
    }

    /** 車種 [model] の車 [id] のトランクを [player] に開く。 */
    fun open(player: Player, id: UUID, model: VehicleModel) {
        trunks[id]?.let { trunk ->
            show(player, trunk)
            return
        }
        if (!opening.add(player.uniqueId)) return
        background.run({ repository.trunk(id) }) { result ->
            opening.remove(player.uniqueId)
            val packed = result.getOrElse { e ->
                plugin.logger.log(Level.SEVERE, "車 $id のトランクを読み込めませんでした", e)
                player.sendMessage(Messages.error(Messages.DATABASE_DOWN))
                return@run
            }
            // 読み込んでいる間に、車がしまわれているかもしれない。
            if (!player.isOnline || vehicles.keyOf(id) == null) return@run
            // 読み込んでいる間に、ほかの人が開いているかもしれない。
            val trunk = trunks[id] ?: try {
                val stored = packed?.let { ItemStack.deserializeItemsFromBytes(it).toList() }.orEmpty()
                Trunk(id, plugin, model.trunk, Menu.title("トランク", model.displayName), stored).also { trunks[id] = it }
            } catch (e: RuntimeException) {
                // 読み込めなかった中身を上書き保存しないように、開かずにおく。
                plugin.logger.log(Level.SEVERE, "車 $id のトランクの中身を復元できませんでした", e)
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
        // 閉じようとしている本人も、まだ見ている人に数えられている。
        if (trunk.inventory.viewers.all { it == player }) save(trunk, player)
        // プレイヤーの持ち物もトランクと一緒に保存する。サーバーがクラッシュしても、トランクに入れた物が持ち物に戻らないように。
        player.saveData()
    }

    /**
     * プラグインの無効化時に使う。すべてのトランクを閉じ、中身の保存まで済ませてから戻る。
     * 無効化のあとは、画面を閉じたことを知らせるイベントが届かず、バックグラウンドで処理を動かすこともできないため。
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
                plugin.logger.log(Level.SEVERE, "車 ${trunk.vehicle} のトランクを保存できませんでした", e)
            }
        }
        trunks.clear()
    }

    /**
     * しまわれた車 [id] のトランクを閉じ、中身を保存し終えたら [then] を呼ぶ。保存できなかったときは false を渡す。
     * 保存できなかった中身はここに残り、このサーバーで次に開いたときに出てくる。
     */
    fun closeAndSave(id: UUID, then: (Boolean) -> Unit) {
        val trunk = trunks[id] ?: return then(true)
        trunk.onSaved = then
        // 閉じると onClose が保存を始める。
        trunk.inventory.viewers.toList().forEach { it.closeInventory() }
        // 見ている人がいなかったのに残っているのは、前に保存できなかった中身。
        if (trunk.saving == 0) save(trunk, null)
    }

    private fun show(player: Player, trunk: Trunk) {
        player.openInventory(trunk.inventory)
        player.playSound(player.location, Sound.BLOCK_CHEST_OPEN, OPEN_VOLUME, OPEN_PITCH)
    }

    /**
     * [trunk] からその車自身の鍵を取り出して [player] に返す。
     * 鍵がトランクに閉じ込められると、だれもそのトランクを開けられなくなるため。
     */
    private fun returnKeys(trunk: Trunk, player: Player) {
        val chest = trunk.inventory
        var returned = false
        for (slot in 0 until chest.size) {
            val item = chest.getItem(slot) ?: continue
            if (keys.read(item)?.vehicleId != trunk.vehicle) continue
            chest.setItem(slot, null)
            player.giveOrDrop(item)
            returned = true
        }
        if (returned) player.sendMessage(Messages.warn("この車の鍵はトランクにしまえないので、お返ししました。"))
    }

    /** [trunk] の中身を保存する。[player] は最後にトランクを閉じた人で、いなければ null。 */
    private fun save(trunk: Trunk, player: Player?) {
        val packed = trunk.packed()
        trunk.saving++
        background.run({ repository.setTrunk(trunk.vehicle, packed) }) { result ->
            trunk.saving--
            val failure = result.exceptionOrNull()
            if (failure != null) {
                // 中身はここに欠けずに残っているので、そのまま持っておき、次に閉じたときかサーバーの停止時に保存する。
                plugin.logger.log(Level.SEVERE, "車 ${trunk.vehicle} のトランクを保存できませんでした", failure)
                player?.sendMessage(Messages.error("トランクの中身を保存できませんでした。管理者に連絡してください。"))
            } else if (trunk.saving == 0 && trunk.inventory.viewers.isEmpty()) {
                trunks.remove(trunk.vehicle, trunk)
            }
            if (trunk.saving == 0) {
                val onSaved = trunk.onSaved
                trunk.onSaved = null
                onSaved?.invoke(failure == null)
            }
        }
    }

    private companion object {
        const val OPEN_VOLUME = 0.5f
        const val OPEN_PITCH = 1.2f
    }
}

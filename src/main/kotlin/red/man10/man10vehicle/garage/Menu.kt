package red.man10.man10vehicle.garage

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Material
import org.bukkit.Server
import org.bukkit.Sound
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryDragEvent
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.InventoryHolder
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin

/**
 * [key] の車についての、[rows] 行のチェスト画面。中のアイテムは絵として置くだけで、どれも取り出せない。
 * クリックで何かが起きるスロットと、そのときの処理を [buttons] が対応づける。
 */
internal class Menu(val key: KeyData, plugin: Plugin, rows: Int, title: Component) : InventoryHolder {
    val buttons = HashMap<Int, () -> Unit>()
    private val inventory = plugin.server.createInventory(this, rows * COLUMNS, title)

    override fun getInventory(): Inventory = inventory

    /** 画面からボタンをすべて外し、アイテムを並べる下地のパネルで埋める。 */
    fun clear() {
        buttons.clear()
        for (slot in 0 until inventory.size) inventory.setItem(slot, PANEL)
    }

    /** [slot] に [item] を置き、クリックされたら [action] を実行する。 */
    fun button(slot: Int, item: ItemStack, action: () -> Unit) {
        inventory.setItem(slot, item)
        buttons[slot] = action
    }

    /**
     * この画面のボタンがクリックされたときに [purchase] を実行し、成否が決まったら [then] を呼ぶ。
     * 画面を開いてから [player] が鍵を手放していることもある。鍵がなければ、購入せずに画面を閉じる。
     */
    fun buy(player: Player, keys: VehicleKeys, purchase: ((Boolean) -> Unit) -> Unit, then: () -> Unit) {
        if (!keys.holds(player, key)) {
            player.closeInventory()
            return
        }
        click(player)
        purchase { bought ->
            if (bought) bought(player)
            then()
        }
    }

    companion object {
        const val COLUMNS = 9

        val PANEL = item(Material.BLACK_STAINED_GLASS_PANE, Component.empty())

        /** 開いている画面をすべて閉じる。プラグインが無効になった後まで残ると、絵として置いたアイテムを取り出せてしまう。 */
        fun closeAll(server: Server) {
            server.onlinePlayers.filter { it.openInventory.topInventory.holder is Menu }.forEach { it.closeInventory() }
        }

        fun slot(row: Int, column: Int): Int = row * COLUMNS + column

        /** 画面の名前 [screen] と車の名前 [vehicle] から作る、画面のタイトル。 */
        fun title(screen: String, vehicle: String): Component =
            Component.text(screen, NamedTextColor.DARK_GRAY, TextDecoration.BOLD)
                .append(Component.text(" ｜ $vehicle").decoration(TextDecoration.BOLD, false))

        fun item(material: Material, name: Component, lore: List<Component> = emptyList(), glint: Boolean = false): ItemStack =
            described(ItemStack(material), name, lore, glint)

        /** [item] に名前 [name] と説明文 [lore] を付けて返す。 */
        fun described(item: ItemStack, name: Component, lore: List<Component>, glint: Boolean = false): ItemStack {
            // アイテムの名前と説明文は、指定しないと斜体になる。
            item.editMeta { meta ->
                meta.displayName(name.decoration(TextDecoration.ITALIC, false))
                meta.lore(lore.map { it.decoration(TextDecoration.ITALIC, false) })
                if (glint) meta.setEnchantmentGlintOverride(true)
            }
            return item
        }

        /** アイテムの説明文の 1 行。何についての行かを灰色で書き、その後ろに内容を続ける。 */
        fun labelled(label: String, value: Component): Component =
            Component.text("$label: ", NamedTextColor.GRAY).append(value)

        fun labelled(label: String, value: String): Component = labelled(label, Component.text(value, NamedTextColor.WHITE))

        /** ボタンを押したときの音を [player] に鳴らす。 */
        fun click(player: Player) {
            player.playSound(player.location, Sound.UI_BUTTON_CLICK, CLICK_VOLUME, 1f)
        }

        /** ボタンでの購入が済んだときの音を [player] に鳴らす。 */
        fun bought(player: Player) {
            player.playSound(player.location, Sound.BLOCK_ANVIL_USE, BOUGHT_VOLUME, BOUGHT_PITCH)
        }

        private const val CLICK_VOLUME = 0.5f
        private const val BOUGHT_VOLUME = 0.7f
        private const val BOUGHT_PITCH = 1.4f
    }
}

/** [Menu] の画面の操作を受け持つ。クリックをボタンに届け、中のアイテムは動かせないようにする。 */
internal class MenuClicks : Listener {

    @EventHandler
    fun onClick(event: InventoryClickEvent) {
        val menu = event.view.topInventory.holder as? Menu ?: return
        // 画面を開いている間は、上下どちらのインベントリでも何も動かせない。画面のアイテムは絵として置いているだけなので。
        event.isCancelled = true
        if (event.clickedInventory === event.view.topInventory) menu.buttons[event.slot]?.invoke()
    }

    @EventHandler
    fun onDrag(event: InventoryDragEvent) {
        if (event.view.topInventory.holder is Menu) event.isCancelled = true
    }
}

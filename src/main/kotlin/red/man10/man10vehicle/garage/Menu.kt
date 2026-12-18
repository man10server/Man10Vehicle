package red.man10.man10vehicle.garage

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Material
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
 * A chest screen about the vehicle [key] opens, [rows] rows tall. Its items are only pictures: none of them
 * can be taken, and [buttons] maps the slots that do something when clicked to what they do.
 */
internal class Menu(val key: KeyData, plugin: Plugin, rows: Int, title: Component) : InventoryHolder {
    val buttons = HashMap<Int, () -> Unit>()
    private val inventory = plugin.server.createInventory(this, rows * COLUMNS, title)

    override fun getInventory(): Inventory = inventory

    /** Takes every button off the screen and covers it with the panel its items are laid out on. */
    fun clear() {
        buttons.clear()
        for (slot in 0 until inventory.size) inventory.setItem(slot, PANEL)
    }

    /** Puts [item] in [slot], to do [action] when it is clicked. */
    fun button(slot: Int, item: ItemStack, action: () -> Unit) {
        inventory.setItem(slot, item)
        buttons[slot] = action
    }

    /**
     * Runs [purchase] for a click on a button of this screen, and calls [then] once it is known whether
     * it went through. The key may have left the hands of [player] since the screen was opened:
     * without it, the screen is closed instead.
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

        fun slot(row: Int, column: Int): Int = row * COLUMNS + column

        /** The title of the screen called [screen] of the vehicle called [vehicle]. */
        fun title(screen: String, vehicle: String): Component =
            Component.text(screen, NamedTextColor.DARK_GRAY, TextDecoration.BOLD)
                .append(Component.text(" ｜ $vehicle").decoration(TextDecoration.BOLD, false))

        fun item(material: Material, name: Component, lore: List<Component> = emptyList(), glint: Boolean = false): ItemStack =
            described(ItemStack(material), name, lore, glint)

        /** [item] under [name], with [lore] for its description. */
        fun described(item: ItemStack, name: Component, lore: List<Component>, glint: Boolean = false): ItemStack {
            // Item names and lore are italic unless told otherwise.
            item.editMeta { meta ->
                meta.displayName(name.decoration(TextDecoration.ITALIC, false))
                meta.lore(lore.map { it.decoration(TextDecoration.ITALIC, false) })
                if (glint) meta.setEnchantmentGlintOverride(true)
            }
            return item
        }

        /** A line of an item's description: what it is about in grey, and what it says after it. */
        fun labelled(label: String, value: Component): Component =
            Component.text("$label: ", NamedTextColor.GRAY).append(value)

        fun labelled(label: String, value: String): Component = labelled(label, Component.text(value, NamedTextColor.WHITE))

        /** What pressing a button sounds like to [player]. */
        fun click(player: Player) {
            player.playSound(player.location, Sound.UI_BUTTON_CLICK, CLICK_VOLUME, 1f)
        }

        /** What it sounds like to [player] when what a button buys has been bought. */
        fun bought(player: Player) {
            player.playSound(player.location, Sound.BLOCK_ANVIL_USE, BOUGHT_VOLUME, BOUGHT_PITCH)
        }

        private const val CLICK_VOLUME = 0.5f
        private const val BOUGHT_VOLUME = 0.7f
        private const val BOUGHT_PITCH = 1.4f
    }
}

/** Makes the [Menu]s work: clicks reach their buttons, and nothing in them moves. */
internal class MenuClicks : Listener {

    @EventHandler
    fun onClick(event: InventoryClickEvent) {
        val menu = event.view.topInventory.holder as? Menu ?: return
        // Nothing moves while the screen is open, in either inventory: its items are only pictures.
        event.isCancelled = true
        if (event.clickedInventory === event.view.topInventory) menu.buttons[event.slot]?.invoke()
    }

    @EventHandler
    fun onDrag(event: InventoryDragEvent) {
        if (event.view.topInventory.holder is Menu) event.isCancelled = true
    }
}

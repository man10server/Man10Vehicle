package red.man10.man10vehicle.garage

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Material
import org.bukkit.Sound
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryDragEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.InventoryHolder
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import red.man10.man10vehicle.config.Settings
import red.man10.man10vehicle.config.SettingsStore
import red.man10.man10vehicle.storage.VehicleRecord
import red.man10.man10vehicle.message.Messages
import red.man10.man10vehicle.model.Appearance
import red.man10.man10vehicle.model.VehicleModel
import red.man10.man10vehicle.payment.Payments
import red.man10.man10vehicle.upgrade.Upgrade
import java.util.Locale
import java.util.UUID
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * The tuning screen of a vehicle, for whoever holds its key: a chest laid out like the garage of a
 * racing game. Every upgrade is a column, a meter of its levels that fills from the bottom up and
 * the button that buys the next one beneath it. The bottom row is the body's durability, with repairs.
 */
class TuningMenus(
    private val plugin: Plugin,
    private val workshop: Workshop,
    private val lookup: VehicleLookup,
    private val keys: VehicleKeys,
    private val payments: Payments,
    private val store: SettingsStore,
) : Listener {

    private val settings: Settings get() = store.current

    /** One open screen. [buttons] maps the slots that do something to what they do. */
    private class Menu(val key: KeyData, plugin: Plugin, title: Component) : InventoryHolder {
        val buttons = HashMap<Int, () -> Unit>()
        private val inventory = plugin.server.createInventory(this, SIZE, title)

        override fun getInventory(): Inventory = inventory
    }

    // Players whose screen is being loaded, so that one click on a block does not open it twice.
    private val opening = HashSet<UUID>()

    /** Opens the tuning screen of the vehicle [key] opens for [player]. */
    fun open(player: Player, key: KeyData) {
        if (!opening.add(player.uniqueId)) return
        lookup.lookUp(player, key) { record ->
            opening.remove(player.uniqueId)
            val model = record?.let { lookup.modelOf(player, it) } ?: return@lookUp
            val title = Component.text("ガレージ", NamedTextColor.DARK_GRAY, TextDecoration.BOLD)
                .append(Component.text(" ｜ ${record.name}").decoration(TextDecoration.BOLD, false))
            val menu = Menu(key, plugin, title)
            draw(menu, player, record, model)
            player.openInventory(menu.inventory)
        }
    }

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

    // Before the garage sees the click, which brings the vehicle out or puts it away when the player is not sneaking.
    @EventHandler(priority = EventPriority.LOW)
    fun onUse(event: PlayerInteractEvent) {
        if (event.action != Action.RIGHT_CLICK_AIR && event.action != Action.RIGHT_CLICK_BLOCK) return
        if (event.hand != EquipmentSlot.HAND || !event.player.isSneaking) return
        val key = keys.read(event.item) ?: return
        event.isCancelled = true
        open(event.player, key)
    }

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        opening.remove(event.player.uniqueId)
    }

    /** Loads the vehicle again and redraws [menu], if [player] still has it open. */
    private fun refresh(menu: Menu, player: Player) {
        lookup.lookUp(player, menu.key) { record ->
            if (player.openInventory.topInventory.holder !== menu) return@lookUp
            val model = record?.let { lookup.modelOf(player, it) }
            if (record == null || model == null) player.closeInventory() else draw(menu, player, record, model)
        }
    }

    private fun draw(menu: Menu, player: Player, record: VehicleRecord, model: VehicleModel) {
        val inventory = menu.inventory
        menu.buttons.clear()
        for (slot in 0 until SIZE) inventory.setItem(slot, PANEL)

        val left = (model.durability - record.damage).coerceAtLeast(0)
        inventory.setItem(
            INFO_SLOT,
            described(
                model.item(Appearance.STOCK),
                Component.text(record.name, NamedTextColor.WHITE, TextDecoration.BOLD),
                listOf(
                    labelled("車種", model.displayName),
                    labelled("ナンバー", record.plate),
                    labelled("耐久力", health(left, model.durability)),
                ),
            ),
        )

        Upgrade.entries.zip(UPGRADE_COLUMNS).forEach { (upgrade, column) ->
            drawUpgrade(menu, player, record, model, upgrade, column)
        }
        drawDurability(menu, player, record, left, model.durability)
    }

    /** One column: the meter of [upgrade] in the rows above, and under it the button that buys its next level. */
    private fun drawUpgrade(menu: Menu, player: Player, record: VehicleRecord, model: VehicleModel, upgrade: Upgrade, column: Int) {
        val spec = settings.upgrade(upgrade)
        val level = record.tuning.level(upgrade)
        METER_LIGHTS.forEachIndexed { index, lit ->
            val step = index + 1
            val light = when {
                step > spec.maxLevel -> PANEL
                step <= level -> item(
                    lit,
                    Component.text("${upgrade.displayName} Lv$step", NamedTextColor.WHITE),
                    listOf(Component.text("強化済み", NamedTextColor.GREEN)),
                )
                else -> item(
                    Material.GRAY_STAINED_GLASS_PANE,
                    Component.text("${upgrade.displayName} Lv$step", NamedTextColor.GRAY),
                    listOf(Component.text("未強化", NamedTextColor.DARK_GRAY)),
                )
            }
            menu.inventory.setItem(slot(METER_BOTTOM_ROW - index, column), light)
        }

        val lore = ArrayList<Component>()
        lore += describe(upgrade, spec.effect(level), spec.effect(level + 1).takeIf { level < spec.maxLevel })
        if (level < spec.maxLevel) {
            lore += labelled("費用", Messages.price(payments.describe(settings.upgradeCost(model, upgrade, level))))
            lore += Component.empty()
            lore += Component.text("クリックで強化", NamedTextColor.GREEN)
        } else {
            lore += Component.empty()
            lore += Component.text("最大まで強化済み", NamedTextColor.GOLD)
        }
        val button = slot(BUTTON_ROW, column)
        menu.inventory.setItem(
            button,
            item(
                ICONS.getValue(upgrade),
                Component.text(upgrade.displayName, NamedTextColor.AQUA, TextDecoration.BOLD).append(
                    Component.text("  Lv$level/${spec.maxLevel}", NamedTextColor.WHITE).decoration(TextDecoration.BOLD, false),
                ),
                lore,
                glint = level >= spec.maxLevel,
            ),
        )
        if (level < spec.maxLevel) {
            menu.buttons[button] = { buy(menu, player) { done -> workshop.upgrade(player, menu.key, upgrade, done) } }
        }
    }

    /** The bottom row: a bar of what is left of the body's durability, and the button that repairs it. */
    private fun drawDurability(menu: Menu, player: Player, record: VehicleRecord, left: Int, durability: Int) {
        val share = left.toDouble() / durability
        val lit = ceil(share * DURABILITY_SLOTS.size).toInt()
        val colour = when {
            share > 0.5 -> Material.LIME_STAINED_GLASS_PANE
            share > 0.25 -> Material.YELLOW_STAINED_GLASS_PANE
            else -> Material.RED_STAINED_GLASS_PANE
        }
        val label = labelled("耐久力", health(left, durability))
        DURABILITY_SLOTS.forEachIndexed { index, slot ->
            menu.inventory.setItem(slot, item(if (index < lit) colour else Material.GRAY_STAINED_GLASS_PANE, label))
        }

        val lore = ArrayList<Component>()
        lore += label
        if (record.damage > 0) {
            lore += labelled("費用", Messages.price(payments.describe(settings.repairCost)))
            lore += Component.empty()
            lore += Component.text("クリックで修理", NamedTextColor.GREEN)
            menu.buttons[REPAIR_SLOT] = { buy(menu, player) { done -> workshop.repair(player, menu.key, done) } }
        } else {
            lore += Component.empty()
            lore += Component.text("修理の必要はありません", NamedTextColor.GRAY)
        }
        menu.inventory.setItem(
            REPAIR_SLOT,
            item(Material.ANVIL, Component.text("修理", NamedTextColor.AQUA, TextDecoration.BOLD), lore),
        )
    }

    /** Runs [purchase] for a click on a button of [menu], then shows [player] what came of it. */
    private fun buy(menu: Menu, player: Player, purchase: ((Boolean) -> Unit) -> Unit) {
        // The key may have left the player's hands since the screen was opened.
        if (!keys.holds(player, menu.key)) {
            player.closeInventory()
            return
        }
        player.playSound(player.location, Sound.UI_BUTTON_CLICK, CLICK_VOLUME, 1f)
        purchase { bought ->
            if (bought) player.playSound(player.location, Sound.BLOCK_ANVIL_USE, BOUGHT_VOLUME, BOUGHT_PITCH)
            refresh(menu, player)
        }
    }

    /** What [upgrade] does [now] and, when there is a level left to buy, would do at the [next]. */
    private fun describe(upgrade: Upgrade, now: Double, next: Double?): Component {
        fun write(effect: Double): String = when {
            upgrade.multiplies -> String.format(Locale.ROOT, "x%.2f", effect)
            upgrade == Upgrade.KEY_GLINT -> if (effect > 0.0) "発光" else "なし"
            else -> "${(effect * 100).roundToInt()}%"
        }
        val what = when {
            upgrade.multiplies -> "性能"
            upgrade == Upgrade.KEY_GLINT -> "鍵"
            else -> "ダメージを受けない確率"
        }
        val value = Component.text(write(now), NamedTextColor.WHITE)
        return labelled(
            what,
            if (next == null) {
                value
            } else {
                value.append(Component.text(" → ", NamedTextColor.GRAY)).append(Component.text(write(next), NamedTextColor.GREEN))
            },
        )
    }

    /** What is left of a body's durability, coloured by how much of it that is. */
    private fun health(left: Int, durability: Int): Component {
        val share = left.toDouble() / durability
        val color = when {
            share > 0.5 -> NamedTextColor.GREEN
            share > 0.25 -> NamedTextColor.YELLOW
            else -> NamedTextColor.RED
        }
        return Component.text("$left/$durability", color)
    }

    /** A line of an item's description: what it is about in grey, and what it says after it. */
    private fun labelled(label: String, value: Component): Component =
        Component.text("$label: ", NamedTextColor.GRAY).append(value)

    private fun labelled(label: String, value: String): Component = labelled(label, Component.text(value, NamedTextColor.WHITE))

    private companion object {
        const val COLUMNS = 9
        const val SIZE = COLUMNS * 6

        const val INFO_SLOT = 4

        // Left to right in the order of the upgrades: the four that change how the vehicle drives, a gap, then the rest.
        val UPGRADE_COLUMNS = listOf(1, 2, 3, 4, 6, 7)

        // Level 1 lights the bottom row of the meter, and each level after it the row above, like a rev counter.
        const val METER_BOTTOM_ROW = 3
        val METER_LIGHTS = listOf(
            Material.LIME_STAINED_GLASS_PANE,
            Material.YELLOW_STAINED_GLASS_PANE,
            Material.RED_STAINED_GLASS_PANE,
        )
        const val BUTTON_ROW = 4

        val DURABILITY_SLOTS = (slot(5, 0)..slot(5, 7)).toList()
        val REPAIR_SLOT = slot(5, 8)

        val ICONS = mapOf(
            Upgrade.SPEED to Material.SUGAR,
            Upgrade.ACCELERATION to Material.BLAZE_POWDER,
            Upgrade.HANDLING to Material.COMPASS,
            Upgrade.BRAKING to Material.HEAVY_WEIGHTED_PRESSURE_PLATE,
            Upgrade.TOUGHNESS to Material.SHIELD,
            Upgrade.KEY_GLINT to Material.TRIPWIRE_HOOK,
        )

        const val CLICK_VOLUME = 0.5f
        const val BOUGHT_VOLUME = 0.7f
        const val BOUGHT_PITCH = 1.4f

        val PANEL = item(Material.BLACK_STAINED_GLASS_PANE, Component.empty())

        fun slot(row: Int, column: Int): Int = row * COLUMNS + column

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
    }
}

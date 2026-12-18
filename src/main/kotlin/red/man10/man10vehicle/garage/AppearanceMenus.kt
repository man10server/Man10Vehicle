package red.man10.man10vehicle.garage

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Color
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemFlag
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.LeatherArmorMeta
import org.bukkit.plugin.Plugin
import red.man10.man10vehicle.config.Settings
import red.man10.man10vehicle.config.SettingsStore
import red.man10.man10vehicle.garage.Menu.Companion.described
import red.man10.man10vehicle.garage.Menu.Companion.item
import red.man10.man10vehicle.garage.Menu.Companion.labelled
import red.man10.man10vehicle.garage.Menu.Companion.slot
import red.man10.man10vehicle.message.Messages
import red.man10.man10vehicle.model.VehicleModel
import red.man10.man10vehicle.payment.Payments
import red.man10.man10vehicle.storage.VehicleRecord

/**
 * The custom shop of a vehicle, for whoever holds its key. Its first page shows the vehicle as it looks,
 * what of it can be painted and what can be changed for something else. Clicking one of those turns
 * the page to the colours or the parts there are to pick from, each at its price.
 */
class AppearanceMenus(
    private val plugin: Plugin,
    private val workshop: Workshop,
    private val lookup: VehicleLookup,
    private val keys: VehicleKeys,
    private val payments: Payments,
    private val store: SettingsStore,
) {

    private val settings: Settings get() = store.current

    /** Opens the custom shop of the vehicle [key] opens for [player]. [back] is where its first page leads back to. */
    fun open(player: Player, key: KeyData, back: () -> Unit) {
        lookup.lookUp(player, key) { record ->
            val model = record?.let { lookup.modelOf(player, it) } ?: return@lookUp
            val menu = Menu(key, plugin, ROWS, Menu.title("カスタム", record.name))
            Visit(menu, player, back).overview(record, model)
            player.openInventory(menu.inventory)
        }
    }

    /** One player's time in the custom shop: the pages they turn on the one screen they were opened. */
    private inner class Visit(val menu: Menu, val player: Player, val back: () -> Unit) {

        /** The first page: the vehicle, a button for each thing that can be painted, and one for each option. */
        fun overview(record: VehicleRecord, model: VehicleModel) {
            menu.clear()
            menu.button(BACK_SLOT, item(Material.ARROW, Component.text("ガレージに戻る", NamedTextColor.WHITE))) { back() }
            val summary = model.colors.indices.map { labelled(model.colors[it].name, colorName(model, record, it)) } +
                model.options.indices.map { labelled(model.options[it].name, model.choiceOf(record.appearance, it).name) }
            menu.inventory.setItem(
                PREVIEW_SLOT,
                described(model.item(record.appearance, record.number), Component.text(record.name, NamedTextColor.WHITE, TextDecoration.BOLD), summary),
            )

            spread(model.colors.size).forEachIndexed { index, column ->
                val lore = listOf(
                    labelled("色", colorName(model, record, index)),
                    labelled("費用", Messages.price(payments.describe(settings.paint.cost))),
                    Component.empty(),
                    Component.text("クリックで色を選ぶ", NamedTextColor.GREEN),
                )
                val name = Component.text(model.colors[index].name, NamedTextColor.AQUA, TextDecoration.BOLD)
                menu.button(slot(COLOR_ROW, column), swatch(model.colorOf(record.appearance, index), name, lore)) {
                    turn { fresh, now -> colors(fresh, now, index) }
                }
            }
            // More options than a row has room for go on two rows, as evenly as they divide.
            val options = model.options.indices.toList()
            val perRow = if (options.size > PER_ROW) (options.size + 1) / 2 else options.size.coerceAtLeast(1)
            options.chunked(perRow).forEachIndexed { row, indices ->
                spread(indices.size).zip(indices).forEach { (column, index) ->
                    val option = model.options[index]
                    val lore = listOf(
                        labelled("現在", model.choiceOf(record.appearance, index).name),
                        Component.empty(),
                        Component.text("クリックで選ぶ", NamedTextColor.GREEN),
                    )
                    val name = Component.text(option.name, NamedTextColor.AQUA, TextDecoration.BOLD)
                    menu.button(slot(OPTION_ROW + row, column), item(option.icon, name, lore)) {
                        turn { fresh, now -> choices(fresh, now, index) }
                    }
                }
            }
        }

        /** The page of colours to paint colour slot [slot] in. */
        private fun colors(record: VehicleRecord, model: VehicleModel, slot: Int) {
            val part = model.colors.getOrNull(slot) ?: return overview(record, model)
            picker(record, model, "${part.name}の色を選ぶ")
            val current = model.colorOf(record.appearance, slot)
            settings.paint.colors.zip(GRID).forEach { (color, at) ->
                val name = Component.text(color.name, NamedTextColor.WHITE, TextDecoration.BOLD)
                if (color.rgb == current) {
                    menu.inventory.setItem(at, swatch(color.rgb, name, listOf(Component.text("現在の色", NamedTextColor.GOLD)), glint = true))
                } else {
                    val lore = listOf(
                        labelled("費用", Messages.price(payments.describe(settings.paint.cost))),
                        Component.empty(),
                        Component.text("クリックで塗装", NamedTextColor.GREEN),
                    )
                    menu.button(at, swatch(color.rgb, name, lore)) {
                        buy({ done -> workshop.paint(player, menu.key, slot, color, done) }) { fresh, now -> colors(fresh, now, slot) }
                    }
                }
            }
        }

        /** The page of what option [option] can be, each choice shown as the vehicle would look with it. */
        private fun choices(record: VehicleRecord, model: VehicleModel, option: Int) {
            val part = model.options.getOrNull(option) ?: return overview(record, model)
            picker(record, model, "${part.name}を選ぶ")
            val current = model.choiceOf(record.appearance, option)
            part.choices.zip(GRID).forEach { (choice, at) ->
                val name = Component.text(choice.name, NamedTextColor.WHITE, TextDecoration.BOLD)
                // A horn does not show: its choices are told apart by their names alone.
                val look = if (choice.sound != null) ItemStack(part.icon) else model.item(record.appearance.withChoice(option, choice.id), record.number)
                if (choice === current) {
                    menu.inventory.setItem(at, described(look, name, listOf(Component.text("装着中", NamedTextColor.GOLD))))
                } else {
                    val lore = listOf(
                        labelled("費用", Messages.price(payments.describe(choice.cost))),
                        Component.empty(),
                        Component.text("クリックで変更", NamedTextColor.GREEN),
                    )
                    menu.button(at, described(look, name, lore)) {
                        buy({ done -> workshop.fit(player, menu.key, option, choice.id, done) }) { fresh, now -> choices(fresh, now, option) }
                    }
                }
            }
        }

        /** What the pages to pick from have in common: the way back to the first page, and the vehicle as it looks, under [heading]. */
        private fun picker(record: VehicleRecord, model: VehicleModel, heading: String) {
            menu.clear()
            menu.button(BACK_SLOT, item(Material.ARROW, Component.text("戻る", NamedTextColor.WHITE))) { turn(::overview) }
            menu.inventory.setItem(
                PREVIEW_SLOT,
                described(model.item(record.appearance, record.number), Component.text(heading, NamedTextColor.WHITE, TextDecoration.BOLD), emptyList()),
            )
        }

        /** Runs [purchase] for a click on a button, then draws [page] with the vehicle as it has become. */
        private fun buy(purchase: ((Boolean) -> Unit) -> Unit, page: (VehicleRecord, VehicleModel) -> Unit) {
            // The key may have left the player's hands since the screen was opened.
            if (!keys.holds(player, menu.key)) {
                player.closeInventory()
                return
            }
            Menu.click(player)
            purchase { bought ->
                if (bought) Menu.bought(player)
                turn(page)
            }
        }

        /** Loads the vehicle again and draws [page] with it, if [player] still has the screen open. */
        private fun turn(page: (VehicleRecord, VehicleModel) -> Unit) {
            lookup.lookUp(player, menu.key) { record ->
                if (player.openInventory.topInventory.holder !== menu) return@lookUp
                val model = record?.let { lookup.modelOf(player, it) }
                if (record == null || model == null) player.closeInventory() else page(record, model)
            }
        }
    }

    /** What players call the colour of colour slot [slot] of [record], a vehicle of [model]. */
    private fun colorName(model: VehicleModel, record: VehicleRecord, slot: Int): String =
        settings.paint.nameOf(model.colorOf(record.appearance, slot))

    private companion object {
        const val ROWS = 5

        val BACK_SLOT = slot(0, 0)
        val PREVIEW_SLOT = slot(0, 4)
        const val COLOR_ROW = 1
        const val OPTION_ROW = 2

        // How many buttons a row takes, a column left free at either side.
        const val PER_ROW = Menu.COLUMNS - 2

        // Where the things to pick from go: the four rows under the top one, a column left free at either side.
        val GRID = (1 until ROWS).flatMap { row -> (1 until Menu.COLUMNS - 1).map { column -> slot(row, column) } }

        /** The columns [count] buttons of a row stand in: around its middle, with a gap between them while there is room for one. */
        fun spread(count: Int): List<Int> {
            val middle = Menu.COLUMNS / 2
            val step = if (count <= 4) 2 else 1
            val first = middle - (count - 1) * step / 2
            return List(count) { first + it * step }
        }

        /** A piece of leather dyed [rgb], to show the colour by. */
        fun swatch(rgb: Int, name: Component, lore: List<Component>, glint: Boolean = false): ItemStack {
            val item = ItemStack(Material.LEATHER_HORSE_ARMOR)
            item.editMeta(LeatherArmorMeta::class.java) { meta ->
                meta.setColor(Color.fromRGB(rgb))
                // Neither what it is dyed nor what armour it would be is anything to do with the paint.
                meta.addItemFlags(ItemFlag.HIDE_DYE, ItemFlag.HIDE_ATTRIBUTES)
            }
            return described(item, name, lore, glint)
        }
    }
}

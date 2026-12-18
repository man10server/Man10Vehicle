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
 * 鍵を持っている人が使う、車のカスタム画面。最初のページには、車の今の見た目と、塗装できる色の枠、
 * 付け替えられるパーツを並べる。そのどれかをクリックすると、選べる色やパーツを費用つきで並べたページに切り替わる。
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

    /** [key] の車のカスタム画面を [player] に開く。[back] は、最初のページから戻るときの行き先。 */
    fun open(player: Player, key: KeyData, back: () -> Unit) {
        lookup.lookUp(player, key) { record ->
            val model = record?.let { lookup.modelOf(player, it) } ?: return@lookUp
            val menu = Menu(key, plugin, ROWS, Menu.title("カスタム", record.name))
            Visit(menu, player, back).overview(record, model)
            player.openInventory(menu.inventory)
        }
    }

    /** 1 人のプレイヤーがカスタム画面を開いている間のこと。開いた画面は 1 つのまま、その中でページを切り替える。 */
    private inner class Visit(val menu: Menu, val player: Player, val back: () -> Unit) {

        /** 最初のページ。車と、色の枠ごとのボタン、パーツごとのボタンを並べる。 */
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
            // パーツが 1 行に収まらないときは、2 行にできるだけ均等に分けて並べる。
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

        /** 色の枠 [slot] に塗る色を選ぶページ。 */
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
                        menu.buy(player, keys, { done -> workshop.paint(player, menu.key, slot, color, done) }) {
                            turn { fresh, now -> colors(fresh, now, slot) }
                        }
                    }
                }
            }
        }

        /** パーツ [option] の選択肢を選ぶページ。各選択肢は、それを付けたときの車の見た目で表示する。 */
        private fun choices(record: VehicleRecord, model: VehicleModel, option: Int) {
            val part = model.options.getOrNull(option) ?: return overview(record, model)
            picker(record, model, "${part.name}を選ぶ")
            val current = model.choiceOf(record.appearance, option)
            part.choices.zip(GRID).forEach { (choice, at) ->
                val name = Component.text(choice.name, NamedTextColor.WHITE, TextDecoration.BOLD)
                // クラクションは見た目に表れないので、選択肢は名前だけで見分ける。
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
                        menu.buy(player, keys, { done -> workshop.fit(player, menu.key, option, choice.id, done) }) {
                            turn { fresh, now -> choices(fresh, now, option) }
                        }
                    }
                }
            }
        }

        /** 選ぶページに共通の部分。最初のページへ戻るボタンと、[heading] を見出しにした車の今の見た目を置く。 */
        private fun picker(record: VehicleRecord, model: VehicleModel, heading: String) {
            menu.clear()
            menu.button(BACK_SLOT, item(Material.ARROW, Component.text("戻る", NamedTextColor.WHITE))) { turn(::overview) }
            menu.inventory.setItem(
                PREVIEW_SLOT,
                described(model.item(record.appearance, record.number), Component.text(heading, NamedTextColor.WHITE, TextDecoration.BOLD), emptyList()),
            )
        }

        /** [player] がまだ画面を開いていれば、車を読み込み直して [page] を描く。 */
        private fun turn(page: (VehicleRecord, VehicleModel) -> Unit) {
            lookup.lookUp(player, menu.key) { record ->
                if (player.openInventory.topInventory.holder !== menu) return@lookUp
                val model = record?.let { lookup.modelOf(player, it) }
                if (record == null || model == null) player.closeInventory() else page(record, model)
            }
        }
    }

    /** 車種 [model] の車 [record] で、色の枠 [slot] に塗られている色の、プレイヤー向けの名前。 */
    private fun colorName(model: VehicleModel, record: VehicleRecord, slot: Int): String =
        settings.paint.nameOf(model.colorOf(record.appearance, slot))

    private companion object {
        const val ROWS = 5

        val BACK_SLOT = slot(0, 0)
        val PREVIEW_SLOT = slot(0, 4)
        const val COLOR_ROW = 1
        const val OPTION_ROW = 2

        // 1 行に置けるボタンの数。両端の 1 列ずつは空けておく。
        const val PER_ROW = Menu.COLUMNS - 2

        // 選択肢を置く場所。一番上の行の下の 4 行で、両端の 1 列ずつは空けておく。
        val GRID = (1 until ROWS).flatMap { row -> (1 until Menu.COLUMNS - 1).map { column -> slot(row, column) } }

        /** 1 行に [count] 個のボタンを置くときの列。行の中央に寄せ、余裕があるうちはボタンの間を 1 列ずつ空ける。 */
        fun spread(count: Int): List<Int> {
            val middle = Menu.COLUMNS / 2
            val step = if (count <= 4) 2 else 1
            val first = middle - (count - 1) * step / 2
            return List(count) { first + it * step }
        }

        /** [rgb] に染めた革のアイテム。色見本として使う。 */
        fun swatch(rgb: Int, name: Component, lore: List<Component>, glint: Boolean = false): ItemStack {
            val item = ItemStack(Material.LEATHER_HORSE_ARMOR)
            item.editMeta(LeatherArmorMeta::class.java) { meta ->
                meta.setColor(Color.fromRGB(rgb))
                // 染めた色の情報も、防具としての性能も、塗装とは関係ないので表示しない。
                meta.addItemFlags(ItemFlag.HIDE_DYE, ItemFlag.HIDE_ATTRIBUTES)
            }
            return described(item, name, lore, glint)
        }
    }
}

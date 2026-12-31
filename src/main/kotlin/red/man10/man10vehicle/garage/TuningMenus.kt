package red.man10.man10vehicle.garage

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.plugin.Plugin
import red.man10.man10vehicle.command.Permissions
import red.man10.man10vehicle.config.Settings
import red.man10.man10vehicle.config.SettingsStore
import red.man10.man10vehicle.garage.Menu.Companion.described
import red.man10.man10vehicle.garage.Menu.Companion.item
import red.man10.man10vehicle.garage.Menu.Companion.labelled
import red.man10.man10vehicle.garage.Menu.Companion.slot
import red.man10.man10vehicle.storage.VehicleRecord
import red.man10.man10vehicle.message.Messages
import red.man10.man10vehicle.model.VehicleModel
import red.man10.man10vehicle.payment.Payments
import red.man10.man10vehicle.upgrade.Upgrade
import java.util.Locale
import java.util.UUID
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * 鍵を持っている人が使う、車の強化画面。レースゲームのガレージのような配置のチェスト画面にする。
 * 強化は 1 種類につき 1 列で、下から上へ埋まっていくレベルのメーターと、その下に次のレベルを買うボタンを置く。
 * 一番下の行は車体の耐久力と修理。隅のボタンからは、車の見た目を変えるカスタム画面に進める。
 */
class TuningMenus(
    private val plugin: Plugin,
    private val workshop: Workshop,
    private val lookup: VehicleLookup,
    private val keys: VehicleKeys,
    private val payments: Payments,
    private val store: SettingsStore,
    private val appearance: AppearanceMenus,
    private val history: HistoryRecorder,
) : Listener {

    private val settings: Settings get() = store.current

    // 画面を読み込み中のプレイヤー。ブロックへの 1 回のクリックで、画面が 2 回開かないようにする。
    private val opening = HashSet<UUID>()

    /** [key] の車の強化画面を [player] に開く。 */
    fun open(player: Player, key: KeyData) {
        if (!opening.add(player.uniqueId)) return
        lookup.lookUp(player, key) { record ->
            opening.remove(player.uniqueId)
            val model = record?.let { lookup.modelOf(player, it) } ?: return@lookUp
            val menu = Menu(key, plugin, ROWS, Menu.title("ガレージ", record.name))
            draw(menu, player, record, model)
            player.openInventory(menu.inventory)
        }
    }

    // Garage より先にクリックを処理する。Garage は、スニークしていないときのクリックで車を出したりしまったりする。
    @EventHandler(priority = EventPriority.LOW)
    fun onUse(event: PlayerInteractEvent) {
        if (event.action != Action.RIGHT_CLICK_AIR && event.action != Action.RIGHT_CLICK_BLOCK) return
        if (event.hand != EquipmentSlot.HAND || !event.player.isSneaking) return
        if (keys.readSpare(event.item) != null) {
            event.isCancelled = true
            event.player.sendMessage(Messages.error("合鍵ではガレージを開けません。マスターキーを使ってください。"))
            return
        }
        val key = keys.read(event.item) ?: return
        event.isCancelled = true
        // /vehicle tune と同じ画面なので、同じ権限が要る。
        if (!event.player.hasPermission(Permissions.USER)) {
            event.player.sendMessage(Messages.error("ガレージを開く権限がありません。"))
            return
        }
        open(event.player, key)
    }

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        opening.remove(event.player.uniqueId)
    }

    /** [player] がまだ [menu] を開いていれば、車を読み込み直して描き直す。 */
    private fun refresh(menu: Menu, player: Player) {
        lookup.lookUp(player, menu.key) { record ->
            if (player.openInventory.topInventory.holder !== menu) return@lookUp
            val model = record?.let { lookup.modelOf(player, it) }
            if (record == null || model == null) player.closeInventory() else draw(menu, player, record, model)
        }
    }

    private fun draw(menu: Menu, player: Player, record: VehicleRecord, model: VehicleModel) {
        val inventory = menu.inventory
        menu.clear()

        val left = (model.durability - record.damage).coerceAtLeast(0)
        inventory.setItem(
            INFO_SLOT,
            described(
                model.item(record.appearance),
                Component.text(record.name, NamedTextColor.WHITE, TextDecoration.BOLD),
                listOf(
                    labelled("車種", model.displayName),
                    labelled("ナンバー", record.plate),
                    labelled("耐久力", health(left, model.durability)),
                ) + Component.empty() + history.describe(record).map { (label, value) -> labelled(label, value) },
            ),
        )

        if (model.colors.isNotEmpty() || model.options.isNotEmpty()) {
            val paintShop = item(
                Material.BRUSH,
                Component.text("カスタム", NamedTextColor.AQUA, TextDecoration.BOLD),
                listOf(
                    Component.text("色やパーツを変えて見た目をカスタム", NamedTextColor.GRAY),
                    Component.empty(),
                    Component.text("クリックで開く", NamedTextColor.GREEN),
                ),
            )
            menu.button(APPEARANCE_SLOT, paintShop) { appearance.open(player, menu.key) { open(player, menu.key) } }
        }

        Upgrade.entries.zip(UPGRADE_COLUMNS).forEach { (upgrade, column) ->
            drawUpgrade(menu, player, record, model, upgrade, column)
        }
        drawDurability(menu, player, record, model, left)
    }

    /**
     * 強化 1 種類分の列。上の行に [upgrade] のメーター、その下に次のレベルを買うボタンを置く。
     * メーターのいちばん上の点いているランプを押すと、レベルを 1 つ下げる。
     */
    private fun drawUpgrade(menu: Menu, player: Player, record: VehicleRecord, model: VehicleModel, upgrade: Upgrade, column: Int) {
        val spec = settings.upgrade(upgrade)
        val level = record.tuning.level(upgrade)
        METER_LIGHTS.forEachIndexed { index, lit ->
            val step = index + 1
            val light = when {
                step > spec.maxLevel -> Menu.PANEL
                // いちばん上の点いているランプが、レベルを 1 つ下げるボタンを兼ねる。
                step == level -> item(
                    lit,
                    Component.text("${upgrade.displayName} Lv$step", NamedTextColor.WHITE),
                    listOf(
                        Component.text("強化済み", NamedTextColor.GREEN),
                        labelled("下げる費用", Messages.price(payments.describe(settings.downgradeCost(model, upgrade, level)))),
                        Component.empty(),
                        Component.text("クリックで Lv${level - 1} に下げる", NamedTextColor.YELLOW),
                    ),
                )
                step < level -> item(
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
            val at = slot(METER_BOTTOM_ROW - index, column)
            menu.inventory.setItem(at, light)
            if (step == level) {
                menu.buttons[at] = {
                    menu.buy(player, keys, { done -> workshop.downgrade(player, menu.key, upgrade, done) }) { refresh(menu, player) }
                }
            }
        }

        val lore = ArrayList<Component>()
        lore += describe(upgrade, settings.effect(model, upgrade, level), settings.effect(model, upgrade, level + 1).takeIf { level < spec.maxLevel })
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
            menu.buttons[button] = {
                menu.buy(player, keys, { done -> workshop.upgrade(player, menu.key, upgrade, done) }) { refresh(menu, player) }
            }
        }
    }

    /** 一番下の行。車体の残りの耐久力を示すバーと、修理するボタンを置く。 */
    private fun drawDurability(menu: Menu, player: Player, record: VehicleRecord, model: VehicleModel, left: Int) {
        val durability = model.durability
        val scrapped = record.damage >= durability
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
        // 廃車になる前に、なったときの費用が分かるようにする。
        val scrapCost = labelled("廃車時の修理費", Messages.price(payments.describe(settings.scrapCost(model))))
        if (record.damage > 0) {
            if (scrapped) lore += Component.text("廃車です。修理するまで出せません", NamedTextColor.RED)
            lore += labelled("費用", Messages.price(payments.describe(settings.repairCost(model, record.damage))))
            if (!scrapped) lore += scrapCost
            lore += Component.empty()
            lore += Component.text("クリックで修理", NamedTextColor.GREEN)
            menu.buttons[REPAIR_SLOT] = {
                menu.buy(player, keys, { done -> workshop.repair(player, menu.key, done) }) { refresh(menu, player) }
            }
        } else {
            lore += scrapCost
            lore += Component.empty()
            lore += Component.text("修理の必要はありません", NamedTextColor.GRAY)
        }
        menu.inventory.setItem(
            REPAIR_SLOT,
            item(Material.ANVIL, Component.text(if (scrapped) "廃車を修理" else "修理", NamedTextColor.AQUA, TextDecoration.BOLD), lore),
        )
    }

    /** [upgrade] の今の効果 [now] と、まだ買えるレベルが残っていれば次のレベルでの効果 [next]。 */
    private fun describe(upgrade: Upgrade, now: Double, next: Double?): Component {
        fun write(effect: Double): String = when {
            upgrade.multiplies -> String.format(Locale.ROOT, "x%.2f", effect)
            upgrade == Upgrade.KEY_GLINT -> if (effect > 0.0) "発光" else "なし"
            else -> "${(effect * 100).roundToInt()}%"
        }
        val what = when {
            upgrade.multiplies -> "性能"
            upgrade == Upgrade.KEY_GLINT -> "鍵"
            else -> "ダメージを防ぐ確率"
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

    /** 車体の残りの耐久力。残っている割合に応じて色を付ける。 */
    private fun health(left: Int, durability: Int): Component {
        val share = left.toDouble() / durability
        val color = when {
            share > 0.5 -> NamedTextColor.GREEN
            share > 0.25 -> NamedTextColor.YELLOW
            else -> NamedTextColor.RED
        }
        return Component.text("$left/$durability", color)
    }

    private companion object {
        const val ROWS = 6

        const val INFO_SLOT = 4
        val APPEARANCE_SLOT = slot(0, 8)

        // 強化の順に左から並べる。走りを変える 4 種類のあと、1 列空けて残りを置く。
        val UPGRADE_COLUMNS = listOf(1, 2, 3, 4, 6, 7)

        // タコメーターのように、レベル 1 でメーターの一番下の行が光り、レベルが上がるごとに 1 つ上の行が光る。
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
    }
}

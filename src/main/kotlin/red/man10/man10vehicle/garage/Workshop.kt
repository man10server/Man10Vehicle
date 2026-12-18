package red.man10.man10vehicle.garage

import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import red.man10.man10vehicle.config.Settings
import red.man10.man10vehicle.config.SettingsStore
import red.man10.man10vehicle.message.Messages
import red.man10.man10vehicle.model.Appearance
import red.man10.man10vehicle.model.PaintColor
import red.man10.man10vehicle.model.VehicleModel
import red.man10.man10vehicle.payment.Cost
import red.man10.man10vehicle.payment.Payments
import red.man10.man10vehicle.storage.Background
import red.man10.man10vehicle.storage.VehicleRecord
import red.man10.man10vehicle.storage.VehicleRepository
import red.man10.man10vehicle.upgrade.Upgrade
import red.man10.man10vehicle.vehicle.VehicleManager
import java.util.UUID
import java.util.logging.Level

/** What whoever holds the key of a vehicle can have done to it: upgrades, repairs and changes of its looks, each at its price. */
class Workshop(
    private val plugin: Plugin,
    private val repository: VehicleRepository,
    private val background: Background,
    private val lookup: VehicleLookup,
    private val keys: VehicleKeys,
    private val vehicles: VehicleManager,
    private val payments: Payments,
    private val store: SettingsStore,
) {

    private val settings: Settings get() = store.current

    // Vehicles an upgrade or a repair is being bought for, so that one price cannot buy two.
    private val buying = HashSet<UUID>()

    /** Shows [player] the vehicle [key] opens: its condition and upgrades, and what mending or improving them costs. */
    fun status(player: Player, key: KeyData) {
        lookup.lookUp(player, key) { record ->
            val model = record?.let { lookup.modelOf(player, it) } ?: return@lookUp
            player.sendMessage(
                Messages.header("「${record.name}」").append(Messages.note(" (${model.displayName} / ${record.plate})")),
            )
            val durability = model.durability
            val health = Messages.info("耐久力 ${(durability - record.damage).coerceAtLeast(0)}/$durability")
            player.sendMessage(
                if (record.damage == 0) {
                    health
                } else {
                    health.append(Messages.note("  修理: ")).append(Messages.price(payments.describe(settings.repairCost)))
                },
            )
            for (upgrade in Upgrade.entries) {
                val spec = settings.upgrade(upgrade)
                val level = record.tuning.level(upgrade)
                val line = Messages.info("${upgrade.displayName} Lv$level/${spec.maxLevel}")
                player.sendMessage(
                    if (level >= spec.maxLevel) {
                        line.append(Messages.note("  最大"))
                    } else {
                        line.append(Messages.note("  次のレベル: "))
                            .append(Messages.price(payments.describe(settings.upgradeCost(model, upgrade, level))))
                    },
                )
            }
            player.sendMessage(Messages.detail("カスタマイズは、鍵を持って /vehicle tune でできます。"))
        }
    }

    /**
     * Raises [upgrade] of the vehicle [key] opens by one level, for what that level costs [player].
     * [done] hears whether it went through, once that is settled.
     */
    fun upgrade(player: Player, key: KeyData, upgrade: Upgrade, done: (Boolean) -> Unit) {
        if (!buying.add(key.vehicleId)) return done(false)
        fun finish(bought: Boolean) {
            buying.remove(key.vehicleId)
            done(bought)
        }
        lookup.lookUp(player, key) { record ->
            val model = record?.let { lookup.modelOf(player, it) }
            val cost = model?.let { priceOf(player, record, it, upgrade) }
            if (record == null || model == null || cost == null || !payments.charge(player, cost)) return@lookUp finish(false)
            val level = record.tuning.level(upgrade)
            background.run({ repository.raise(record.id, upgrade, level) }) { result ->
                if (result.getOrDefault(false)) {
                    val tuning = record.tuning.with(upgrade, level + 1)
                    vehicles.retune(record.id, settings.performance(model, tuning), settings.toughness(tuning))
                    if (settings.keyGlints(tuning)) keys.glint(player, key)
                    player.sendMessage(
                        Messages.success("「${record.name}」の${upgrade.displayName}を Lv${level + 1} にしました。"),
                    )
                    finish(true)
                } else {
                    result.exceptionOrNull()?.let { e ->
                        plugin.logger.log(Level.SEVERE, "could not upgrade vehicle ${record.id}", e)
                    }
                    payments.refund(player, cost)
                    player.sendMessage(Messages.error("強化を保存できなかったため、費用はお返ししました。"))
                    finish(false)
                }
            }
        }
    }

    /**
     * Undoes all the damage to the vehicle [key] opens, for what a repair costs [player].
     * [done] hears whether it went through, once that is settled.
     */
    fun repair(player: Player, key: KeyData, done: (Boolean) -> Unit) {
        if (!buying.add(key.vehicleId)) return done(false)
        fun finish(bought: Boolean) {
            buying.remove(key.vehicleId)
            done(bought)
        }
        lookup.lookUp(player, key) { record ->
            val cost = settings.repairCost
            val refusal = when {
                record == null -> null
                record.damage == 0 -> Messages.warn("この車は傷んでいません。")
                else -> payments.shortfall(player, cost)
            }
            refusal?.let(player::sendMessage)
            if (record == null || refusal != null || !payments.charge(player, cost)) return@lookUp finish(false)
            background.run({ repository.setDamage(record.id, 0) }) { result ->
                if (result.isSuccess) {
                    vehicles.repair(record.id)
                    player.sendMessage(Messages.success("「${record.name}」を修理しました。"))
                } else {
                    plugin.logger.log(Level.SEVERE, "could not repair vehicle ${record.id}", result.exceptionOrNull())
                    payments.refund(player, cost)
                    player.sendMessage(Messages.error("修理を保存できなかったため、費用はお返ししました。"))
                }
                finish(result.isSuccess)
            }
        }
    }

    /**
     * Paints colour slot [slot] of the vehicle [key] opens in [color], for what a coat of paint costs [player].
     * [done] hears whether it went through, once that is settled.
     */
    fun paint(player: Player, key: KeyData, slot: Int, color: PaintColor, done: (Boolean) -> Unit) {
        restyle(player, key, done) { record, model ->
            val part = model.colors.getOrNull(slot) ?: return@restyle null
            if (model.colorOf(record.appearance, slot) == color.rgb) {
                player.sendMessage(Messages.warn("${part.name}はすでに${color.name}です。"))
                return@restyle null
            }
            Restyle(record.appearance.withColor(slot, color.rgb), settings.paint.cost, "${part.name}を${color.name}に塗装しました。")
        }
    }

    /**
     * Changes option [option] of the vehicle [key] opens to its choice called [choiceId], for what that choice
     * costs [player]. [done] hears whether it went through, once that is settled.
     */
    fun fit(player: Player, key: KeyData, option: Int, choiceId: String, done: (Boolean) -> Unit) {
        restyle(player, key, done) { record, model ->
            val part = model.options.getOrNull(option) ?: return@restyle null
            val choice = part.choices.find { it.id == choiceId } ?: return@restyle null
            if (model.choiceOf(record.appearance, option) === choice) {
                player.sendMessage(Messages.warn("${part.name}はすでに「${choice.name}」です。"))
                return@restyle null
            }
            Restyle(record.appearance.withChoice(option, choice.id), choice.cost, "${part.name}を「${choice.name}」に変更しました。")
        }
    }

    /** A change of looks that is about to be paid for: what the vehicle is to look like, the price, and what to say once it does. */
    private class Restyle(val appearance: Appearance, val cost: Cost, val news: String)

    /**
     * Changes the looks of the vehicle [key] opens, as [change] says for the vehicle as it is, for the price
     * that names. [change] answers null, after telling [player] why where they need telling, when there is
     * nothing to change. [done] hears whether the change went through, once that is settled.
     */
    private fun restyle(player: Player, key: KeyData, done: (Boolean) -> Unit, change: (VehicleRecord, VehicleModel) -> Restyle?) {
        if (!buying.add(key.vehicleId)) return done(false)
        fun finish(bought: Boolean) {
            buying.remove(key.vehicleId)
            done(bought)
        }
        lookup.lookUp(player, key) { record ->
            val model = record?.let { lookup.modelOf(player, it) }
            val wanted = model?.let { change(record, it) }
            if (record == null || model == null || wanted == null) return@lookUp finish(false)
            val shortfall = payments.shortfall(player, wanted.cost)
            if (shortfall != null || !payments.charge(player, wanted.cost)) {
                shortfall?.let(player::sendMessage)
                return@lookUp finish(false)
            }
            background.run({ repository.setAppearance(record.id, wanted.appearance) }) { result ->
                if (result.isSuccess) {
                    vehicles.restyle(record.id, model.look(wanted.appearance, record.number), model.hornOf(wanted.appearance))
                    player.sendMessage(Messages.success(wanted.news))
                } else {
                    plugin.logger.log(Level.SEVERE, "could not store the looks of vehicle ${record.id}", result.exceptionOrNull())
                    payments.refund(player, wanted.cost)
                    player.sendMessage(Messages.error("変更を保存できなかったため、費用はお返ししました。"))
                }
                finish(result.isSuccess)
            }
        }
    }

    /** What the next level of [upgrade] costs for [record], a vehicle of [model], or null after telling [player] why they cannot have it. */
    private fun priceOf(player: Player, record: VehicleRecord, model: VehicleModel, upgrade: Upgrade): Cost? {
        val spec = settings.upgrade(upgrade)
        val level = record.tuning.level(upgrade)
        if (level >= spec.maxLevel) {
            player.sendMessage(Messages.error("${upgrade.displayName}はこれ以上強化できません。"))
            return null
        }
        val cost = settings.upgradeCost(model, upgrade, level)
        val shortfall = payments.shortfall(player, cost) ?: return cost
        player.sendMessage(shortfall)
        return null
    }
}

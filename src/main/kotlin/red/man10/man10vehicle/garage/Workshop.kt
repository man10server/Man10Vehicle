package red.man10.man10vehicle.garage

import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import red.man10.man10vehicle.config.Settings
import red.man10.man10vehicle.config.SettingsStore
import red.man10.man10vehicle.message.Messages
import red.man10.man10vehicle.payment.Cost
import red.man10.man10vehicle.payment.Payments
import red.man10.man10vehicle.storage.Background
import red.man10.man10vehicle.storage.VehicleRecord
import red.man10.man10vehicle.storage.VehicleRepository
import red.man10.man10vehicle.upgrade.Upgrade
import red.man10.man10vehicle.vehicle.VehicleManager
import java.util.UUID
import java.util.logging.Level

/** What whoever holds the key of a vehicle can have done to it: upgrades and repairs, each at its price. */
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
            if (record == null) return@lookUp
            player.sendMessage(
                Messages.header("「${record.name}」").append(Messages.note(" (${record.type.displayName}車 / ${record.plate})")),
            )
            val durability = settings.body(record.type).durability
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
                            .append(Messages.price(payments.describe(settings.upgradeCost(record.type, upgrade, level))))
                    },
                )
            }
            player.sendMessage(Messages.detail("強化と修理は、鍵を持って /vehicle tune でできます。"))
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
            val cost = record?.let { priceOf(player, it, upgrade) }
            if (record == null || cost == null || !payments.charge(player, cost)) return@lookUp finish(false)
            val level = record.tuning.level(upgrade)
            background.run({ repository.raise(record.id, upgrade, level) }) { result ->
                if (result.getOrDefault(false)) {
                    val tuning = record.tuning.with(upgrade, level + 1)
                    vehicles.retune(record.id, settings.performance(record.type, tuning), settings.toughness(tuning))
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
                else -> payments.refusal(player, cost)?.append(Messages.note(" 必要: "))
                    ?.append(Messages.price(payments.describe(cost)))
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

    /** What the next level of [upgrade] costs for [record], or null after telling [player] why they cannot have it. */
    private fun priceOf(player: Player, record: VehicleRecord, upgrade: Upgrade): Cost? {
        val spec = settings.upgrade(upgrade)
        val level = record.tuning.level(upgrade)
        if (level >= spec.maxLevel) {
            player.sendMessage(Messages.error("${upgrade.displayName}はこれ以上強化できません。"))
            return null
        }
        val cost = settings.upgradeCost(record.type, upgrade, level)
        val refusal = payments.refusal(player, cost) ?: return cost
        player.sendMessage(
            refusal.append(Messages.note(" 必要: ")).append(Messages.price(payments.describe(cost))),
        )
        return null
    }
}

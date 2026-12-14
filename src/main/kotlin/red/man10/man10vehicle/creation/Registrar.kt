package red.man10.man10vehicle.creation

import net.kyori.adventure.text.Component
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.plugin.Plugin
import red.man10.man10vehicle.body.BodyDesign
import red.man10.man10vehicle.body.BodyType
import red.man10.man10vehicle.config.Settings
import red.man10.man10vehicle.config.SettingsStore
import red.man10.man10vehicle.garage.VehicleKeys
import red.man10.man10vehicle.message.Messages
import red.man10.man10vehicle.payment.Payments
import red.man10.man10vehicle.selection.Region
import red.man10.man10vehicle.storage.Background
import red.man10.man10vehicle.storage.VehicleRecord
import red.man10.man10vehicle.storage.VehicleRepository
import java.time.LocalDateTime
import java.util.UUID
import java.util.logging.Level

/** Turns a build into a registered vehicle: takes its price and its blocks, stores it and hands out its key. */
class Registrar(
    private val plugin: Plugin,
    private val repository: VehicleRepository,
    private val background: Background,
    private val keys: VehicleKeys,
    private val payments: Payments,
    private val store: SettingsStore,
) {

    private val settings: Settings get() = store.current

    /** What registering a build as a vehicle of class [type] costs, the way players read it. */
    fun describeCost(type: BodyType): Component = payments.describe(settings.body(type).registrationCost)

    /**
     * Registers [design], built in [region], as a vehicle called [name] and gives [player] its key,
     * for what registering a vehicle of its class costs. The blocks of the build are taken in exchange,
     * once the vehicle is safely stored. [onRegistered] runs after that, and not at all when
     * the vehicle could not be stored. False, with nothing done, when [player] could not pay
     * or may not break the blocks of the build where they stand.
     */
    fun register(player: Player, region: Region, design: BodyDesign, name: String, onRegistered: () -> Unit): Boolean {
        val cost = settings.body(design.type).registrationCost
        val refusal = payments.refusal(player, cost)
        // Asked only of someone who can pay, and before they do: to the plugins that answer,
        // the question is the blocks being broken.
        if (refusal == null && !mayBreak(player, region)) {
            player.sendMessage(Messages.error("ここのブロックは壊せないため、登録できません。"))
            return false
        }
        if (refusal != null || !payments.charge(player, cost)) {
            player.sendMessage(
                (refusal ?: Messages.error("登録費用を支払えませんでした。"))
                    .append(Messages.note(" 登録費用: "))
                    .append(Messages.price(payments.describe(cost))),
            )
            return false
        }
        val id = UUID.randomUUID()
        val bytes = design.toBytes()
        val creator = player.uniqueId
        background.run({ repository.insert(id, name, design.type, bytes, creator, LocalDateTime.now()) }) { result ->
            val record = result.getOrElse { e ->
                plugin.logger.log(Level.SEVERE, "could not store vehicle $id", e)
                payments.refund(player, cost)
                player.sendMessage(Messages.error("データベースに保存できず、登録できませんでした。"))
                player.sendMessage(Messages.detail("費用はお返ししました。"))
                return@run
            }
            clear(region)
            give(player, region, record)
            player.sendMessage(
                Messages.success("「${record.name}」を登録し、鍵を渡しました。").append(Messages.note(" (ナンバー ${record.plate})")),
            )
            player.sendMessage(Messages.detail("鍵を持って右クリックすると車が出ます。"))
            onRegistered()
        }
        return true
    }

    /**
     * Whether [player] may break every block in [region], going by what the plugins that protect land,
     * such as WorldGuard, say to them breaking it. Stops at the first block they may not break.
     */
    private fun mayBreak(player: Player, region: Region): Boolean =
        region.blocks.filterNot { it.type.isAir }.all { block ->
            val event = BlockBreakEvent(block, player)
            // The build is taken, not mined: whoever goes on to handle the event has nothing to drop.
            event.isDropItems = false
            event.expToDrop = 0
            event.callEvent()
        }

    /** Takes the build away. Nothing drops, and neighbouring blocks are left as they are. */
    private fun clear(region: Region) {
        region.blocks.forEach { it.setType(Material.AIR, false) }
    }

    /** Hands [player] the key, or leaves it where the build stood when they cannot take it. */
    private fun give(player: Player, region: Region, record: VehicleRecord) {
        val key = keys.create(record, player.name, settings.keyGlints(record.tuning))
        val left = if (player.isOnline) player.inventory.addItem(key).values else listOf(key)
        if (left.isEmpty()) return
        val site = Location(
            region.world,
            (region.minX + region.maxX + 1) / 2.0,
            region.minY.toDouble(),
            (region.minZ + region.maxZ + 1) / 2.0,
        )
        left.forEach { region.world.dropItem(site, it) }
        if (player.isOnline) {
            player.sendMessage(Messages.warn("持ち物がいっぱいなので、鍵を建築の跡に落としました。"))
        }
    }
}

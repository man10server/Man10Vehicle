package red.man10.man10vehicle.garage

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import red.man10.man10vehicle.config.Settings
import red.man10.man10vehicle.config.SettingsStore
import red.man10.man10vehicle.message.Messages
import red.man10.man10vehicle.model.VehicleModel
import red.man10.man10vehicle.payment.Payments
import red.man10.man10vehicle.storage.Background
import red.man10.man10vehicle.storage.VehicleRecord
import red.man10.man10vehicle.storage.VehicleRepository
import java.time.LocalDateTime
import java.util.UUID
import java.util.logging.Level

/**
 * Where vehicles come from: players buy one of the models on offer, and administrators hand them out.
 * Either way the vehicle is registered for the player who gets it, and they are given its key.
 */
class Dealer(
    private val plugin: Plugin,
    private val repository: VehicleRepository,
    private val background: Background,
    private val keys: VehicleKeys,
    private val payments: Payments,
    private val store: SettingsStore,
) {

    private val settings: Settings get() = store.current

    /** Shows [player] the models on offer, each with its price and a button that starts buying it. */
    fun showCatalog(player: Player) {
        val models = settings.models.values
        if (models.isEmpty()) {
            player.sendMessage(Messages.warn("販売中の車はありません。"))
            return
        }
        player.sendMessage(Messages.header("販売中の車"))
        for (model in models) {
            val command = "/vehicle buy ${model.id}"
            player.sendMessage(
                // Only put in the chat box: sending it is what buys the vehicle.
                Messages.line(Messages.button("購入", command, "クリックで購入コマンドを入力").clickEvent(ClickEvent.suggestCommand(command)))
                    .append(Component.text(" ${model.displayName}", NamedTextColor.WHITE))
                    .append(Messages.note(" ${model.seats.size}人乗り / "))
                    .append(Messages.price(payments.describe(model.price))),
            )
        }
        player.sendMessage(Messages.detail("/vehicle buy <車種> [名前] で購入できます。"))
    }

    /** Sells [player] a vehicle of [model] for its price, called [givenName] or after its model. */
    fun buy(player: Player, model: VehicleModel, givenName: String?) {
        val name = givenName?.trim() ?: model.displayName
        if (name.isEmpty() || name.length > MAX_NAME_LENGTH || name.any { it.isISOControl() || it == '§' }) {
            player.sendMessage(
                Messages.error("車の名前は $MAX_NAME_LENGTH 文字以内にしてください。").append(Messages.note(" (装飾コードは使えません)")),
            )
            return
        }
        val cost = model.price
        val shortfall = payments.shortfall(player, cost)
        if (shortfall != null || !payments.charge(player, cost)) {
            player.sendMessage(shortfall ?: Messages.error("代金を支払えませんでした。"))
            return
        }
        register(player, model, name) { record ->
            if (record == null) {
                payments.refund(player, cost)
                player.sendMessage(Messages.error("データベースに保存できず、購入できませんでした。"))
                player.sendMessage(Messages.detail("代金はお返ししました。"))
            } else {
                player.sendMessage(
                    Messages.success("「${record.name}」を購入し、鍵を渡しました。").append(Messages.note(" (ナンバー ${record.plate})")),
                )
                player.sendMessage(Messages.detail("鍵を持って右クリックすると車が出ます。"))
            }
        }
    }

    /** Registers a vehicle of [model] for [receiver] at no cost and gives them its key, telling [sender] how it went. */
    fun give(sender: CommandSender, receiver: Player, model: VehicleModel) {
        register(receiver, model, model.displayName) { record ->
            if (record == null) {
                sender.sendMessage(Messages.error(Messages.DATABASE_DOWN))
                return@register
            }
            receiver.sendMessage(
                Messages.success("「${record.name}」の鍵を受け取りました。").append(Messages.note(" (ナンバー ${record.plate})")),
            )
            receiver.sendMessage(Messages.detail("鍵を持って右クリックすると車が出ます。"))
            if (sender != receiver) {
                sender.sendMessage(Messages.success("${receiver.name} に「${record.name}」(${record.plate}) を渡しました。"))
            }
        }
    }

    /**
     * Registers a vehicle of [model] called [name] for [player] and gives them its key. [then] hears
     * of the vehicle once that is done, or null when it could not be stored.
     */
    private fun register(player: Player, model: VehicleModel, name: String, then: (VehicleRecord?) -> Unit) {
        val id = UUID.randomUUID()
        val registrant = player.uniqueId
        background.run({ repository.insert(id, name, model.id, registrant, LocalDateTime.now()) }) { result ->
            val record = result.getOrElse { e ->
                plugin.logger.log(Level.SEVERE, "could not store vehicle $id", e)
                return@run then(null)
            }
            val key = keys.create(record, model.displayName, player.name, settings.keyGlints(record.tuning))
            // Someone who has left meanwhile finds the key where they stood.
            val left = if (player.isOnline) player.inventory.addItem(key).values else listOf(key)
            left.forEach { player.world.dropItem(player.location, it) }
            then(record)
            if (left.isNotEmpty() && player.isOnline) {
                player.sendMessage(Messages.warn("持ち物がいっぱいなので、鍵を足元に落としました。"))
            }
        }
    }

    private companion object {
        const val MAX_NAME_LENGTH = 32
    }
}

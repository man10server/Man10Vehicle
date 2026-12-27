package red.man10.man10vehicle.garage

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import red.man10.man10vehicle.giveOrDrop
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
 * 車の入手口。プレイヤーは販売中の車種から買い、管理者は車を配る。
 * どちらの場合も、受け取ったプレイヤーを登録者として車を登録し、その人に鍵を渡す。
 */
class Dealer(
    private val plugin: Plugin,
    private val repository: VehicleRepository,
    private val background: Background,
    private val keys: VehicleKeys,
    private val payments: Payments,
    private val store: SettingsStore,
) {

    private val delivery = Delivery(plugin)

    private val settings: Settings get() = store.current

    /** 販売中の車種を [player] に表示する。車種ごとに費用と、購入を始めるボタンを付ける。 */
    fun showCatalog(player: Player) {
        val models = settings.models.values.filter { it.forSale }
        if (models.isEmpty()) {
            player.sendMessage(Messages.warn("販売中の車はありません。"))
            return
        }
        player.sendMessage(Messages.header("販売中の車"))
        for (model in models) {
            val command = "/vehicle buy ${model.id}"
            player.sendMessage(
                // クリックではチャット欄にコマンドを入れるだけにする。送信した時点で購入になるため。
                Messages.line(Messages.button("購入", command, "クリックで購入コマンドを入力").clickEvent(ClickEvent.suggestCommand(command)))
                    .append(Component.text(" ${model.displayName}", NamedTextColor.WHITE))
                    .append(Messages.note(" ${model.seats.size}人乗り / "))
                    .append(Messages.price(payments.describe(model.price))),
            )
        }
        player.sendMessage(Messages.detail("/vehicle buy <車種> [名前] で購入！"))
    }

    /** 車種 [model] の車をその費用で [player] に売る。車の名前は [givenName]、なければ車種の名前にする。 */
    fun buy(player: Player, model: VehicleModel, givenName: String?) {
        if (!model.forSale) {
            player.sendMessage(Messages.error("この車は販売していません。"))
            return
        }
        val name = givenName?.trim() ?: model.displayName
        if (name.isEmpty() || name.length > MAX_NAME_LENGTH || name.any { it.isISOControl() || it == '§' }) {
            player.sendMessage(
                Messages.error("車の名前は $MAX_NAME_LENGTH 文字までです。").append(Messages.note(" (装飾コードは使えません)")),
            )
            return
        }
        val cost = model.price
        val shortfall = payments.shortfall(player, cost)
        if (shortfall != null || !payments.charge(player, cost)) {
            player.sendMessage(shortfall ?: Messages.error("支払いに失敗しました。"))
            return
        }
        register(player, model, name) { record ->
            if (record == null) {
                payments.refund(player, cost)
                player.sendMessage(Messages.error("データベースに保存できず購入できませんでした。"))
                player.sendMessage(Messages.detail("代金は返金しました。"))
            } else {
                delivery.celebrate(player, model)
                player.sendMessage(
                    Messages.success("「${record.name}」を購入しました。").append(Messages.note(" (ナンバー ${record.plate})")),
                )
                player.sendMessage(Messages.detail("鍵を持って右クリックで車が出ます！"))
            }
        }
    }

    /** 車種 [model] の車を無料で [receiver] に登録して鍵を渡し、結果を [sender] に伝える。 */
    fun give(sender: CommandSender, receiver: Player, model: VehicleModel) {
        register(receiver, model, model.displayName) { record ->
            if (record == null) {
                sender.sendMessage(Messages.error(Messages.DATABASE_DOWN))
                return@register
            }
            receiver.sendMessage(
                Messages.success("「${record.name}」の鍵を受け取りました。").append(Messages.note(" (ナンバー ${record.plate})")),
            )
            receiver.sendMessage(Messages.detail("鍵を持って右クリックで車が出ます！"))
            if (sender != receiver) {
                sender.sendMessage(Messages.success("${receiver.name} に「${record.name}」(${record.plate}) を渡しました。"))
            }
        }
    }

    /**
     * 車種 [model] の車を [name] という名前で [player] に登録し、鍵を渡す。
     * 終わったら [then] に車を渡す。データベースに保存できなかったときは null を渡す。
     */
    private fun register(player: Player, model: VehicleModel, name: String, then: (VehicleRecord?) -> Unit) {
        val id = UUID.randomUUID()
        val registrant = player.uniqueId
        background.run({ repository.insert(id, name, model.id, registrant, LocalDateTime.now()) }) { result ->
            val record = result.getOrElse { e ->
                plugin.logger.log(Level.SEVERE, "車 $id を登録できませんでした", e)
                return@run then(null)
            }
            val key = keys.create(record, model.displayName, player.name, settings.keyGlints(record.tuning))
            // 登録中にログアウトした人には、最後にいた場所に鍵を落としておく。
            val dropped = player.giveOrDrop(key)
            then(record)
            if (dropped && player.isOnline) {
                player.sendMessage(Messages.warn("持ち物がいっぱいなので鍵を足元に落としました。"))
            }
        }
    }

    private companion object {
        const val MAX_NAME_LENGTH = 32
    }
}

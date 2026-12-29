package red.man10.man10vehicle.garage

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.plugin.Plugin
import red.man10.man10vehicle.current
import red.man10.man10vehicle.giveOrDrop
import red.man10.man10vehicle.config.Settings
import red.man10.man10vehicle.config.SettingsStore
import red.man10.man10vehicle.message.Messages
import red.man10.man10vehicle.model.VehicleModel
import red.man10.man10vehicle.payment.Payment
import red.man10.man10vehicle.payment.PaymentKind
import red.man10.man10vehicle.payment.Payments
import red.man10.man10vehicle.storage.Background
import red.man10.man10vehicle.storage.VehicleRecord
import red.man10.man10vehicle.storage.VehicleRepository
import java.time.LocalDateTime
import java.util.UUID
import java.util.logging.Level

/**
 * 車の入手口。プレイヤーは販売中の車種から買うか、納車券を車と交換し、管理者は車を配る。
 * どの場合も、受け取ったプレイヤーを登録者として車を登録し、その人に鍵を渡す。
 */
class Dealer(
    private val plugin: Plugin,
    private val repository: VehicleRepository,
    private val background: Background,
    private val keys: VehicleKeys,
    private val vouchers: Vouchers,
    private val payments: Payments,
    private val store: SettingsStore,
) : Listener {

    private val delivery = Delivery(plugin)

    // 納車券を最後に右クリックした tick。
    private val lastUse = HashMap<UUID, Int>()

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
        val payment = if (shortfall == null) payments.charge(player, PaymentKind.PURCHASE, cost) else null
        if (payment == null) {
            player.sendMessage(shortfall ?: Messages.error("支払いに失敗しました。"))
            return
        }
        register(player, model, name, payment) { buyer, record ->
            if (record == null) {
                val refunded = payments.refund(buyer, cost)
                buyer.sendMessage(Messages.error("データベースに保存できず購入できませんでした。"))
                buyer.sendMessage(if (refunded) Messages.detail("代金は返金しました。") else Messages.error("代金を返金できませんでした。運営に連絡してください。"))
            } else {
                delivery.celebrate(buyer, model)
                buyer.sendMessage(
                    Messages.success("「${record.name}」を購入しました。").append(Messages.note(" (ナンバー ${record.plate})")),
                )
                guide(buyer)
            }
        }
    }

    /** 車種 [model] の納車券を [amount] 枚、[receiver] に渡す。持ちきれない分は足元に落とす。 */
    fun giveVouchers(sender: CommandSender, receiver: Player, model: VehicleModel, amount: Int) {
        var left = amount
        while (left > 0) {
            val size = minOf(left, vouchers.stackSize)
            receiver.giveOrDrop(vouchers.create(model, size))
            left -= size
        }
        val name = vouchers.nameOf(model)
        receiver.sendMessage(Messages.success("「$name」を $amount 枚受け取りました。"))
        if (sender != receiver) {
            sender.sendMessage(Messages.success("${receiver.name} に「$name」を $amount 枚渡しました。"))
        }
    }

    @EventHandler
    fun onUse(event: PlayerInteractEvent) {
        if (event.action != Action.RIGHT_CLICK_AIR && event.action != Action.RIGHT_CLICK_BLOCK) return
        val modelId = vouchers.read(event.item) ?: return
        // 納車券は使うとなくなるので、チェストやドアを開けるつもりのクリックでは使わない。
        @Suppress("DEPRECATION") // 正確ではないブロックがあるという理由の非推奨。代わりになるものはない。
        val opens = event.clickedBlock?.type?.isInteractable == true
        if (opens && !event.player.isSneaking) return
        event.isCancelled = true
        if (event.hand != EquipmentSlot.HAND) return
        val player = event.player
        // 右クリックを押し続けると、クリックが続けて届く。重ねて持っている納車券を、まとめて使ってしまわないようにする。
        val now = plugin.server.currentTick
        val last = lastUse.put(player.uniqueId, now)
        if (last != null && now - last < VOUCHER_COOLDOWN_TICKS) return
        redeem(player, modelId)
    }

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        lastUse.remove(event.player.uniqueId)
    }

    /** [player] が利き手に持っている、車種 [modelId] の納車券 1 枚を、その車種の車と交換する。使用済みの納車券を手元に残す。 */
    private fun redeem(player: Player, modelId: String) {
        val model = settings.model(modelId)
        if (model == null) {
            player.sendMessage(Messages.error("この納車券は今は使えません。"))
            return
        }
        val held = player.inventory.itemInMainHand
        val voucher = held.asOne()
        // 登録を待つ間に同じ券をもう一度使えないように、先に受け取る。
        held.subtract()
        // 使用済みの券は、鍵より先に渡す。最後の 1 枚で空いた手に鍵が入ると、押し続けている右クリックで車が出てしまう。
        val leaveUsed = { record: VehicleRecord ->
            player.giveOrDrop(vouchers.used(model, record, player.name))
            Unit
        }
        register(player, model, model.displayName, beforeKey = leaveUsed) { user, record ->
            if (record == null) {
                user.giveOrDrop(voucher)
                user.sendMessage(Messages.error("納車できませんでした。納車券はお返しします。"))
                return@register
            }
            delivery.celebrate(user, model)
            user.sendMessage(
                Messages.success("「${record.name}」を受け取りました。").append(Messages.note(" (ナンバー ${record.plate})")),
            )
            guide(user)
        }
    }

    /** 車種 [model] の車を無料で [receiver] に登録して鍵を渡し、結果を [sender] に伝える。 */
    fun give(sender: CommandSender, receiver: Player, model: VehicleModel) {
        register(receiver, model, model.displayName) { owner, record ->
            if (record == null) {
                sender.sendMessage(Messages.error(Messages.DATABASE_DOWN))
                return@register
            }
            owner.sendMessage(
                Messages.success("「${record.name}」の鍵を受け取りました。").append(Messages.note(" (ナンバー ${record.plate})")),
            )
            guide(owner)
            if (sender != receiver) {
                sender.sendMessage(Messages.success("${receiver.name} に「${record.name}」(${record.plate}) を渡しました。"))
            }
        }
    }

    /**
     * 車種 [model] の車を [name] という名前で [player] に登録し、鍵を渡す。買った車なら、その支払いを [payment] に渡す。
     * 鍵を渡す直前に、車を [beforeKey] に渡す。終わったら [then] に、その人のいまの [Player] と車を渡す。
     * データベースに保存できなかったときは、車の代わりに null を渡す。
     */
    private fun register(
        player: Player,
        model: VehicleModel,
        name: String,
        payment: Payment? = null,
        beforeKey: (VehicleRecord) -> Unit = {},
        then: (Player, VehicleRecord?) -> Unit,
    ) {
        val id = UUID.randomUUID()
        val registrant = player.uniqueId
        background.run({ repository.insert(id, name, model.id, registrant, LocalDateTime.now(), payment) }) { result ->
            val receiver = player.current()
            val record = result.getOrElse { e ->
                plugin.logger.log(Level.SEVERE, "車 $id を登録できませんでした", e)
                return@run then(receiver, null)
            }
            beforeKey(record)
            val key = keys.create(record, model.displayName, player.name, settings.keyGlints(record.tuning))
            // 登録中にログアウトした人には、最後にいた場所に鍵を落としておく。
            val dropped = receiver.giveOrDrop(key)
            then(receiver, record)
            if (dropped && receiver.isOnline) {
                receiver.sendMessage(Messages.warn("持ち物がいっぱいなので鍵を足元に落としました。"))
            }
        }
    }

    /** 車を受け取った [player] に、車の出し方と、走らせる前に知っておくべきことを伝える。 */
    private fun guide(player: Player) {
        player.sendMessage(Messages.detail("鍵を持って右クリックで車が出ます！"))
        if (settings.sinkDepth > 0.0) {
            player.sendMessage(Messages.line(Component.text("水や溶岩に入ると一発で廃車になります！", NamedTextColor.RED, TextDecoration.BOLD)))
        }
    }

    private companion object {
        const val MAX_NAME_LENGTH = 32

        // 前の右クリックからこれだけ空いていなければ、押し続けているとみなす。
        const val VOUCHER_COOLDOWN_TICKS = 10
    }
}

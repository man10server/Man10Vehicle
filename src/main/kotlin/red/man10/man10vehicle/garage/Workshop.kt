package red.man10.man10vehicle.garage

import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import red.man10.man10vehicle.current
import red.man10.man10vehicle.config.Settings
import red.man10.man10vehicle.config.SettingsStore
import red.man10.man10vehicle.message.Messages
import red.man10.man10vehicle.model.Appearance
import red.man10.man10vehicle.model.PaintColor
import red.man10.man10vehicle.model.VehicleModel
import red.man10.man10vehicle.payment.Cost
import red.man10.man10vehicle.payment.Payment
import red.man10.man10vehicle.payment.PaymentKind
import red.man10.man10vehicle.payment.Payments
import red.man10.man10vehicle.storage.Background
import red.man10.man10vehicle.storage.VehicleRecord
import red.man10.man10vehicle.storage.VehicleRepository
import red.man10.man10vehicle.upgrade.Upgrade
import red.man10.man10vehicle.vehicle.VehicleManager
import java.util.UUID
import java.util.logging.Level

/** 鍵を持っている人が車に対してできること（強化・修理・見た目の変更）を、費用を取って実行する。 */
class Workshop(
    private val plugin: Plugin,
    private val repository: VehicleRepository,
    private val background: Background,
    private val lookup: VehicleLookup,
    private val keys: VehicleKeys,
    private val vehicles: VehicleManager,
    private val payments: Payments,
    private val history: HistoryRecorder,
    private val parking: Parking,
    private val store: SettingsStore,
) {

    private val settings: Settings get() = store.current

    // 購入の処理が進行中の車。1 回分の代金で 2 回買えてしまわないように、同じ車の購入は 1 つずつ通す。
    private val buying = HashSet<UUID>()

    /** [key] の車の状態（車歴、耐久力、強化のレベル）と、修理・強化の費用を [player] に表示する。 */
    fun status(player: Player, key: KeyData) {
        lookup.lookUp(player, key) { record ->
            val model = record?.let { lookup.modelOf(player, it) } ?: return@lookUp
            background.run(record.id, { repository.listSpares(record.id) }) { result ->
                val spares = result.getOrElse { e ->
                    plugin.logger.log(Level.SEVERE, "車 ${record.id} の合鍵を読み込めませんでした", e)
                    player.sendMessage(Messages.error(Messages.DATABASE_DOWN))
                    return@run
                }
                showStatus(player, record, model, spares.count { it.isUsable })
            }
        }
    }

    /** 車種が [model] の車 [record] の状態を [player] に表示する。[spares] は使える合鍵の数。 */
    private fun showStatus(player: Player, record: VehicleRecord, model: VehicleModel, spares: Int) {
        player.sendMessage(
            Messages.header("「${record.name}」").append(Messages.note(" (${model.displayName} / ${record.plate})")),
        )
        for ((label, value) in history.describe(record)) {
            player.sendMessage(Messages.info(label).append(Messages.note("  $value")))
        }
        // 車を譲り受けた人が、前の持ち主の作った合鍵に気づけるようにする。
        val spareNote = if (spares == 0) "なし" else "有効 $spares 本 (/vehicle key list で確認)"
        player.sendMessage(Messages.info("合鍵").append(Messages.note("  $spareNote")))
        val durability = model.durability
        val health = Messages.info("耐久力 ${(durability - record.damage).coerceAtLeast(0)}/$durability")
        val repair = Messages.price(payments.describe(settings.repairCost(model, record.damage)))
        player.sendMessage(
            when {
                record.damage == 0 -> health
                record.damage >= durability -> health.append(Messages.note("  廃車  修理: ")).append(repair)
                else -> health.append(Messages.note("  修理: ")).append(repair)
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
        player.sendMessage(Messages.detail("鍵を持って /vehicle tune で強化やカスタムができます。"))
    }

    /**
     * [key] の車の [upgrade] を 1 レベル上げ、その費用を [player] から取る。
     * 成否が決まったら [done] に伝える。
     */
    fun upgrade(player: Player, key: KeyData, upgrade: Upgrade, done: (Boolean) -> Unit) {
        purchase(player, key, done) { finish ->
            load(player, key, finish) { record ->
                val model = record?.let { lookup.modelOf(player, it) }
                val cost = model?.let { priceOf(player, record, it, upgrade) }
                if (record == null || model == null || cost == null) return@load finish(false)
                val level = record.tuning.level(upgrade)
                // 同じ強化が同時に買われてレベルがすでに変わっていたら、raise は false を返す。
                payAndSave(player, record.id, PaymentKind.UPGRADE, cost, "強化", "強化", finish, { repository.raise(record.id, upgrade, level, it) }) { buyer ->
                    val tuning = record.tuning.with(upgrade, level + 1)
                    vehicles.retune(record.id, tuning, settings.performance(model, tuning), settings.toughness(tuning))
                    if (settings.keyGlints(tuning)) keys.glint(buyer, key)
                    buyer.sendMessage(Messages.success("「${record.name}」の${upgrade.displayName}を Lv${level + 1} に強化しました。"))
                }
            }
        }
    }

    /**
     * [key] の車の [upgrade] を 1 レベル下げ、その費用を [player] から取る。
     * 成否が決まったら [done] に伝える。
     */
    fun downgrade(player: Player, key: KeyData, upgrade: Upgrade, done: (Boolean) -> Unit) {
        purchase(player, key, done) { finish ->
            load(player, key, finish) { record ->
                val model = record?.let { lookup.modelOf(player, it) }
                if (record == null || model == null) return@load finish(false)
                val level = record.tuning.level(upgrade)
                val reachable = 1..settings.upgrade(upgrade).maxLevel
                val cost = if (level in reachable) settings.downgradeCost(model, upgrade, level) else null
                val refusal = when {
                    level < 1 -> Messages.warn("${upgrade.displayName}はまだ強化していません。")
                    // 画面を開いた後で、設定の最高レベルが車のレベルより下げられると、下げる費用が決まらない。
                    cost == null -> Messages.error("${upgrade.displayName}は今は下げられません。")
                    else -> payments.shortfall(player, cost)
                }
                if (cost == null || refusal != null) {
                    refusal?.let(player::sendMessage)
                    return@load finish(false)
                }
                // 同じ強化が同時に変えられてレベルがすでに変わっていたら、lower は false を返す。
                val save = { payment: Payment -> repository.lower(record.id, upgrade, level, payment) }
                payAndSave(player, record.id, PaymentKind.DOWNGRADE, cost, "強化の取り消し", "ダウングレード", finish, save) { buyer ->
                    val tuning = record.tuning.with(upgrade, level - 1)
                    vehicles.retune(record.id, tuning, settings.performance(model, tuning), settings.toughness(tuning))
                    if (!settings.keyGlints(tuning)) keys.glint(buyer, key, on = false)
                    buyer.sendMessage(Messages.success("「${record.name}」の${upgrade.displayName}を Lv${level - 1} に下げました。"))
                }
            }
        }
    }

    /**
     * [key] の車のダメージをすべて直し、修理の費用を [player] から取る。廃車になった車も、廃車の修理の費用で直せる。
     * 成否が決まったら [done] に伝える。
     */
    fun repair(player: Player, key: KeyData, done: (Boolean) -> Unit) {
        purchase(player, key, done) { finish ->
            load(player, key, finish) { record ->
                val model = record?.let { lookup.modelOf(player, it) }
                if (record == null || model == null) return@load finish(false)
                val scrapped = record.damage >= model.durability
                val cost = settings.repairCost(model, record.damage)
                val refusal = if (record.damage == 0) Messages.warn("修理の必要はありません。") else payments.shortfall(player, cost)
                if (refusal != null) {
                    player.sendMessage(refusal)
                    return@load finish(false)
                }
                // 保存を待つ間に、車がまたダメージを受けることがある。直すのは、ここまでに受けた分だけ。
                val repaired = vehicles.damageOf(record.id)
                payAndSave(player, record.id, PaymentKind.REPAIR, cost, "修理", "修理", finish, { repository.repair(record.id, it); true }) { buyer ->
                    vehicles.repair(record.id, repaired)
                    buyer.sendMessage(
                        Messages.success(if (scrapped) "廃車になった「${record.name}」を修理しました。鍵でまた出せます。" else "「${record.name}」を修理しました。"),
                    )
                }
            }
        }
    }

    /**
     * [key] の車の色の枠 [slot] を [color] で塗り、塗装の費用を [player] から取る。
     * 成否が決まったら [done] に伝える。
     */
    fun paint(player: Player, key: KeyData, slot: Int, color: PaintColor, done: (Boolean) -> Unit) {
        restyle(player, key, done) { record, model ->
            val part = model.colors.getOrNull(slot) ?: return@restyle null
            if (model.colorOf(record.appearance, slot) == color.rgb) {
                player.sendMessage(Messages.warn("${part.name}はもう${color.name}です。"))
                return@restyle null
            }
            Restyle(PaymentKind.PAINT, record.appearance.withColor(slot, color.rgb), settings.paintCost(model), "${part.name}を${color.name}に塗装しました。")
        }
    }

    /**
     * [key] の車のパーツ [option] を、選択肢 [choiceId] に付け替え、その選択肢の費用を [player] から取る。
     * 成否が決まったら [done] に伝える。
     */
    fun fit(player: Player, key: KeyData, option: Int, choiceId: String, done: (Boolean) -> Unit) {
        restyle(player, key, done) { record, model ->
            val part = model.options.getOrNull(option) ?: return@restyle null
            val choice = part.choices.find { it.id == choiceId } ?: return@restyle null
            if (model.choiceOf(record.appearance, option) === choice) {
                player.sendMessage(Messages.warn("${part.name}はもう「${choice.name}」です。"))
                return@restyle null
            }
            Restyle(PaymentKind.PART, record.appearance.withChoice(option, choice.id), choice.cost, "${part.name}を「${choice.name}」に変更しました。")
        }
    }

    /** これから支払う見た目の変更。支払いの種類、変更後の見た目、費用、完了時に伝える文。 */
    private class Restyle(val kind: PaymentKind, val appearance: Appearance, val cost: Cost, val news: String)

    /**
     * [key] の車の見た目を変える。何をどう変えるかは、今の車の状態を見て [change] が決める。
     * 変えるものがないとき [change] は null を返す（理由を伝える必要があれば、[change] の中で [player] に伝える）。
     * 成否が決まったら [done] に伝える。
     */
    private fun restyle(player: Player, key: KeyData, done: (Boolean) -> Unit, change: (VehicleRecord, VehicleModel) -> Restyle?) {
        purchase(player, key, done) { finish ->
            load(player, key, finish) { record ->
                val model = record?.let { lookup.modelOf(player, it) }
                val wanted = model?.let { change(record, it) }
                if (record == null || model == null || wanted == null) return@load finish(false)
                val shortfall = payments.shortfall(player, wanted.cost)
                if (shortfall != null) {
                    player.sendMessage(shortfall)
                    return@load finish(false)
                }
                val save = { payment: Payment -> repository.setAppearance(record.id, wanted.appearance, payment); true }
                payAndSave(player, record.id, wanted.kind, wanted.cost, "見た目", "変更", finish, save) { buyer ->
                    val look = model.look(wanted.appearance)
                    val horn = model.hornOf(wanted.appearance)
                    vehicles.restyle(record.id, look, horn)
                    parking.restyle(record.id, look, horn)
                    buyer.sendMessage(Messages.success(wanted.news))
                }
            }
        }
    }

    /** 車 [id] の購入の処理が、まだ終わっていないかどうか。 */
    fun isBusy(id: UUID): Boolean = id in buying

    /**
     * [key] の車に対する [player] の購入を 1 つ始める。車が確保されているか、同じ車の購入がまだ終わっていなければ、
     * 何もせず [done] に失敗を伝える。[work] は、成否が決まったら渡された finish を必ず呼ぶ。
     */
    private fun purchase(player: Player, key: KeyData, done: (Boolean) -> Unit, work: (finish: (Boolean) -> Unit) -> Unit) {
        if (vehicles.holds.refuses(player, key.vehicleId, "強化・修理・カスタムはできません")) return done(false)
        if (!buying.add(key.vehicleId)) return done(false)
        work { bought -> if (buying.remove(key.vehicleId)) done(bought) }
    }

    /** [key] の車を読み込んで [then] に渡す。[then] で例外が出たら、購入できなかったことにして [finish] を呼ぶ。 */
    private fun load(player: Player, key: KeyData, finish: (Boolean) -> Unit, then: (VehicleRecord?) -> Unit) {
        lookup.lookUp(player, key) { record ->
            try {
                then(record)
            } catch (e: Exception) {
                finish(false)
                throw e
            }
        }
    }

    /**
     * [player] から車 [id] への [kind] の代金として [cost] を取り、[save] でデータベースに保存する。[save] には、一緒に記録する支払いを渡す。
     * 保存できたら、払った人のいまの [Player] を渡して [saved] を呼ぶ。
     * 保存できなかったとき（[save] が false を返したときも含む）は、費用を返して [player] に伝える。
     * [subject] はログに、[what] はプレイヤーへの文に使う呼び名。どちらの場合も最後に [finish] を呼ぶ。
     */
    private fun payAndSave(
        player: Player,
        id: UUID,
        kind: PaymentKind,
        cost: Cost,
        subject: String,
        what: String,
        finish: (Boolean) -> Unit,
        save: (Payment) -> Boolean,
        saved: (Player) -> Unit,
    ) {
        val payment = payments.charge(player, kind, cost)
        if (payment == null) {
            player.sendMessage(Messages.error("支払いに失敗しました。"))
            return finish(false)
        }
        background.run(id, { save(payment) }) { result ->
            val buyer = player.current()
            val bought = result.getOrDefault(false)
            try {
                if (bought) {
                    saved(buyer)
                } else {
                    result.exceptionOrNull()?.let { plugin.logger.log(Level.SEVERE, "車 $id の${subject}を保存できませんでした", it) }
                    if (payments.refund(buyer, cost)) {
                        buyer.sendMessage(Messages.error("${what}できなかったため費用を返金しました。"))
                    } else {
                        buyer.sendMessage(Messages.error("${what}できず費用も返金できませんでした。運営に連絡してください。"))
                    }
                }
            } finally {
                finish(bought)
            }
        }
    }

    /** [model] の車 [record] の [upgrade] を次のレベルにする費用。買えないときは、理由を [player] に伝えて null を返す。 */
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

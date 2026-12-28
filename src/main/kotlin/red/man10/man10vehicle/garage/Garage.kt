package red.man10.man10vehicle.garage

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Location
import org.bukkit.OfflinePlayer
import org.bukkit.block.BlockFace
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.plugin.Plugin
import red.man10.man10vehicle.giveOrDrop
import red.man10.man10vehicle.command.Permissions
import red.man10.man10vehicle.config.Settings
import red.man10.man10vehicle.config.SettingsStore
import red.man10.man10vehicle.isCurrent
import red.man10.man10vehicle.message.Messages
import red.man10.man10vehicle.model.VehicleModel
import red.man10.man10vehicle.payment.Payments
import red.man10.man10vehicle.storage.Background
import red.man10.man10vehicle.storage.VehicleRecord
import red.man10.man10vehicle.storage.VehicleRepository
import red.man10.man10vehicle.vehicle.Condition
import red.man10.man10vehicle.vehicle.LampSignal
import red.man10.man10vehicle.vehicle.Vehicle
import red.man10.man10vehicle.vehicle.VehicleManager
import java.util.UUID
import java.util.logging.Level

/**
 * 登録された車と鍵を扱う。鍵を使ったときに車を出す・しまう処理、衝突で受けたダメージの保存、
 * 鍵に関する管理者の操作を受け持つ。
 */
class Garage(
    private val plugin: Plugin,
    private val repository: VehicleRepository,
    private val keys: VehicleKeys,
    private val background: Background,
    private val lookup: VehicleLookup,
    private val vehicles: VehicleManager,
    private val locks: VehicleLocks,
    private val parking: Parking,
    private val payments: Payments,
    private val store: SettingsStore,
) : Listener {

    private val settings: Settings get() = store.current

    /** 廃車になっている車の鍵を、修理の画面を開ける人が使ったときに、その人と鍵を伝える先。 */
    var onScrappedKey: (Player, KeyData) -> Unit = { _, _ -> }

    // 読み込み中の車。2 回目のクリックで 2 台目を出さないようにする。
    private val loading = HashSet<UUID>()

    // プレイヤーごとの、最後に鍵を使ったときのサーバーの tick。
    private val lastUse = HashMap<UUID, Int>()

    init {
        parking.onKeyUsed = ::driveOff
        vehicles.onDamaged = { id -> saveDamage(id) { repository.addDamage(id) } }
        vehicles.onWrecked = { id, durability -> saveDamage(id) { repository.wreck(id, durability) } }
    }

    private fun saveDamage(id: UUID, save: () -> Unit) {
        background.run(id, save) { result ->
            result.exceptionOrNull()?.let { e -> plugin.logger.log(Level.SEVERE, "車 $id のダメージを保存できませんでした", e) }
        }
    }

    /** [registrant] に登録された車の一覧を [viewer] に表示する。車ごとに鍵を再発行するボタンを付ける。 */
    fun list(viewer: Player, registrant: OfflinePlayer) {
        background.run({ repository.listByRegistrant(registrant.uniqueId) }) { result ->
            val vehicles = result.getOrElse { e ->
                plugin.logger.log(Level.SEVERE, "${registrant.uniqueId} の車の一覧を取得できませんでした", e)
                viewer.sendMessage(Messages.error(Messages.DATABASE_DOWN))
                return@run
            }
            val name = nameOf(registrant)
            if (vehicles.isEmpty()) {
                viewer.sendMessage(Messages.warn("$name の車は登録されていません。"))
                return@run
            }
            viewer.sendMessage(Messages.header("$name の車 (${vehicles.size} 台)"))
            for (vehicle in vehicles) {
                val rekey = "/vehicle admin rekey $name ${vehicle.plate}"
                viewer.sendMessage(
                    // クリックではチャット欄にコマンドを入れるだけにする。実行すると、それまでに発行した鍵がすべて使えなくなるため。
                    Messages.line(Messages.button("再発行", rekey, "クリックで鍵の再発行コマンドを入力").clickEvent(ClickEvent.suggestCommand(rekey)))
                        .append(Component.text(" ${vehicle.name}", NamedTextColor.WHITE))
                        .append(Messages.note(" (${lookup.modelName(vehicle.model)} / ${vehicle.plate} / 鍵 ${vehicle.keyVersion} 本目)")),
                )
            }
        }
    }

    /**
     * [registrant] に登録されたナンバー [number] の車の鍵を新しく発行して [admin] に渡し、それまでの鍵をすべて使えなくする。
     * 車が出ていればしまう。古い鍵のどれかで出したものだから。
     */
    fun reissueKey(admin: Player, registrant: OfflinePlayer, number: Int) {
        background.run({ repository.reissueKey(registrant.uniqueId, number) }) { result ->
            val record = result.getOrElse { e ->
                plugin.logger.log(Level.SEVERE, "${registrant.uniqueId} の車 $number の鍵を再発行できませんでした", e)
                admin.sendMessage(Messages.error(Messages.DATABASE_DOWN))
                return@run
            }
            if (record == null) {
                admin.sendMessage(Messages.error("その登録者とナンバーの車は見つかりません。"))
                return@run
            }
            vehicles.putAway(record.id)
            val key = keys.create(record, lookup.modelName(record), nameOf(registrant), settings.keyGlints(record.tuning))
            admin.giveOrDrop(key)
            admin.sendMessage(
                Messages.success("「${record.name}」(${record.plate}) の鍵を再発行しました。")
                    .append(Messages.note(" (${record.keyVersion} 本目。古い鍵は使えません)")),
            )
        }
    }

    @EventHandler
    fun onUse(event: PlayerInteractEvent) {
        if (event.action != Action.RIGHT_CLICK_AIR && event.action != Action.RIGHT_CLICK_BLOCK) return
        val key = keys.read(event.item) ?: return
        // 鍵のアイテムは、右クリックで働くことがある（シャベルなら道を作る）。鍵として使うときは、止めておく。
        event.isCancelled = true
        val player = event.player
        // 鍵のアイテムを変える前に配った鍵は、使ったときに、いまのアイテムに置き換える。
        keys.renew(player)
        // スニーク中に鍵を使ったときは強化画面が開く。それは Garage の担当ではない。
        if (event.hand != EquipmentSlot.HAND || player.isSneaking) return
        // ブロックへの 1 回のクリックが、ブロックへのクリックと空中へのクリックの 2 回分届くことがある。
        val now = plugin.server.currentTick
        val last = lastUse.put(player.uniqueId, now)
        if (last != null && now - last < USE_COOLDOWN_TICKS) return

        val out = vehicles.keyOf(key.vehicleId)
        if (out != null) {
            if (out != key) {
                player.sendMessage(Messages.error("この鍵は無効になっています。"))
            } else {
                vehicles.putAway(key.vehicleId)
                player.sendMessage(Messages.success("車をしまいました。"))
            }
            return
        }
        if (!settings.allows(player.world)) {
            player.sendMessage(Messages.error("このワールドでは車を使えません。"))
            return
        }
        val clicked = event.interactionPoint.takeIf { event.blockFace == BlockFace.UP }
        bringOut(player, key, clicked)
    }

    // 鍵のアイテムを変える前に配った鍵は、持ち主が入ってきたときに、いまのアイテムに置き換える。
    @EventHandler
    fun onJoin(event: PlayerJoinEvent) {
        keys.renew(event.player)
    }

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        lastUse.remove(event.player.uniqueId)
    }

    /** [key] の車を [clicked] の位置に出す。地面をクリックしていなければ、[player] の立っている場所に出す。 */
    private fun bringOut(player: Player, key: KeyData, clicked: Location?) {
        if (!loading.add(key.vehicleId)) return
        load(player, key) { found ->
            if (found?.parkingSpot != null) {
                loading.remove(key.vehicleId)
                parking.showParkedNotice(player, key, found)
                return@load
            }
            val model = found?.let { usableModel(player, key, it) }
            val ground = clicked ?: player.location
            val heading = player.location.yaw
            val refusal = model?.let { refusalAt(player, it, ground, heading) }
            if (model == null || refusal != null) {
                loading.remove(key.vehicleId)
                refusal?.tell(player)
                return@load
            }
            lock(player, key) { record ->
                if (!player.isCurrent) return@lock locks.unlock(record.id)
                val replaced = place(player, key, record, model, ground, heading)
                player.sendMessage(Messages.success("「${record.name}」を出しました。"))
                player.sendMessage(Messages.detail(BOARDING_HELP))
                if (replaced) player.sendMessage(Messages.detail(REPLACED))
            }
        }
    }

    /**
     * 展示中の [key] の車の展示をやめて、同じ場所から走れるようにし、[player] を運転席に座らせる。
     * 展示中の車に乗っていた人は降ろす。
     */
    private fun driveOff(player: Player, key: KeyData) {
        if (!loading.add(key.vehicleId)) return
        load(player, key) { found ->
            val model = found?.let { usableModel(player, key, it) }
            val spot = found?.parkingSpot
            val ground = spot?.let(parking::locationOf)
            // 車はもとからそこにあるので、空きがあるかは調べない。天井の低い車庫など、鍵では出せない場所にも停められる。
            val refusal = if (model == null || ground == null) null else unusableAt(model, ground, spot.yaw)
            if (model == null || ground == null || refusal != null) {
                loading.remove(key.vehicleId)
                if (model != null && ground == null) player.sendMessage(Messages.warn(Parking.NOT_PARKED))
                refusal?.tell(player)
                return@load
            }
            lock(player, key, unpark = true) { record ->
                parking.forget(player, found)
                val replaced = place(player, key, record, model, ground, spot.yaw)
                vehicles.vehicleOf(record.id)?.signal(LampSignal.DRIVE)
                player.sendMessage(Messages.success("「${record.name}」の展示をやめました。"))
                // 保存を待つ間に、離れた場所へ行ったり、ほかの車に乗ったりした人は、座らせない。
                val near = player.isCurrent && !player.isDead && player.vehicle == null &&
                    player.world == ground.world && player.location.distance(ground) <= Parking.REACH
                if (!near || !vehicles.seatDriver(record.id, player)) player.sendMessage(Messages.detail(BOARDING_HELP))
                if (replaced) player.sendMessage(Messages.detail(REPLACED))
            }
        }
    }

    /** [key] の車を読み込んで [then] に渡す。[then] で例外が出たら、読み込み中の印を外す。 */
    private fun load(player: Player, key: KeyData, then: (VehicleRecord?) -> Unit) {
        lookup.lookUp(player, key) { found ->
            try {
                then(found)
            } catch (e: Exception) {
                loading.remove(key.vehicleId)
                throw e
            }
        }
    }

    /** 車 [record] の車種。車種が設定からなくなっているか、車が廃車になっていて出せなければ、[player] にそう伝えて null を返す。 */
    private fun usableModel(player: Player, key: KeyData, record: VehicleRecord): VehicleModel? {
        val model = lookup.modelOf(player, record) ?: return null
        // 耐久力が尽きた車は、廃車になっている。修理するまで出せない。
        if (record.damage < model.durability) return model
        player.sendMessage(Messages.error("この車は廃車になっています。"))
        player.sendMessage(
            Messages.detail("修理が必要。修理代: ").append(Messages.price(payments.describe(settings.repairCost(model, record.damage)))),
        )
        // 修理は /vehicle tune の画面でする。そのコマンドを使える人には、そのまま画面を開く。
        if (player.hasPermission(Permissions.USER)) onScrappedKey(player, key)
        return null
    }

    /** ある場所に車を出せない理由 [reason] と、どうすればよいか [advice]。 */
    private class Refusal(val reason: String, val advice: String) {
        fun tell(player: Player) {
            player.sendMessage(Messages.error(reason))
            player.sendMessage(Messages.detail(advice))
        }
    }

    /** [player] が [model] の車を、[ground] に [heading] の向きで出せない理由。出せるなら null。 */
    private fun refusalAt(player: Player, model: VehicleModel, ground: Location, heading: Float): Refusal? = when {
        !Vehicle.fits(model, ground, heading) -> Refusal("車を出すスペースがありません。", "広い場所で鍵を使ってください。")
        !vehicles.isClear(model, ground, heading, player.uniqueId) -> Refusal("他の車で車が出せません。", "空いている場所で鍵を使ってください。")
        else -> unusableAt(model, ground, heading)
    }

    /** 空きがあるかどうかに関係なく、[model] の車を [ground] に [heading] の向きで出してはいけない理由。なければ null。 */
    private fun unusableAt(model: VehicleModel, ground: Location, heading: Float): Refusal? =
        if (vehicles.isInArea(model, ground, heading)) sinkingAt(ground) else Refusal("ここでは車を出せません。", "車が入れない場所です。")

    /** 深い水や溶岩の中に出した車は、すぐに沈んで廃車になる。[ground] がそういう場所なら、出せない理由を返す。 */
    private fun sinkingAt(ground: Location): Refusal? {
        val depth = settings.sinkDepth
        if (depth <= 0.0) return null
        val name = when (Vehicle.sunkAt(ground.world, ground.x, ground.y, ground.z, depth)) {
            Vehicle.Liquid.WATER -> "水"
            Vehicle.Liquid.LAVA -> "溶岩"
            null -> return null
        }
        return Refusal("${name}の中には車を出せません。", "${name}に浸かった車は廃車になります。")
    }

    /**
     * [key] の車をこのサーバーでロックして [then] に渡す。ロックできなければ、理由を [player] に伝える。
     * どちらの場合も、読み込み中の印を外す。[unpark] なら、展示中の車は展示をやめてからロックする。
     */
    private fun lock(player: Player, key: KeyData, unpark: Boolean = false, then: (VehicleRecord) -> Unit) {
        locks.lock(key.vehicleId, unpark) { result ->
            loading.remove(key.vehicleId)
            val record = result.getOrElse { e ->
                plugin.logger.log(Level.SEVERE, "車 ${key.vehicleId} をロックできませんでした", e)
                player.sendMessage(Messages.error(Messages.DATABASE_DOWN))
                return@lock
            }
            if (record == null) {
                player.sendMessage(Messages.error("この車はほかのサーバーに出ています。"))
                player.sendMessage(Messages.detail("しばらく待ってから使ってください。"))
                return@lock
            }
            // ロックを待つ間に、プラグインが無効になった。
            if (!plugin.isEnabled) return@lock locks.unlock(record.id)
            // 車を読み込んでからロックするまでの間に、鍵が再発行された。
            if (record.keyVersion != key.version) {
                locks.unlock(record.id)
                if (unpark) parking.refresh()
                player.sendMessage(Messages.error("この鍵は無効になっています。"))
                return@lock
            }
            try {
                then(record)
            } catch (e: Exception) {
                // 車を出せないままロックだけが残ると、ほかのサーバーで出せなくなる。
                if (vehicles.vehicleOf(record.id) == null) locks.unlock(record.id)
                throw e
            }
        }
    }

    /**
     * このサーバーに出すと決まった [record] の車を、[ground] に [heading] の向きで出す。
     * [player] が先に出していた車をしまったら true を返す。
     */
    private fun place(player: Player, key: KeyData, record: VehicleRecord, model: VehicleModel, ground: Location, heading: Float): Boolean =
        vehicles.bringOut(
            player.uniqueId,
            key,
            model,
            model.look(record.appearance),
            model.hornOf(record.appearance),
            settings.performance(model, record.tuning),
            Condition(model.durability, record.damage, settings.toughness(record.tuning)),
            ground,
            heading,
            settings.idleSeconds,
        )

    /** [player] の名前。このサーバーが名前を知らないプレイヤーなら ID を返す。 */
    private fun nameOf(player: OfflinePlayer): String = player.name ?: player.uniqueId.toString()

    private companion object {
        const val USE_COOLDOWN_TICKS = 5

        const val BOARDING_HELP = "運転席を右クリックで乗車！"
        const val REPLACED = "先に出していた車はしまいました。"
    }
}

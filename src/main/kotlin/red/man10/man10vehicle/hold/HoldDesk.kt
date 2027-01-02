package red.man10.man10vehicle.hold

import org.bukkit.Location
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.server.PluginDisableEvent
import org.bukkit.plugin.Plugin
import red.man10.man10vehicle.api.HoldListener
import red.man10.man10vehicle.api.HoldTerms
import red.man10.man10vehicle.api.ModelInfo
import red.man10.man10vehicle.api.VehicleApi
import red.man10.man10vehicle.api.VehicleHold
import red.man10.man10vehicle.api.VehicleInfo
import red.man10.man10vehicle.config.SettingsStore
import red.man10.man10vehicle.garage.Garage
import red.man10.man10vehicle.garage.KeyData
import red.man10.man10vehicle.garage.VehicleKeys
import red.man10.man10vehicle.garage.VehicleLocks
import red.man10.man10vehicle.garage.VehicleLookup
import red.man10.man10vehicle.garage.Workshop
import red.man10.man10vehicle.isCurrent
import red.man10.man10vehicle.message.Messages
import red.man10.man10vehicle.model.VehicleModel
import red.man10.man10vehicle.storage.SpareKey
import red.man10.man10vehicle.storage.VehicleRecord
import red.man10.man10vehicle.upgrade.Tuning
import red.man10.man10vehicle.upgrade.Upgrade
import red.man10.man10vehicle.vehicle.ActiveVehicle
import red.man10.man10vehicle.vehicle.Vehicle
import red.man10.man10vehicle.vehicle.VehicleGeometry
import red.man10.man10vehicle.vehicle.VehicleManager
import java.util.UUID
import java.util.function.Consumer

/** ほかのプラグインの頼みで、車を確保し、置き、解放する。 */
internal class HoldDesk(
    private val lookup: VehicleLookup,
    private val keys: VehicleKeys,
    private val garage: Garage,
    private val workshop: Workshop,
    private val locks: VehicleLocks,
    private val vehicles: VehicleManager,
    private val store: SettingsStore,
) : VehicleApi, Listener {

    private val holds: Holds = vehicles.holds

    override val models: List<ModelInfo> get() = store.current.models.values.map(::infoOf)

    override fun drivenBy(player: Player): VehicleInfo? = vehicles.drivenBy(player)?.let(::infoOf)

    override fun holdDriven(plugin: Plugin, player: Player, terms: HoldTerms, listener: HoldListener): VehicleHold? {
        val active = vehicles.drivenBy(player)
        if (active == null) {
            player.sendMessage(Messages.error("車を運転しながら実行してください。"))
            return null
        }
        val id = active.key.vehicleId
        if (isRefused(player, id)) return null
        if (active.condition.isBroken) {
            player.sendMessage(Messages.error("この車は壊れていて走れません。").append(Messages.note(" ${VehicleManager.BROKEN_HELP}")))
            return null
        }
        return Hold(plugin, player, id, terms, listener, this).also {
            it.ready(infoOf(active), null)
            it.wasDriven = true
            holds.add(it)
        }
    }

    override fun holdByKey(plugin: Plugin, player: Player, terms: HoldTerms, listener: HoldListener, then: Consumer<VehicleHold?>) {
        val item = player.inventory.itemInMainHand
        val key = keys.read(item)
        val spare = keys.readSpare(item)
        val id = key?.vehicleId ?: spare?.vehicleId
        if (id == null) {
            player.sendMessage(Messages.error("車の鍵か合鍵を手に持って実行してください。"))
            return then.accept(null)
        }
        if (isRefused(player, id)) return then.accept(null)
        // 確かめている間に、鍵で出されたり強化されたりしないように、先に確保しておく。
        val hold = Hold(plugin, player, id, terms, listener, this)
        holds.add(hold)
        if (key != null) {
            lookup.lookUp(player, key) { record -> reserve(hold, player, record, null, then) }
        } else if (spare != null) {
            lookup.lookUpSpare(player, spare) { found -> reserve(hold, player, found?.record, found?.key, then) }
        }
    }

    /** [player] が車 [id] を使い始められない理由があれば、それを伝えて true を返す。 */
    private fun isRefused(player: Player, id: UUID): Boolean {
        if (holds.refusesDriver(player, "実行できません") || holds.refuses(player, id, "この車は使えません")) return true
        if (!garage.isBusy(id) && !workshop.isBusy(id)) return false
        player.sendMessage(Messages.error("この車は処理中です。少し待ってから実行してください。"))
        return true
    }

    /** 鍵で見つけた車 [record] をこのサーバーでロックして、[hold] を [then] に渡す。出ていれば、先にしまう。合鍵を使ったなら [spare] に渡す。 */
    private fun reserve(hold: Hold, player: Player, record: VehicleRecord?, spare: SpareKey?, then: Consumer<VehicleHold?>) {
        if (record == null || isLost(hold, player)) return giveUp(hold, then)
        val model = usableModel(player, record) ?: return giveUp(hold, then)
        val driver = vehicles.driverOf(hold.id)
        if (driver != null && driver != player) {
            player.sendMessage(Messages.error("${driver.name} が運転中のためこの車は使えません。"))
            return giveUp(hold, then)
        }
        vehicles.withdraw(hold.id)
        val key = KeyData(record.id, record.keyVersion)
        garage.claim(player, key, spare) { locked ->
            if (locked == null || !player.isCurrent || isLost(hold, player)) return@claim giveUp(hold, then)
            hold.ready(infoOf(hold.id, model, locked.tuning, locked.damage), Reserved(key, locked, model, spare))
            // 受け取る側で失敗したら、解放してもらえない。
            if (!holds.attempt(hold.owner) { then.accept(hold) }) release(hold, putAway = false)
        }
    }

    /** データベースを待つ間に、展示や鍵の再発行、時間切れなどで、[hold] が終わっていれば、[player] にそう伝えて true を返す。 */
    private fun isLost(hold: Hold, player: Player): Boolean {
        if (hold.isActive) return false
        player.sendMessage(Messages.error("この車は使えなくなりました。もう一度実行してください。"))
        return true
    }

    /** [hold] を確保できなかった。一覧から外して、[then] に null を渡す。 */
    private fun giveUp(hold: Hold, then: Consumer<VehicleHold?>) {
        holds.end(hold, null)
        // ロックを待つ間に確保が終わっていたら、ロックだけが残っている。その後で鍵を使われた車のロックは、外さない。
        if (vehicles.vehicleOf(hold.id) == null && !garage.isBusy(hold.id)) locks.unlock(hold.id)
        holds.attempt(hold.owner) { then.accept(null) }
    }

    /** 車 [record] の車種。展示中か廃車で使えなければ、[player] にそう伝えて null を返す。 */
    private fun usableModel(player: Player, record: VehicleRecord): VehicleModel? {
        if (record.parkingSpot != null) {
            player.sendMessage(Messages.error("展示中の車は使えません。"))
            return null
        }
        val model = lookup.modelOf(player, record) ?: return null
        if (record.damage < model.durability) return model
        player.sendMessage(Messages.error("この車は廃車になっています。").append(Messages.note(" ${VehicleManager.BROKEN_HELP}")))
        return null
    }

    /** [hold] の車。確保が終わったか、まだ出ていなければ null。 */
    fun vehicleOf(hold: Hold): Vehicle? = if (hold.isActive) vehicles.vehicleOf(hold.id) else null

    /** [VehicleHold.place] のとおりに、[hold] の車を置く。 */
    fun place(hold: Hold, ground: Location, heading: Float): Boolean {
        if (!hold.isActive) return false
        val player = hold.owner.server.getPlayer(hold.driver)?.takeUnless { it.isDead } ?: return false
        val vehicle = vehicles.vehicleOf(hold.id)
        val model = vehicle?.model ?: hold.reserved?.model ?: return false
        if (vehicle != null && vehicle.location.world != ground.world) return false
        // 車は、読み込まれているチャンクにだけ置ける。
        VehicleGeometry.corners(model, ground, heading).forEach { it.chunk }
        if (!garage.canPlace(player, model, ground, heading, throughCars = !hold.terms.collides)) return false
        val placed = if (vehicle == null) bringOut(hold, player, ground, heading) else seat(player, hold, vehicle.location)
        if (!placed) return false
        vehicle?.moveTo(ground, heading)
        hold.wasDriven = true
        return true
    }

    /** 鍵で確保した [hold] の車を出して、[player] を座らせる。座らせられなければ、出さなかったことにして false を返す。 */
    private fun bringOut(hold: Hold, player: Player, ground: Location, heading: Float): Boolean {
        val reserved = hold.reserved ?: return false
        player.leaveVehicle()
        val at = ground.clone().apply {
            yaw = heading
            pitch = 0f
        }
        if (!player.teleport(at)) return false
        val replaced = garage.place(player, reserved.key, reserved.record, reserved.model, ground, heading, reserved.spare)
        if (replaced) player.sendMessage(Messages.detail(VehicleManager.REPLACED))
        if (vehicles.seatDriver(hold.id, player)) return true
        vehicles.withdraw(hold.id)
        return false
    }

    /** [player] を、[at] にある [hold] の車の運転席に座らせる。もう座っていれば何もしない。 */
    private fun seat(player: Player, hold: Hold, at: Location): Boolean {
        if (hold.isDriven) return true
        player.leaveVehicle()
        return player.teleport(at.setDirection(player.location.direction)) && vehicles.seatDriver(hold.id, player)
    }

    /** 相手が [hold] をやめた。[putAway] なら、出ている車をしまう。 */
    fun release(hold: Hold, putAway: Boolean) {
        hold.isReleased = true
        if (!hold.isActive) return
        holds.end(hold, null)
        if (putAway) vehicles.putAway(hold.id)
    }

    @EventHandler
    fun onPluginDisable(event: PluginDisableEvent) {
        holds.all.filter { it.owner === event.plugin }.forEach { release(it, putAway = false) }
    }

    private fun infoOf(model: VehicleModel) = ModelInfo(model.id, model.displayName)

    private fun infoOf(active: ActiveVehicle) =
        infoOf(active.key.vehicleId, active.vehicle.model, active.tuning, active.condition.damage)

    private fun infoOf(id: UUID, model: VehicleModel, tuning: Tuning, damage: Int) =
        VehicleInfo(id, infoOf(model), Upgrade.entries.associate { it.key to tuning.level(it) }, model.durability, damage)
}

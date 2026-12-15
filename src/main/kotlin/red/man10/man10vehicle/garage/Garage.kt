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
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.plugin.Plugin
import red.man10.man10vehicle.body.BodyDesign
import red.man10.man10vehicle.config.Settings
import red.man10.man10vehicle.config.SettingsStore
import red.man10.man10vehicle.message.Messages
import red.man10.man10vehicle.storage.Background
import red.man10.man10vehicle.storage.VehicleRepository
import red.man10.man10vehicle.vehicle.Condition
import red.man10.man10vehicle.vehicle.Vehicle
import red.man10.man10vehicle.vehicle.VehicleManager
import java.util.UUID
import java.util.logging.Level

/**
 * Registered vehicles and their keys: bringing a vehicle out and putting it away when its key is used,
 * keeping what crashes do to it, and what administrators may do about the keys.
 */
class Garage(
    private val plugin: Plugin,
    private val repository: VehicleRepository,
    private val keys: VehicleKeys,
    private val background: Background,
    private val lookup: VehicleLookup,
    private val vehicles: VehicleManager,
    private val store: SettingsStore,
) : Listener {

    private val settings: Settings get() = store.current

    // Vehicles being looked up, so that a second click does not bring out a second one.
    private val loading = HashSet<UUID>()

    // Server tick of each player's last use of a key.
    private val lastUse = HashMap<UUID, Int>()

    init {
        vehicles.onDamaged = { id, damage ->
            background.run({ repository.setDamage(id, damage) }) { result ->
                result.exceptionOrNull()?.let { e ->
                    plugin.logger.log(Level.SEVERE, "could not store the damage to vehicle $id", e)
                }
            }
        }
    }

    /** Shows [viewer] the vehicles [creator] registered, each with a button that reissues its key. */
    fun list(viewer: Player, creator: OfflinePlayer) {
        background.run({ repository.listByCreator(creator.uniqueId) }) { result ->
            val vehicles = result.getOrElse { e ->
                plugin.logger.log(Level.SEVERE, "could not list the vehicles of ${creator.uniqueId}", e)
                viewer.sendMessage(Messages.error(Messages.DATABASE_DOWN))
                return@run
            }
            val name = nameOf(creator)
            if (vehicles.isEmpty()) {
                viewer.sendMessage(Messages.warn("$name が登録した車はありません。"))
                return@run
            }
            viewer.sendMessage(Messages.header("$name が登録した車 (${vehicles.size} 台)"))
            for (vehicle in vehicles) {
                val rekey = "/vehicle admin rekey $name ${vehicle.plate}"
                viewer.sendMessage(
                    // Only put in the chat box: every key issued before stops working once it is run.
                    Messages.line(Messages.button("再発行", rekey, "クリックで鍵の再発行コマンドを入力").clickEvent(ClickEvent.suggestCommand(rekey)))
                        .append(Component.text(" ${vehicle.name}", NamedTextColor.WHITE))
                        .append(Messages.note(" (${vehicle.type.displayName}車 / ${vehicle.plate} / 鍵 ${vehicle.keyVersion} 本目)")),
                )
            }
        }
    }

    /**
     * Gives [admin] a new key for the vehicle [creator] registered under [number], and makes every key issued
     * before stop working. The vehicle is put away if it is out, since it was brought out with one of those.
     */
    fun reissueKey(admin: Player, creator: OfflinePlayer, number: Int) {
        background.run({ repository.reissueKey(creator.uniqueId, number) }) { result ->
            val record = result.getOrElse { e ->
                plugin.logger.log(Level.SEVERE, "could not reissue the key of vehicle $number of ${creator.uniqueId}", e)
                admin.sendMessage(Messages.error(Messages.DATABASE_DOWN))
                return@run
            }
            if (record == null) {
                admin.sendMessage(Messages.error("その作成者とナンバーの車は登録されていません。"))
                return@run
            }
            vehicles.putAway(record.id)
            val key = keys.create(record, nameOf(creator), settings.keyGlints(record.tuning))
            val left = if (admin.isOnline) admin.inventory.addItem(key).values else listOf(key)
            left.forEach { admin.world.dropItem(admin.location, it) }
            admin.sendMessage(
                Messages.success("「${record.name}」(${record.plate}) の鍵を再発行しました。")
                    .append(Messages.note(" (${record.keyVersion} 本目。これまでの鍵は使えなくなります)")),
            )
        }
    }

    @EventHandler
    fun onUse(event: PlayerInteractEvent) {
        if (event.action != Action.RIGHT_CLICK_AIR && event.action != Action.RIGHT_CLICK_BLOCK) return
        val key = keys.read(event.item) ?: return
        // A key is a tripwire hook, which the click would otherwise place.
        event.isCancelled = true
        val player = event.player
        // Sneaking with the key opens the tuning screen instead, which is not the garage's to do.
        if (event.hand != EquipmentSlot.HAND || player.isSneaking) return
        // One click on a block can arrive twice, as a click on the block and as a click in the air.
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

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        lastUse.remove(event.player.uniqueId)
    }

    /** Brings out the vehicle [key] opens: onto [clicked], or where [player] stands when they clicked no ground. */
    private fun bringOut(player: Player, key: KeyData, clicked: Location?) {
        if (!loading.add(key.vehicleId)) return
        lookup.lookUp(player, key) { record ->
            loading.remove(key.vehicleId)
            if (record == null) return@lookUp
            val design = try {
                BodyDesign.load(record.type, record.design)
            } catch (e: IllegalArgumentException) {
                plugin.logger.log(Level.SEVERE, "vehicle ${record.id} has an unreadable design", e)
                player.sendMessage(Messages.error("車のデータを読み込めませんでした。"))
                return@lookUp
            }
            val scale = settings.body(record.type).scale
            val ground = clicked ?: player.location
            val heading = player.location.yaw
            if (!Vehicle.fits(design, scale, ground, heading)) {
                player.sendMessage(Messages.error("ここには車を出す空きがありません。"))
                player.sendMessage(Messages.detail("広い場所で鍵を使ってください。"))
                return@lookUp
            }
            val replaced = vehicles.bringOut(
                player.uniqueId,
                key,
                design,
                scale,
                settings.performance(record.type, record.tuning),
                Condition(settings.body(record.type).durability, record.damage, settings.toughness(record.tuning)),
                ground,
                heading,
                settings.idleSeconds,
            )
            player.sendMessage(Messages.success("「${record.name}」を出しました。"))
            player.sendMessage(Messages.detail("右クリックで乗れます。もう一度鍵を使うとしまえます。"))
            if (replaced) player.sendMessage(Messages.detail("先に出していた車はしまいました。"))
        }
    }

    /** What [player] is called, or their id when this server never learnt their name. */
    private fun nameOf(player: OfflinePlayer): String = player.name ?: player.uniqueId.toString()

    private companion object {
        const val USE_COOLDOWN_TICKS = 5
    }
}

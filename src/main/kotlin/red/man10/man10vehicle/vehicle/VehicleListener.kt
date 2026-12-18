package red.man10.man10vehicle.vehicle

import io.papermc.paper.event.player.PrePlayerAttackEntityEvent
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.NamespacedKey
import org.bukkit.Sound
import org.bukkit.SoundCategory
import org.bukkit.attribute.Attribute
import org.bukkit.attribute.AttributeModifier
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.entity.EntityDismountEvent
import org.bukkit.event.entity.EntityMountEvent
import org.bukkit.event.player.PlayerInteractAtEntityEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerSwapHandItemsEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.plugin.Plugin
import red.man10.man10vehicle.garage.VehicleKeys
import red.man10.man10vehicle.message.Messages

/**
 * プレイヤーの操作を、出ている車につなぐ。
 * 右クリックで乗る（スニーク中ならトランクを開ける）、左クリックでクラクション、持ち替えキーでヘッドライト。
 * 乗っている間は、プレイヤーの体を車種で決めた大きさにする。降りたときは、車の横に立たせる。
 */
internal class VehicleListener(
    private val plugin: Plugin,
    private val keys: VehicleKeys,
    private val vehicles: VehicleManager,
) : Listener {

    private val riderScaleKey = NamespacedKey(plugin, "rider_scale")

    @EventHandler
    fun onInteract(event: PlayerInteractEntityEvent) {
        // エンティティへのクリックは、クリックした位置つきと位置なしの 2 回届く。
        if (event is PlayerInteractAtEntityEvent || event.hand != EquipmentSlot.HAND) return
        val active = vehicles.activeOf(event.rightClicked) ?: return
        val vehicle = active.vehicle
        val player = event.player
        if (player.vehicle != null) return
        val mayDrive = keys.holds(player, active.key)
        // スニーク中は座ってもすぐ降りてしまうので、スニークしながらのクリックは乗るためではなく、トランクを開けるために使う。
        if (player.isSneaking) {
            when {
                vehicle.model.trunk == 0 -> player.sendMessage(Messages.error("この車にトランクはありません。"))
                !mayDrive -> player.sendMessage(Messages.error("トランクを開けるには、この車の鍵が必要です。"))
                else -> vehicles.onTrunk(player, active.key.vehicleId, vehicle.model)
            }
            return
        }
        val seat = vehicle.board(player, mayDrive)
        if (seat === vehicle.seats.first()) {
            if (active.condition.isBroken) {
                player.sendMessage(Messages.error("この車は壊れていて走れません。").append(Messages.note(" ${VehicleManager.BROKEN_HELP}")))
            } else {
                val help = if (vehicle.nitro == null) DRIVING_HELP else "$DRIVING_HELP ・ $NITRO_HELP"
                player.sendActionBar(Component.text(help, NamedTextColor.GREEN))
                Speedometer.hold(active, HELP_TICKS)
            }
        } else if (seat == null) {
            val message = if (!mayDrive && vehicle.seats.first().rider == null) {
                "運転席に座るには、この車の鍵が必要です。"
            } else {
                "空いている座席がありません。"
            }
            player.sendMessage(Messages.error(message))
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onMount(event: EntityMountEvent) {
        val player = event.entity as? Player ?: return
        val vehicle = vehicles.activeOf(event.mount)?.vehicle ?: return
        val size = player.getAttribute(Attribute.SCALE) ?: return
        size.removeModifier(riderScaleKey)
        val scale = vehicle.model.riderScale
        if (scale == 1.0) return
        // プレイヤーと一緒には保存されない形で付ける。サーバーが落ちても、小さいまま残ることがない。
        size.addTransientModifier(AttributeModifier(riderScaleKey, scale - 1.0, AttributeModifier.Operation.MULTIPLY_SCALAR_1))
    }

    @EventHandler(ignoreCancelled = true)
    fun onDismount(event: EntityDismountEvent) {
        val player = event.entity as? Player ?: return
        // 何から、どう降りたかに関係なく、大きさを元に戻す。しまわれる途中の車は、乗っていた人が降りる時点ではもう管理から外れている。
        player.getAttribute(Attribute.SCALE)?.removeModifier(riderScaleKey)
        // プラグインの無効化で車をしまうときも全員を降ろすが、そのときはもうタスクを予約できない。
        if (!plugin.isEnabled) return
        val vehicle = vehicles.activeOf(event.dismounted)?.vehicle ?: return
        val seat = vehicle.seatOn(event.dismounted) ?: return
        val exit = vehicle.exitLocation(seat) ?: return
        val left = event.dismounted.location
        // このイベントの後で、サーバーがプレイヤーを座席から動かす。ここでテレポートしても、それで上書きされてしまう。
        plugin.server.scheduler.runTask(
            plugin,
            Runnable {
                // テレポートで座席を離れた人は、すでに行き先にいるので動かさない。
                val now = player.location
                val gotOut = now.world == left.world && now.distanceSquared(left) <= GOT_OUT_RANGE * GOT_OUT_RANGE
                if (player.isOnline && !player.isDead && player.vehicle == null && gotOut) {
                    player.teleport(exit.setDirection(now.direction))
                }
            },
        )
    }

    // 運転手の左クリックはクラクション。何もない所やブロックへのクリックはこのイベントで届き、
    @EventHandler
    fun onLeftClick(event: PlayerInteractEvent) {
        if (event.action == Action.LEFT_CLICK_AIR || event.action == Action.LEFT_CLICK_BLOCK) honk(event.player)
    }

    // エンティティへのクリックはこのイベントで届く。運転席からだと、たいていは自分の車に当たる。
    @EventHandler
    fun onAttack(event: PrePlayerAttackEntityEvent) {
        if (honk(event.player)) event.isCancelled = true
    }

    /** [player] が運転している車のクラクションを鳴らす。運転していなければ false。 */
    private fun honk(player: Player): Boolean {
        val active = driving(player) ?: return false
        val horn = active.vehicle.horn ?: return true
        val now = plugin.server.currentTick
        if (now - active.honked < HORN_COOLDOWN_TICKS) return true
        active.honked = now
        val at = active.vehicle.location
        at.world.playSound(at, horn, SoundCategory.PLAYERS, HORN_VOLUME, 1f)
        return true
    }

    // 利き手と逆の手に持ち替えるキー（初期設定は F）を、運転手のライトのスイッチにする。
    @EventHandler(ignoreCancelled = true)
    fun onSwapHands(event: PlayerSwapHandItemsEvent) {
        val vehicle = driving(event.player)?.vehicle ?: return
        event.isCancelled = true
        vehicle.headlights = !vehicle.headlights
        event.player.playSound(event.player.location, Sound.BLOCK_LEVER_CLICK, SWITCH_VOLUME, if (vehicle.headlights) 1.2f else 0.9f)
    }

    // 座席に座ったままサーバーを抜けると、次に入ったとき座席のあった位置（地面の中）に出てしまう。抜ける前に降ろしておく。
    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        val carrier = event.player.vehicle ?: return
        val vehicle = vehicles.activeOf(carrier)?.vehicle ?: return
        vehicle.seatOn(carrier)?.let(vehicle::unseat)
    }

    /** [player] が運転席に座っている車。運転していなければ null。 */
    private fun driving(player: Player): ActiveVehicle? {
        val carrier = player.vehicle ?: return null
        val active = vehicles.activeOf(carrier) ?: return null
        return active.takeIf { it.vehicle.seats.first().carrier == carrier }
    }

    private companion object {
        // ただ降りただけの人を、サーバーが座席からどれだけ離れた所に置くことがあるか（ブロック）。
        const val GOT_OUT_RANGE = 3.0

        const val DRIVING_HELP = "W/S 前後 ・ A/D 旋回 ・ スペース ブレーキ ・ F ライト ・ 左クリック ホーン ・ スニーク 降りる"

        // ニトロの付いた車の運転手には、これも続けて案内する。
        const val NITRO_HELP = "ダッシュ ニトロ"

        // 操作の案内を読ませておく時間（tick）。
        const val HELP_TICKS = 60

        // クラクションは 30 ブロックほど先まで聞こえる音量にして、鳴らせるのは 1 秒に 2 回まで。
        const val HORN_VOLUME = 2.0f
        const val HORN_COOLDOWN_TICKS = 10

        const val SWITCH_VOLUME = 0.6f
    }
}

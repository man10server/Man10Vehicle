package red.man10.man10vehicle.vehicle

import io.papermc.paper.event.player.PrePlayerAttackEntityEvent
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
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
import org.bukkit.event.entity.EntityDamageEvent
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
import java.util.UUID

/**
 * プレイヤーの操作を、出ている車につなぐ。
 * 右クリックで乗る、鍵を持ってスニーク + 右クリックで展示する、左クリックでクラクション、持ち替えキーでヘッドライト。
 * ウィリーできる車種を運転している間は、右クリックで、ウィリーを始めるかやめる。
 * 展示している車も、乗った後の操作はここで受け取る（右クリックを受け取るのは、展示の側）。
 * 乗っている間は、プレイヤーの体を車種で決めた大きさにする。代わりに人形を見せる座席では、人形の頭の中に隠れる大きさまで縮める。
 * 降りたときは、車の横に立たせる。
 */
internal class VehicleListener(
    private val plugin: Plugin,
    private val keys: VehicleKeys,
    private val vehicles: VehicleManager,
) : Listener {

    private val riderScaleKey = NamespacedKey(plugin, "rider_scale")
    private val cameraKey = NamespacedKey(plugin, "rider_camera")

    // 車か、ウィリーできる車の運転席から、最後に右クリックした tick。
    private val lastClick = HashMap<UUID, Int>()

    /**
     * 車を右クリックした人を、座席に座らせる。
     *
     * 車の当たり判定へのクリックは、このプラグインだけが扱う。ほかのプラグインより先に受け取って、取り消しておく。
     * そうしないと、土地を守るプラグインが「ここではエンティティを使えない」と判断して、クリックした人に断りの文を出す。
     * 車に乗れるかどうかは、土地ではなく、この車の決まり（運転席は鍵か合鍵を持つ人だけ）で決める。
     */
    @EventHandler(priority = EventPriority.LOWEST)
    fun onInteract(event: PlayerInteractEntityEvent) {
        val player = event.player
        vehicles.wheelieOf(player)?.let { driven ->
            event.isCancelled = true
            if (event.hand == EquipmentSlot.HAND) switchWheelie(player, driven)
            return
        }
        val active = vehicles.activeOf(event.rightClicked) ?: return
        event.isCancelled = true
        if (event.hand != EquipmentSlot.HAND) return
        // 乗った後もボタンを押し続けていると、右クリックがまた届く。それでウィリーを始めないように、ここから数えておく。
        isRepeated(player)
        val vehicle = active.vehicle
        if (player.vehicle != null) return
        val id = active.key.vehicleId
        val hasMaster = keys.holds(player, active.key)
        val spare = if (hasMaster) null else vehicles.spareHeldBy(player, id)
        val hold = vehicles.holds[id]
        // 運転席に座れない理由。確保されている車は、鍵に関係なく、その参加者だけが運転できる。
        val refusal = when {
            hold != null -> if (hold.driver == player.uniqueId) null else "${hold.terms.label}のため運転席には座れません。"
            !hasMaster && spare == null -> "運転席に座るにはこの車の鍵が必要です。"
            else -> vehicles.holds.ofDriver(player.uniqueId)?.let { "${it.terms.label}のため別の車は運転できません。" }
        }
        val mayDrive = refusal == null
        // スニーク中は、座ってもすぐ降りてしまう。乗る代わりに、鍵を手に持っている人の操作として伝える。
        if (player.isSneaking) {
            val item = player.inventory.itemInMainHand
            if (keys.read(item) == active.key) vehicles.onSneakClicked(player, active.key)
            if (keys.readSpare(item)?.vehicleId == id) player.sendMessage(Messages.error("合鍵では車を展示できません。"))
            return
        }
        val seat = vehicle.board(player, mayDrive)
        if (seat === vehicle.seats.first()) {
            // 確保されている車は、その参加者が出したときのまま扱う。
            if (hold != null) return greetDriver(player, active)
            active.spare = spare
            if (vehicles.takeOver(player, active)) player.sendMessage(Messages.detail(VehicleManager.REPLACED))
            greetDriver(player, active)
            if (spare != null) vehicles.onSpareDriven(player, spare)
        } else if (seat == null) {
            val driverSeat = vehicle.seats.first()
            val message = when {
                // 座れる席は空いているのに、座らせられなかった。ほかのプラグインが、最後の段階で止めている。
                vehicle.seats.any { it.rider == null && (mayDrive || it !== driverSeat) } -> "いまはこの車に乗れません。"
                refusal != null && driverSeat.rider == null -> refusal
                else -> "空いている座席がありません。"
            }
            player.sendMessage(Messages.error(message))
        }
    }

    /** [active] の運転席に座った [player] に、操作のしかたと、車の傷み具合を伝える。 */
    fun greetDriver(player: Player, active: ActiveVehicle) {
        if (active.condition.isBroken) {
            player.sendMessage(Messages.error("この車は壊れていて走れません。").append(Messages.note(" ${VehicleManager.BROKEN_HELP}")))
            return
        }
        val help = if (active.vehicle.model.wheelie == 0.0) DRIVING_HELP else "$DRIVING_HELP・$WHEELIE_HELP"
        player.sendActionBar(Component.text(help, NamedTextColor.GREEN, TextDecoration.BOLD))
        Speedometer.hold(active, HELP_TICKS)
        val left = active.condition.durability - active.condition.damage
        if (left <= VehicleManager.LOW_DURABILITY) {
            player.sendMessage(
                Messages.warn("車体の耐久力が残り $left です。0 になると廃車になります。").append(Messages.note(" ${VehicleManager.BROKEN_HELP}")),
            )
        }
    }

    /**
     * エンティティへのクリックは、クリックした位置つきの知らせも、別に届く。そちらも [onInteract] と同じ理由で取り消す。
     * 座らせるのは、位置なしの知らせを受け取ったとき。
     */
    @EventHandler(priority = EventPriority.LOWEST)
    fun onInteractAt(event: PlayerInteractAtEntityEvent) {
        if (vehicles.activeOf(event.rightClicked) != null || vehicles.wheelieOf(event.player) != null) event.isCancelled = true
    }

    /**
     * ウィリーできる車の運転手の右クリックは、ふつうは [ClickPad] に当たって [onInteract] に届く。
     * 乗った直後の、まだ当たり判定が出ていない間は、こちらに届くことがある。持っている物は使わせない。
     */
    @EventHandler(priority = EventPriority.LOWEST)
    fun onRightClick(event: PlayerInteractEvent) {
        if (event.action != Action.RIGHT_CLICK_AIR && event.action != Action.RIGHT_CLICK_BLOCK) return
        val driven = vehicles.wheelieOf(event.player) ?: return
        event.isCancelled = true
        if (event.hand == EquipmentSlot.HAND) switchWheelie(event.player, driven)
    }

    /** [active] の運転手 [player] が右クリックしたので、ウィリーを始めるか、やめる。押し続けている間は、最初の 1 回だけ数える。 */
    private fun switchWheelie(player: Player, active: ActiveVehicle) {
        if (isRepeated(player) || active.vehicle.toggleWheelie()) return
        player.sendActionBar(Component.text("スピードを出して右クリックするとウィリーします。", NamedTextColor.YELLOW))
        Speedometer.hold(active, HINT_TICKS)
    }

    /** [player] の右クリックが、押し続けたために続けて届いたものかどうか。右クリックを受け取るたびに呼ぶ。 */
    private fun isRepeated(player: Player): Boolean {
        val now = plugin.server.currentTick
        val last = lastClick.put(player.uniqueId, now)
        return last != null && now - last < REPEAT_TICKS
    }

    /**
     * この車が人を座席に座らせる操作を、ほかのプラグインが取り消していたら、元に戻す。
     *
     * 土地を守るプラグインは、建築できない場所でエンティティに乗る操作を取り消す。道路を保護しているサーバーでは、
     * 管理者以外が車に乗れなくなってしまう。車に乗れるかどうかは、土地ではなく、この車の決まりで決める。
     * 取り消したプラグインが出す断りの文までは消せない（WorldGuard なら、リージョンに ride allow を付けると出なくなる）。
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    fun onSeating(event: EntityMountEvent) {
        if (event.isCancelled && isSeatedByVehicle(event)) event.isCancelled = false
    }

    /** [event] が、車が人を自分の座席に座らせる操作かどうか。 */
    private fun isSeatedByVehicle(event: EntityMountEvent): Boolean {
        val player = event.entity as? Player ?: return false
        return vehicles.rideableOf(event.mount)?.isSeating(player) == true
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onMount(event: EntityMountEvent) {
        val player = event.entity as? Player ?: return
        val vehicle = vehicles.rideableOf(event.mount) ?: return
        val hidden = vehicle.seatOn(event.mount)?.spec?.neck != null
        multiply(player, Attribute.SCALE, riderScaleKey, vehicle.model.riderScale * if (hidden) Doll.HIDDEN_SCALE else 1.0)
        multiply(player, Attribute.CAMERA_DISTANCE, cameraKey, if (hidden) Doll.CAMERA_DISTANCE else 1.0)
    }

    /**
     * 乗っている間だけ、[player] の [attribute] を [by] 倍にする。1 なら、元に戻す。
     * プレイヤーと一緒には保存されない形で付ける。サーバーが落ちても、小さいまま残ることがない。
     */
    private fun multiply(player: Player, attribute: Attribute, key: NamespacedKey, by: Double) {
        val value = player.getAttribute(attribute) ?: return
        value.removeModifier(key)
        if (by != 1.0) value.addTransientModifier(AttributeModifier(key, by - 1.0, AttributeModifier.Operation.MULTIPLY_SCALAR_1))
    }

    /** 乗っている間だけ変えていた [player] の大きさとカメラの距離を、元に戻す。 */
    fun restore(player: Player) {
        multiply(player, Attribute.SCALE, riderScaleKey, 1.0)
        multiply(player, Attribute.CAMERA_DISTANCE, cameraKey, 1.0)
    }

    /**
     * 乗っている人の頭が、天井の中に入っても、窒息させない。
     * 天井の下を通れるかどうかは、車種で決めた車の高さだけで決まる。バイクに乗った人の目は、それより高い所にある。
     */
    @EventHandler(priority = EventPriority.LOWEST)
    fun onSuffocate(event: EntityDamageEvent) {
        if (event.cause != EntityDamageEvent.DamageCause.SUFFOCATION) return
        val carrier = (event.entity as? Player)?.vehicle ?: return
        if (vehicles.rideableOf(carrier) != null) event.isCancelled = true
    }

    @EventHandler(ignoreCancelled = true)
    fun onDismount(event: EntityDismountEvent) {
        val player = event.entity as? Player ?: return
        // 何から、どう降りたかに関係なく、大きさを元に戻す。しまわれる途中の車は、乗っていた人が降りる時点ではもう管理から外れている。
        restore(player)
        // プラグインの無効化で車をしまうときも全員を降ろすが、そのときはもうタスクを予約できない。
        if (!plugin.isEnabled) return
        val vehicle = vehicles.rideableOf(event.dismounted) ?: return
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
        val vehicle = driving(player) ?: return false
        val horn = vehicle.horn ?: return true
        val now = plugin.server.currentTick
        if (now - vehicle.honked < HORN_COOLDOWN_TICKS) return true
        vehicle.honked = now
        val at = vehicle.location
        at.world.playSound(at, horn.sound, SoundCategory.PLAYERS, horn.volume, 1f)
        return true
    }

    // 利き手と逆の手に持ち替えるキー（初期設定は F）を、運転手のライトのスイッチにする。
    @EventHandler(ignoreCancelled = true)
    fun onSwapHands(event: PlayerSwapHandItemsEvent) {
        val vehicle = driving(event.player) ?: return
        event.isCancelled = true
        vehicle.headlights = !vehicle.headlights
        event.player.playSound(event.player.location, Sound.BLOCK_LEVER_CLICK, SWITCH_VOLUME, if (vehicle.headlights) 1.2f else 0.9f)
    }

    // 座席に座ったままサーバーを抜けると、次に入ったとき座席のあった位置（地面の中）に出てしまう。抜ける前に降ろしておく。
    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        lastClick.remove(event.player.uniqueId)
        val carrier = event.player.vehicle ?: return
        val vehicle = vehicles.rideableOf(carrier) ?: return
        vehicle.seatOn(carrier)?.let(vehicle::unseat)
    }

    /** [player] が運転席に座っている車。運転していなければ null。 */
    private fun driving(player: Player): Rideable? {
        val carrier = player.vehicle ?: return null
        return vehicles.rideableOf(carrier)?.takeIf { it.seats.first().carrier == carrier }
    }

    private companion object {
        // ただ降りただけの人を、サーバーが座席からどれだけ離れた所に置くことがあるか（ブロック）。
        const val GOT_OUT_RANGE = 3.0

        const val DRIVING_HELP = "W/S/A/D 運転・スペース ブレーキ・F ライト・左クリック ホーン・スニーク 降りる"

        const val WHEELIE_HELP = "右クリック ウィリー"

        // 操作の案内と、ウィリーのしかたを読ませておく時間（tick）。
        const val HELP_TICKS = 60
        const val HINT_TICKS = 30

        // 右クリックを押し続けると、クリックは 4 tick ごとに届く。この間隔（tick）より短ければ、押し続けているとみなす。
        const val REPEAT_TICKS = 7

        // クラクションを鳴らせるのは、1 秒に 2 回まで。
        const val HORN_COOLDOWN_TICKS = 10

        const val SWITCH_VOLUME = 0.6f
    }
}

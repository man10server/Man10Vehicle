package red.man10.man10vehicle.garage

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.OfflinePlayer
import org.bukkit.block.BlockFace
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.plugin.Plugin
import red.man10.man10vehicle.body.BodyDesign
import red.man10.man10vehicle.body.BodyType
import red.man10.man10vehicle.config.Settings
import red.man10.man10vehicle.config.SettingsStore
import red.man10.man10vehicle.message.Messages
import red.man10.man10vehicle.payment.Cost
import red.man10.man10vehicle.payment.Payments
import red.man10.man10vehicle.selection.Region
import red.man10.man10vehicle.storage.VehicleRecord
import red.man10.man10vehicle.storage.VehicleRepository
import red.man10.man10vehicle.upgrade.Upgrade
import red.man10.man10vehicle.vehicle.Condition
import red.man10.man10vehicle.vehicle.Vehicle
import red.man10.man10vehicle.vehicle.VehicleManager
import java.time.LocalDateTime
import java.util.UUID
import java.util.logging.Level

/**
 * Registered vehicles: turning a build into one, handing out the key that stands for it, bringing
 * the vehicle out and putting it away when that key is used, and selling upgrades to whoever holds it.
 */
class Garage(
    private val plugin: Plugin,
    private val repository: VehicleRepository,
    private val keys: VehicleKeys,
    private val vehicles: VehicleManager,
    private val payments: Payments,
    private val store: SettingsStore,
) : Listener {

    private val settings: Settings get() = store.current

    // Vehicles being looked up, so that a second click does not bring out a second one.
    private val loading = HashSet<UUID>()

    // Vehicles an upgrade or a repair is being bought for, so that one price cannot buy two.
    private val buying = HashSet<UUID>()

    // Server tick of each player's last use of a key.
    private val lastUse = HashMap<UUID, Int>()

    init {
        vehicles.onDamaged = { id, damage ->
            inBackground({ repository.setDamage(id, damage) }) { result ->
                result.exceptionOrNull()?.let { e ->
                    plugin.logger.log(Level.SEVERE, "could not store the damage to vehicle $id", e)
                }
            }
        }
    }

    /** What registering a build as a vehicle of class [type] costs, the way players read it. */
    fun describeRegistrationCost(type: BodyType): Component = payments.describe(settings.body(type).registrationCost)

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
        inBackground({ repository.insert(id, name, design.type, bytes, creator, LocalDateTime.now()) }) { result ->
            val record = result.getOrElse { e ->
                plugin.logger.log(Level.SEVERE, "could not store vehicle $id", e)
                payments.refund(player, cost)
                player.sendMessage(Messages.error("データベースに保存できず、登録できませんでした。"))
                player.sendMessage(Messages.detail("費用はお返ししました。"))
                return@inBackground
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

    /** Shows [viewer] the vehicles [creator] registered, each with a button that reissues its key. */
    fun list(viewer: Player, creator: OfflinePlayer) {
        inBackground({ repository.listByCreator(creator.uniqueId) }) { result ->
            val vehicles = result.getOrElse { e ->
                plugin.logger.log(Level.SEVERE, "could not list the vehicles of ${creator.uniqueId}", e)
                viewer.sendMessage(Messages.error("データベースに接続できません。"))
                return@inBackground
            }
            val name = creator.name ?: creator.uniqueId.toString()
            if (vehicles.isEmpty()) {
                viewer.sendMessage(Messages.warn("$name が登録した車はありません。"))
                return@inBackground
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
        inBackground({ repository.reissueKey(creator.uniqueId, number) }) { result ->
            val record = result.getOrElse { e ->
                plugin.logger.log(Level.SEVERE, "could not reissue the key of vehicle $number of ${creator.uniqueId}", e)
                admin.sendMessage(Messages.error("データベースに接続できません。"))
                return@inBackground
            }
            if (record == null) {
                admin.sendMessage(Messages.error("その作成者とナンバーの車は登録されていません。"))
                return@inBackground
            }
            vehicles.putAway(record.id)
            val key = keys.create(record, creator.name ?: creator.uniqueId.toString(), settings.keyGlints(record.tuning))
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
        lookUp(player, key) { record ->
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
            vehicles.bringOut(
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
        }
    }

    /** Shows [player] the vehicle [key] opens: its upgrades, and what the next level of each costs. */
    fun status(player: Player, key: KeyData) {
        lookUp(player, key) { record ->
            if (record == null) return@lookUp
            player.sendMessage(
                Messages.header("「${record.name}」").append(Messages.note(" (${record.type.displayName}車 / ${record.plate})")),
            )
            val durability = settings.body(record.type).durability
            val health = Messages.info("耐久力 ${(durability - record.damage).coerceAtLeast(0)}/$durability")
            player.sendMessage(
                if (record.damage == 0) {
                    health
                } else {
                    health.append(Messages.note("  修理: "))
                        .append(Messages.price(payments.describe(settings.repairCost)))
                        .append(Component.space())
                        .append(Messages.button("修理する", "/vehicle repair", "クリックで修理する"))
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
                            .append(Messages.price(payments.describe(settings.upgradeCost(record.type, upgrade, level))))
                            .append(Component.space())
                            .append(
                                Messages.button(
                                    "強化する",
                                    "/vehicle upgrade ${upgrade.key}",
                                    "クリックで${upgrade.displayName}を強化する",
                                ),
                            )
                    },
                )
            }
        }
    }

    /**
     * Raises [upgrade] of the vehicle [key] opens by one level, for what that level costs [player].
     * [done] hears whether it went through, once that is settled.
     */
    fun upgrade(player: Player, key: KeyData, upgrade: Upgrade, done: (Boolean) -> Unit = {}) {
        if (!buying.add(key.vehicleId)) return done(false)
        fun finish(bought: Boolean) {
            buying.remove(key.vehicleId)
            done(bought)
        }
        lookUp(player, key) { record ->
            val cost = record?.let { priceOf(player, it, upgrade) }
            if (record == null || cost == null || !payments.charge(player, cost)) return@lookUp finish(false)
            val level = record.tuning.level(upgrade)
            inBackground({ repository.raise(record.id, upgrade, level) }) { result ->
                if (result.getOrDefault(false)) {
                    val tuning = record.tuning.with(upgrade, level + 1)
                    vehicles.retune(record.id, settings.performance(record.type, tuning), settings.toughness(tuning))
                    if (settings.keyGlints(tuning)) keys.glint(player, key)
                    player.sendMessage(
                        Messages.success(
                            "「${record.name}」の${upgrade.displayName}を Lv${level + 1} にしました。",
                        ),
                    )
                    finish(true)
                } else {
                    result.exceptionOrNull()?.let { e ->
                        plugin.logger.log(Level.SEVERE, "could not upgrade vehicle ${record.id}", e)
                    }
                    payments.refund(player, cost)
                    player.sendMessage(Messages.error("強化を保存できなかったため、費用はお返ししました。"))
                    finish(false)
                }
            }
        }
    }

    /**
     * Undoes all the damage to the vehicle [key] opens, for what a repair costs [player].
     * [done] hears whether it went through, once that is settled.
     */
    fun repair(player: Player, key: KeyData, done: (Boolean) -> Unit = {}) {
        if (!buying.add(key.vehicleId)) return done(false)
        fun finish(bought: Boolean) {
            buying.remove(key.vehicleId)
            done(bought)
        }
        lookUp(player, key) { record ->
            val cost = settings.repairCost
            val refusal = when {
                record == null -> null
                record.damage == 0 -> Messages.warn("この車は傷んでいません。")
                else -> payments.refusal(player, cost)?.append(Messages.note(" 必要: "))
                    ?.append(Messages.price(payments.describe(cost)))
            }
            refusal?.let(player::sendMessage)
            if (record == null || refusal != null || !payments.charge(player, cost)) return@lookUp finish(false)
            inBackground({ repository.setDamage(record.id, 0) }) { result ->
                if (result.isSuccess) {
                    vehicles.repair(record.id)
                    player.sendMessage(Messages.success("「${record.name}」を修理しました。"))
                } else {
                    plugin.logger.log(Level.SEVERE, "could not repair vehicle ${record.id}", result.exceptionOrNull())
                    payments.refund(player, cost)
                    player.sendMessage(Messages.error("修理を保存できなかったため、費用はお返ししました。"))
                }
                finish(result.isSuccess)
            }
        }
    }

    /** What the next level of [upgrade] costs for [record], or null after telling [player] why they cannot have it. */
    private fun priceOf(player: Player, record: VehicleRecord, upgrade: Upgrade): Cost? {
        val spec = settings.upgrade(upgrade)
        val level = record.tuning.level(upgrade)
        if (level >= spec.maxLevel) {
            player.sendMessage(Messages.error("${upgrade.displayName}はこれ以上強化できません。"))
            return null
        }
        val cost = settings.upgradeCost(record.type, upgrade, level)
        val refusal = payments.refusal(player, cost) ?: return cost
        player.sendMessage(
            refusal.append(Messages.note(" 必要: ")).append(Messages.price(payments.describe(cost))),
        )
        return null
    }

    /** The key [player] holds in their main hand, or null after telling them to hold one. */
    fun heldKey(player: Player): KeyData? {
        val key = keys.read(player.inventory.itemInMainHand)
        if (key == null) {
            player.sendMessage(Messages.error("車の鍵を手に持って実行してください。"))
        }
        return key
    }

    /**
     * Loads the vehicle [key] opens and hands it to [then], or hands it null after telling [player]
     * why the key opens nothing. [then] gets null as well when [player] has left meanwhile: callers
     * mark vehicles as being worked on, and have to hear back to unmark them.
     */
    fun lookUp(player: Player, key: KeyData, then: (VehicleRecord?) -> Unit) {
        inBackground({ repository.find(key.vehicleId) }) { result ->
            if (!player.isOnline) return@inBackground then(null)
            val problem = when {
                result.isFailure -> {
                    plugin.logger.log(Level.SEVERE, "could not load vehicle ${key.vehicleId}", result.exceptionOrNull())
                    "データベースに接続できません。"
                }
                result.getOrNull() == null -> "この鍵の車は登録されていません。"
                result.getOrNull()?.keyVersion != key.version -> "この鍵は無効になっています。"
                else -> null
            }
            if (problem != null) player.sendMessage(Messages.error(problem))
            then(if (problem == null) result.getOrNull() else null)
        }
    }

    /**
     * Whether [player] may break every block in [region], going by what the plugins that protect land,
     * such as WorldGuard, say to them breaking it. Stops at the first block they may not break.
     */
    private fun mayBreak(player: Player, region: Region): Boolean {
        for (x in region.minX..region.maxX) for (y in region.minY..region.maxY) for (z in region.minZ..region.maxZ) {
            val block = region.world.getBlockAt(x, y, z)
            if (block.type.isAir) continue
            val event = BlockBreakEvent(block, player)
            // The build is taken, not mined: whoever goes on to handle the event has nothing to drop.
            event.isDropItems = false
            event.expToDrop = 0
            if (!event.callEvent()) return false
        }
        return true
    }

    /** Takes the build away. Nothing drops, and neighbouring blocks are left as they are. */
    private fun clear(region: Region) {
        for (x in region.minX..region.maxX) for (y in region.minY..region.maxY) for (z in region.minZ..region.maxZ) {
            region.world.getBlockAt(x, y, z).setType(Material.AIR, false)
        }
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

    /** Runs [work] off the server thread and hands its outcome to [then] back on it. */
    private fun <T> inBackground(work: () -> T, then: (Result<T>) -> Unit) {
        val scheduler = plugin.server.scheduler
        scheduler.runTaskAsynchronously(
            plugin,
            Runnable {
                val result = runCatching(work)
                scheduler.runTask(plugin, Runnable { then(result) })
            },
        )
    }

    private companion object {
        const val USE_COOLDOWN_TICKS = 5
    }
}

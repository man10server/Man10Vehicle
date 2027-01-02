package red.man10.man10vehicle.command

import com.mojang.brigadier.Command
import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.builder.RequiredArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.tree.LiteralCommandNode
import io.papermc.paper.command.brigadier.CommandSourceStack
import io.papermc.paper.command.brigadier.Commands
import net.kyori.adventure.text.Component
import org.bukkit.Bukkit
import org.bukkit.OfflinePlayer
import org.bukkit.entity.Player
import red.man10.man10vehicle.api.EndReason
import red.man10.man10vehicle.config.Settings
import red.man10.man10vehicle.config.SettingsStore
import red.man10.man10vehicle.garage.Dealer
import red.man10.man10vehicle.garage.Garage
import red.man10.man10vehicle.garage.KeyData
import red.man10.man10vehicle.garage.Parking
import red.man10.man10vehicle.garage.SpareKeys
import red.man10.man10vehicle.garage.TuningMenus
import red.man10.man10vehicle.garage.VehicleLookup
import red.man10.man10vehicle.garage.Workshop
import red.man10.man10vehicle.message.Messages
import red.man10.man10vehicle.model.Appearance
import red.man10.man10vehicle.model.VehicleModel
import red.man10.man10vehicle.payment.Tickets
import red.man10.man10vehicle.storage.VehicleRepository
import red.man10.man10vehicle.upgrade.Tuning
import red.man10.man10vehicle.vehicle.Vehicle
import red.man10.man10vehicle.vehicle.VehicleManager

/** `/vehicle` コマンド。サブコマンドの形と、だれが実行できるか、どのクラスに仕事を渡すかを決める。 */
class VehicleCommand(
    private val dealer: Dealer,
    private val garage: Garage,
    private val lookup: VehicleLookup,
    private val workshop: Workshop,
    private val menus: TuningMenus,
    private val parking: Parking,
    private val spares: SpareKeys,
    private val tickets: Tickets,
    private val vehicles: VehicleManager,
    private val store: SettingsStore,
) {

    /**
     * ワールドの名前を並べた設定 1 つと、それを `admin` の下のコマンド [command] で変えるときの文。
     * [listed] は今のワールド、[save] は書き換え方、[title] はそこにあるワールドの呼び方。
     * [already]・[added]・[removed] は、ワールドの名前の後ろに続ける。[notes] は、変えた後に添える案内。
     */
    private class WorldList(
        val command: String,
        val title: String,
        val already: String,
        val added: String,
        val removed: String,
        val listed: () -> List<String>,
        val save: (List<String>) -> Settings,
        val notes: (name: String, adding: Boolean) -> List<Component> = { _, _ -> emptyList() },
    )

    private val help = Help(tickets)

    private val allowed = WorldList(
        command = "world",
        title = "車を使えるワールド",
        already = "ではもう車を使えます。",
        added = "で車を使えるようにしました。",
        removed = "で車を使えないようにしました。",
        listed = { store.current.allowedWorlds },
        save = store::allowWorlds,
    )

    private val circuits = WorldList(
        command = "circuit",
        title = "サーキットモードのワールド",
        already = "はもうサーキットモードです。",
        added = "をサーキットモードにしました。",
        removed = "のサーキットモードをやめました。",
        listed = { store.current.circuit.worlds },
        save = store::setCircuits,
        notes = ::circuitNotes,
    )

    fun build(): LiteralCommandNode<CommandSourceStack> =
        Commands.literal("vehicle")
            .executes { context ->
                help.show(context.source.sender)
                Command.SINGLE_SUCCESS
            }
            .then(buyCommand())
            .then(userCommand("tune").executes(withKey { player, key -> menus.open(player, key) }))
            .then(userCommand("status").executes(withKey { player, key -> workshop.status(player, key) }))
            .then(userCommand("park").executes(withKey { player, key -> parking.park(player, key) }))
            .then(keyCommand())
            .then(adminCommand())
            .build()

    /** `key create [時間]`: 手に持っている鍵の車の合鍵を作る。時間を省くと期限なし。`key list`: 合鍵の一覧。 */
    private fun keyCommand(): LiteralArgumentBuilder<CommandSourceStack> =
        userCommand("key")
            .then(
                Commands.literal("create")
                    .executes(withKey { player, key -> spares.create(player, key, null) })
                    .then(
                        Commands.argument("hours", IntegerArgumentType.integer(1, MAX_SPARE_HOURS)).executes(
                            playerOnly { player, context ->
                                val hours = IntegerArgumentType.getInteger(context, "hours")
                                lookup.heldKey(player)?.let { spares.create(player, it, hours) }
                            },
                        ),
                    ),
            )
            .then(Commands.literal("list").executes(withKey { player, key -> spares.list(player, key) }))

    /** 鍵を手に持って使うコマンド [name]。使う人の権限が必要。 */
    private fun userCommand(name: String): LiteralArgumentBuilder<CommandSourceStack> =
        Commands.literal(name).requires { it.sender.hasPermission(Permissions.USER) }

    /** `admin` 以下。管理者の権限が必要。 */
    private fun adminCommand(): LiteralArgumentBuilder<CommandSourceStack> =
        Commands.literal("admin")
            .requires { it.sender.hasPermission(Permissions.ADMIN) }
            .then(listCommand())
            .then(Commands.literal("give").then(onlinePlayerArgument().then(modelArgument().executes(::giveVehicle))))
            .then(ticketCommand())
            .then(voucherCommand())
            .then(Commands.literal("reload").executes(::reload))
            .then(stressCommand())
            .then(worldCommand(allowed))
            .then(worldCommand(circuits))
            .then(rekeyCommand())
            .then(releaseCommand())

    /** `admin list <登録者>`: その人の車の一覧。 */
    private fun listCommand(): LiteralArgumentBuilder<CommandSourceStack> =
        Commands.literal("list").then(
            registrantArgument().executes(
                playerOnly { player, context -> registrantNamed(player, context)?.let { garage.list(player, it) } },
            ),
        )

    /** `admin ticket <プレイヤー> [枚数]`: カーチケットを渡す。枚数を省くと 1 枚。 */
    private fun ticketCommand(): LiteralArgumentBuilder<CommandSourceStack> =
        Commands.literal("ticket").then(
            onlinePlayerArgument()
                .executes { context -> giveTickets(context, 1) }
                .then(
                    Commands.argument("amount", IntegerArgumentType.integer(1, MAX_TICKETS_AT_ONCE))
                        .executes { context -> giveTickets(context, IntegerArgumentType.getInteger(context, "amount")) },
                ),
        )

    /** `admin voucher <プレイヤー> <車種> [枚数]`: その車種の納車券を渡す。枚数を省くと 1 枚。 */
    private fun voucherCommand(): LiteralArgumentBuilder<CommandSourceStack> =
        Commands.literal("voucher").then(
            onlinePlayerArgument().then(
                modelArgument()
                    .executes { context -> giveVouchers(context, 1) }
                    .then(
                        Commands.argument("amount", IntegerArgumentType.integer(1, MAX_TICKETS_AT_ONCE))
                            .executes { context -> giveVouchers(context, IntegerArgumentType.getInteger(context, "amount")) },
                    ),
            ),
        )

    /** `admin <名前>`: [list] のワールドの一覧。`add` と `remove` で増減する。 */
    private fun worldCommand(list: WorldList): LiteralArgumentBuilder<CommandSourceStack> =
        Commands.literal(list.command)
            .executes { context -> listWorlds(context, list) }
            .then(
                Commands.literal("add").then(
                    worldArgument { Bukkit.getWorlds().map { it.name } - list.listed().toSet() }
                        .executes { context -> changeWorlds(context, list, adding = true) },
                ),
            )
            .then(
                Commands.literal("remove").then(
                    worldArgument { list.listed() }.executes { context -> changeWorlds(context, list, adding = false) },
                ),
            )

    /** `admin rekey <登録者> <ナンバー>`: 鍵を再発行する。 */
    private fun rekeyCommand(): LiteralArgumentBuilder<CommandSourceStack> =
        Commands.literal("rekey").then(
            registrantArgument().then(
                Commands.argument("number", IntegerArgumentType.integer(0, VehicleRepository.NUMBERS - 1)).executes(
                    playerOnly { player, context ->
                        val number = IntegerArgumentType.getInteger(context, "number")
                        registrantNamed(player, context)?.let { garage.reissueKey(player, it, number) }
                    },
                ),
            ),
        )

    /** `admin release <プレイヤー>`: レースなどのプラグインが、その人の車を確保したままにしているのを終わらせる。 */
    private fun releaseCommand(): LiteralArgumentBuilder<CommandSourceStack> =
        Commands.literal("release").then(
            Commands.argument("player", StringArgumentType.word())
                .suggests { _, builder ->
                    vehicles.holds.all.forEach { builder.suggest(it.driverName) }
                    builder.buildFuture()
                }
                .executes(::releaseHold),
        )

    /**
     * `buy` だけなら販売中の車種の一覧。車種を続けると購入する。
     * さらに車の名前を続けられる（名前には空白を含められる）。
     */
    private fun buyCommand(): LiteralArgumentBuilder<CommandSourceStack> =
        Commands.literal("buy")
            .requires { it.sender.hasPermission(Permissions.BUY) }
            .executes(playerOnly { player -> dealer.showCatalog(player) })
            .then(
                modelArgument { it.forSale }
                    .executes(playerOnly { player, context -> modelNamed(context)?.let { dealer.buy(player, it, null) } })
                    .then(
                        Commands.argument("name", StringArgumentType.greedyString()).executes(
                            playerOnly { player, context ->
                                modelNamed(context)?.let { dealer.buy(player, it, StringArgumentType.getString(context, "name")) }
                            },
                        ),
                    ),
            )

    /**
     * `stress start <台数> [車種] [straight|idle]`: 実行した場所の周りに、負荷測定用の車をその台数だけ出す。
     * 指定がなければ旋回し続け、`straight` なら直進、`idle` なら停止したままにする。
     * `stress stop` ですべてしまう。
     */
    private fun stressCommand(): LiteralArgumentBuilder<CommandSourceStack> {
        fun start(context: CommandContext<CommandSourceStack>, player: Player, autopilot: Vehicle.Controls?) {
            val count = IntegerArgumentType.getInteger(context, "count")
            val named = runCatching { StringArgumentType.getString(context, "model") }.getOrNull()
            val model = if (named == null) store.current.models.values.firstOrNull() else store.current.model(named)
            if (model == null) {
                player.sendMessage(Messages.error("その車種はありません。"))
                return
            }
            val performance = store.current.performance(model, Tuning.STOCK)
            // コマンドの実行位置に出す。/execute を使えば、プレイヤーのいる場所以外にもできる。
            vehicles.startStress(model, model.look(Appearance.STOCK), performance, context.source.location, count, autopilot)
            player.sendMessage(Messages.success("負荷測定用の${model.displayName}を $count 台出しました。"))
        }
        return Commands.literal("stress")
            .then(
                Commands.literal("start").then(
                    Commands.argument("count", IntegerArgumentType.integer(1, MAX_STRESS_VEHICLES))
                        .executes(playerOnly { player, context -> start(context, player, CIRCLING) })
                        .then(
                            modelArgument()
                                .executes(playerOnly { player, context -> start(context, player, CIRCLING) })
                                .then(Commands.literal("straight").executes(playerOnly { player, context -> start(context, player, STRAIGHT) }))
                                .then(Commands.literal("idle").executes(playerOnly { player, context -> start(context, player, null) })),
                        ),
                ),
            )
            .then(
                Commands.literal("stop").executes { context ->
                    context.source.sender.sendMessage(Messages.success("負荷測定用の車を ${vehicles.stopStress()} 台しまいました。"))
                    Command.SINGLE_SUCCESS
                },
            )
    }

    /** 車種の名前。その時点の設定にある車種のうち、[suggested] に当てはまるものを補完候補に出す。 */
    private fun modelArgument(suggested: (VehicleModel) -> Boolean = { true }): RequiredArgumentBuilder<CommandSourceStack, String> =
        Commands.argument("model", StringArgumentType.word()).suggests { _, builder ->
            store.current.models.values.filter(suggested).forEach { builder.suggest(it.id) }
            builder.buildFuture()
        }

    /** コマンドで指定された車種。その名前の車種がなければ、実行者にそう伝えて null を返す。 */
    private fun modelNamed(context: CommandContext<CommandSourceStack>): VehicleModel? {
        val name = StringArgumentType.getString(context, "model")
        val model = store.current.model(name)
        if (model == null) {
            context.source.sender.sendMessage(Messages.error("「$name」という車種はありません。"))
        }
        return model
    }

    /** プレイヤーの名前。オンラインのプレイヤーを補完候補に出す。 */
    private fun onlinePlayerArgument(): RequiredArgumentBuilder<CommandSourceStack, String> =
        Commands.argument("player", StringArgumentType.word()).suggests { _, builder ->
            Bukkit.getOnlinePlayers().forEach { builder.suggest(it.name) }
            builder.buildFuture()
        }

    /** コマンドで指定されたプレイヤー。オンラインでなければ、実行者にそう伝えて null を返す。 */
    private fun onlinePlayerNamed(context: CommandContext<CommandSourceStack>): Player? {
        val name = StringArgumentType.getString(context, "player")
        val player = Bukkit.getPlayerExact(name)
        if (player == null) {
            context.source.sender.sendMessage(Messages.error("$name はオンラインではありません。"))
        }
        return player
    }

    /** 指定された車種の車を、指定されたプレイヤーに渡す。コンソールからも実行できる。 */
    private fun giveVehicle(context: CommandContext<CommandSourceStack>): Int {
        val receiver = onlinePlayerNamed(context) ?: return 0
        val model = modelNamed(context) ?: return 0
        dealer.give(context.source.sender, receiver, model)
        return Command.SINGLE_SUCCESS
    }

    /** 指定されたプレイヤーにカーチケットを渡す。コンソールからも実行できる。 */
    private fun giveTickets(context: CommandContext<CommandSourceStack>, amount: Int): Int {
        val sender = context.source.sender
        val receiver = onlinePlayerNamed(context) ?: return 0
        tickets.give(receiver, amount)
        receiver.sendMessage(Messages.success("${tickets.name}を $amount 枚受け取りました。"))
        if (sender != receiver) {
            sender.sendMessage(Messages.success("${receiver.name} に${tickets.name}を $amount 枚渡しました。"))
        }
        return Command.SINGLE_SUCCESS
    }

    /** 指定された車種の納車券を、指定されたプレイヤーに渡す。コンソールからも実行できる。 */
    private fun giveVouchers(context: CommandContext<CommandSourceStack>, amount: Int): Int {
        val receiver = onlinePlayerNamed(context) ?: return 0
        val model = modelNamed(context) ?: return 0
        dealer.giveVouchers(context.source.sender, receiver, model, amount)
        return Command.SINGLE_SUCCESS
    }

    /** 指定されたプレイヤーの車の確保を終わらせる。オフラインの人でもよく、コンソールからも実行できる。 */
    private fun releaseHold(context: CommandContext<CommandSourceStack>): Int {
        val sender = context.source.sender
        val name = StringArgumentType.getString(context, "player")
        val hold = vehicles.holds.all.find { it.driverName.equals(name, ignoreCase = true) }
        if (hold == null) {
            sender.sendMessage(Messages.error("$name の車は確保されていません。"))
            return 0
        }
        vehicles.holds.end(hold, EndReason.BY_ADMIN)
        sender.sendMessage(
            Messages.success("${hold.driverName} の車を使えるようにしました。")
                .append(Messages.note(" (${hold.owner.name} が${hold.terms.label}として確保)")),
        )
        return Command.SINGLE_SUCCESS
    }

    /** config.yml と車種のファイルを読み直す。コンソールからも実行できる。 */
    private fun reload(context: CommandContext<CommandSourceStack>): Int {
        val sender = context.source.sender
        val after = try {
            store.reload()
        } catch (e: IllegalArgumentException) {
            sender.sendMessage(Messages.error("設定を読み込めませんでした。前の設定のまま動いています: ${e.message}"))
            return 0
        }
        sender.sendMessage(Messages.success("config.yml と車種のファイルを読み直しました。"))
        sender.sendMessage(Messages.detail("出ている車は出し直すと反映されます。"))
        for (reason in after.broken.values) sender.sendMessage(Messages.warn("ファイルに誤りがあり、この車種は使えません: $reason"))
        // データベースへの接続は、プラグインの有効化時に 1 度だけ開く。
        if (after.mysql != store.atStartup.mysql) {
            sender.sendMessage(Messages.warn("mysql の設定は再起動すると反映されます。"))
        }
        return Command.SINGLE_SUCCESS
    }

    /** ワールドの名前。その時点で [names] が返すものを補完候補に出す。 */
    private fun worldArgument(names: () -> Collection<String>): RequiredArgumentBuilder<CommandSourceStack, String> =
        Commands.argument("world", StringArgumentType.string()).suggests { _, builder ->
            names().forEach { builder.suggest(it) }
            builder.buildFuture()
        }

    /** [list] のワールドを実行者に伝える。コンソールからも実行できる。 */
    private fun listWorlds(context: CommandContext<CommandSourceStack>, list: WorldList): Int {
        val sender = context.source.sender
        val worlds = list.listed()
        if (worlds.isEmpty()) {
            sender.sendMessage(Messages.warn("${list.title}はありません。"))
            sender.sendMessage(Messages.detail("/vehicle admin ${list.command} add <ワールド> で追加できます。"))
        } else {
            sender.sendMessage(Messages.info("${list.title}: ").append(Messages.note(worlds.joinToString(", "))))
        }
        return Command.SINGLE_SUCCESS
    }

    /** 指定されたワールドを、[adding] なら [list] に加え、そうでなければ外す。 */
    private fun changeWorlds(context: CommandContext<CommandSourceStack>, list: WorldList, adding: Boolean): Int {
        val sender = context.source.sender
        val given = StringArgumentType.getString(context, "world")
        val worlds = list.listed()
        val listed = worlds.find { it.equals(given, ignoreCase = true) }
        val changed = if (adding) {
            // config.yml にはまだ読み込まれていないワールドも書けるが、ここで打たれた名前は打ち間違いの可能性が高い。
            val world = Bukkit.getWorld(given)
            if (world == null) {
                sender.sendMessage(Messages.error("「$given」というワールドは読み込まれていません。"))
                return 0
            }
            if (listed != null) {
                sender.sendMessage(Messages.warn("「$listed」${list.already}"))
                return 0
            }
            worlds + world.name
        } else {
            if (listed == null) {
                sender.sendMessage(Messages.error("「$given」は${list.title}ではありません。"))
                return 0
            }
            worlds - listed
        }
        try {
            list.save(changed)
        } catch (e: IllegalArgumentException) {
            sender.sendMessage(Messages.error("config.yml を書き換えられませんでした: ${e.message}"))
            return 0
        }
        val name = if (adding) changed.last() else checkNotNull(listed)
        sender.sendMessage(Messages.success("「$name」${if (adding) list.added else list.removed}"))
        list.notes(name, adding).forEach(sender::sendMessage)
        return Command.SINGLE_SUCCESS
    }

    /** サーキットモードのワールドを変えた後の案内。車を使えないワールド [name] を加えたときは、そのことも伝える。 */
    private fun circuitNotes(name: String, adding: Boolean): List<Component> = buildList {
        if (adding && store.current.allowedWorlds.none { it.equals(name, ignoreCase = true) }) {
            add(Messages.warn("「$name」ではまだ車を使えません。/vehicle admin world add で追加してください。"))
        }
        add(Messages.detail("出ている車は出し直すと反映されます。"))
    }

    /** 車の登録者の名前。 */
    private fun registrantArgument(): RequiredArgumentBuilder<CommandSourceStack, String> =
        Commands.argument("registrant", StringArgumentType.word())

    /** コマンドで指定された登録者。このサーバーに来たことのない名前なら、[asker] にそう伝えて null を返す。 */
    private fun registrantNamed(asker: Player, context: CommandContext<CommandSourceStack>): OfflinePlayer? {
        val name = StringArgumentType.getString(context, "registrant")
        // Mojang に名前を問い合わせると処理が止まるので、このサーバーが知っているプレイヤーだけを対象にする。
        val player = Bukkit.getPlayerExact(name) ?: Bukkit.getOfflinePlayerIfCached(name)
        if (player == null) {
            asker.sendMessage(Messages.error("$name というプレイヤーは見つかりません。"))
        }
        return player
    }

    private fun playerOnly(action: (Player) -> Unit): Command<CommandSourceStack> =
        playerOnly { player, _ -> action(player) }

    /** プレイヤーが利き手に持っている鍵の車についてのコマンド。 */
    private fun withKey(action: (Player, KeyData) -> Unit): Command<CommandSourceStack> =
        playerOnly { player -> lookup.heldKey(player)?.let { action(player, it) } }

    /** ゲーム内のプレイヤーだけが実行できるコマンド。 */
    private fun playerOnly(
        action: (Player, CommandContext<CommandSourceStack>) -> Unit,
    ): Command<CommandSourceStack> = Command { context ->
        val player = context.source.executor as? Player
        if (player == null) {
            context.source.sender.sendMessage(Messages.error("このコマンドはゲーム内でしか使えません。"))
            return@Command 0
        }
        action(player, context)
        Command.SINGLE_SUCCESS
    }

    companion object {
        const val DESCRIPTION = "車の購入・カスタム・管理"

        private const val MAX_TICKETS_AT_ONCE = 640
        private const val MAX_STRESS_VEHICLES = 500

        // 1 年。
        private const val MAX_SPARE_HOURS = 24 * 365

        // 全速での旋回が、車にとって一番重い動き。毎 tick、移動も回転もする。
        private val CIRCLING = Vehicle.Controls(throttle = 1, steer = 1, brake = false)
        private val STRAIGHT = Vehicle.Controls(throttle = 1, steer = 0, brake = false)
    }
}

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
import org.bukkit.Bukkit
import org.bukkit.OfflinePlayer
import org.bukkit.entity.Player
import red.man10.man10vehicle.config.SettingsStore
import red.man10.man10vehicle.garage.Dealer
import red.man10.man10vehicle.garage.Garage
import red.man10.man10vehicle.garage.KeyData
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

/** The `/vehicle` command: its subcommands, who may run each, and whom each hands the work to. */
class VehicleCommand(
    private val dealer: Dealer,
    private val garage: Garage,
    private val lookup: VehicleLookup,
    private val workshop: Workshop,
    private val menus: TuningMenus,
    private val tickets: Tickets,
    private val vehicles: VehicleManager,
    private val store: SettingsStore,
) {

    private val help = Help(tickets)

    fun build(): LiteralCommandNode<CommandSourceStack> =
        Commands.literal("vehicle")
            .executes { context ->
                help.show(context.source.sender)
                Command.SINGLE_SUCCESS
            }
            .then(buyCommand())
            .then(Commands.literal("tune").executes(withKey { player, key -> menus.open(player, key) }))
            .then(Commands.literal("status").executes(withKey { player, key -> workshop.status(player, key) }))
            .then(
                Commands.literal("admin")
                    .requires { it.sender.hasPermission(Permissions.ADMIN) }
                    .then(
                        Commands.literal("list").then(
                            Commands.argument("registrant", StringArgumentType.word()).executes(
                                playerOnly { player, context ->
                                    val registrant = playerNamed(player, StringArgumentType.getString(context, "registrant"))
                                    if (registrant != null) garage.list(player, registrant)
                                },
                            ),
                        ),
                    )
                    .then(
                        Commands.literal("give").then(
                            onlinePlayerArgument().then(modelArgument().executes(::giveVehicle)),
                        ),
                    )
                    .then(
                        Commands.literal("ticket").then(
                            onlinePlayerArgument()
                                .executes { context -> giveTickets(context, 1) }
                                .then(
                                    Commands.argument("amount", IntegerArgumentType.integer(1, MAX_TICKETS_AT_ONCE))
                                        .executes { context ->
                                            giveTickets(context, IntegerArgumentType.getInteger(context, "amount"))
                                        },
                                ),
                        ),
                    )
                    .then(Commands.literal("reload").executes(::reload))
                    .then(stressCommand())
                    .then(
                        Commands.literal("world")
                            .executes(::listWorlds)
                            .then(
                                Commands.literal("add").then(
                                    worldArgument { Bukkit.getWorlds().map { it.name } - store.current.allowedWorlds.toSet() }
                                        .executes { context -> allowWorld(context, allowed = true) },
                                ),
                            )
                            .then(
                                Commands.literal("remove").then(
                                    worldArgument { store.current.allowedWorlds }
                                        .executes { context -> allowWorld(context, allowed = false) },
                                ),
                            ),
                    )
                    .then(
                        Commands.literal("rekey").then(
                            Commands.argument("registrant", StringArgumentType.word()).then(
                                Commands.argument("number", IntegerArgumentType.integer(0, VehicleRepository.NUMBERS - 1))
                                    .executes(
                                        playerOnly { player, context ->
                                            val registrant = playerNamed(player, StringArgumentType.getString(context, "registrant"))
                                            val number = IntegerArgumentType.getInteger(context, "number")
                                            if (registrant != null) garage.reissueKey(player, registrant, number)
                                        },
                                    ),
                            ),
                        ),
                    ),
            )
            .build()

    /**
     * `buy` by itself lists the models on offer. Followed by a model, and optionally by a name
     * for the vehicle, which may contain spaces, it buys one.
     */
    private fun buyCommand(): LiteralArgumentBuilder<CommandSourceStack> =
        Commands.literal("buy")
            .requires { it.sender.hasPermission(Permissions.BUY) }
            .executes(playerOnly { player -> dealer.showCatalog(player) })
            .then(
                modelArgument()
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
     * `stress start <count>`, optionally followed by a model and by `straight` or `idle`, stands that many
     * vehicles around where it is run from. They drive in circles unless they are to drive straight on
     * or to idle. `stress stop` takes them away again.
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
            // Where the command is run from, which /execute can make somewhere other than where the player is.
            vehicles.startStress(model, model.look(Appearance.STOCK, number = null), performance, context.source.location, count, autopilot)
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

    /** The name of a model, completed from those config.yml lists at the time. */
    private fun modelArgument(): RequiredArgumentBuilder<CommandSourceStack, String> =
        Commands.argument("model", StringArgumentType.word()).suggests { _, builder ->
            store.current.models.keys.forEach { builder.suggest(it) }
            builder.buildFuture()
        }

    /** The model named in the command, or null after telling the sender that there is none by that name. */
    private fun modelNamed(context: CommandContext<CommandSourceStack>): VehicleModel? {
        val name = StringArgumentType.getString(context, "model")
        val model = store.current.model(name)
        if (model == null) {
            context.source.sender.sendMessage(Messages.error("「$name」という車種はありません。"))
        }
        return model
    }

    /** The name of a player, completed from those who are online. */
    private fun onlinePlayerArgument(): RequiredArgumentBuilder<CommandSourceStack, String> =
        Commands.argument("player", StringArgumentType.word()).suggests { _, builder ->
            Bukkit.getOnlinePlayers().forEach { builder.suggest(it.name) }
            builder.buildFuture()
        }

    /** The player named in the command, or null after telling the sender that they are not online. */
    private fun onlinePlayerNamed(context: CommandContext<CommandSourceStack>): Player? {
        val name = StringArgumentType.getString(context, "player")
        val player = Bukkit.getPlayerExact(name)
        if (player == null) {
            context.source.sender.sendMessage(Messages.error("$name はオンラインではありません。"))
        }
        return player
    }

    /** Hands a vehicle of the model named in the command to the player named in it. It also runs from the console. */
    private fun giveVehicle(context: CommandContext<CommandSourceStack>): Int {
        val receiver = onlinePlayerNamed(context) ?: return 0
        val model = modelNamed(context) ?: return 0
        dealer.give(context.source.sender, receiver, model)
        return Command.SINGLE_SUCCESS
    }

    /** Hands car tickets to the player named in the command. Unlike most of the rest, it also runs from the console. */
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

    /** Reads config.yml again. Like handing out tickets, it also runs from the console. */
    private fun reload(context: CommandContext<CommandSourceStack>): Int {
        val sender = context.source.sender
        val after = try {
            store.reload()
        } catch (e: IllegalArgumentException) {
            sender.sendMessage(Messages.error("config.yml を読み込めませんでした。設定は前のままです: ${e.message}"))
            return 0
        }
        sender.sendMessage(Messages.success("config.yml を読み込み直しました。"))
        sender.sendMessage(Messages.detail("すでに出ている車には、しまって出し直すと反映されます。"))
        // The connections to the database are opened once, when the plugin is enabled.
        if (after.mysql != store.atStartup.mysql) {
            sender.sendMessage(Messages.warn("mysql の設定は、再起動するまで反映されません。"))
        }
        return Command.SINGLE_SUCCESS
    }

    /** The name of a world, completed from what [names] gives at the time. */
    private fun worldArgument(names: () -> Collection<String>): RequiredArgumentBuilder<CommandSourceStack, String> =
        Commands.argument("world", StringArgumentType.string()).suggests { _, builder ->
            names().forEach { builder.suggest(it) }
            builder.buildFuture()
        }

    /** Tells the sender which worlds vehicles may be used in. Like the two commands that change them, it also runs from the console. */
    private fun listWorlds(context: CommandContext<CommandSourceStack>): Int {
        val sender = context.source.sender
        val worlds = store.current.allowedWorlds
        if (worlds.isEmpty()) {
            sender.sendMessage(Messages.warn("車を使えるワールドはありません。"))
            sender.sendMessage(Messages.detail("/vehicle admin world add <ワールド> で追加できます。"))
        } else {
            sender.sendMessage(Messages.info("車を使えるワールド: ").append(Messages.note(worlds.joinToString(", "))))
        }
        return Command.SINGLE_SUCCESS
    }

    /** Adds the world named in the command to those vehicles may be used in when [allowed], and takes it from them otherwise. */
    private fun allowWorld(context: CommandContext<CommandSourceStack>, allowed: Boolean): Int {
        val sender = context.source.sender
        val given = StringArgumentType.getString(context, "world")
        val worlds = store.current.allowedWorlds
        val listed = worlds.find { it.equals(given, ignoreCase = true) }
        val changed = if (allowed) {
            // Config.yml may name a world that is yet to be loaded, but a name typed here is more likely a slip.
            val world = Bukkit.getWorld(given)
            if (world == null) {
                sender.sendMessage(Messages.error("「$given」というワールドは読み込まれていません。"))
                return 0
            }
            if (listed != null) {
                sender.sendMessage(Messages.warn("「$listed」ではすでに車を使えます。"))
                return 0
            }
            worlds + world.name
        } else {
            if (listed == null) {
                sender.sendMessage(Messages.error("「$given」は車を使えるワールドではありません。"))
                return 0
            }
            worlds - listed
        }
        try {
            store.allowWorlds(changed)
        } catch (e: IllegalArgumentException) {
            sender.sendMessage(Messages.error("config.yml を書き換えられませんでした: ${e.message}"))
            return 0
        }
        val name = if (allowed) changed.last() else listed
        sender.sendMessage(
            Messages.success(if (allowed) "「$name」で車を使えるようにしました。" else "「$name」で車を使えないようにしました。"),
        )
        return Command.SINGLE_SUCCESS
    }

    /** The player called [name], or null after telling [asker] that this server has never seen them. */
    private fun playerNamed(asker: Player, name: String): OfflinePlayer? {
        // Looking a name up with Mojang would block, so only players this server has seen are known.
        val player = Bukkit.getPlayerExact(name) ?: Bukkit.getOfflinePlayerIfCached(name)
        if (player == null) {
            asker.sendMessage(Messages.error("$name というプレイヤーは見つかりません。"))
        }
        return player
    }

    private fun playerOnly(action: (Player) -> Unit): Command<CommandSourceStack> =
        playerOnly { player, _ -> action(player) }

    /** A command about the vehicle whose key the player holds in their main hand. */
    private fun withKey(action: (Player, KeyData) -> Unit): Command<CommandSourceStack> =
        playerOnly { player -> lookup.heldKey(player)?.let { action(player, it) } }

    private fun playerOnly(
        action: (Player, CommandContext<CommandSourceStack>) -> Unit,
    ): Command<CommandSourceStack> = Command { context ->
        val player = context.source.executor as? Player
        if (player == null) {
            context.source.sender.sendMessage(Messages.error("このコマンドはゲーム内からのみ使えます。"))
            return@Command 0
        }
        action(player, context)
        Command.SINGLE_SUCCESS
    }

    companion object {
        const val DESCRIPTION = "Buys vehicles, upgrades them and manages them"

        private const val MAX_TICKETS_AT_ONCE = 640
        private const val MAX_STRESS_VEHICLES = 500

        // Full speed in a circle is as hard as a vehicle works: it moves and turns every tick.
        private val CIRCLING = Vehicle.Controls(throttle = 1, steer = 1, brake = false)
        private val STRAIGHT = Vehicle.Controls(throttle = 1, steer = 0, brake = false)
    }
}

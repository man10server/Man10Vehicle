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
import red.man10.man10vehicle.body.BodyType
import red.man10.man10vehicle.config.SettingsStore
import red.man10.man10vehicle.creation.Creations
import red.man10.man10vehicle.garage.Garage
import red.man10.man10vehicle.garage.KeyData
import red.man10.man10vehicle.garage.TuningMenus
import red.man10.man10vehicle.garage.VehicleLookup
import red.man10.man10vehicle.garage.Workshop
import red.man10.man10vehicle.message.Messages
import red.man10.man10vehicle.payment.Tickets
import red.man10.man10vehicle.selection.SeatManager
import red.man10.man10vehicle.selection.SelectionManager
import red.man10.man10vehicle.storage.VehicleRepository

/** The `/vehicle` command: its subcommands, who may run each, and whom each hands the work to. */
class VehicleCommand(
    private val selections: SelectionManager,
    private val seats: SeatManager,
    private val garage: Garage,
    private val lookup: VehicleLookup,
    private val workshop: Workshop,
    private val creations: Creations,
    private val menus: TuningMenus,
    private val tickets: Tickets,
    private val store: SettingsStore,
) {

    private val help = Help(tickets)

    fun build(): LiteralCommandNode<CommandSourceStack> =
        Commands.literal("vehicle")
            .executes { context ->
                help.show(context.source.sender)
                Command.SINGLE_SUCCESS
            }
            .then(builderOnly("tool").executes(playerOnly(::giveTools)))
            .then(
                builderOnly("pos1").executes(
                    playerOnly { player -> selections.setPos1(player, player.location.block) },
                ),
            )
            .then(
                builderOnly("pos2").executes(
                    playerOnly { player -> selections.setPos2(player, player.location.block) },
                ),
            )
            .then(
                builderOnly("seat").then(
                    Commands.literal("clear").executes(
                        playerOnly { player ->
                            val cleared = seats.clear(player)
                            player.sendMessage(Messages.success("座席の指定をすべて消しました。($cleared 席)"))
                        },
                    ),
                ),
            )
            .then(createCommand())
            .then(builderOnly("confirm").executes(playerOnly { player -> creations.confirm(player) }))
            .then(builderOnly("cancel").executes(playerOnly { player -> creations.cancel(player) }))
            .then(Commands.literal("tune").executes(withKey { player, key -> menus.open(player, key) }))
            .then(Commands.literal("status").executes(withKey { player, key -> workshop.status(player, key) }))
            .then(
                Commands.literal("admin")
                    .requires { it.sender.hasPermission(Permissions.ADMIN) }
                    .then(
                        Commands.literal("list").then(
                            Commands.argument("creator", StringArgumentType.word()).executes(
                                playerOnly { player, context ->
                                    val creator = creatorNamed(player, StringArgumentType.getString(context, "creator"))
                                    if (creator != null) garage.list(player, creator)
                                },
                            ),
                        ),
                    )
                    .then(
                        Commands.literal("ticket").then(
                            Commands.argument("player", StringArgumentType.word())
                                .suggests { _, builder ->
                                    Bukkit.getOnlinePlayers().forEach { builder.suggest(it.name) }
                                    builder.buildFuture()
                                }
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
                            Commands.argument("creator", StringArgumentType.word()).then(
                                Commands.argument("number", IntegerArgumentType.integer(0, VehicleRepository.NUMBERS - 1))
                                    .executes(
                                        playerOnly { player, context ->
                                            val creator = creatorNamed(player, StringArgumentType.getString(context, "creator"))
                                            val number = IntegerArgumentType.getInteger(context, "number")
                                            if (creator != null) garage.reissueKey(player, creator, number)
                                        },
                                    ),
                            ),
                        ),
                    ),
            )
            .build()

    /** Hands [player] the two tools a build is marked out with, dropping at their feet what they cannot carry. */
    private fun giveTools(player: Player) {
        player.inventory.addItem(selections.createWand(), seats.createTool()).values
            .forEach { player.world.dropItem(player.location, it) }
        player.sendMessage(Messages.success("ワンドと座席ツールを渡しました。"))
        player.sendMessage(Messages.detail("ワンド: 左クリックで始点、右クリックで終点"))
        player.sendMessage(Messages.detail("座席ツール: 面を右クリックで座席。最初が運転席"))
    }

    /** A subcommand for those who may build vehicles. Anyone holding a key may use the others. */
    private fun builderOnly(name: String): LiteralArgumentBuilder<CommandSourceStack> =
        Commands.literal(name).requires { it.sender.hasPermission(Permissions.BUILD) }

    /**
     * `create <class>`, optionally followed by the name of the vehicle, which may contain spaces.
     * It only shows what the vehicle would be: `confirm` registers it, and `cancel` calls it off.
     */
    private fun createCommand(): LiteralArgumentBuilder<CommandSourceStack> {
        val command = builderOnly("create")
        for (type in BodyType.entries) {
            command.then(
                Commands.literal(type.key)
                    .executes(playerOnly { player -> creations.propose(player, type, null) })
                    .then(
                        Commands.argument("name", StringArgumentType.greedyString()).executes(
                            playerOnly { player, context ->
                                creations.propose(player, type, StringArgumentType.getString(context, "name"))
                            },
                        ),
                    ),
            )
        }
        return command
    }

    /** Hands car tickets to the player named in the command. Unlike the rest, it also runs from the console. */
    private fun giveTickets(context: CommandContext<CommandSourceStack>, amount: Int): Int {
        val sender = context.source.sender
        val name = StringArgumentType.getString(context, "player")
        val receiver = Bukkit.getPlayerExact(name)
        if (receiver == null) {
            sender.sendMessage(Messages.error("$name はオンラインではありません。"))
            return 0
        }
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
    private fun creatorNamed(asker: Player, name: String): OfflinePlayer? {
        // Looking a name up with Mojang would block, so only players this server has seen are known.
        val creator = Bukkit.getPlayerExact(name) ?: Bukkit.getOfflinePlayerIfCached(name)
        if (creator == null) {
            asker.sendMessage(Messages.error("$name というプレイヤーは見つかりません。"))
        }
        return creator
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
        const val DESCRIPTION = "Builds vehicles from a block selection and upgrades them"

        private const val MAX_TICKETS_AT_ONCE = 640
    }
}

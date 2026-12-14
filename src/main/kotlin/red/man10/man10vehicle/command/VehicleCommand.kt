package red.man10.man10vehicle.command

import com.mojang.brigadier.Command
import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.tree.LiteralCommandNode
import io.papermc.paper.command.brigadier.CommandSourceStack
import io.papermc.paper.command.brigadier.Commands
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.JoinConfiguration
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Bukkit
import org.bukkit.OfflinePlayer
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import red.man10.man10vehicle.body.BodyDesign
import red.man10.man10vehicle.body.BodySpec
import red.man10.man10vehicle.body.BodyType
import red.man10.man10vehicle.config.Settings
import red.man10.man10vehicle.config.SettingsStore
import red.man10.man10vehicle.garage.Garage
import red.man10.man10vehicle.garage.KeyData
import red.man10.man10vehicle.garage.PendingCreations
import red.man10.man10vehicle.garage.TuningMenus
import red.man10.man10vehicle.payment.Tickets
import red.man10.man10vehicle.selection.SeatManager
import red.man10.man10vehicle.selection.SelectionManager
import red.man10.man10vehicle.storage.VehicleRepository
import red.man10.man10vehicle.upgrade.Upgrade
import red.man10.man10vehicle.vehicle.VehicleManager

class VehicleCommand(
    private val selections: SelectionManager,
    private val seats: SeatManager,
    private val vehicles: VehicleManager,
    private val garage: Garage,
    private val creations: PendingCreations,
    private val menus: TuningMenus,
    private val tickets: Tickets,
    private val store: SettingsStore,
) {

    private val settings: Settings get() = store.current

    fun build(): LiteralCommandNode<CommandSourceStack> =
        Commands.literal("vehicle")
            .executes(::help)
            .then(
                builderOnly("wand").executes(
                    playerOnly { player ->
                        player.inventory.addItem(selections.createWand())
                        player.sendMessage(
                            Component.text("範囲選択ワンドを渡しました。左クリックで始点、右クリックで終点です。", NamedTextColor.GREEN),
                        )
                    },
                ),
            )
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
                builderOnly("seat")
                    .executes(
                        playerOnly { player ->
                            player.inventory.addItem(seats.createTool())
                            player.sendMessage(
                                Component.text(
                                    "座席ツールを渡しました。座らせたい面を右クリックで座席、左クリックで取り消しです。" +
                                        "最初の座席が運転席になります。" +
                                        "スニークしながら右クリックで 0.1 ブロック下げ、左クリックで上げられます。",
                                    NamedTextColor.GREEN,
                                ),
                            )
                        },
                    )
                    .then(
                        Commands.literal("clear").executes(
                            playerOnly { player ->
                                val cleared = seats.clear(player)
                                player.sendMessage(
                                    Component.text("座席の指定をすべて消しました。($cleared 席)", NamedTextColor.GREEN),
                                )
                            },
                        ),
                    ),
            )
            .then(perBodyType("testdrive", ::testDrive))
            .then(createCommand())
            .then(builderOnly("confirm").executes(playerOnly { player -> creations.confirm(player) }))
            .then(builderOnly("cancel").executes(playerOnly { player -> creations.cancel(player) }))
            .then(Commands.literal("tune").executes(withKey { player, key -> menus.open(player, key) }))
            .then(Commands.literal("status").executes(withKey { player, key -> garage.status(player, key) }))
            .then(upgradeCommand())
            .then(Commands.literal("repair").executes(withKey { player, key -> garage.repair(player, key) }))
            .then(
                Commands.literal("admin")
                    .requires { it.sender.hasPermission(ADMIN_PERMISSION) }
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

    /** `/vehicle` by itself: the subcommands the sender may use, each with what it does. */
    private fun help(context: CommandContext<CommandSourceStack>): Int {
        val sender = context.source.sender
        val classes = BodyType.entries.joinToString("|") { it.key }
        val upgrades = Upgrade.entries.joinToString("|") { it.key }
        sender.sendMessage(Component.text("Man10Vehicle のコマンド", NamedTextColor.GOLD))
        if (sender.hasPermission(BUILD_PERMISSION)) {
            helpSection(
                sender,
                "車を作る",
                "wand" to "範囲選択ワンドを受け取る (左クリックで始点、右クリックで終点)",
                "pos1" to "いま立っているブロックを始点にする",
                "pos2" to "いま立っているブロックを終点にする",
                "seat" to "座席ツールを受け取る (最初に指定した座席が運転席)",
                "seat clear" to "座席の指定をすべて消す",
                "testdrive <$classes>" to "登録せずに試乗する",
                "create <$classes> [名前]" to "プレビューを出して、登録の確認をする (向いている方向が車の前)",
                "confirm" to "プレビュー中の車を登録する",
                "cancel" to "車の作成を取り消す",
            )
        }
        helpSection(
            sender,
            "車を使う (鍵を手に持って)",
            "tune" to "カスタマイズ画面を開く (スニーク + 右クリックでも開く)",
            "status" to "車の状態を見る",
            "upgrade <$upgrades>" to "強化する",
            "repair" to "修理する",
        )
        if (sender.hasPermission(ADMIN_PERMISSION)) {
            helpSection(
                sender,
                "管理",
                "admin list <作成者>" to "作成者が登録した車を一覧する",
                "admin rekey <作成者> <ナンバー>" to "鍵を再発行する (これまでの鍵は無効になる)",
                "admin ticket <プレイヤー> [枚数]" to "${tickets.name}を渡す",
                "admin reload" to "config.yml を読み込み直す",
            )
        }
        return Command.SINGLE_SUCCESS
    }

    /** Lines of help under [title]: each entry is a subcommand with its arguments, and what it does. */
    private fun helpSection(sender: CommandSender, title: String, vararg entries: Pair<String, String>) {
        sender.sendMessage(Component.text(title, NamedTextColor.YELLOW))
        for ((usage, description) in entries) {
            // Clicking a line puts the command in the chat box, up to where its arguments begin.
            val typed = "/vehicle " + usage.takeWhile { it != '<' && it != '[' }
            sender.sendMessage(
                Component.empty()
                    .append(Component.text("  /vehicle $usage", NamedTextColor.AQUA).clickEvent(ClickEvent.suggestCommand(typed)))
                    .append(Component.text(" - $description", NamedTextColor.GRAY)),
            )
        }
    }

    /** A subcommand for those who may build vehicles. Anyone holding a key may use the others. */
    private fun builderOnly(name: String): LiteralArgumentBuilder<CommandSourceStack> =
        Commands.literal(name).requires { it.sender.hasPermission(BUILD_PERMISSION) }

    /** `upgrade <what>`, for the vehicle whose key the player holds. */
    private fun upgradeCommand(): LiteralArgumentBuilder<CommandSourceStack> {
        val command = Commands.literal("upgrade")
        for (upgrade in Upgrade.entries) {
            command.then(Commands.literal(upgrade.key).executes(withKey { player, key -> garage.upgrade(player, key, upgrade) }))
        }
        return command
    }

    /** A subcommand that takes the body class as its argument, such as `testdrive small`. */
    private fun perBodyType(name: String, action: (Player, BodyType) -> Unit): LiteralArgumentBuilder<CommandSourceStack> {
        val command = builderOnly(name)
        for (type in BodyType.entries) {
            command.then(Commands.literal(type.key).executes(playerOnly { player -> action(player, type) }))
        }
        return command
    }

    /**
     * `create <class>`, optionally followed by the name of the vehicle, which may contain spaces.
     * It only shows what the vehicle would be: `confirm` registers it, and `cancel` calls it off.
     */
    private fun createCommand(): LiteralArgumentBuilder<CommandSourceStack> {
        val command = builderOnly("create")
        for (type in BodyType.entries) {
            command.then(
                Commands.literal(type.key)
                    .executes(playerOnly { player -> create(player, type, null) })
                    .then(
                        Commands.argument("name", StringArgumentType.greedyString()).executes(
                            playerOnly { player, context ->
                                create(player, type, StringArgumentType.getString(context, "name"))
                            },
                        ),
                    ),
            )
        }
        return command
    }

    private fun create(player: Player, type: BodyType, givenName: String?) {
        val name = givenName?.trim() ?: "${player.name}の${type.displayName}車"
        if (name.isEmpty() || name.length > MAX_NAME_LENGTH || name.any { it.isISOControl() || it == '§' }) {
            player.sendMessage(
                Component.text("車の名前は $MAX_NAME_LENGTH 文字以内で、装飾コードなしで指定してください。", NamedTextColor.RED),
            )
            return
        }
        val design = capture(player, type) ?: return
        if (design.seats.isEmpty()) {
            player.sendMessage(
                Component.text("座席がありません。/vehicle seat で運転席を指定してください。", NamedTextColor.RED),
            )
            return
        }
        val region = selections.regionOf(player) ?: return
        val spec = settings.body(type)
        creations.propose(player, region, design, spec, name) { seats.clear(player) }
        player.sendMessage(
            Component.text(
                "「$name」(${type.displayName}車) のプレビューを出しました。(${describe(design, spec)}) " +
                    "車体を右クリックすると座れます。走らせることはできません。",
                NamedTextColor.GREEN,
            ),
        )
        player.sendMessage(
            Component.text("登録費用: ", NamedTextColor.GRAY)
                .append(garage.describeRegistrationCost(type).color(NamedTextColor.WHITE))
                .append(Component.text(" / 確定すると建築のブロックは消えます。", NamedTextColor.GRAY)),
        )
        // Joined as siblings: text appended to a button would be part of what clicking it does.
        player.sendMessage(
            Component.empty()
                .append(Component.text("[確定する]", NamedTextColor.GREEN).clickEvent(ClickEvent.runCommand("/vehicle confirm")))
                .append(Component.text("  "))
                .append(Component.text("[やめる]", NamedTextColor.RED).clickEvent(ClickEvent.runCommand("/vehicle cancel")))
                .append(
                    Component.text(
                        "  ${PendingCreations.TIMEOUT_SECONDS} 秒以内に確定しないと取り消されます。" +
                            "(/vehicle confirm または /vehicle cancel)",
                        NamedTextColor.GRAY,
                    ),
                ),
        )
    }

    /** Hands car tickets to the player named in the command. Unlike the rest, it also runs from the console. */
    private fun giveTickets(context: CommandContext<CommandSourceStack>, amount: Int): Int {
        val sender = context.source.sender
        val name = StringArgumentType.getString(context, "player")
        val receiver = Bukkit.getPlayerExact(name)
        if (receiver == null) {
            sender.sendMessage(Component.text("$name はオンラインではありません。", NamedTextColor.RED))
            return 0
        }
        tickets.give(receiver, amount)
        receiver.sendMessage(Component.text("${tickets.name}を $amount 枚受け取りました。", NamedTextColor.GREEN))
        if (sender != receiver) {
            sender.sendMessage(
                Component.text("${receiver.name} に${tickets.name}を $amount 枚渡しました。", NamedTextColor.GREEN),
            )
        }
        return Command.SINGLE_SUCCESS
    }

    /** Reads config.yml again. Like handing out tickets, it also runs from the console. */
    private fun reload(context: CommandContext<CommandSourceStack>): Int {
        val sender = context.source.sender
        val after = try {
            store.reload()
        } catch (e: IllegalArgumentException) {
            sender.sendMessage(
                Component.text("config.yml を読み込めませんでした。設定は前のままです: ${e.message}", NamedTextColor.RED),
            )
            return 0
        }
        sender.sendMessage(
            Component.text(
                "config.yml を読み込み直しました。すでに出ている車には、しまって出し直すと反映されます。",
                NamedTextColor.GREEN,
            ),
        )
        // The connections to the database are opened once, when the plugin is enabled.
        if (after.mysql != store.atStartup.mysql) {
            sender.sendMessage(
                Component.text("mysql の設定は、サーバーを再起動するまで反映されません。", NamedTextColor.YELLOW),
            )
        }
        return Command.SINGLE_SUCCESS
    }

    /** The player called [name], or null after telling [asker] that this server has never seen them. */
    private fun creatorNamed(asker: Player, name: String): OfflinePlayer? {
        // Looking a name up with Mojang would block, so only players this server has seen are known.
        val creator = Bukkit.getPlayerExact(name) ?: Bukkit.getOfflinePlayerIfCached(name)
        if (creator == null) {
            asker.sendMessage(Component.text("$name というプレイヤーは見つかりません。", NamedTextColor.RED))
        }
        return creator
    }

    private fun testDrive(player: Player, type: BodyType) {
        val design = capture(player, type) ?: return
        if (design.seats.isEmpty()) {
            player.sendMessage(
                Component.text("座席がありません。/vehicle seat で運転席を指定してください。", NamedTextColor.RED),
            )
            return
        }
        vehicles.testDrive(player, design, settings.body(type))
        player.sendMessage(
            Component.text(
                "${type.displayName}の試乗車を出しました。(${describe(design, settings.body(type))}) " +
                    "${VehicleManager.DRIVING_HELP}車体を右クリックで乗れます。" +
                    "誰も乗っていない状態が ${VehicleManager.TEST_DRIVE_IDLE_SECONDS} 秒続くと消えます。",
                NamedTextColor.GREEN,
            ),
        )
    }

    /** Captures [player]'s selection as a body of class [type], telling them why when it cannot be one. */
    private fun capture(player: Player, type: BodyType): BodyDesign? {
        val region = selections.regionOf(player)
        if (region == null) {
            player.sendMessage(Component.text("先に始点と終点を同じワールド内で指定してください。", NamedTextColor.RED))
            return null
        }
        val spec = settings.body(type)
        val refusal = when (val result = BodyDesign.capture(region, player.location.yaw, type, spec, seats.marksOf(player))) {
            is BodyDesign.Result.Captured -> return result.design
            is BodyDesign.Result.TooLarge ->
                Component.text(
                    "範囲が${type.displayName}の上限を超えています。" +
                        "(幅 ${result.width} x 長さ ${result.length} x 高さ ${result.height} / " +
                        "上限 ${spec.width} x ${spec.length} x ${spec.height}) " +
                        "いま向いている方向が車の前になります。",
                    NamedTextColor.RED,
                )
            is BodyDesign.Result.Unsupported ->
                Component.text("車体に使えないブロックが含まれています: ", NamedTextColor.RED).append(
                    Component.join(
                        JoinConfiguration.commas(true),
                        result.materials.map { Component.translatable(it.translationKey()) },
                    ),
                )
            is BodyDesign.Result.TooManyBlocks ->
                Component.text(
                    "ブロックが多すぎます。(${result.blocks} 個 / ${type.displayName}の上限 ${spec.maxBlocks})",
                    NamedTextColor.RED,
                )
            is BodyDesign.Result.TooManySeats ->
                Component.text(
                    "座席が多すぎます。(${result.seats} 席 / ${type.displayName}の定員 ${spec.seats})",
                    NamedTextColor.RED,
                )
            BodyDesign.Result.Empty ->
                Component.text("範囲内に表示できるブロックがありません。", NamedTextColor.RED)
        }
        player.sendMessage(refusal)
        return null
    }

    private fun describe(design: BodyDesign, spec: BodySpec): String =
        "幅 ${design.width} x 長さ ${design.length} x 高さ ${design.height} / " +
            "ブロック ${design.pieces.size}/${spec.maxBlocks} / 座席 ${design.seats.size}/${spec.seats}"

    private fun playerOnly(action: (Player) -> Unit): Command<CommandSourceStack> =
        playerOnly { player, _ -> action(player) }

    /** A command about the vehicle whose key the player holds in their main hand. */
    private fun withKey(action: (Player, KeyData) -> Unit): Command<CommandSourceStack> =
        playerOnly { player -> garage.heldKey(player)?.let { action(player, it) } }

    private fun playerOnly(
        action: (Player, CommandContext<CommandSourceStack>) -> Unit,
    ): Command<CommandSourceStack> = Command { context ->
        val player = context.source.executor as? Player
        if (player == null) {
            context.source.sender.sendMessage(
                Component.text("このコマンドはゲーム内からのみ使えます。", NamedTextColor.RED),
            )
            return@Command 0
        }
        action(player, context)
        Command.SINGLE_SUCCESS
    }

    companion object {
        const val DESCRIPTION = "Builds vehicles from a block selection and upgrades them"

        private const val BUILD_PERMISSION = "man10vehicle.build"
        private const val ADMIN_PERMISSION = "man10vehicle.admin"
        private const val MAX_NAME_LENGTH = 32
        private const val MAX_TICKETS_AT_ONCE = 640
    }
}

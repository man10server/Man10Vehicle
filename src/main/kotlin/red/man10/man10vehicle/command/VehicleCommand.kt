package red.man10.man10vehicle.command

import com.mojang.brigadier.Command
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.tree.LiteralCommandNode
import io.papermc.paper.command.brigadier.CommandSourceStack
import io.papermc.paper.command.brigadier.Commands
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.JoinConfiguration
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.entity.Player
import red.man10.man10vehicle.body.BodyDesign
import red.man10.man10vehicle.body.BodyType
import red.man10.man10vehicle.body.PreviewManager
import red.man10.man10vehicle.config.Settings
import red.man10.man10vehicle.selection.SeatManager
import red.man10.man10vehicle.selection.SelectionManager

object VehicleCommand {

    const val DESCRIPTION = "Builds vehicle bodies from a block selection"

    private const val BUILD_PERMISSION = "man10vehicle.build"

    fun create(
        selections: SelectionManager,
        seats: SeatManager,
        previews: PreviewManager,
        settings: Settings,
    ): LiteralCommandNode<CommandSourceStack> {
        val preview = Commands.literal("preview")
        for (type in BodyType.entries) {
            preview.then(
                Commands.literal(type.key).executes(
                    playerOnly { player, _ -> preview(player, type, selections, seats, previews, settings) },
                ),
            )
        }
        return Commands.literal("vehicle")
            .requires { it.sender.hasPermission(BUILD_PERMISSION) }
            .then(
                Commands.literal("wand").executes(
                    playerOnly { player, _ ->
                        player.inventory.addItem(selections.createWand())
                        player.sendMessage(
                            Component.text("範囲選択ワンドを渡しました。左クリックで始点、右クリックで終点です。", NamedTextColor.GREEN),
                        )
                    },
                ),
            )
            .then(
                Commands.literal("pos1").executes(
                    playerOnly { player, _ -> selections.setPos1(player, player.location.block) },
                ),
            )
            .then(
                Commands.literal("pos2").executes(
                    playerOnly { player, _ -> selections.setPos2(player, player.location.block) },
                ),
            )
            .then(
                Commands.literal("seat")
                    .executes(
                        playerOnly { player, _ ->
                            player.inventory.addItem(seats.createTool())
                            player.sendMessage(
                                Component.text(
                                    "座席ツールを渡しました。座らせたい面を右クリックで座席、左クリックで取り消しです。" +
                                        "最初の座席が運転席になります。",
                                    NamedTextColor.GREEN,
                                ),
                            )
                        },
                    )
                    .then(
                        Commands.literal("clear").executes(
                            playerOnly { player, _ ->
                                val cleared = seats.clear(player)
                                player.sendMessage(
                                    Component.text("座席の指定をすべて消しました。($cleared 席)", NamedTextColor.GREEN),
                                )
                            },
                        ),
                    ),
            )
            .then(preview)
            .build()
    }

    private fun preview(
        player: Player,
        type: BodyType,
        selections: SelectionManager,
        seats: SeatManager,
        previews: PreviewManager,
        settings: Settings,
    ) {
        val region = selections.regionOf(player)
        if (region == null) {
            player.sendMessage(Component.text("先に始点と終点を同じワールド内で指定してください。", NamedTextColor.RED))
            return
        }
        val spec = settings.body(type)
        val marks = seats.marksOf(player)
        val message = when (val result = BodyDesign.capture(region, player.location.yaw, type, spec, marks)) {
            is BodyDesign.Result.Captured -> {
                val design = result.design
                previews.show(player, design, spec.scale)
                val shown = Component.text(
                    "${type.displayName}の車体をプレビュー表示しました。" +
                        "(幅 ${design.width} x 長さ ${design.length} x 高さ ${design.height} / " +
                        "ブロック ${design.pieces.size}/${spec.maxBlocks} / 座席 ${design.seats.size}/${spec.seats}) " +
                        "${PreviewManager.DURATION_SECONDS} 秒後に消えます。",
                    NamedTextColor.GREEN,
                )
                shown.append(
                    if (design.seats.isEmpty()) {
                        Component.text(" 座席がまだありません。/vehicle seat で指定してください。", NamedTextColor.YELLOW)
                    } else {
                        Component.text(" 光っている印が座席です。(オレンジ: 運転席 / 水色: 同乗者席)", NamedTextColor.GRAY)
                    },
                )
            }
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
        player.sendMessage(message)
    }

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
}

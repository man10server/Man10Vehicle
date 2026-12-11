package red.man10.man10vehicle.command

import com.mojang.brigadier.Command
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.tree.LiteralCommandNode
import io.papermc.paper.command.brigadier.CommandSourceStack
import io.papermc.paper.command.brigadier.Commands
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.entity.Player
import red.man10.man10vehicle.selection.SelectionManager

object VehicleCommand {

    const val DESCRIPTION = "Builds vehicles from a block selection"

    private const val BUILD_PERMISSION = "man10vehicle.build"

    fun create(selections: SelectionManager): LiteralCommandNode<CommandSourceStack> =
        Commands.literal("vehicle")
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
            .build()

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

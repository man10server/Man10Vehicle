package red.man10.man10vehicle.creation

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.JoinConfiguration
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.block.data.BlockData
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.plugin.Plugin
import org.bukkit.scheduler.BukkitTask
import red.man10.man10vehicle.body.BodyDesign
import red.man10.man10vehicle.body.BodySpec
import red.man10.man10vehicle.body.BodyType
import red.man10.man10vehicle.config.SettingsStore
import red.man10.man10vehicle.message.Messages
import red.man10.man10vehicle.selection.Region
import red.man10.man10vehicle.selection.SeatManager
import red.man10.man10vehicle.selection.SelectionManager
import red.man10.man10vehicle.vehicle.VehicleManager
import java.util.UUID

/**
 * The making of a vehicle out of what a builder marked out. Proposing one shows the builder the vehicle
 * their build would be and what registering it costs. It is registered when they confirm, and the proposal
 * is forgotten when they cancel, leave or let [TIMEOUT_SECONDS] pass.
 */
class Creations(
    private val plugin: Plugin,
    private val selections: SelectionManager,
    private val seats: SeatManager,
    private val vehicles: VehicleManager,
    private val registrar: Registrar,
    private val settings: SettingsStore,
) : Listener {

    /** A build waiting to be confirmed. [blocks] are those of [region] as they were when it was previewed. */
    private class Pending(
        val region: Region,
        val design: BodyDesign,
        val name: String,
        val blocks: List<BlockData>,
        val timeout: BukkitTask,
    )

    private val pending = HashMap<UUID, Pending>()

    /**
     * Shows [player] the vehicle of class [type] their selection would be, and waits for them to confirm that
     * it is to be registered under [givenName], or a name made up for it. It replaces what they were asked to
     * confirm before. Tells them why instead when their selection cannot be such a vehicle.
     */
    fun propose(player: Player, type: BodyType, givenName: String?) {
        val name = givenName?.trim() ?: "${player.name}の${type.displayName}車"
        if (name.isEmpty() || name.length > MAX_NAME_LENGTH || name.any { it.isISOControl() || it == '§' }) {
            player.sendMessage(
                Messages.error("車の名前は $MAX_NAME_LENGTH 文字以内にしてください。").append(Messages.note(" (装飾コードは使えません)")),
            )
            return
        }
        val region = selections.regionOf(player)
        if (region == null) {
            player.sendMessage(Messages.error("先に始点と終点を同じワールド内で指定してください。"))
            return
        }
        val spec = settings.current.body(type)
        val design = capture(player, region, type, spec) ?: return
        if (design.seats.isEmpty()) {
            player.sendMessage(Messages.error("座席がありません。"))
            player.sendMessage(Messages.detail("座席ツールで運転席を指定してください。"))
            return
        }

        val playerId = player.uniqueId
        pending.remove(playerId)?.timeout?.cancel()
        vehicles.preview(player, design, spec)
        val timeout = plugin.server.scheduler.runTaskLater(plugin, Runnable { expire(playerId) }, TIMEOUT_SECONDS * 20L)
        pending[playerId] = Pending(region, design, name, snapshot(region), timeout)

        player.sendMessage(Messages.success("「$name」(${type.displayName}車) のプレビューを出しました。"))
        player.sendMessage(
            Messages.detail(
                "幅 ${design.width} x 長さ ${design.length} x 高さ ${design.height} / " +
                    "ブロック ${design.pieces.size}/${spec.maxBlocks} / 座席 ${design.seats.size}/${spec.seats}",
            ),
        )
        player.sendMessage(Messages.detail("車体を右クリックで座れます。走行はできません。"))
        player.sendMessage(
            Messages.info("登録費用: ")
                .append(Messages.price(registrar.describeCost(type)))
                .append(Messages.note(" (建築のブロックは消えます)")),
        )
        player.sendMessage(
            Messages.line(Messages.button("確定する", "/vehicle confirm", "この車を登録する", NamedTextColor.GREEN))
                .append(Component.space())
                .append(Messages.button("やめる", "/vehicle cancel", "車の作成を取り消す", NamedTextColor.RED))
                // No space after the number: the client would break the line there.
                .append(Messages.note(" ${TIMEOUT_SECONDS}秒以内に選んでください")),
        )
    }

    /** Registers what [player] was asked to confirm, for what registering it costs. */
    fun confirm(player: Player) {
        val waiting = pending[player.uniqueId]
        if (waiting == null) {
            player.sendMessage(Messages.error(NOTHING_PENDING))
            return
        }
        // What is registered must be what was previewed, and what is taken in exchange what was captured.
        if (snapshot(waiting.region) != waiting.blocks) {
            drop(player.uniqueId)
            player.sendMessage(Messages.error("建築が変わったため、作成を取り消しました。"))
            player.sendMessage(Messages.detail("もう一度 /vehicle create を実行してください。"))
            return
        }
        // Someone who cannot pay keeps the time that is left to find the price.
        if (registrar.register(player, waiting.region, waiting.design, waiting.name) { seats.clear(player) }) {
            drop(player.uniqueId)
        }
    }

    fun cancel(player: Player) {
        if (drop(player.uniqueId)) {
            player.sendMessage(Messages.warn("車の作成を取り消しました。"))
        } else {
            player.sendMessage(Messages.error(NOTHING_PENDING))
        }
    }

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        drop(event.player.uniqueId)
    }

    private fun expire(playerId: UUID) {
        if (!drop(playerId)) return
        plugin.server.getPlayer(playerId)?.sendMessage(Messages.warn("時間切れのため、車の作成を取り消しました。"))
    }

    /** Forgets what the player [playerId] was asked to confirm and takes its preview away. False when there was nothing. */
    private fun drop(playerId: UUID): Boolean {
        val waiting = pending.remove(playerId) ?: return false
        waiting.timeout.cancel()
        vehicles.endPreview(playerId)
        return true
    }

    private fun snapshot(region: Region): List<BlockData> = region.blocks.map { it.blockData }.toList()

    /** Captures [region] as a body of class [type] for [player], telling them why when it cannot be one. */
    private fun capture(player: Player, region: Region, type: BodyType, spec: BodySpec): BodyDesign? {
        val refusal = when (val result = BodyDesign.capture(region, player.location.yaw, type, spec, seats.marksOf(player))) {
            is BodyDesign.Result.Captured -> return result.design
            is BodyDesign.Result.TooLarge ->
                Messages.error("範囲が${type.displayName}の上限を超えています。").append(
                    Messages.note(
                        " (幅 ${result.width} x 長さ ${result.length} x 高さ ${result.height} / " +
                            "上限 ${spec.width} x ${spec.length} x ${spec.height}) " +
                            "いま向いている方向が車の前になります。",
                    ),
                )
            is BodyDesign.Result.Unsupported ->
                Messages.error("車体に使えないブロックが含まれています: ").append(
                    Component.join(
                        JoinConfiguration.commas(true),
                        result.materials.map { Component.translatable(it.translationKey()) },
                    ),
                )
            is BodyDesign.Result.TooManyBlocks ->
                Messages.error("ブロックが多すぎます。")
                    .append(Messages.note(" (${result.blocks} 個 / ${type.displayName}の上限 ${spec.maxBlocks} 個)"))
            is BodyDesign.Result.TooManySeats ->
                Messages.error("座席が多すぎます。")
                    .append(Messages.note(" (${result.seats} 席 / ${type.displayName}の定員 ${spec.seats} 席)"))
            BodyDesign.Result.Empty ->
                Messages.error("範囲内に表示できるブロックがありません。")
        }
        player.sendMessage(refusal)
        return null
    }

    private companion object {
        /** How long a build waits to be confirmed. */
        const val TIMEOUT_SECONDS = 60

        const val MAX_NAME_LENGTH = 32

        const val NOTHING_PENDING = "確定待ちの車はありません。"
    }
}

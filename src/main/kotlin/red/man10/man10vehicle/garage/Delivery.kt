package red.man10.man10vehicle.garage

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.SoundCategory
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import red.man10.man10vehicle.message.Messages
import red.man10.man10vehicle.model.VehicleModel

/** 車を買った人や、納車券を使った人への納車の演出。本人をメッセージと音と花火で祝い、サーバーの全員にチャットで知らせる。 */
internal class Delivery(private val plugin: Plugin) {

    /** [player] への、車種 [model] の納車を祝う。 */
    fun celebrate(player: Player, model: VehicleModel) {
        // 車の名前は買った人が自由に付けられるので、全員に見せる文には車種の名前を使う。
        plugin.server.broadcast(
            Messages.line(
                Component.text(player.name, NamedTextColor.YELLOW)
                    .append(Component.text(" さんに「", NamedTextColor.WHITE))
                    .append(Component.text(model.displayName, NamedTextColor.GOLD))
                    .append(Component.text("」が納車されました！", NamedTextColor.WHITE)),
            ),
        )
        // 登録している間に、サーバーを抜けていることがある。
        if (!player.isOnline) return
        player.sendMessage(Messages.line(Component.text("納車おめでとうございます！", NamedTextColor.GOLD, TextDecoration.BOLD)))
        player.playSound(player, Sound.UI_TOAST_CHALLENGE_COMPLETE, SoundCategory.PLAYERS, FANFARE_VOLUME, 1f)
        // 無効になる途中のプラグインは、花火を予約できない。
        if (!plugin.isEnabled) return
        repeat(FIREWORKS) { shot ->
            plugin.server.scheduler.runTaskLater(plugin, Runnable { if (player.isOnline) firework(player) }, FIREWORK_TICKS * (shot + 1))
        }
    }

    /** [player] の頭の上に、花火の粒を散らして音を鳴らす。本物の花火ではないので、だれもダメージを受けない。 */
    private fun firework(player: Player) {
        player.spawnParticle(Particle.FIREWORK, player.location.add(0.0, FIREWORK_HEIGHT, 0.0), SPARKS, 0.5, 0.3, 0.5, SPARK_SPEED)
        player.playSound(player, Sound.ENTITY_FIREWORK_ROCKET_LARGE_BLAST, SoundCategory.PLAYERS, FIREWORK_VOLUME, 1f)
        player.playSound(player, Sound.ENTITY_FIREWORK_ROCKET_TWINKLE, SoundCategory.PLAYERS, FIREWORK_VOLUME, 1f)
    }

    private companion object {
        const val FANFARE_VOLUME = 0.8f

        // 花火を上げる回数と間隔（tick）、頭の上の高さ（ブロック）、1 回に散らす粒の数と速さ。
        const val FIREWORKS = 3
        const val FIREWORK_TICKS = 12L
        const val FIREWORK_HEIGHT = 3.0
        const val SPARKS = 60
        const val SPARK_SPEED = 0.15
        const val FIREWORK_VOLUME = 0.6f
    }
}

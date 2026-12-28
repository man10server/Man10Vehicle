package red.man10.man10vehicle.vehicle

import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import org.bukkit.profile.PlayerTextures
import java.net.URI
import java.net.URL
import javax.imageio.ImageIO

/**
 * プレイヤーのスキンの絵を、Mojang のサーバーから読み込んで、しばらく覚えておく。
 * 読み込みは、サーバースレッドの外で行う。
 */
internal class Skins(private val plugin: Plugin) {

    /** 読み込んでいるか、読み込み終えたスキン。読み込んでいる間、[skin] は null。[failedAt] は、読み込めなかったサーバー tick。 */
    private class Entry {
        var skin: Skin? = null
        var failedAt: Int? = null
    }

    // 絵の場所から引く。長く使っていないものから忘れる。
    private val entries = object : LinkedHashMap<String, Entry>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, Entry>): Boolean = size > MAX_ENTRIES
    }

    // スキンのない人（ログイン認証のないサーバーなど）と、読み込めなかった人に使う、このプラグインのスキン。
    private val plain: Skin by lazy {
        val image = checkNotNull(javaClass.getResourceAsStream(PLAIN)) { "$PLAIN がプラグインに入っていません" }.use(ImageIO::read)
        checkNotNull(Skin.of(image, slim = false)) { "$PLAIN がスキンの大きさではありません" }
    }

    /**
     * [player] が座席に座る前に、スキンを読み込んでおく。座ってから読み込むと、人形を見せられるようになるまでの間、
     * 小さく縮めた本人が見えてしまう。
     */
    fun prepare(player: Player) {
        of(player)
    }

    /** [player] のスキン。まだ読み込めていなければ、読み込みを始めて null を返す。 */
    fun of(player: Player): Skin? {
        val textures = player.playerProfile.textures
        val source = textures.skin?.takeIf { it.host == HOST } ?: return plain
        val slim = textures.skinModel == PlayerTextures.SkinModel.SLIM
        val entry = entries["${source.path} $slim"]
        val failedAt = entry?.failedAt
        if (entry == null || (failedAt != null && plugin.server.currentTick - failedAt > RETRY_TICKS)) {
            entries["${source.path} $slim"] = Entry().also { load(source, slim, it) }
            return null
        }
        return if (failedAt != null) plain else entry.skin
    }

    /** [source] の絵を読み込んで、[entry] に入れる。 */
    private fun load(source: URL, slim: Boolean, entry: Entry) {
        val scheduler = plugin.server.scheduler
        scheduler.runTaskAsynchronously(
            plugin,
            Runnable {
                val read = runCatching {
                    val connection = URI("https", HOST, source.path, null).toURL().openConnection()
                    connection.connectTimeout = TIMEOUT_MS
                    connection.readTimeout = TIMEOUT_MS
                    val image = checkNotNull(connection.getInputStream().use(ImageIO::read)) { "絵として読めません" }
                    checkNotNull(Skin.of(image, slim)) { "スキンの大きさではありません（${image.width}×${image.height}）" }
                }
                // 読み込んでいる間に、プラグインが止まっていることがある。
                if (!plugin.isEnabled) return@Runnable
                scheduler.runTask(
                    plugin,
                    Runnable {
                        read.onSuccess { entry.skin = it }.onFailure {
                            entry.failedAt = plugin.server.currentTick
                            plugin.logger.warning("スキンを読み込めませんでした。代わりのスキンで表示します: $source（$it）")
                        }
                    },
                )
            },
        )
    }

    private companion object {
        // スキンの絵が置いてあるサーバー。ほかの場所からは読み込まない。
        const val HOST = "textures.minecraft.net"

        const val PLAIN = "/skin.png"

        const val MAX_ENTRIES = 200

        const val TIMEOUT_MS = 5000

        // 読み込めなかったスキンを、もう一度読み込んでみるまでの時間（tick）。
        const val RETRY_TICKS = 20 * 60
    }
}

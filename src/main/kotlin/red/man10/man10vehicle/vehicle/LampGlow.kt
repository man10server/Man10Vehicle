package red.man10.man10vehicle.vehicle

import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.BlockData
import org.bukkit.block.data.type.Light
import org.bukkit.entity.Player

/**
 * 点灯したランプが周りを照らす明るさ（0〜15。0 なら照らさない）と、走っている車の明かりを動かす間隔（tick）。
 */
class LampGlowSpec(val headlights: Int, val brake: Int, val updateTicks: Int)

/**
 * 点灯したランプが周りを照らす明かり。車 1 台につき 1 つ持つ。
 *
 * ゲームの中で周りを明るくできるのは、光を出すブロックだけ。そこで、車を見ているプレイヤーにだけ
 * 「見えない光のブロック（minecraft:light）がそこにある」と伝えて、その人の画面の中だけを明るくする。
 * ワールドのブロックは書き換えないので、明るさで決まるもの（モブの湧きなど）には影響しない。
 */
internal class LampGlow {
    /** プレイヤーに見せている光のブロック 1 つ。[block] の場所に、明るさ [level] で見せる。 */
    private class FakeLight(val block: Block, val level: Int) {
        // この光のブロックがあると伝えてあるプレイヤー。
        private val shownTo = HashSet<Player>()

        /** [viewers] の全員に見せる。車が見えなくなった人には、もう見せない。 */
        fun showTo(viewers: Set<Player>) {
            for (viewer in viewers) {
                if (shownTo.add(viewer)) viewer.sendBlockChange(block.location, LIGHTS[level])
            }
            shownTo.removeIf { viewer -> (viewer !in viewers).also { gone -> if (gone) restore(viewer) } }
        }

        /** 全員の画面から消す。 */
        fun hide() {
            shownTo.forEach(::restore)
            shownTo.clear()
        }

        /** [viewer] に、この場所のワールドでの本当の姿を伝え直す。 */
        private fun restore(viewer: Player) {
            if (viewer.isOnline && viewer.world == block.world) viewer.sendBlockChange(block.location, block.blockData)
        }
    }

    /** ランプ 1 種類分の明かり。 */
    private class Spot {
        // いまの明かりと、動かす前の明かり。
        private var now: FakeLight? = null
        private var before: FakeLight? = null

        /**
         * 明かりを [where] に、明るさ [level] で置き、[viewers] に見せる。[where] が null なら消す。
         * [where] がブロックで埋まっているときは、そのすぐ上で空いている所に置く。
         */
        fun show(viewers: Set<Player>, where: Location?, level: Int) {
            // 前回動かしたときに残しておいた明かりを消す。新しい明かりは、もう届いている。
            before?.hide()
            before = null
            val block = if (level > 0) where?.let(::roomAt) else null
            val current = now
            if (current?.block != block || current?.level != level) {
                if (block == null) {
                    current?.hide()
                    now = null
                    return
                }
                // 前の明かりは、次に呼ばれるまで残しておく。先に消すと、新しい明かりが届くまでの一瞬、
                // 見ている人の画面が暗くなって、走っている間ちらついて見える。
                before = current
                now = FakeLight(block, level)
            }
            now?.showTo(viewers)
        }

        /** 見せていた光のブロックを、全員の画面から消す。 */
        fun hide() {
            before?.hide()
            before = null
            now?.hide()
            now = null
        }

        /** [where] か、そのすぐ上にある、何もないブロック。なければ null。 */
        private fun roomAt(where: Location): Block? {
            var block = where.block
            repeat(CLIMB) {
                if (block.type.isAir) return block
                block = block.getRelative(BlockFace.UP)
            }
            return null
        }
    }

    private val head = Spot()
    private val brake = Spot()

    /**
     * 明かりを、車のいまの位置とランプの状態に合わせる。[viewers] は車が見えているプレイヤー。
     * [headAt] と [brakeAt] は、ヘッドライトとブレーキランプが照らす場所で、消えているランプは null。
     */
    fun show(viewers: Set<Player>, headAt: Location?, headLevel: Int, brakeAt: Location?, brakeLevel: Int) {
        head.show(viewers, headAt, headLevel)
        brake.show(viewers, brakeAt, brakeLevel)
    }

    /** すべての明かりを消す。 */
    fun clear() {
        head.hide()
        brake.hide()
    }

    companion object {
        /** 光のブロックの明るさの上限。 */
        const val MAX_LEVEL = 15

        // 照らす場所が埋まっているときに、何ブロック上まで空きを探すか。
        private const val CLIMB = 3

        // 明るさごとの、光のブロックの状態。
        private val LIGHTS: List<BlockData> = (0..MAX_LEVEL).map { level ->
            Material.LIGHT.createBlockData { (it as Light).level = level }
        }
    }
}

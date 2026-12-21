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
    /** ランプ 1 種類分の明かり。 */
    private class Spot {
        // いま光のブロックを見せている場所と明るさ。見せていなければ null。
        private var at: Block? = null
        private var level = 0

        // その場所に光のブロックがあると伝えてあるプレイヤー。
        private val shownTo = HashSet<Player>()

        /**
         * 明かりを [where] に、明るさ [level] で置き、[viewers] に見せる。[where] が null なら消す。
         * [where] がブロックで埋まっているときは、そのすぐ上で空いている所に置く。
         */
        fun show(viewers: Set<Player>, where: Location?, level: Int) {
            val block = if (level > 0) where?.let(::roomAt) else null
            if (block != at || level != this.level) {
                hide()
                at = block
                this.level = level
            }
            val shown = at ?: return
            val light = LIGHTS[level]
            for (viewer in viewers) {
                if (shownTo.add(viewer)) viewer.sendBlockChange(shown.location, light)
            }
            // 車が見えなくなった人には、明かりも見せない。
            shownTo.removeIf { viewer -> (viewer !in viewers).also { gone -> if (gone) restore(viewer, shown) } }
        }

        /** 見せていた光のブロックを、全員の画面から消す。 */
        fun hide() {
            val shown = at ?: return
            shownTo.forEach { restore(it, shown) }
            shownTo.clear()
            at = null
        }

        /** [viewer] に、[block] のワールドでの本当の姿を伝え直す。 */
        private fun restore(viewer: Player, block: Block) {
            if (viewer.isOnline && viewer.world == block.world) viewer.sendBlockChange(block.location, block.blockData)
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

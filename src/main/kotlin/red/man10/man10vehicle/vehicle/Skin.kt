package red.man10.man10vehicle.vehicle

import org.bukkit.Color
import java.awt.image.BufferedImage

/**
 * プレイヤーのスキン。人形（[Doll]）に塗る色を、人形のモデルが受け取る順に並べて渡す。
 *
 * 人形のモデルは、スキンの 1 ピクセルを 1 枚の面にして、面ごとに番号を付けてある。番号の順番は、モデルを書き出す
 * Blockbench のプラグイン（resourcepack/blockbench/man10_vehicle.js の skinned）と、ここの [Part.pixels] で揃えてある。
 * どちらかを変えるときは、もう一方も同じように変える。
 *
 * [pixels] は 64×64 の絵の色（ARGB）、[slim] は腕の細いスキンかどうか。
 */
internal class Skin private constructor(private val pixels: IntArray, val slim: Boolean) {

    /** 首から下の色。体、足、腕の順。 */
    val body: List<Color> get() = colorsOf(TRUNK + if (slim) SLIM_ARMS else ARMS)

    /** 頭の色。 */
    val head: List<Color> get() = colorsOf(HEAD)

    private fun colorsOf(parts: List<Part>): List<Color> = parts.flatMap { part ->
        part.pixels().map { (x, y) -> painted(pixels[(part.v + y) * SIZE + part.u + x], pixels[(part.overV + y) * SIZE + part.overU + x]) }
    }

    /**
     * 体の一部。絵の ([u], [v]) に体の、([overU], [overV]) に上着や帽子の絵がある。
     * [width]・[height]・[depth] は大きさ（ピクセル）で、そのうち、上から [from] 段目から [to] 段目の手前までを描く。
     * 腕と足は、ひじとひざで曲げられるように、上下 2 つに分けてある。
     */
    private class Part(
        val u: Int,
        val v: Int,
        val overU: Int,
        val overV: Int,
        private val width: Int,
        private val height: Int,
        private val depth: Int,
        private val from: Int,
        private val to: Int,
    ) {
        /** この部分の面が、絵のどこを写すか。面の番号の順に並べる。 */
        fun pixels(): List<Pair<Int, Int>> = buildList {
            for (row in from until to) {
                val y = depth + row
                for (x in 0 until width) add(depth + x to y) // 前
                for (x in 0 until width) add(depth * 2 + width + x to y) // 後ろ
                for (x in 0 until depth) add(x to y) // 右
                for (x in 0 until depth) add(depth + width + x to y) // 左
            }
            // 上と下。ひじとひざの切り口は絵にないので、切り口のすぐ横の色で塗る。
            for (row in 0 until depth) for (x in 0 until width) add(depth + x to if (from == 0) row else depth + from)
            for (row in 0 until depth) for (x in 0 until width) add(if (to == height) depth + width + x to row else depth + x to depth + to - 1)
        }
    }

    companion object {
        // スキンの絵の、1 辺の大きさ（ピクセル）。
        private const val SIZE = 64

        private val HEAD = listOf(Part(0, 0, 32, 0, 8, 8, 8, 0, 8))

        // 体、右足、左足。
        private val TRUNK = listOf(Part(16, 16, 16, 32, 8, 12, 4, 0, 12)) + limb(0, 16, 0, 32, 4) + limb(16, 48, 0, 48, 4)

        // 右腕、左腕。
        private val ARMS = arms(4)
        private val SLIM_ARMS = arms(3)

        private fun arms(width: Int): List<Part> = limb(40, 16, 40, 32, width) + limb(32, 48, 48, 48, width)

        /** 上下 2 つに分けた、腕か足。 */
        private fun limb(u: Int, v: Int, overU: Int, overV: Int, width: Int): List<Part> =
            listOf(Part(u, v, overU, overV, width, 12, 4, 0, 6), Part(u, v, overU, overV, width, 12, 4, 6, 12))

        /** 体の色 [skin] に、上着や帽子の色 [over] を重ねた色。体の色は、ゲームと同じく、透けていても不透明とみなす。 */
        private fun painted(skin: Int, over: Int): Color {
            val cover = over ushr 24
            fun mixed(shift: Int): Int = ((skin shr shift and 0xFF) * (0xFF - cover) + (over shr shift and 0xFF) * cover) / 0xFF
            return Color.fromRGB(mixed(16), mixed(8), mixed(0))
        }

        /** 絵 [image] のスキン。[slim] は腕の細いスキンかどうか。スキンとして読める大きさでなければ null。 */
        fun of(image: BufferedImage, slim: Boolean): Skin? {
            if (image.width != SIZE || (image.height != SIZE && image.height != SIZE / 2)) return null
            val pixels = IntArray(SIZE * SIZE)
            image.getRGB(0, 0, SIZE, image.height, pixels, 0, SIZE)
            if (image.height == SIZE) return Skin(pixels, slim)
            modernize(pixels)
            return Skin(pixels, slim = false)
        }

        /** 左の腕と足の絵がない古い形のスキン（64×32）を、いまの形に直す。左には、右を左右反対にして写す。 */
        private fun modernize(pixels: IntArray) {
            // 絵の (u, v) にある幅 4・高さ 12 の腕か足を、(toU, toV) に写す。
            fun mirror(u: Int, v: Int, toU: Int, toV: Int) {
                fun copy(x: Int, y: Int, toX: Int, width: Int, height: Int) {
                    for (row in 0 until height) for (column in 0 until width) {
                        pixels[(toV + y + row) * SIZE + toU + toX + column] = pixels[(v + y + row) * SIZE + u + x + width - 1 - column]
                    }
                }
                copy(4, 0, 4, 4, 4) // 上
                copy(8, 0, 8, 4, 4) // 下
                copy(0, 4, 8, 4, 12) // 右を左へ
                copy(4, 4, 4, 4, 12) // 前
                copy(8, 4, 0, 4, 12) // 左を右へ
                copy(12, 4, 12, 4, 12) // 後ろ
            }
            mirror(0, 16, 16, 48)
            mirror(40, 16, 32, 48)
            // 古い形では、帽子を使わないスキンの帽子の場所が、不透明な色で塗りつぶされていることがある。ゲームと同じく、ないものとみなす。
            val hat = (0 until 16).flatMap { y -> (32 until 64).map { x -> y * SIZE + x } }
            if (hat.none { pixels[it] ushr 24 < 128 }) for (at in hat) pixels[at] = 0
        }
    }
}

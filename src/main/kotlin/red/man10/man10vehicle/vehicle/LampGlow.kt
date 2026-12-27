package red.man10.man10vehicle.vehicle

import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.BlockData
import org.bukkit.block.data.type.Light
import org.bukkit.entity.Player
import red.man10.man10vehicle.model.VehicleModel
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * 点灯したランプが周りを照らす明るさ（0〜15。0 なら照らさない）と、明かりを車の位置に合わせる間隔（tick）。
 */
class LampGlowSpec(val headlights: Int, val brake: Int, val updateTicks: Int)

/**
 * 点灯したランプが周りを照らす明かり。車 1 台につき 1 つ持つ。
 *
 * ゲームの中で周りを明るくできるのは、光を出すブロックだけ。そこで、車を見ているプレイヤーにだけ
 * 「見えない光のブロック（minecraft:light）がそこにある」と伝えて、その人の画面の中だけを明るくする。
 * ワールドのブロックは書き換えないので、明るさで決まるもの（モブの湧きなど）には影響しない。
 *
 * 光のブロックは、車に付けて動かすのではなく、道に置いていく。明るさはブロック単位でしか変えられないので、
 * 明かりを車と一緒に動かすと、動かすたびに照らされた範囲が何ブロックかまとめて跳び、車から見ると明滅して見える。
 * 置いた光のブロックを車が通り過ぎるまで動かさなければ、車のまわりの明るさは変わらない。変わるのは、
 * 新しく置く帯の先と、取り除く帯の後ろだけになる。
 */
internal class LampGlow {
    /**
     * 光のブロックを並べる帯。車の前後方向の線の上で、底面の中心から前へ [from]〜[to] ブロックの範囲（後ろはマイナス）。
     * 置いた光のブロックは、車が進んで [from] より [trail] ブロック後ろになるまで残す。
     */
    private class Strip(val from: Double, val to: Double, val trail: Double)

    /** プレイヤーに見せている光のブロック 1 つ。置いた位置は ([x], [z])、明るさは [level]。 */
    private class FakeLight(val block: Block, val level: Int, val x: Double, val z: Double) {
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
    private class Beam {
        private val lights = ArrayList<FakeLight>()

        /**
         * 底面の中心が [ground] にあり、前が [heading] を向いている車の [strip] に、明るさ [level] の光のブロックを並べて、
         * [viewers] に見せる。[strip] が null なら、すべて消す。
         */
        fun show(viewers: Set<Player>, ground: Location, heading: Float, strip: Strip?, level: Int) {
            if (strip == null || level == 0) {
                hide()
                return
            }
            val radians = Math.toRadians(heading.toDouble())
            val forwardX = -sin(radians)
            val forwardZ = cos(radians)
            val height = ground.y + HEIGHT
            // 帯から外れた光のブロックを消す。車が通り過ぎたもの、曲がって横に外れたもの、後退して先に取り残されたもの、
            // 坂や落下で車と高さが離れたもの。
            lights.removeAll { light ->
                val x = light.x - ground.x
                val z = light.z - ground.z
                val ahead = x * forwardX + z * forwardZ
                val aside = abs(x * forwardZ - z * forwardX)
                val out = light.level != level || ahead < strip.from - strip.trail || ahead > strip.to + OVERRUN ||
                    aside > HALF_WIDTH || abs(light.block.y + 0.5 - height) > MAX_RISE
                if (out) light.hide()
                out
            }
            // 帯の上で、近くに光のブロックがない所に置く。まっすぐ走っている間は、帯の先に 1 つずつ足すことになる。
            var ahead = strip.to
            while (ahead >= strip.from - EPSILON) {
                val x = ground.x + forwardX * ahead
                val z = ground.z + forwardZ * ahead
                if (lights.none { hypot(it.x - x, it.z - z) < GAP }) {
                    roomAt(Location(ground.world, x, height, z))?.let { lights.add(FakeLight(it, level, x, z)) }
                }
                ahead -= SPACING
            }
            lights.forEach { it.showTo(viewers) }
        }

        /** 見せていた光のブロックを、全員の画面から消す。 */
        fun hide() {
            lights.forEach(FakeLight::hide)
            lights.clear()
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

    private val head = Beam()
    private val brake = Beam()

    /**
     * 明かりを、車のいまの位置とランプの状態に合わせる。[viewers] は車が見えているプレイヤー、
     * [ground] は [model] の車の底面の中心、[heading] は車の前が向いている方角。明るさは [spec] のとおり。
     * ヘッドライトは車の前の道を、ブレーキランプは車のすぐ後ろを照らす。
     */
    fun show(
        viewers: Set<Player>,
        model: VehicleModel,
        ground: Location,
        heading: Float,
        braking: Boolean,
        headlights: Boolean,
        spec: LampGlowSpec,
    ) {
        val front = model.length / 2
        val ahead = if (headlights) Strip(front + HEAD_START, front + HEAD_START + HEAD_REACH, HEAD_TRAIL) else null
        val behind = if (braking) Strip(-(front + BRAKE_START), -(front + BRAKE_START), BRAKE_TRAIL) else null
        head.show(viewers, ground, heading, ahead, spec.headlights)
        brake.show(viewers, ground, heading, behind, spec.brake)
    }

    /** すべての明かりを消す。 */
    fun clear() {
        head.hide()
        brake.hide()
    }

    companion object {
        /** 光のブロックの明るさの上限。 */
        const val MAX_LEVEL = 15

        // ヘッドライトの明かりを並べる範囲。車の前端からこれだけ先に始まり、そこからこれだけ先まで続く（ブロック）。
        private const val HEAD_START = 1.0
        private const val HEAD_REACH = 10.0

        // ブレーキランプの明かりを、車の後端からどれだけ離して置くか（ブロック）。
        private const val BRAKE_START = 0.5

        // 置いた明かりを、車が進んでどれだけ後ろになるまで残すか（ブロック）。車のまわりの明るさを変えないために残す。
        private const val HEAD_TRAIL = 8.0
        private const val BRAKE_TRAIL = 6.0

        // 帯の上に光のブロックを並べる間隔（ブロック）と、これより近くにすでにあれば置かない距離。
        // 距離のほうを小さくしておくと、点けたときには間隔どおりに並び、走っている間は帯の先にだけ足される。
        // 間隔が広いと、光のブロックの間が暗くなり、道に明るい所と暗い所の縞ができる。
        private const val SPACING = 2.0
        private const val GAP = 1.5

        // 光のブロックを置く、地面からの高さ（ブロック）。地面のすぐ上のブロックに置く。
        private const val HEIGHT = 0.5

        // 帯の先と横に、どれだけ外れた光のブロックまで残すか（ブロック）。
        private const val OVERRUN = 1.0
        private const val HALF_WIDTH = 3.0

        // 車の高さからこれより離れた光のブロックは消す（ブロック）。置く場所が埋まっていて上にずらした分は残る。
        private const val MAX_RISE = 3.0

        private const val EPSILON = 1.0e-6

        // 置く場所が埋まっているときに、何ブロック上まで空きを探すか。
        private const val CLIMB = 3

        // 明るさごとの、光のブロックの状態。
        private val LIGHTS: List<BlockData> = (0..MAX_LEVEL).map { level ->
            Material.LIGHT.createBlockData { (it as Light).level = level }
        }
    }
}

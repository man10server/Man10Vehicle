package red.man10.man10vehicle.vehicle

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 車の見た目の高さ。車の本当の高さは、段差を上り下りするたびに 1 tick で跳ねるので、ならしながら追いかける。
 * 高さだけでなく昇り降りの速さも覚えておくので、一定の坂を走っている間は遅れない。
 * 本当の高さから [MAX_TRAVEL] ブロックより離れることはない。
 */
internal class Suspension(height: Double) {

    /** 見た目の高さ。 */
    var height = height
        private set

    // 1 tick に昇る高さと、1 つ前の tick の本当の高さ。
    private var climb = 0.0
    private var before = height

    /** 本当の高さが [target] になったので、見た目の高さを 1 tick 分だけ近づける。 */
    fun follow(target: Double) {
        val predicted = height + climb
        val rest = target - predicted
        height = predicted + rest * HEIGHT_GAIN
        climb += rest * CLIMB_GAIN
        when {
            // 着地したときなど、本当の高さから離れすぎたら、そこで止める。昇り降りの勢いも残さない。
            height < target - MAX_TRAVEL -> {
                height = target - MAX_TRAVEL
                climb = max(climb, min(target - before, 0.0))
            }
            height > target + MAX_TRAVEL -> {
                height = target + MAX_TRAVEL
                climb = min(climb, target - before)
            }
            // 少しずつ近づけるだけだと、いつまでも動き続ける。ほぼ合ったら、そこで止める。
            abs(target - height) < SETTLED && abs(climb) < SETTLED -> reset(target)
        }
        before = target
    }

    /** 見た目の高さを、すぐに [height] に合わせる。 */
    fun reset(height: Double) {
        this.height = height
        climb = 0.0
        before = height
    }

    companion object {
        /** 見た目の高さが、本当の高さからどれだけ離れてよいか（ブロック）。 */
        const val MAX_TRAVEL = 0.4

        // 前の tick の動きをどれだけ残すか（0〜1）。大きいほどなめらかになるが、坂の変わり目で遅れる。
        private const val MEMORY = 0.8

        // 見込みとの差を、1 tick で高さと昇る速さにどれだけ反映するか。この組み合わせだと、行きすぎて揺り戻すことがほとんどない。
        private const val HEIGHT_GAIN = 1 - MEMORY * MEMORY
        private const val CLIMB_GAIN = (1 - MEMORY) * (1 - MEMORY)

        // 本当の高さに合ったとみなす差（ブロック）。
        private const val SETTLED = 0.005
    }
}

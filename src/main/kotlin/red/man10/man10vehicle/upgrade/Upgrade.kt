package red.man10.man10vehicle.upgrade

import red.man10.man10vehicle.payment.Cost

/**
 * 車の強化できる項目。1 レベルずつ上げる。各レベルの効果は、車種そのものの性能に掛ける倍率（[multiplies]）か、
 * 強化ごとに独自の意味を持つ 0〜1 の数のどちらか。
 */
enum class Upgrade(val displayName: String, val multiplies: Boolean) {
    SPEED("最高速度", multiplies = true),
    ACCELERATION("加速性能", multiplies = true),
    HANDLING("まがりやすさ", multiplies = true),
    BRAKING("止まりやすさ", multiplies = true),

    /** 効果は、ニトロを使っている間に車が出せる速さが、最高速度の何倍か。1 ならニトロなし。 */
    NITRO("ニトロ", multiplies = true),

    /** 効果は、衝突しても車体がダメージを受けない確率。 */
    TOUGHNESS("壊れにくさ", multiplies = false),

    /** 車そのものは何も変わらない。効果が 0 より大きくなると、鍵がエンチャントされたアイテムのように光る。 */
    KEY_GLINT("鍵のエフェクト", multiplies = false),
    ;

    /** config.yml・コマンド・データベースで使う名前。 */
    val key: String = name.lowercase()
}

/**
 * 強化の各レベルの効果と費用。[effects] はレベル 0（強化する前の状態）から始まり、
 * [costs] はレベル 1 の費用から始まる。
 */
class UpgradeSpec(val effects: List<Double>, val costs: List<Cost>) {
    val maxLevel: Int get() = effects.lastIndex

    /** [level] から次のレベルに上げる費用。 */
    fun costAfter(level: Int): Cost = costs[level]

    /** [level] での効果。車のレベルが最高レベルを超えているときは、最高レベルでの効果。 */
    fun effect(level: Int): Double = effects[level.coerceIn(0, maxLevel)]
}

/** 1 台の車の強化のレベル。レベルが記録されていない強化はレベル 0 とみなす。 */
class Tuning(private val levels: Map<Upgrade, Int>) {

    fun level(upgrade: Upgrade): Int = levels[upgrade] ?: 0

    fun with(upgrade: Upgrade, level: Int): Tuning = Tuning(levels + (upgrade to level))

    companion object {
        /** 何も強化していない車。 */
        val STOCK = Tuning(emptyMap())
    }
}

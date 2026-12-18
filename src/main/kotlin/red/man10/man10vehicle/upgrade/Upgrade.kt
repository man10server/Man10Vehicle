package red.man10.man10vehicle.upgrade

import red.man10.man10vehicle.payment.Cost

/**
 * What can be improved about a vehicle, one level at a time. The effect of a level either [multiplies]
 * what the vehicle's class does by itself, or is a number from 0 to 1 that the upgrade gives a meaning of its own.
 */
enum class Upgrade(val displayName: String, val multiplies: Boolean) {
    SPEED("最高速度", multiplies = true),
    ACCELERATION("加速性能", multiplies = true),
    HANDLING("まがりやすさ", multiplies = true),
    BRAKING("止まりやすさ", multiplies = true),

    /** Its effect is how many times its top speed the vehicle reaches while its nitro burns. At 1 it has no nitro. */
    NITRO("ニトロ", multiplies = true),

    /** Its effect is the chance that a crash does the body no damage. */
    TOUGHNESS("壊れにくさ", multiplies = false),

    /** Changes nothing about the vehicle: its key glints like an enchanted item once the effect is above 0. */
    KEY_GLINT("鍵のエフェクト", multiplies = false),
    ;

    /** Name used in config.yml, commands and the database. */
    val key: String = name.lowercase()
}

/**
 * What an upgrade does at each level and what the levels cost. [effects] starts with level 0,
 * the vehicle as it was built; [costs] starts with the price of level 1.
 */
class UpgradeSpec(val effects: List<Double>, val costs: List<Cost>) {
    val maxLevel: Int get() = effects.lastIndex

    /** What it costs to go from [level] to the next. */
    fun costAfter(level: Int): Cost = costs[level]

    /** The effect at [level], or at the highest level there is when the vehicle has more than that. */
    fun effect(level: Int): Double = effects[level.coerceIn(0, maxLevel)]
}

/** The upgrade levels of one vehicle. An upgrade it has no level for is at level 0. */
class Tuning(private val levels: Map<Upgrade, Int>) {

    fun level(upgrade: Upgrade): Int = levels[upgrade] ?: 0

    fun with(upgrade: Upgrade, level: Int): Tuning = Tuning(levels + (upgrade to level))

    companion object {
        /** A vehicle nothing has been done to. */
        val STOCK = Tuning(emptyMap())
    }
}

package red.man10.man10vehicle.vehicle

import kotlin.math.min

/** ニトロのタンク。噴射している間は減り、噴射していない間に少しずつ戻る。 */
internal class NitroTank {

    // タンクに残っている噴射時間（tick）。
    private var fuel = CAPACITY_TICKS.toDouble()

    /** いま噴射しているかどうか。 */
    var burning = false
        private set

    /** タンクの残量。0（空）〜1（満タン）。 */
    val level: Double get() = fuel / CAPACITY_TICKS

    /**
     * 1 tick 進める。[wanted] なら、残量があるかぎり噴射する。
     * 点火には、噴射を続けるときより多くの残量が要る。そうしないと、空のタンクでキーを押し続けたときに、
     * 少し戻るたびに細切れに噴射してしまう。
     */
    fun tick(wanted: Boolean) {
        burning = wanted && fuel >= (if (burning) 1.0 else IGNITION_TICKS)
        fuel = if (burning) fuel - 1 else min(fuel + REFILL, CAPACITY_TICKS.toDouble())
    }

    private companion object {
        // 満タンから噴射し続けられる時間（tick）。
        const val CAPACITY_TICKS = 60

        // 点火に必要な残量（tick）。
        const val IGNITION_TICKS = 20.0

        // 噴射していない間、1 tick ごとに戻る量（tick）。空から満タンまで 10 秒かかる。
        const val REFILL = 0.3
    }
}

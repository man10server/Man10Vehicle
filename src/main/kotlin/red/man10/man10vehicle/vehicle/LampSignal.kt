package red.man10.man10vehicle.vehicle

/** 合図のために、ヘッドライトを短く点滅させる。車 1 台につき 1 つ持つ。スイッチの状態は変えない。 */
internal class LampSignal {

    // 合図が終わるまでの残り時間（tick）。
    private var left = 0

    val isActive: Boolean get() = left > 0

    /** ヘッドライトを [times] 回光らせる。 */
    fun start(times: Int) {
        left = LEAD_TICKS + times * 2 * PHASE_TICKS
    }

    /** 1 tick 進めて、いまヘッドライトを点けて見せるかどうかを返す。合図をしていなければ、スイッチの状態 [headlights] のまま。 */
    fun tick(headlights: Boolean): Boolean {
        if (!isActive) return headlights
        left--
        // 点灯と消灯を交互に繰り返し、消灯で終わる。
        return left / PHASE_TICKS % 2 == 1
    }

    companion object {
        /** 走れるようになったときと、展示したときに光らせる回数。車の鍵を開けたときと閉めたときの合図に合わせてある。 */
        const val DRIVE = 2
        const val PARK = 1

        // 点灯と消灯の、それぞれの長さ。
        private const val PHASE_TICKS = 3

        // 光り始めるまでの間。車が出た直後に光らせると、最初から点いているように見える。PHASE_TICKS より短くする。
        private const val LEAD_TICKS = 2
    }
}

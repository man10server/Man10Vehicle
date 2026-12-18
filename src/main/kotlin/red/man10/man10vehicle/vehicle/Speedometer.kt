package red.man10.man10vehicle.vehicle

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Bukkit
import kotlin.math.abs
import kotlin.math.roundToInt

/** 速度計に出す内容。これが前回と同じなら、見た目も同じ。 */
internal data class MeterReading(
    val reverse: Boolean,
    val lit: Int,
    val color: NamedTextColor,
    val kmh: Int,
    val nitro: Int?,
    val boosting: Boolean,
)

/**
 * 運転手のアクションバーに出す速度計。速度のバーと km/h を出し、ニトロの付いた車ではタンクの残量も並べる。
 * アクションバーは操作の案内や衝突の知らせにも使うので、それらを出した直後は速度計を控える。
 * 表示が変わらない間は送り直さない。一定の速度で走っている間、同じ文を毎秒 10 回送ることになるため。
 */
internal object Speedometer {

    /** 速度計を更新する間隔（tick）。 */
    const val INTERVAL_TICKS = 2

    // 速度のバーと、ニトロの残量のバーの目盛りの数。
    private const val SPEED_SEGMENTS = 10
    private const val NITRO_SEGMENTS = 5

    // 表示が変わらなくても送り直す間隔（tick）。アクションバーの文は 3 秒で消え、最後の 1 秒は薄くなっていく。
    private const val REFRESH_TICKS = 20

    /** アクションバーにほかの文を出したので、これから [ticks] の間は [active] の速度計を出さない。 */
    fun hold(active: ActiveVehicle, ticks: Int) {
        active.meterHeldUntil = Bukkit.getCurrentTick() + ticks
        // 控えている間に、アクションバーは別の文になっている。明けたら、内容が同じでも出し直す。
        active.meterShown = null
    }

    /** [active] の運転手に、いまの速度を見せる。車が止まっている間は出さない。 */
    fun show(active: ActiveVehicle) {
        val vehicle = active.vehicle
        val velocity = vehicle.velocity
        val now = Bukkit.getCurrentTick()
        if (velocity == 0.0 || now < active.meterHeldUntil) return
        val driver = vehicle.seats.first().rider ?: return
        val share = abs(velocity) / vehicle.performance.maxSpeed
        val lit = (share * SPEED_SEGMENTS).roundToInt().coerceIn(0, SPEED_SEGMENTS)
        val color = when {
            share > 0.9 -> NamedTextColor.RED
            share > 0.6 -> NamedTextColor.YELLOW
            else -> NamedTextColor.GREEN
        }
        // 1 ブロックを 1 m、1 tick を 20 分の 1 秒として換算する。
        val kmh = (abs(velocity) * 20 * 3.6).roundToInt()
        val nitro = vehicle.nitro?.let { (it * NITRO_SEGMENTS).roundToInt() }
        val reading = MeterReading(velocity < 0, lit, color, kmh, nitro, vehicle.boosting)
        if (reading == active.meterShown && now - active.meterShownAt < REFRESH_TICKS) return
        active.meterShown = reading
        active.meterShownAt = now

        var meter = Component.text(if (reading.reverse) "R " else "", NamedTextColor.GRAY)
            .append(Component.text("▮".repeat(lit), color))
            .append(Component.text("▮".repeat(SPEED_SEGMENTS - lit), NamedTextColor.DARK_GRAY))
            .append(Component.text(" $kmh km/h", NamedTextColor.WHITE))
        if (nitro != null) {
            meter = meter.append(Component.text("  N ", NamedTextColor.GRAY))
                .append(Component.text("▮".repeat(nitro), if (reading.boosting) NamedTextColor.GOLD else NamedTextColor.AQUA))
                .append(Component.text("▮".repeat(NITRO_SEGMENTS - nitro), NamedTextColor.DARK_GRAY))
        }
        driver.sendActionBar(meter)
    }
}

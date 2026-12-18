package red.man10.man10vehicle.vehicle

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Bukkit
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 運転手のアクションバーに出す速度計。速度のバーと km/h を出し、ニトロの付いた車ではタンクの残量も並べる。
 * アクションバーは操作の案内や衝突の知らせにも使うので、それらを出した直後は速度計を控える。
 */
internal object Speedometer {

    /** 速度計を更新する間隔（tick）。 */
    const val INTERVAL_TICKS = 2

    // 速度のバーと、ニトロの残量のバーの目盛りの数。
    private const val SPEED_SEGMENTS = 10
    private const val NITRO_SEGMENTS = 5

    /** アクションバーにほかの文を出したので、これから [ticks] の間は [active] の速度計を出さない。 */
    fun hold(active: ActiveVehicle, ticks: Int) {
        active.meterHeldUntil = Bukkit.getCurrentTick() + ticks
    }

    /** [active] の運転手に、いまの速度を見せる。車が止まっている間は出さない。 */
    fun show(active: ActiveVehicle) {
        val vehicle = active.vehicle
        val velocity = vehicle.velocity
        if (velocity == 0.0 || Bukkit.getCurrentTick() < active.meterHeldUntil) return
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
        var meter = Component.text(if (velocity < 0) "R " else "", NamedTextColor.GRAY)
            .append(Component.text("▮".repeat(lit), color))
            .append(Component.text("▮".repeat(SPEED_SEGMENTS - lit), NamedTextColor.DARK_GRAY))
            .append(Component.text(" $kmh km/h", NamedTextColor.WHITE))
        vehicle.nitro?.let { tank ->
            val full = (tank * NITRO_SEGMENTS).roundToInt()
            meter = meter.append(Component.text("  N ", NamedTextColor.GRAY))
                .append(Component.text("▮".repeat(full), if (vehicle.boosting) NamedTextColor.GOLD else NamedTextColor.AQUA))
                .append(Component.text("▮".repeat(NITRO_SEGMENTS - full), NamedTextColor.DARK_GRAY))
        }
        driver.sendActionBar(meter)
    }
}

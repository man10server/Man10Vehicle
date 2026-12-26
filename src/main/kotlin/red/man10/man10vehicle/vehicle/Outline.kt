package red.man10.man10vehicle.vehicle

import org.bukkit.World
import red.man10.man10vehicle.model.VehicleModel
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * 車 1 台が占める範囲。車同士の当たり判定に使う。
 * 上から見ると、底面の中心が ([x], [z])、前が [heading] を向いた長方形で、高さは [bottom] から屋根まで。
 * [vehicle] は、この範囲を占めている、走れる車。展示している車の範囲なら null。
 */
internal class Outline(
    val world: World,
    val x: Double,
    val z: Double,
    heading: Float,
    model: VehicleModel,
    val bottom: Double,
    val vehicle: Vehicle? = null,
) {
    private val halfWidth = model.width / 2
    private val halfLength = model.length / 2
    private val top = bottom + model.height

    // 車の右と前の向き（長さ 1）。[Footprint] の調査点と同じ決まり。
    private val rightX: Double
    private val rightZ: Double
    private val forwardX: Double
    private val forwardZ: Double

    /** 中心から、一番遠い角までの距離。 */
    val reach = hypot(halfWidth, halfLength)

    init {
        val radians = Math.toRadians(heading.toDouble())
        val sin = sin(radians)
        val cos = cos(radians)
        rightX = -cos
        rightZ = -sin
        forwardX = -sin
        forwardZ = cos
    }

    /** 中心どうしの水平の距離の 2 乗。 */
    fun distanceSquared(other: Outline): Double {
        val dx = other.x - x
        val dz = other.z - z
        return dx * dx + dz * dz
    }

    /** [other] と重なっているかどうか。辺が触れているだけなら、重なっていない。 */
    fun overlaps(other: Outline): Boolean {
        if (world != other.world || bottom >= other.top || other.bottom >= top) return false
        val dx = other.x - x
        val dz = other.z - z
        val far = reach + other.reach
        if (dx * dx + dz * dz >= far * far) return false
        // 向きの付いた 2 つの長方形は、どちらかの辺の向きで見て隙間があれば、重なっていない。
        return !apartAlong(rightX, rightZ, halfWidth, other, dx, dz) &&
            !apartAlong(forwardX, forwardZ, halfLength, other, dx, dz) &&
            !apartAlong(other.rightX, other.rightZ, other.halfWidth, this, dx, dz) &&
            !apartAlong(other.forwardX, other.forwardZ, other.halfLength, this, dx, dz)
    }

    private companion object {
        /**
         * 向き ([axisX], [axisZ]) で見たときに、その向きの幅の半分が [half] の長方形と、[other] の間に隙間があるかどうか。
         * ([dx], [dz]) は、中心どうしのずれ。
         */
        fun apartAlong(axisX: Double, axisZ: Double, half: Double, other: Outline, dx: Double, dz: Double): Boolean {
            val between = abs(dx * axisX + dz * axisZ)
            val shadow = other.halfWidth * abs(other.rightX * axisX + other.rightZ * axisZ) +
                other.halfLength * abs(other.forwardX * axisX + other.forwardZ * axisZ)
            return between >= half + shadow
        }
    }
}

package red.man10.man10vehicle.vehicle

import org.bukkit.Location
import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f
import red.man10.man10vehicle.model.VehicleModel
import kotlin.math.cos
import kotlin.math.sin

/** 車の部品を描く位置と回転や、車がいるブロックの計算。エンティティには触らない。動かすのは [VehicleEntities]。 */
internal object VehicleGeometry {

    /** 前輪が切れる角度の上限（度）。 */
    const val MAX_LOCK = 28.0

    // 四隅を地面からわずかに持ち上げる高さ（ブロック）。ちょうどブロックの境目だと、下のブロックに入ることがある。
    private const val CORNER_LIFT = 0.01

    // 地面ちょうどの高さを、その上のブロックとして数えるためのずらし幅。計算の誤差で、地面のブロックに数えられることがある。
    private const val FLOOR_MARGIN = 1e-4

    /** [model] の車体を、前を [heading] に向けて地面に立たせて描くための transformation。 */
    fun bodyTransformation(model: VehicleModel, heading: Float): Transformation {
        // 表示エンティティは、与えた yaw と逆向きに回して描かれる。
        val turned = Quaternionf().rotationY(-Math.toRadians(heading.toDouble()).toFloat())
        // アイテムはモデルの中心を基準に描かれる。車はモデルの底面で地面に立つので、半分の高さだけ持ち上げる。
        return Transformation(Vector3f(0f, model.scale / 2, 0f), turned, Vector3f(model.scale), Quaternionf())
    }

    /** 走っている [model] の車体を、前を [heading] に向け、[tilt] のとおりに傾けて描くための transformation。 */
    fun drivenTransformation(model: VehicleModel, heading: Float, tilt: Tilt): Transformation =
        if (model.tilts) tiltedTransformation(model, heading, tilt) else bodyTransformation(model, heading)

    /**
     * 傾く車種 [model] の走っている車体を、前を [heading] に向け、[tilt] のとおりに傾けて描くための transformation。
     * この車体は、底面の中心を原点にして表示しているので（[VehicleEntities]）、持ち上げなくてよい。
     */
    fun tiltedTransformation(model: VehicleModel, heading: Float, tilt: Tilt): Transformation =
        Transformation(Vector3f(), facing(heading, tilt), Vector3f(model.scale), Quaternionf())

    /**
     * 地面での中心が [ground]、前が [heading] を向いた [model] の車を [tilt] のとおりに傾けたときの、底面の中心の位置。
     * 前輪を上げると、車は後輪の車軸のまわりに回るので、底面の中心は、上がって後ろに下がる。上げていなければ [ground] のまま。
     */
    fun base(model: VehicleModel, ground: Location, heading: Float, tilt: Tilt): Location {
        val axle = model.wheels?.takeIf { tilt.lift != 0.0 } ?: return ground
        val rear = axle.places.minOf { it.forward }
        val lift = Math.toRadians(tilt.lift)
        return place(
            ground,
            right = 0.0,
            up = axle.radius * (1 - cos(lift)) - rear * sin(lift),
            forward = rear * (1 - cos(lift)) + axle.radius * sin(lift),
            heading,
            Tilt(tilt.lean, 0.0),
        )
    }

    /**
     * 底面の中心が [base]、前が [heading] を向いて、[tilt] のとおりに傾いているときの、
     * 中心から右に [right]、上に [up]、前に [forward] ブロックの位置。
     */
    fun place(base: Location, right: Double, up: Double, forward: Double, heading: Float, tilt: Tilt = Tilt.UPRIGHT): Location {
        val radians = Math.toRadians(heading.toDouble())
        val lean = Math.toRadians(tilt.lean)
        val lift = Math.toRadians(tilt.lift)
        val raised = up * cos(lift) + forward * sin(lift)
        val ahead = forward * cos(lift) - up * sin(lift)
        val aside = right * cos(lean) + raised * sin(lean)
        return Location(
            base.world,
            base.x - aside * cos(radians) - ahead * sin(radians),
            base.y + raised * cos(lean) - right * sin(lean),
            base.z - aside * sin(radians) + ahead * cos(radians),
        )
    }

    /** 前が [heading] を向いて、[tilt] のとおりに傾いた車の回転。 */
    fun facing(heading: Float, tilt: Tilt): Quaternionf =
        // 表示エンティティは、与えた yaw と逆向きに回して描かれる。
        Quaternionf().rotationY(-Math.toRadians(heading.toDouble()).toFloat())
            .rotateZ(Math.toRadians(tilt.lean).toFloat())
            .rotateX(-Math.toRadians(tilt.lift).toFloat())

    /**
     * 前が [heading] を向いて、[tilt] のとおりに傾いた [model] の車の、前輪の切れ角が [lock]（度、右が正）のときのハンドルを
     * 描くための transformation。ハンドルのエンティティは、ハンドルの中心にいる。
     */
    fun steeringTransformation(model: VehicleModel, spec: VehicleModel.Steering, heading: Float, lock: Double, tilt: Tilt): Transformation =
        Transformation(
            Vector3f(),
            facing(heading, tilt).mul(steeringTurn(spec, lock)),
            Vector3f(model.scale),
            Quaternionf(),
        )

    /** 前輪の切れ角が [lock]（度、右が正）のときの、ハンドル [spec] の回転。車の前がワールドの yaw 0 を向いているときの向きで表す。 */
    fun steeringTurn(spec: VehicleModel.Steering, lock: Double): Quaternionf {
        // ハンドルが回る軸。モデルの前後の向きの軸を、ハンドルを傾けた分だけ傾けたもの。
        val tilt = Math.toRadians(spec.tilt)
        val turned = Math.toRadians(lock * spec.turn / MAX_LOCK)
        return Quaternionf().rotationAxis(turned.toFloat(), 0f, sin(tilt).toFloat(), cos(tilt).toFloat())
    }

    /** 底面の高さが [y] の車がいる、ブロックの y 座標。車が乗っている地面のブロックは数えない。 */
    fun blockY(y: Double): Int = Location.locToBlock(y + FLOOR_MARGIN)

    /** 底面の中心が [ground]、前が [heading] を向いている [model] の車の、四隅の位置。地面のすぐ上の高さで返す。 */
    fun corners(model: VehicleModel, ground: Location, heading: Float): List<Location> =
        listOf(-1, 1).flatMap { side ->
            listOf(-1, 1).map { end -> place(ground, side * model.width / 2, CORNER_LIFT, end * model.length / 2, heading) }
        }
}

/** 車体の傾き。[lean] は右に傾いている角度、[lift] は前輪を上げて後ろに傾いている角度（どちらも度）。 */
internal data class Tilt(val lean: Double, val lift: Double) {
    companion object {
        /** まっすぐ立っている。 */
        val UPRIGHT = Tilt(0.0, 0.0)
    }
}

/** 車の姿勢。向き、タイヤが転がった角度、前輪が切れている角度、車体の傾き。 */
internal data class Stance(val heading: Float, val roll: Double, val lock: Double, val tilt: Tilt)

/**
 * 姿勢 [stance] の車体の下に、[model] の車のタイヤを描くための transformation を作る。
 * タイヤは車体の底面の中心に乗っていて、車体と一緒には回転しない。そのため、タイヤの位置への移動と、
 * 車の向きと傾きへの回転も transformation で指定する。回転はどのタイヤでも同じなので、ここで 1 回だけ計算する。
 */
internal class WheelPose(private val model: VehicleModel, private val stance: Stance) {
    private val facing = VehicleGeometry.facing(stance.heading, stance.tilt)

    private val straight = turned(0.0, flipped = false)
    private val steered = turned(stance.lock, flipped = false)

    // 左のタイヤ。タイヤのモデルは、右のタイヤとして、外側（+x）だけを作ってある。左では、裏返して外側を外に向ける。
    private val straightLeft = turned(0.0, flipped = true)
    private val steeredLeft = turned(stance.lock, flipped = true)

    /**
     * 右に [lock] 度だけ切れたタイヤの回転。タイヤの車軸は、モデルの x 軸。
     * [flipped] なら、縦の軸のまわりに半回転させて裏返す。車軸の向きも逆になるので、同じ向きに転がるよう、転がす角度を逆にする。
     */
    private fun turned(lock: Double, flipped: Boolean): Quaternionf {
        // 表示エンティティは、与えた yaw と逆向きに回して描かれる。
        val yaw = -Math.toRadians(lock)
        return if (flipped) {
            Quaternionf(facing).rotateY((yaw + Math.PI).toFloat()).rotateX(-stance.roll.toFloat())
        } else {
            Quaternionf(facing).rotateY(yaw.toFloat()).rotateX(stance.roll.toFloat())
        }
    }

    // タイヤの中心は、半径の分だけ地面から上にある。
    private val height = (model.wheels?.radius ?: 0.0).toFloat()

    // ハンドルが、切れ角の分だけ回った回転。
    private val turn = model.steering?.let { VehicleGeometry.steeringTurn(it, stance.lock) }

    fun of(wheel: VehicleModel.Wheel): Transformation {
        if (wheel.forked && turn != null) return forked(wheel, model.steering!!, turn)
        return Transformation(
            centre(wheel).rotate(facing),
            Quaternionf(
                when {
                    wheel.right < 0 -> if (wheel.steers) steeredLeft else straightLeft
                    else -> if (wheel.steers) steered else straight
                },
            ),
            Vector3f(model.scale),
            Quaternionf(),
        )
    }

    /** タイヤ [wheel] の中心。車の前がワールドの yaw 0 を向いて、まっすぐ立っているときの位置で、右は -x、前は +z になる。 */
    private fun centre(wheel: VehicleModel.Wheel) = Vector3f(-wheel.right.toFloat(), height, wheel.forward.toFloat())

    /**
     * バイクの前輪 [wheel]。ハンドル [steering] から伸びるフォークに付いているので、縦の軸ではなくハンドルの軸のまわりに、
     * ハンドルと同じ角度 [turn] だけ回す。タイヤの中心が軸から外れていれば、中心もフォークと一緒に動く。
     */
    private fun forked(wheel: VehicleModel.Wheel, steering: VehicleModel.Steering, turn: Quaternionf): Transformation {
        val pivot = Vector3f(-steering.right.toFloat(), steering.up.toFloat(), steering.forward.toFloat())
        val hub = centre(wheel).sub(pivot).rotate(turn).add(pivot)
        return Transformation(hub.rotate(facing), Quaternionf(facing).mul(turn).rotateX(stance.roll.toFloat()), Vector3f(model.scale), Quaternionf())
    }
}

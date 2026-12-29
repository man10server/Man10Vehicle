package red.man10.man10vehicle.vehicle

import org.bukkit.Location
import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import red.man10.man10vehicle.FakeServer
import red.man10.man10vehicle.TestModels
import red.man10.man10vehicle.model.VehicleModel

/** 部品を描く位置と回転。期待する値は、ゲームの中で正しく見えることを確かめたときの計算の結果。 */
@ExtendWith(FakeServer::class)
class VehicleGeometryTest {

    private fun model(extra: String): VehicleModel =
        VehicleModel.parse("test", TestModels.yaml(TestModels.YAML.replace("scale: 1.0", "scale: 2.0") + "\n" + extra.trimIndent()), "test")

    private val car = model(
        """
        wheels:
          radius: 0.3
          places:
            - { right: 0.7, forward: 1.2, steers: true }
            - { right: -0.7, forward: 1.2, steers: true }
            - { right: 0.7, forward: -1.1 }
            - { right: -0.7, forward: -1.1 }
        steering: { right: 0.4, up: 0.6, forward: 0.5, tilt: 20 }
        """,
    )

    // 前輪は、中心がハンドルの軸から外れている。
    private val bike = model(
        """
        lean: 40
        wheels: { radius: 0.3, places: [{ right: 0, forward: 0.8, steers: true }, { right: 0, forward: -0.7 }] }
        steering: { right: 0, up: 0.9, forward: 0.4, tilt: 25, turn: 30 }
        """,
    )

    private fun wheels(model: VehicleModel, stance: Stance): List<Transformation> = WheelPose(model, stance).let { pose -> model.wheels!!.places.map(pose::of) }

    private fun check(actual: Transformation, translation: Vector3f, rotation: Quaternionf) {
        assertTrue(actual.translation.equals(translation, 1e-5f), "$translation != ${actual.translation}")
        assertTrue(actual.leftRotation.equals(rotation, 1e-5f), "$rotation != ${actual.leftRotation}")
        assertEquals(Vector3f(2f), actual.scale)
        assertEquals(Quaternionf(), actual.rightRotation)
    }

    private fun check(actual: Location, x: Double, y: Double, z: Double) {
        assertEquals(x, actual.x, 1e-9)
        assertEquals(y, actual.y, 1e-9)
        assertEquals(z, actual.z, 1e-9)
    }

    @Test
    fun `傾かない車は、モデルの高さの半分だけ持ち上げて、向きだけを変える`() {
        check(VehicleGeometry.drivenTransformation(car, 30f, Tilt.UPRIGHT), Vector3f(0f, 1f, 0f), Quaternionf(0f, -0.25881904f, 0f, 0.9659258f))
        // 傾かない車種は、傾きを渡しても傾けない。
        assertEquals(VehicleGeometry.drivenTransformation(car, 30f, Tilt.UPRIGHT), VehicleGeometry.drivenTransformation(car, 30f, Tilt(25.0, 0.0)))
        check(
            VehicleGeometry.steeringTransformation(car, car.steering!!, 30f, 14.0, Tilt.UPRIGHT),
            Vector3f(),
            Quaternionf(-0.09307257f, -0.11269197f, 0.34735155f, 0.9262747f),
        )
    }

    @Test
    fun `傾かない車のタイヤは、前輪だけが切れて、左は裏返しになる`() {
        val (frontRight, frontLeft, rearRight, rearLeft) = wheels(car, Stance(30f, roll = 0.5, lock = 14.0, tilt = Tilt.UPRIGHT))
        check(frontRight, Vector3f(-1.206218f, 0.3f, 0.6892307f), Quaternionf(0.22938895f, -0.362961f, 0.09267916f, 0.8983599f))
        check(frontLeft, Vector3f(0.0062177777f, 0.3f, 1.3892307f), Quaternionf(-0.09267919f, 0.8983599f, 0.22938895f, 0.3629611f))
        check(rearRight, Vector3f(-0.05621779f, 0.3f, -1.302628f), Quaternionf(0.23897387f, -0.25077298f, 0.06403286f, 0.9358975f))
        check(rearLeft, Vector3f(1.1562179f, 0.3f, -0.60262805f), Quaternionf(-0.06403286f, 0.9358975f, 0.23897387f, 0.25077298f))
    }

    @Test
    fun `傾くバイクは、どの部品も同じだけ傾く`() {
        check(VehicleGeometry.drivenTransformation(bike, -75f, Tilt(25.0, 0.0)), Vector3f(), Quaternionf(0.13176009f, 0.5943313f, 0.1717131f, 0.77454776f))
        check(
            VehicleGeometry.steeringTransformation(bike, bike.steering!!, -75f, 14.0, Tilt(25.0, 0.0)),
            Vector3f(),
            Quaternionf(0.19146825f, 0.6163862f, 0.26913893f, 0.7148233f),
        )
        val (front, rear) = wheels(bike, Stance(-75f, roll = 0.5, lock = 14.0, tilt = Tilt(25.0, 0.0)))
        check(front, Vector3f(0.7708799f, 0.36981404f, 0.17433886f), Quaternionf(0.36236608f, 0.66381025f, 0.10827567f, 0.6452312f))
        check(rear, Vector3f(-0.7089626f, 0.27189237f, -0.058708005f), Quaternionf(0.31929016f, 0.6183375f, 0.019335032f, 0.717871f))
    }

    @Test
    fun `バイクの前輪は、ハンドルの軸のまわりに、ハンドルと同じだけ回る`() {
        val (front, rear) = wheels(bike, Stance(0f, roll = 0.0, lock = -28.0, tilt = Tilt.UPRIGHT))
        check(front, Vector3f(-0.356416f, 0.3865537f, 0.7596394f), Quaternionf(0f, -0.10938165f, -0.23456973f, 0.9659258f))
        check(rear, Vector3f(0f, 0.3f, -0.7f), Quaternionf())
        assertTrue(front.leftRotation.equals(VehicleGeometry.steeringTransformation(bike, bike.steering!!, 0f, -28.0, Tilt.UPRIGHT).leftRotation, 1e-6f))
    }

    @Test
    fun `車の中の位置は、向きと傾きに合わせて動く`() {
        val ground = Location(null, 10.0, 64.0, -20.0)
        // yaw 0 の車は +z を向いていて、右は -x。
        check(VehicleGeometry.place(ground, 1.0, 2.0, 3.0, 0f), 9.0, 66.0, -17.0)
        check(VehicleGeometry.place(ground, 1.0, 2.0, 3.0, 90f), 7.0, 66.0, -21.0)
        // 右に倒しきると、上は右に、右は下になる。
        check(VehicleGeometry.place(ground, 1.0, 2.0, 3.0, 0f, Tilt(90.0, 0.0)), 8.0, 63.0, -17.0)
    }

    @Test
    fun `前輪を上げると、どの部品も後輪の車軸のまわりに回り、後輪は地面に付いたまま`() {
        val ground = Location(null, 10.0, 64.0, -20.0)
        val tilt = Tilt(0.0, 30.0)
        val base = VehicleGeometry.base(bike, ground, 0f, tilt)
        // 後輪の車軸の位置は変わらない。
        check(VehicleGeometry.place(base, 0.0, 0.3, -0.7, 0f, tilt), 10.0, 64.3, -20.7)
        val (front, rear) = wheels(bike, Stance(0f, roll = 0.0, lock = 0.0, tilt))
        assertEquals(64.3, base.y + rear.translation.y, 1e-6)
        assertEquals(-20.7, base.z + rear.translation.z, 1e-6)
        // 前輪の車軸は、車軸どうしの間隔 1.5 を半径とする円の上を、30 度だけ上がる。
        assertEquals(64.3 + 1.5 * 0.5, base.y + front.translation.y, 1e-6)
        assertEquals(-20.7 + 1.5 * 0.8660254, base.z + front.translation.z, 1e-6)
        // 車体の回転は、位置の計算と同じ向きに傾ける。
        val nose = VehicleGeometry.drivenTransformation(bike, 0f, tilt).leftRotation.transform(Vector3f(0f, 0f, 1f))
        assertTrue(nose.equals(Vector3f(0f, 0.5f, 0.8660254f), 1e-6f), "$nose")
    }

    @Test
    fun `前輪を上げて曲がっても、位置と回転は同じ傾き方をする`() {
        val ground = Location(null, 0.0, 64.0, 0.0)
        val tilt = Tilt(20.0, 35.0)
        val offset = VehicleGeometry.place(ground, 0.4, 0.9, 0.6, 50f, tilt)
        val turned = VehicleGeometry.facing(50f, tilt).transform(Vector3f(-0.4f, 0.9f, 0.6f))
        assertTrue(turned.equals(Vector3f(offset.x.toFloat(), (offset.y - 64).toFloat(), offset.z.toFloat()), 1e-5f), "$turned $offset")
        // 後輪の車軸は、前輪を上げる前の傾きのときと同じ場所にある。
        val before = VehicleGeometry.place(ground, 0.0, 0.3, -0.7, 50f, Tilt(20.0, 0.0))
        check(VehicleGeometry.place(VehicleGeometry.base(bike, ground, 50f, tilt), 0.0, 0.3, -0.7, 50f, tilt), before.x, before.y, before.z)
    }

    @Test
    fun `前輪を上げていなければ、底面の中心は地面での中心のまま`() {
        val ground = Location(null, 10.0, 64.0, -20.0)
        assertEquals(ground, VehicleGeometry.base(bike, ground, 40f, Tilt(25.0, 0.0)))
        assertEquals(ground, VehicleGeometry.base(car, ground, 40f, Tilt.UPRIGHT))
    }

    @Test
    fun `四隅は、幅と長さの半分だけ離れた、地面のすぐ上`() {
        val corners = VehicleGeometry.corners(car, Location(null, 0.0, 64.0, 0.0), 90f)
        assertEquals(4, corners.size)
        check(corners[0], 2.0, 64.01, 1.0)
        check(corners[1], -2.0, 64.01, 1.0)
        check(corners[2], 2.0, 64.01, -1.0)
        check(corners[3], -2.0, 64.01, -1.0)
    }

    @Test
    fun `地面ちょうどの高さは、少し低く計算されても、地面の上のブロックに数える`() {
        assertEquals(64, VehicleGeometry.blockY(64.0))
        assertEquals(64, VehicleGeometry.blockY(64.0 - 1e-9))
        assertEquals(63, VehicleGeometry.blockY(63.9))
    }
}

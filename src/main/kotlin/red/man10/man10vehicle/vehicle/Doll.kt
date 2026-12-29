package red.man10.man10vehicle.vehicle

import org.bukkit.Location
import org.bukkit.entity.Entity
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f
import red.man10.man10vehicle.model.VehicleModel

/**
 * 姿勢を決めた座席に座っている [rider] の代わりに見せる、スキンを写した人形。
 *
 * 乗り物に乗っている人の体は、ゲームが必ず座った姿勢で描く。前傾や立ち乗りにはできないので、本人を小さく縮めて
 * 人形の頭の中に隠し、姿勢の付いた人形を見せる（縮めるのは [VehicleListener]）。防具も手に持った物も一緒に隠れ、
 * 名札は、ゲームがいつもどおり頭の上に出す。
 *
 * - 首から下は、車体のモデルと同じ場所・同じ向きで描くモデルにしてあり、車体と同じように動かす。
 * - 頭は、本人と同じ座席のエンティティに乗せて、本人の視線に合わせて回す。本人の目は、いつも人形の頭の中にある。
 *   面は外側だけを描くので、本人の視界は塞がない。
 * - 一人称では人形の腕が見えるので、本人の素手は隠す（[BareHand]）。
 */
internal class Doll private constructor(val rider: Player, val body: ItemDisplay, private val head: ItemDisplay) {

    // 頭に最後に伝えた回転と、出してからの tick 数。
    private var shown = Quaternionf(head.transformation.leftRotation)
    private var ticks = 0

    private val hand = BareHand(rider)

    /** 頭を、本人の視線に合わせて回し、本人の素手を隠しておく。毎 tick 呼ぶ。車は前が [heading] を向いて、[tilt] のとおりに傾いている。 */
    fun look(heading: Float, tilt: Tilt) {
        hand.hide()
        if (++ticks % LOOK_TICKS != 0) return
        val facing = facing(rider, heading, tilt)
        // 行き先が変わっていないのに伝え直すと、クライアントは直前の動きをもう一度再生してしまう。
        if (facing == shown) return
        shown = facing
        head.interpolationDelay = 0
        head.transformation = head.transformation.let { Transformation(it.translation, facing, it.scale, it.rightRotation) }
    }

    fun remove() {
        hand.show()
        body.remove()
        head.remove()
    }

    companion object {
        /**
         * 人形の中に隠す本人の大きさ。乗る人の大きさ（[VehicleModel.riderScale]）に対する割合。
         * 後ろから見る視点のカメラは、本人の大きさに合わせて近づく。[CAMERA_DISTANCE] 倍に離して、元の距離に戻す。
         * 離せるのは 8 倍までなので、これより小さくはできない。
         */
        const val HIDDEN_SCALE = 1.0 / 8
        const val CAMERA_DISTANCE = 8.0

        // 元の大きさの人の、スキンの 1 ピクセルの大きさ、首から目までの高さ、乗り物に乗ったときの乗り物から目までの高さ（ブロック）。
        private const val PIXEL = 0.9375 / 16
        private const val EYE_ABOVE_NECK = 1.62 - 24 * PIXEL
        private const val EYE_ABOVE_SEAT = 1.62 - 0.6

        // 頭を描き直す間隔（tick）。
        private const val LOOK_TICKS = 2

        // 頭が車の前から左右に向ける角度と、上下に向ける角度の上限（度）。真下まで向けると、本人の目が頭の外に出る。
        private const val MAX_TURN = 85f
        private const val MAX_NOD = 60f

        // 車が傾いているとき、頭を車の何割だけ傾けるか。
        private const val HEAD_LEAN = 0.5

        /** [model] の車で、首が座席のエンティティからどれだけ下にあるか（ブロック）。本人の目が、人形の目の高さに来るように決める。 */
        fun neckDrop(model: VehicleModel): Double = (EYE_ABOVE_NECK - EYE_ABOVE_SEAT * HIDDEN_SCALE) * model.riderScale

        /**
         * [model] の車の座席 [index]（最初が 0）に座った [rider] の人形を、[skin] を写して出す。首から下は車体 [vehicle] に、
         * 頭は座席のエンティティ [carrier] に乗せる。[pose] は、車体をいま描いている transformation。
         */
        fun spawn(
            model: VehicleModel,
            index: Int,
            rider: Player,
            skin: Skin,
            vehicle: ItemDisplay,
            carrier: Entity,
            pose: Transformation,
            heading: Float,
            tilt: Tilt,
        ): Doll {
            val body = vehicle.world.spawn(vehicle.location, ItemDisplay::class.java) { body ->
                body.setItemStack(model.doll((index + 1).toString(), skin.slim, skin.body))
                body.itemDisplayTransform = vehicle.itemDisplayTransform
                body.transformation = pose
                body.interpolationDuration = vehicle.interpolationDuration
                body.displayWidth = vehicle.displayWidth
                body.displayHeight = vehicle.displayHeight
                body.isPersistent = false
            }
            vehicle.addPassenger(body)
            val head = vehicle.world.spawn(carrier.location, ItemDisplay::class.java) { head ->
                head.setItemStack(model.doll(VehicleModel.DOLL_HEAD, skin.slim, skin.head))
                head.transformation = Transformation(
                    Vector3f(0f, -neckDrop(model).toFloat(), 0f),
                    facing(rider, heading, tilt),
                    // 頭のモデルは、スキンの 1 ピクセルを、モデルの 1 単位にしてある。
                    Vector3f((PIXEL * 16 * model.riderScale).toFloat()),
                    Quaternionf(),
                )
                head.interpolationDuration = LOOK_TICKS
                // 頭がどちらを向いても収まる大きさにする。
                head.displayWidth = (PIXEL * 32 * model.riderScale).toFloat()
                head.displayHeight = head.displayWidth
                head.isPersistent = false
            }
            carrier.addPassenger(head)
            return Doll(rider, body, head)
        }

        /**
         * 前が [heading] を向いて、[tilt] のとおりに傾いた車に乗っている [rider] の、視線に合わせた頭の回転。
         * 前輪を上げて車体が後ろに傾いても、本人の視線は変わらないので、頭は後ろに傾けない。
         */
        private fun facing(rider: Player, heading: Float, tilt: Tilt): Quaternionf {
            val view = rider.location
            val turn = Location.normalizeYaw(view.yaw - heading).coerceIn(-MAX_TURN, MAX_TURN)
            // 表示エンティティは、与えた yaw と逆向きに回して描かれる。
            return VehicleGeometry.facing(heading, Tilt(tilt.lean * HEAD_LEAN, 0.0))
                .rotateY(-Math.toRadians(turn.toDouble()).toFloat())
                .rotateX(Math.toRadians(view.pitch.coerceIn(-MAX_NOD, MAX_NOD).toDouble()).toFloat())
        }
    }
}

package red.man10.man10vehicle.vehicle

import org.bukkit.Location
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import red.man10.man10vehicle.model.VehicleModel

/** 人が座席に座り、運転席からランプとクラクションを操作できる車。 */
interface Rideable {
    val model: VehicleModel

    /** 底面の中心の位置。車が乗っている地面の高さにある。 */
    val location: Location

    /** 座席。最初のものが運転席。 */
    val seats: List<Seat>

    /** クラクション。クラクションのない車は null。 */
    val horn: VehicleModel.Horn?

    /** ヘッドライトが点いているかどうか。運転席に座った人が切り替える。 */
    var headlights: Boolean

    /** 最後にクラクションを鳴らしたサーバー tick。 */
    var honked: Int

    fun seatOn(carrier: Entity): Seat? = seats.find { it.carrier == carrier }

    /** いま、この車が [player] を座席に座らせている途中かどうか。 */
    fun isSeating(player: Player): Boolean

    /**
     * [player] を、空いている座席のうち一番近いものに座らせて、その座席を返す。座れる席がなければ null。
     * [mayDrive] でなければ、運転席には座らせない。
     */
    fun board(player: Player, mayDrive: Boolean): Seat?

    /** [seat] から降りた人が立つ場所（車のすぐ横の地面）。そこが塞がっていれば null。 */
    fun exitLocation(seat: Seat): Location?

    /** [seat] に座っている人を降ろして、車の横に立たせる。 */
    fun unseat(seat: Seat)
}

package red.man10.man10vehicle.vehicle

import org.bukkit.Location
import org.bukkit.entity.Interaction
import org.bukkit.entity.ItemDisplay
import red.man10.man10vehicle.model.VehicleModel

/**
 * 展示している車 1 台の、ワールドでの表示。走らないので座席はなく、タイヤは車体のモデルが描く。
 * 数が増えても軽いように、エンティティは車体と当たり判定、窓のある車種ではそれに窓を足しただけにしている。
 * ワールドには保存しない。
 */
internal class ParkedVehicle private constructor(private val body: ItemDisplay, val hitbox: Interaction, private val glass: ItemDisplay?) {

    /** チャンクの読み込みが解除されたときなど、ワールドから消えていれば false。 */
    val isValid: Boolean get() = body.isValid && hitbox.isValid && glass?.isValid != false

    /** 見た目を [look] に変える。 */
    fun restyle(look: VehicleModel.Look) {
        body.setItemStack(VehicleEntities.parkedBody(look))
        glass?.setItemStack(look.glass)
    }

    fun remove() {
        glass?.remove()
        hitbox.remove()
        body.remove()
    }

    companion object {
        /** [model] の車を、見た目 [look] で [ground] に置く。前は [heading] を向く。 */
        fun spawn(model: VehicleModel, look: VehicleModel.Look, ground: Location, heading: Float): ParkedVehicle {
            val body = VehicleEntities.spawnBody(model, VehicleEntities.parkedBody(look), ground, heading)
            val hitbox = VehicleEntities.spawnHitbox(model, body)
            return ParkedVehicle(body, hitbox, look.glass?.let { VehicleEntities.spawnGlass(model, body, it, heading) })
        }
    }
}

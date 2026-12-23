package red.man10.man10vehicle.vehicle

import org.bukkit.Location
import org.bukkit.entity.Interaction
import org.bukkit.entity.ItemDisplay
import org.bukkit.inventory.ItemStack
import red.man10.man10vehicle.model.VehicleModel

/**
 * 展示している車 1 台の、ワールドでの表示。走らないので座席はなく、タイヤは車体のモデルが描く。
 * 数が増えても軽いように、エンティティは車体と当たり判定の 2 体だけにしている。ワールドには保存しない。
 */
internal class ParkedVehicle private constructor(private val body: ItemDisplay, val hitbox: Interaction) {

    /** チャンクの読み込みが解除されたときなど、ワールドから消えていれば false。 */
    val isValid: Boolean get() = body.isValid && hitbox.isValid

    /** 見た目を [item] に変える。 */
    fun restyle(item: ItemStack) = body.setItemStack(item)

    fun remove() {
        hitbox.remove()
        body.remove()
    }

    companion object {
        /** [model] の車を、見た目 [item] で [ground] に置く。前は [heading] を向く。 */
        fun spawn(model: VehicleModel, item: ItemStack, ground: Location, heading: Float): ParkedVehicle {
            val body = VehicleEntities.spawnBody(model, item, ground, heading)
            return ParkedVehicle(body, VehicleEntities.spawnHitbox(model, body))
        }
    }
}

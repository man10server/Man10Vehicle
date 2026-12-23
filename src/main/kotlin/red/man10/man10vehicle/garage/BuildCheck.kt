package red.man10.man10vehicle.garage

import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.BlockFace
import org.bukkit.entity.Player
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack

/**
 * プレイヤーがその場所に建築できるかどうかを調べる。
 * ブロックを置いたというイベントだけを起こして、土地を守るプラグインに断られるかを見る。
 * どの土地プラグインを使っているかを知らなくて済み、ブロックは実際には置かない。
 */
internal object BuildCheck {

    /** [player] が [places] のすべてに建築できるか。断ったプラグインの知らせが何度も出ないように、断られた時点でやめる。 */
    fun allows(player: Player, places: List<Location>): Boolean =
        places.map { it.block }.distinct().all { block ->
            val event = BlockPlaceEvent(
                block,
                block.state,
                block.getRelative(BlockFace.DOWN),
                // チェストのように特別扱いされることのないブロック。
                ItemStack(Material.STONE),
                player,
                true,
                EquipmentSlot.HAND,
            )
            event.callEvent() && event.canBuild()
        }
}

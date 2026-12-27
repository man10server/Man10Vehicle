package red.man10.man10vehicle

import com.sk89q.worldedit.bukkit.BukkitAdapter
import com.sk89q.worldedit.util.Location
import com.sk89q.worldguard.WorldGuard
import com.sk89q.worldguard.protection.association.RegionAssociable
import com.sk89q.worldguard.protection.flags.StateFlag
import com.sk89q.worldguard.protection.flags.registry.FlagConflictException
import org.bukkit.World
import red.man10.man10vehicle.vehicle.DrivingAreas

/**
 * WorldGuard のリージョンで決める、車が走れる場所。リージョンのフラグ [FLAG_NAME] が deny の場所には入れない。
 * 書いていない場所は走れる。だれが運転していても同じで、管理者も通さない。
 *
 * WorldGuard のないサーバーでは、このクラスに触れてはいけない（WorldGuard のクラスを読み込めずに失敗する）。
 */
internal class WorldGuardAreas private constructor(private val flag: StateFlag) : DrivingAreas {

    private val query by lazy { WorldGuard.getInstance().platform.regionContainer.createQuery() }

    override fun allows(world: World, x: Int, y: Int, z: Int): Boolean {
        val at = Location(BukkitAdapter.adapt(world), x.toDouble(), y.toDouble(), z.toDouble())
        return query.getApplicableRegions(at).testState(null as RegionAssociable?, flag)
    }

    companion object {
        const val FLAG_NAME = "man10-vehicle"

        /**
         * フラグを WorldGuard に登録する。WorldGuard が有効になる前（プラグインの onLoad）に呼ぶ。
         * 同じ名前のフラグがほかのプラグインにあって使えなければ、[IllegalStateException] を投げる。
         */
        fun register(): WorldGuardAreas {
            val registry = WorldGuard.getInstance().flagRegistry
            // 人によって変わるフラグではないので、対象の人を絞る指定（-g）は受け付けない。
            val flag = StateFlag(FLAG_NAME, true, null)
            return try {
                registry.register(flag)
                WorldGuardAreas(flag)
            } catch (e: FlagConflictException) {
                throw IllegalStateException("フラグ $FLAG_NAME は、ほかのプラグインが使っています", e)
            }
        }
    }
}

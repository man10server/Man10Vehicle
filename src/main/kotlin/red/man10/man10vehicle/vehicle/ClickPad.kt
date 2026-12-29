package red.man10.man10vehicle.vehicle

import org.bukkit.entity.Entity
import org.bukkit.entity.Interaction
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin

/**
 * 座席 [carrier] に座っている人の右クリックを、いつでもサーバーに届けるための、見えない当たり判定。
 *
 * 何も持たずに何もない所を右クリックしても、クライアントはサーバーに何も伝えない。クリックした人の目を当たり判定で包んでおけば、
 * どこを向いていても、何を持っていても、それへの右クリックとして届く。ほかの人のクリックを塞がないよう、座っている本人にだけ見せる。
 */
internal class ClickPad(private val carrier: Entity) {

    private var pad: Interaction? = null
    private var owner: Player? = null

    // 前の tick に座っていた人。
    private var before: Player? = null

    /** 座っている人 [rider]（いなければ null）に合わせて、当たり判定を出すか消す。毎 tick 呼ぶ。 */
    fun follow(rider: Player?, plugin: Plugin) {
        // 座ったばかりの本人には、サーバーは、同じ tick のうちに変わった乗客を知らせない。次の tick まで待つ。
        val settled = rider == before
        before = rider
        if (rider == owner) return
        remove()
        if (rider == null || !settled) return
        val spawned = carrier.world.spawn(carrier.location, Interaction::class.java) { pad ->
            pad.interactionWidth = WIDTH
            pad.interactionHeight = HEIGHT
            pad.isVisibleByDefault = false
            pad.isPersistent = false
        }
        carrier.addPassenger(spawned)
        rider.showEntity(plugin, spawned)
        pad = spawned
        owner = rider
    }

    fun remove() {
        pad?.remove()
        pad = null
        owner = null
    }

    private companion object {
        // 当たり判定の幅と高さ（ブロック）。座った人の目は座席のすぐ上にあり、体の大きさによって高さが変わる。
        const val WIDTH = 2f
        const val HEIGHT = 3f
    }
}

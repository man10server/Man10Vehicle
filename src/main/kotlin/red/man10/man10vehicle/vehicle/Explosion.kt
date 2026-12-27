package red.man10.man10vehicle.vehicle

import org.bukkit.Location
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.damage.DamageSource
import org.bukkit.damage.DamageType
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityResurrectEvent
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.player.PlayerItemDamageEvent
import java.util.UUID

/**
 * 廃車の爆発。乗っていた人は全員死ぬが、何も失わない。持ち物と経験値は手元に残り、防具は傷まず、不死のトーテムも減らない。
 */
internal class Explosion : Listener {

    // いま爆発で死なせている人。ダメージを与えると、下のイベントはすべてその場で届くので、その間だけ入れておく。
    private val victims = HashSet<UUID>()

    /**
     * 廃車になった車を、[at] で爆発させる。爆発は見た目と音だけで、ブロックも、周りのエンティティも壊さない
     * （本物の爆発は、ブロックを壊さない設定でも、額縁や絵を壊してしまう）。乗っていた [riders] は、巻き込まれて死ぬ。
     */
    fun at(at: Location, riders: List<Player>) {
        val centre = at.clone().add(0.0, HEIGHT, 0.0)
        at.world.spawnParticle(Particle.EXPLOSION_EMITTER, centre, 1)
        at.world.playSound(centre, Sound.ENTITY_GENERIC_EXPLODE, VOLUME, PITCH)
        val blast = DamageSource.builder(DamageType.EXPLOSION).withDamageLocation(centre).build()
        for (rider in riders) {
            victims += rider.uniqueId
            try {
                // 死んだ理由が「爆発」になるよう、まず爆発のダメージとして与える。
                rider.damage(LETHAL_DAMAGE, blast)
                // クリエイティブの人や、防具などでダメージを受けなかった人も、残さず死なせる。
                if (!rider.isDead) rider.health = 0.0
            } finally {
                victims -= rider.uniqueId
            }
        }
    }

    /**
     * 持ち物と経験値を手元に残す。落ちる物をほかのプラグイン（墓を作るものなど）が受け取って、持ち物が二重にならないよう、
     * だれよりも先に決めておく。
     */
    @EventHandler(priority = EventPriority.LOWEST)
    fun onDeath(event: PlayerDeathEvent) {
        if (event.player.uniqueId !in victims) return
        event.keepInventory = true
        event.drops.clear()
        event.keepLevel = true
        event.droppedExp = 0
    }

    // 防具は、受けたダメージの大きさに応じて傷む。必ず死ぬ大きさのダメージでは、どの防具も一度で壊れてしまう。
    @EventHandler
    fun onItemDamage(event: PlayerItemDamageEvent) {
        if (event.player.uniqueId in victims) event.isCancelled = true
    }

    // 爆発では必ず死ぬので、不死のトーテムは使わせない。使わせると、トーテムだけが無駄に減る。
    @EventHandler
    fun onResurrect(event: EntityResurrectEvent) {
        if (event.entity.uniqueId in victims) event.isCancelled = true
    }

    private companion object {
        // 車の底から爆発の中心までの高さ（ブロック）、音の大きさと高さ、乗っていた人に与えるダメージ。
        const val HEIGHT = 0.6
        const val VOLUME = 2.0f
        const val PITCH = 1.0f
        const val LETHAL_DAMAGE = 10000.0
    }
}

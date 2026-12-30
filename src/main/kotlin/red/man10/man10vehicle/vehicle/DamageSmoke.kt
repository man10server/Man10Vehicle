package red.man10.man10vehicle.vehicle

import org.bukkit.Location
import org.bukkit.Particle
import org.bukkit.entity.Player
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * 傷んだ車から出る煙と火の粉。廃車が近いことを、乗っている人にも周りの人にも見せる。
 * 直せば、次からは出なくなる。
 */
internal object DamageSmoke {

    /** 煙を出す間隔（tick）。粒の数は、短くするほど増える。 */
    const val INTERVAL_TICKS = 5

    /** 車体の傷み具合の見た目。 */
    enum class Level { NONE, SMOKE, EMBERS }

    /**
     * 傷み具合 [condition] の車の見た目。耐久力の残りが [SMOKE_LEFT] 以下で煙を、[EMBERS_LEFT] 以下で火の粉も出す。
     * もともと耐久力の低い車種が、無傷やかすり傷で煙を出さないように、上限に対する割合でも抑える。
     */
    fun levelOf(condition: Condition): Level {
        val left = condition.durability - condition.damage
        return when {
            left <= min(EMBERS_LEFT, condition.durability * EMBERS_SHARE) -> Level.EMBERS
            left <= min(SMOKE_LEFT, condition.durability * SMOKE_SHARE) -> Level.SMOKE
            else -> Level.NONE
        }
    }

    /**
     * [vehicle] から、傷み具合 [condition] に合わせた煙と火の粉を出す。[INTERVAL_TICKS] tick ごとに呼ぶ。
     * 通信を減らすために、[RANGE] ブロック以内にいる人にだけ見せる。
     */
    fun show(vehicle: Vehicle, condition: Condition) {
        val level = levelOf(condition)
        if (level == Level.NONE) return
        val engine = engineOf(vehicle)
        val viewers = engine.world.players.filter { it.location.distanceSquared(engine) <= RANGE * RANGE }
        if (viewers.isEmpty()) return
        repeat(if (level == Level.EMBERS) 2 else 1) { emit(Particle.LARGE_SMOKE, engine, vehicle, viewers) }
        if (level == Level.EMBERS) emit(Particle.LAVA, engine, vehicle, viewers)
    }

    /**
     * [engine] のあたりから [particle] を 1 つ、上に向けて出して、[viewers] に見せる。走っている [vehicle] からは、[CARRY] の割合だけ速度を引き継がせる。
     * その場に置いていくと、煙が車体の中を通り抜けることになり、走っている間はほとんど見えない。
     */
    private fun emit(particle: Particle, engine: Location, vehicle: Vehicle, viewers: List<Player>) {
        val at = engine.clone().add(Random.nextDouble(-SPREAD, SPREAD), 0.0, Random.nextDouble(-SPREAD, SPREAD))
        val radians = Math.toRadians(vehicle.heading.toDouble())
        val carried = vehicle.velocity * CARRY
        // 個数を 0 にすると、ばらつきの代わりに、1 つの粒の速度を伝えられる。
        viewers.forEach { it.spawnParticle(particle, at, 0, -sin(radians) * carried, RISE, cos(radians) * carried, 1.0) }
    }

    /** 煙の出る場所。車はボンネットの上、バイクは車体の真ん中のエンジンのあたり。 */
    private fun engineOf(vehicle: Vehicle): Location {
        val model = vehicle.model
        return if (model.tilts) {
            vehicle.seenAt(up = model.height * 0.55, forward = model.length * 0.1)
        } else {
            vehicle.seenAt(up = model.height * 0.6, forward = model.length * 0.35)
        }
    }

    // 煙と火の粉が出始める、耐久力の残りと、上限に対する割合。どちらも満たしたときに出る。
    private const val SMOKE_LEFT = 5.0
    private const val SMOKE_SHARE = 0.5
    private const val EMBERS_LEFT = 3.0
    private const val EMBERS_SHARE = 0.3

    // 煙と火の粉が見える、車からの距離（ブロック）。
    private const val RANGE = 16.0

    // 煙が出る場所のばらつき（ブロック）、煙が昇る速さ（ブロック/tick）、煙が引き継ぐ車の速度の割合。
    private const val SPREAD = 0.2
    private const val RISE = 0.06
    private const val CARRY = 0.9
}

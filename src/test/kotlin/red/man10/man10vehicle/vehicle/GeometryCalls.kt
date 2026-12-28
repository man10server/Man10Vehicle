package red.man10.man10vehicle.vehicle

import org.bukkit.Location
import red.man10.man10vehicle.FakeServer.Companion.server
import red.man10.man10vehicle.model.Appearance
import red.man10.man10vehicle.model.VehicleModel

/** [VehicleEntities] の中に閉じている計算を、テストから呼ぶ。 */
internal object GeometryCalls {

    private val nested = VehicleEntities::class.java.declaredClasses.associateBy { it.simpleName }

    private fun call(target: Any, name: String, vararg args: Any): Any = target.javaClass.declaredMethods
        .single { it.name == name && it.parameterCount == args.size }
        .apply { isAccessible = true }
        .invoke(target, *args)

    private fun create(name: String, vararg args: Any): Any = nested.getValue(name).declaredConstructors
        .single { it.parameterCount == args.size }
        .apply { isAccessible = true }
        .newInstance(*args)

    fun sweepLength(model: VehicleModel, turn: Float, bend: Float, stanceTicks: Int): Int {
        val ground = Location(server.addSimpleWorld("sweep"), 0.0, 64.0, 0.0)
        val entities = VehicleEntities.spawn(model, model.look(Appearance.STOCK), ground, 0f, stanceTicks)
        return call(entities, "sweepLength", turn, bend) as Int
    }

    fun sweep(start: Float, rate: Float, change: Float, from: Int, fromNanos: Long): Any = create("Sweep", start, rate, change, false, from, fromNanos, 0, 0)

    fun headingAt(sweep: Any, tick: Int) = call(sweep, "headingAt", tick) as Float

    fun ahead(sweep: Any, tick: Int, nanos: Long) = call(sweep, "ahead", tick, nanos) as Double
}

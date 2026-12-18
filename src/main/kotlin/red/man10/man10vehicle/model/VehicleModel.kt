package red.man10.man10vehicle.model

import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.configuration.ConfigurationSection
import org.bukkit.inventory.ItemStack
import red.man10.man10vehicle.payment.Cost
import red.man10.man10vehicle.vehicle.Performance

/**
 * A kind of vehicle the server offers, as config.yml describes it. The resource pack draws it: [itemModel]
 * names an item model there, made to stand on the ground at the middle of its footprint with its front
 * to the north. Lengths are in blocks of the world, where the vehicle is [scale] times the size of that model.
 */
class VehicleModel(
    /** Name used in config.yml, commands and the database. */
    val id: String,
    val displayName: String,
    val itemModel: NamespacedKey,
    val scale: Float,
    /** The space the vehicle takes up: what it runs into, and what players click to get in. */
    val width: Double,
    val length: Double,
    val height: Double,
    /** Where players sit, the driver first. */
    val seats: List<Seat>,
    /** How large players are while they ride it, 1 being their own size. */
    val riderScale: Double,
    /** How it drives before anything is done to it. */
    val performance: Performance,
    /** How many damaging crashes its body takes. */
    val durability: Int,
    /** Upgrades cost it this many times their base price. */
    val priceMultiplier: Double,
    /** What buying one costs. */
    val price: Cost,
) {

    /** Where a player sits, in blocks from the middle of the footprint: to the right, up from the ground, and towards the front. */
    class Seat(val right: Double, val up: Double, val forward: Double)

    /** The item that looks like the vehicle, for a display entity or a slot of a screen to show. */
    fun item(): ItemStack {
        val item = ItemStack(ITEM)
        item.editMeta { meta -> meta.itemModel = itemModel }
        return item
    }

    companion object {
        /**
         * Reads the model named [id] from [section], which config.yml has at [path].
         * Throws [IllegalArgumentException], naming what is wrong and where, when it cannot be one.
         */
        fun parse(id: String, section: ConfigurationSection, path: String): VehicleModel {
            require(ID.matches(id)) { "$path: a model is named with up to $MAX_ID_LENGTH of a-z, 0-9 and _" }

            // Asked with a default of its own each time: without one, a value the file leaves out
            // would be read from the model of the same name bundled with the plugin.
            fun number(key: String): Double {
                val value = section.get(key, null)
                require(value is Number) { "$path.$key must be a number" }
                return value.toDouble()
            }

            fun positive(key: String): Double = number(key).also { require(it > 0.0) { "$path.$key must be more than 0, got $it" } }

            val name = section.getString("name", null)
            require(!name.isNullOrBlank()) { "$path.name must not be empty" }
            val itemModel = section.getString("item_model", null)?.let(NamespacedKey::fromString)
            requireNotNull(itemModel) { "$path.item_model must name an item model of the resource pack, like man10vehicle:chiron" }

            val seats = section.getMapList("seats").mapIndexed { index, seat ->
                fun at(key: String): Double =
                    requireNotNull((seat[key] as? Number)?.toDouble()) { "$path.seats[$index].$key must be a number" }
                Seat(at("right"), at("up"), at("forward"))
            }
            require(seats.isNotEmpty()) { "$path.seats must list at least the driver's seat" }

            val durability = number("durability").toInt()
            require(durability >= 1) { "$path.durability must be 1 or more, got $durability" }
            val price = requireNotNull(section.get("price", null) as? ConfigurationSection) { "$path.price is missing" }
            return VehicleModel(
                id = id,
                displayName = name,
                itemModel = itemModel,
                scale = positive("scale").toFloat(),
                width = positive("size.width"),
                length = positive("size.length"),
                height = positive("size.height"),
                seats = seats,
                riderScale = positive("rider_scale"),
                performance = Performance(
                    maxSpeed = positive("performance.max_speed"),
                    acceleration = positive("performance.acceleration"),
                    turnRate = positive("performance.turn_rate"),
                    braking = positive("performance.braking"),
                ),
                durability = durability,
                priceMultiplier = positive("price_multiplier"),
                price = Cost.parse(price.getValues(false), "$path.price"),
            )
        }

        // As long as the database has room for.
        private const val MAX_ID_LENGTH = 32
        private val ID = Regex("[a-z0-9_]{1,$MAX_ID_LENGTH}")

        // What the item is does not show: its item model replaces how it looks.
        private val ITEM = Material.GOLDEN_SHOVEL
    }
}

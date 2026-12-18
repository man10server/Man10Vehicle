package red.man10.man10vehicle.model

import org.bukkit.Color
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
    /** How many slots its trunk has: none, or whole rows of a chest. */
    val trunk: Int,
    /** What of it can be painted, in the order the item model takes the colours in. */
    val colors: List<ColorSlot>,
    /** What of it can be changed for something else, in the order the item model takes the choices in. */
    val options: List<Option>,
    /** Its wheels, when they are shown apart from the body so that they can turn. Without, the item model draws them itself. */
    val wheels: Wheels?,
) {

    /** Where a player sits, in blocks from the middle of the footprint: to the right, up from the ground, and towards the front. */
    class Seat(val right: Double, val up: Double, val forward: Double)

    /** A part of the vehicle that can be painted: what players call it, and the colour it has until it is, as RGB. */
    class ColorSlot(val name: String, val default: Int)

    /** Something about the vehicle that there is a choice of, such as its wheels. The first of [choices] is what it comes with. */
    class Option(val name: String, val icon: Material, val choices: List<Choice>)

    /**
     * One of the things an [Option] can be. The item model knows it by [id], and changing to it costs [cost].
     * A choice with a [sound] is a horn, and that the sound it makes: one the game or the resource pack has,
     * by its name there.
     */
    class Choice(val id: String, val name: String, val cost: Cost, val sound: String?)

    /** The sound the horn of a vehicle that looks as [appearance] says makes, or null when it has no horn. */
    fun hornOf(appearance: Appearance): String? = options.indices.firstNotNullOfOrNull { choiceOf(appearance, it).sound }

    /** The colour of colour slot [slot] on a vehicle that looks as [appearance] says, as RGB. */
    fun colorOf(appearance: Appearance, slot: Int): Int = appearance.color(slot) ?: colors[slot].default

    /** What option [option] is on a vehicle that looks as [appearance] says. A choice the model no longer offers counts as none made. */
    fun choiceOf(appearance: Appearance, option: Int): Choice {
        val choices = options[option].choices
        return choices.find { it.id == appearance.choice(option) } ?: choices.first()
    }

    /**
     * Wheels shown apart from the body: [itemModel] is the item model of one wheel, drawn around its middle
     * with its axle from left to right, [radius] how far that middle is off the ground in blocks,
     * and [places] where each wheel is.
     */
    class Wheels(val itemModel: NamespacedKey, val radius: Double, val places: List<Wheel>)

    /** Where a wheel is, in blocks from the middle of the footprint, and whether it turns with the steering. */
    class Wheel(val right: Double, val forward: Double, val steers: Boolean)

    /** What a vehicle is shown as in the world: its body, and one of its wheels when those are shown apart from it. */
    class Look(val body: ItemStack, val wheel: ItemStack?)

    /**
     * The item that looks like a vehicle of this model made to look as [appearance] says, wheels and all,
     * for a slot of a screen to show. With [number], which is that of a registered vehicle, it carries
     * the number on its plates.
     */
    fun item(appearance: Appearance, number: Int?): ItemStack = dressed(itemModel, appearance, number)

    /**
     * How a vehicle of this model made to look as [appearance] says is shown in the world,
     * with [number] on its plates if it has one.
     */
    fun look(appearance: Appearance, number: Int?): Look =
        // A wheel is given all that the body is, and takes from it what is about wheels.
        Look(item(appearance, number), wheels?.let { dressed(it.itemModel, appearance, number) })

    private fun dressed(itemModel: NamespacedKey, appearance: Appearance, number: Int?): ItemStack {
        val item = ItemStack(ITEM)
        item.editMeta { meta ->
            meta.itemModel = itemModel
            // The item model paints and assembles itself from these.
            val data = meta.customModelDataComponent
            data.colors = colors.indices.map { Color.fromRGB(colorOf(appearance, it)) }
            data.strings = options.indices.map { choiceOf(appearance, it).id }
            // Each digit one more than it is, so that an item model can tell a 0 from no number at all.
            if (number != null) data.floats = number.toString().padStart(PLATE_DIGITS, '0').map { it.digitToInt() + 1f }
            meta.setCustomModelDataComponent(data)
        }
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

            val colors = section.getMapList("colors").mapIndexed { index, slot ->
                val at = "$path.colors[$index]"
                ColorSlot(text(slot["name"], "$at.name"), PaintSpec.parseColor(slot["default"], "$at.default"))
            }
            require(colors.size <= MAX_COLORS) { "$path.colors must list at most $MAX_COLORS, got ${colors.size}" }
            val options = section.getMapList("options").mapIndexed { index, option ->
                val at = "$path.options[$index]"
                val icon = option["icon"]?.let { name ->
                    requireNotNull(Material.matchMaterial(name.toString())?.takeIf { it.isItem && !it.isAir }) { "$at.icon: $name is not an item" }
                }
                val choices = (option["choices"] as? List<*>).orEmpty().mapIndexed { number, choice ->
                    val here = "$at.choices[$number]"
                    require(choice is Map<*, *>) { "$here must have an id and a name" }
                    val id = text(choice["id"], "$here.id")
                    require(ID.matches(id)) { "$here.id: a choice is named with up to $MAX_ID_LENGTH of a-z, 0-9 and _" }
                    val cost = choice["cost"]?.let { Cost.parse(requireNotNull(it as? Map<*, *>) { "$here.cost must be a price" }, "$here.cost") }
                    Choice(id, text(choice["name"], "$here.name"), cost ?: Cost.FREE, choice["sound"]?.toString())
                }
                require(choices.size in 1..PaintSpec.MAX_COLORS) {
                    "$at.choices must list 1 to ${PaintSpec.MAX_COLORS} choices, the first being what the vehicle comes with"
                }
                require(choices.distinctBy { it.id }.size == choices.size) { "$at.choices must not name a choice twice" }
                Option(text(option["name"], "$at.name"), icon ?: DEFAULT_ICON, choices)
            }
            require(options.size <= MAX_OPTIONS) { "$path.options must list at most $MAX_OPTIONS, got ${options.size}" }

            val wheels = (section.get("wheels", null) as? ConfigurationSection)?.let { wheels ->
                val at = "$path.wheels"
                val model = wheels.getString("item_model", null)?.let(NamespacedKey::fromString)
                requireNotNull(model) { "$at.item_model must name the item model of a wheel, like man10vehicle:chiron_wheel" }
                val radius = (wheels.get("radius", null) as? Number)?.toDouble()
                require(radius != null && radius > 0.0) { "$at.radius must be a number above 0" }
                val places = wheels.getMapList("places").mapIndexed { index, place ->
                    fun at(key: String): Double =
                        requireNotNull((place[key] as? Number)?.toDouble()) { "$at.places[$index].$key must be a number" }
                    Wheel(at("right"), at("forward"), place["steers"] == true)
                }
                require(places.isNotEmpty()) { "$at.places must list where the wheels are" }
                Wheels(model, radius, places)
            }

            val durability = number("durability").toInt()
            require(durability >= 1) { "$path.durability must be 1 or more, got $durability" }
            val price = requireNotNull(section.get("price", null) as? ConfigurationSection) { "$path.price is missing" }
            val trunk = section.get("trunk", null)?.let { slots ->
                require(slots is Int && slots in 0..MAX_TRUNK && slots % TRUNK_ROW == 0) {
                    "$path.trunk must be 0 or whole rows of $TRUNK_ROW slots, up to $MAX_TRUNK, got $slots"
                }
                slots
            } ?: 0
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
                    // Nitro is fitted, never built in.
                    boost = 1.0,
                ),
                durability = durability,
                priceMultiplier = positive("price_multiplier"),
                price = Cost.parse(price.getValues(false), "$path.price"),
                trunk = trunk,
                colors = colors,
                options = options,
                wheels = wheels,
            )
        }

        private fun text(value: Any?, path: String): String {
            val text = value?.toString()
            require(!text.isNullOrBlank()) { "$path must not be empty" }
            return text
        }

        // As long as the database has room for.
        private const val MAX_ID_LENGTH = 32
        private val ID = Regex("[a-z0-9_]{1,$MAX_ID_LENGTH}")

        // What the item is does not show: its item model replaces how it looks.
        private val ITEM = Material.GOLDEN_SHOVEL

        private val DEFAULT_ICON = Material.ITEM_FRAME

        private const val PLATE_DIGITS = 4

        // As many colour slots as the screen that lists them has room for in a row, and as many options as in two.
        private const val MAX_COLORS = 7
        private const val MAX_OPTIONS = 14

        // A trunk is a chest screen: rows of nine slots, six of them at the most.
        private const val TRUNK_ROW = 9
        private const val MAX_TRUNK = 54
    }
}

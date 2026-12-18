package red.man10.man10vehicle.model

import java.util.Locale

/**
 * How one vehicle has been made to look: the colour picked for each colour slot of its model and the choice
 * made for each of its options, both in the order the model lists them. Null stands for a slot or an option
 * nobody has touched, which looks the way the model has it by default.
 */
class Appearance(private val colors: List<Int?>, private val choices: List<String?>) {

    /** The colour picked for colour slot [slot], as RGB, or null when none was. */
    fun color(slot: Int): Int? = colors.getOrNull(slot)

    /** The name of the choice made for option [option], or null when none was. */
    fun choice(option: Int): String? = choices.getOrNull(option)

    fun withColor(slot: Int, color: Int): Appearance = Appearance(colors.with(slot, color), choices)

    fun withChoice(option: Int, choice: String): Appearance = Appearance(colors, choices.with(option, choice))

    /** The colours in the form [decode] reads back: six hexadecimal digits each, nothing for a slot left alone. */
    val encodedColors: String get() = colors.joinToString(SEPARATOR) { it?.let(::hex).orEmpty() }

    /** The choices in the form [decode] reads back: their names, nothing for an option left alone. */
    val encodedChoices: String get() = choices.joinToString(SEPARATOR) { it.orEmpty() }

    companion object {
        /** A vehicle nothing has been done to. */
        val STOCK = Appearance(emptyList(), emptyList())

        /** Restores an appearance from its [encodedColors] and [encodedChoices]. What cannot be read counts as left alone. */
        fun decode(colors: String, choices: String): Appearance = Appearance(
            colors.split(SEPARATOR).map { it.toIntOrNull(16) },
            choices.split(SEPARATOR).map { it.ifEmpty { null } },
        )

        /** [color], an RGB value, as six hexadecimal digits. */
        fun hex(color: Int): String = String.format(Locale.ROOT, "%06X", color and 0xFFFFFF)

        private const val SEPARATOR = ","

        private fun <T> List<T?>.with(index: Int, value: T): List<T?> =
            List(maxOf(size, index + 1)) { if (it == index) value else getOrNull(it) }
    }
}

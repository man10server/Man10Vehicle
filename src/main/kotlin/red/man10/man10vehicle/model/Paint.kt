package red.man10.man10vehicle.model

import red.man10.man10vehicle.payment.Cost

/** A colour vehicles can be painted: what players call it, and its RGB value. */
class PaintColor(val name: String, val rgb: Int)

/** The paint shop: the [colors] on offer, and what one coat of any of them costs. */
class PaintSpec(val cost: Cost, val colors: List<PaintColor>) {

    /** What players call the colour [rgb]: its name when it is one of those on offer, and its hexadecimal value otherwise. */
    fun nameOf(rgb: Int): String = colors.find { it.rgb == rgb }?.name ?: "#${Appearance.hex(rgb)}"

    companion object {
        /** As many colours as the screen that offers them has room for. */
        const val MAX_COLORS = 28

        /**
         * Reads a colour written as `'#RRGGBB'`. Throws [IllegalArgumentException], naming [path], when [text] is not one:
         * without the quotes, YAML takes the # for the start of a comment and nothing is left.
         */
        fun parseColor(text: Any?, path: String): Int {
            val digits = (text as? String)?.removePrefix("#")
            val rgb = digits?.takeIf { it.length == 6 }?.toIntOrNull(16)
            return requireNotNull(rgb) { "$path must be a colour in quotes, like '#6495ED'" }
        }
    }
}

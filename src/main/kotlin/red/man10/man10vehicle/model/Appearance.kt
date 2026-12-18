package red.man10.man10vehicle.model

import java.util.Locale

/**
 * 1 台の車の見た目。車種の色の枠ごとに選んだ色と、パーツごとに選んだ選択肢を、どちらも車種に書かれた順に持つ。
 * null は、だれも手を加えていない色の枠やパーツを表し、その部分は車種のデフォルトの見た目になる。
 */
class Appearance(private val colors: List<Int?>, private val choices: List<String?>) {

    /** 色の枠 [slot] に選んだ色（RGB）。選んでいなければ null。 */
    fun color(slot: Int): Int? = colors.getOrNull(slot)

    /** パーツ [option] に選んだ選択肢の名前。選んでいなければ null。 */
    fun choice(option: Int): String? = choices.getOrNull(option)

    fun withColor(slot: Int, color: Int): Appearance = Appearance(colors.with(slot, color), choices)

    fun withChoice(option: Int, choice: String): Appearance = Appearance(colors, choices.with(option, choice))

    /** [decode] で読み戻せる形にした色。それぞれ 16 進数 6 桁で、手を加えていない色の枠は空にする。 */
    val encodedColors: String get() = colors.joinToString(SEPARATOR) { it?.let(::hex).orEmpty() }

    /** [decode] で読み戻せる形にした選択肢。それぞれの名前で、手を加えていないパーツは空にする。 */
    val encodedChoices: String get() = choices.joinToString(SEPARATOR) { it.orEmpty() }

    companion object {
        /** 何も手を加えていない車。 */
        val STOCK = Appearance(emptyList(), emptyList())

        /** [encodedColors] と [encodedChoices] から見た目を復元する。読めない部分は、手を加えていないものとして扱う。 */
        fun decode(colors: String, choices: String): Appearance = Appearance(
            colors.split(SEPARATOR).map { it.toIntOrNull(16) },
            choices.split(SEPARATOR).map { it.ifEmpty { null } },
        )

        /** RGB の値 [color] を、16 進数 6 桁で表したもの。 */
        fun hex(color: Int): String = String.format(Locale.ROOT, "%06X", color and 0xFFFFFF)

        private const val SEPARATOR = ","

        private fun <T> List<T?>.with(index: Int, value: T): List<T?> =
            List(maxOf(size, index + 1)) { if (it == index) value else getOrNull(it) }
    }
}

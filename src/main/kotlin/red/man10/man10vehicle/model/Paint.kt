package red.man10.man10vehicle.model

import red.man10.man10vehicle.payment.Cost

/** 車に塗装できる色。プレイヤーに見せる名前と、RGB の値。 */
class PaintColor(val name: String, val rgb: Int)

/** 塗装の設定。選べる色 [colors] と、どの色でも 1 回の塗装にかかる費用（車種で決めた額があれば、そちらになる）。 */
class PaintSpec(val cost: Cost, val colors: List<PaintColor>) {

    /** プレイヤーに見せる、色 [rgb] の呼び名。選べる色のどれかならその名前、そうでなければ 16 進数の値。 */
    fun nameOf(rgb: Int): String = colors.find { it.rgb == rgb }?.name ?: "#${Appearance.hex(rgb)}"

    companion object {
        /** 色を選ぶ画面に入りきる数まで。 */
        const val MAX_COLORS = 28

        /**
         * `'#RRGGBB'` の形で書かれた色を読む。[text] がその形でなければ、[path] を示して [IllegalArgumentException] を投げる。
         * 引用符が要るのは、囲まないと YAML が # をコメントの始まりとみなし、値が何も残らないため。
         */
        fun parseColor(text: Any?, path: String): Int {
            val digits = (text as? String)?.removePrefix("#")
            val rgb = digits?.takeIf { it.length == 6 }?.toIntOrNull(16)
            return requireNotNull(rgb) { "$path には、色を引用符で囲んで書いてください（例: '#6495ED'）" }
        }
    }
}

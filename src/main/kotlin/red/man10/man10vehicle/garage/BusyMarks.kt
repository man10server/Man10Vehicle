package red.man10.man10vehicle.garage

import java.util.UUID

/**
 * 処理中の印。ID は、車やプレイヤーのもの。同じ ID の処理が終わるまで、次の処理を始めさせない。サーバースレッドだけが触る。
 *
 * 印は手で外さない。[Mark.during] で包んだ処理がすべて終わると、ひとりでに外れる。途中で断って抜けても、例外が出ても残らない。
 */
internal class BusyMarks {

    private val marks = HashSet<UUID>()

    /** [id] に印を付ける。前の処理が終わっていなければ null を返す。 */
    fun begin(id: UUID): Mark? = if (marks.add(id)) Mark(id) else null

    /** [id] の処理が、まだ終わっていないかどうか。 */
    operator fun contains(id: UUID): Boolean = id in marks

    inner class Mark(private val id: UUID) {

        // 包んだ処理のうち、まだ終わっていないものの数。
        private var unfinished = 0

        /**
         * 後で結果を受け取る処理 [then] を包む。それが終わるまで、印を付けておく。
         * [then] の中で、次に待つ処理も包めば、印はそれが終わるまで残る。[then] で例外が出たら、すぐに外す。
         */
        fun <T> during(then: (T) -> Unit): (T) -> Unit {
            unfinished++
            return { result ->
                unfinished--
                try {
                    then(result)
                } catch (e: Exception) {
                    unfinished = 0
                    throw e
                } finally {
                    if (unfinished == 0) marks -= id
                }
            }
        }
    }
}

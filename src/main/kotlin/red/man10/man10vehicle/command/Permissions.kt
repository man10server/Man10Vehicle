package red.man10.man10vehicle.command

/** paper-plugin.yml で宣言している権限。鍵を持っていれば、その車を使うのに権限は要らない。 */
internal object Permissions {
    /** 車を買う。 */
    const val BUY = "man10vehicle.buy"

    /** `/vehicle admin` 以下のすべて。 */
    const val ADMIN = "man10vehicle.admin"
}

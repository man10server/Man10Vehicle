package red.man10.man10vehicle.command

/** paper-plugin.yml で宣言している権限。鍵で車を出して乗るのには、権限は要らない。 */
internal object Permissions {
    /** 車を買う。 */
    const val BUY = "man10vehicle.buy"

    /** 鍵を手に持って使うコマンド（`tune`・`status`・`park`）。 */
    const val USER = "man10vehicle.user"

    /** `/vehicle admin` 以下のすべて。持っている人は、展示できる台数の上限も受けない。 */
    const val ADMIN = "man10vehicle.admin"
}

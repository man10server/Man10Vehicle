package red.man10.man10vehicle.storage

import red.man10.man10vehicle.config.MysqlSettings
import java.util.logging.Logger

/** テスト用の MySQL。接続先は環境変数で渡す。書き方は build.gradle.kts の test にある。 */
object TestMysql {

    const val VARIABLE = "MAN10VEHICLE_TEST_MYSQL"

    val settings: MysqlSettings by lazy {
        val url = checkNotNull(System.getenv(VARIABLE)) { "$VARIABLE がありません" }
        val (user, password, host, port, database) = checkNotNull(Regex("(.+?):(.*)@(.+):(\\d+)/(.+)").matchEntire(url)) { "$VARIABLE を読めません" }.destructured
        MysqlSettings(enabled = true, host, port.toInt(), database, user, password)
    }

    /** つながったままの接続。テーブルは作ってある。 */
    val database: Database by lazy { Database(Logger.getLogger("TestMysql")).also { check(it.connect(settings)) { "MySQL につながりません" } } }

    /** 車をすべて消す。ほかの表の行も、一緒に消える。 */
    fun clear() = run("DELETE FROM vehicle")

    fun run(sql: String): Unit = database.withConnection { connection -> connection.createStatement().use { it.executeUpdate(sql) } }

    fun count(sql: String): Int = database.withConnection { connection ->
        connection.createStatement().use { statement ->
            statement.executeQuery(sql).use { rows ->
                rows.next()
                rows.getInt(1)
            }
        }
    }
}

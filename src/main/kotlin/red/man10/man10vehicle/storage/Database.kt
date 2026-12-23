package red.man10.man10vehicle.storage

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import red.man10.man10vehicle.config.MysqlSettings
import java.sql.Connection
import java.sql.SQLException
import java.util.logging.Level
import java.util.logging.Logger

/**
 * データベースの接続プール。プールがないこともある。データベースがなくてもプラグインは有効なままで、
 * データベースが必要な操作だけを断る。
 */
class Database(private val logger: Logger) {

    @Volatile
    private var pool: HikariDataSource? = null

    /** 接続プールを開き、テーブルを作る。データベースに接続できなければ、理由をログに出して false を返す。 */
    @Synchronized
    fun connect(target: MysqlSettings): Boolean {
        close()
        val opened = try {
            HikariDataSource(hikariConfig(target))
        } catch (e: Exception) {
            logger.log(Level.SEVERE, "データベースに接続できませんでした: ${target.jdbcUrl}", e)
            return false
        }
        try {
            opened.connection.use { connection ->
                connection.createStatement().use { statement ->
                    for (table in listOf(CREATE_VEHICLE_TABLE, CREATE_DRIVER_TABLE, CREATE_PARKED_TABLE)) statement.executeUpdate(table)
                }
            }
        } catch (e: SQLException) {
            logger.log(Level.SEVERE, "テーブルを作成できませんでした", e)
            opened.close()
            return false
        }
        pool = opened
        logger.info("データベースに接続しました: ${target.host}:${target.port}/${target.database}")
        return true
    }

    @Synchronized
    fun close() {
        pool?.close()
        pool = null
    }

    /** 接続プールがなければ [SQLException] を投げる。呼び出し側が、接続できない状態をほかのデータベースのエラーと同じように扱えるようにするため。 */
    fun <T> withConnection(block: (Connection) -> T): T {
        val source = pool ?: throw SQLException("データベースに接続していません")
        return source.connection.use(block)
    }

    /** [block] で行う変更を、すべて残すか、例外が出たときはすべて取り消す。 */
    fun <T> inTransaction(block: (Connection) -> T): T = withConnection { connection ->
        connection.autoCommit = false
        try {
            block(connection).also { connection.commit() }
        } catch (e: Exception) {
            connection.rollback()
            throw e
        }
        // 接続をプールに返すと、autoCommit はプールが元に戻す。
    }

    private fun hikariConfig(target: MysqlSettings) = HikariConfig().apply {
        jdbcUrl = target.jdbcUrl
        username = target.user
        password = target.password
        driverClassName = "com.mysql.cj.jdbc.Driver"
        maximumPoolSize = POOL_SIZE
        // 落ちているデータベースを待っているプレイヤーには、30 秒も待たせずに数秒で知らせる。
        connectionTimeout = CONNECTION_TIMEOUT_MILLIS
        poolName = "Man10Vehicle"
    }

    private companion object {
        const val POOL_SIZE = 4
        const val CONNECTION_TIMEOUT_MILLIS = 5_000L

        /**
         * number は 0〜9999 のナンバーで、1 人のプレイヤーが登録した車どうしを、プレイヤーが見分けるのに使う。
         * model は車の車種で、config.yml での名前。鍵が使えるのは、鍵のバージョンが key_version と一致する間だけ。
         * _level の列名は Upgrade.key から付ける。damage は、最後に修理してから車体が受けた衝突の回数。
         * colors と choices は車の見た目で、Appearance が変換した形で入れる。trunk はトランクの中身で、
         * サーバーがアイテムのリストをバイト列にまとめた形で入れる。何か入れるまでは null。
         * distance は、これまでに走った距離（ブロック）。out_on は車が出ているサーバーの ID で、出ていなければ null。
         * out_until を過ぎたら、out_on が残っていても、出ていないものとして扱う。
         */
        const val CREATE_VEHICLE_TABLE = """
            CREATE TABLE IF NOT EXISTS vehicle (
                id          CHAR(36)    PRIMARY KEY,
                number      SMALLINT    NOT NULL,
                name        VARCHAR(64) NOT NULL,
                model       VARCHAR(32) NOT NULL,
                key_version INT         NOT NULL DEFAULT 1,
                speed_level        TINYINT NOT NULL DEFAULT 0,
                acceleration_level TINYINT NOT NULL DEFAULT 0,
                handling_level     TINYINT NOT NULL DEFAULT 0,
                braking_level      TINYINT NOT NULL DEFAULT 0,
                toughness_level    TINYINT NOT NULL DEFAULT 0,
                key_glint_level    TINYINT NOT NULL DEFAULT 0,
                damage      INT         NOT NULL DEFAULT 0,
                colors      VARCHAR(255) NOT NULL DEFAULT '',
                choices     VARCHAR(255) NOT NULL DEFAULT '',
                trunk       MEDIUMBLOB  NULL,
                distance    DOUBLE      NOT NULL DEFAULT 0,
                out_on      CHAR(36)    NULL,
                out_until   DATETIME    NULL,
                registered_by CHAR(36)  NOT NULL,
                registered_at DATETIME  NOT NULL,
                UNIQUE KEY uq_registrant_number (registered_by, number)
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
        """

        /** 車ごとの、運転したことのある人。同じ人は何度運転しても 1 行。 */
        const val CREATE_DRIVER_TABLE = """
            CREATE TABLE IF NOT EXISTS vehicle_driver (
                vehicle_id CHAR(36) NOT NULL,
                driver     CHAR(36) NOT NULL,
                PRIMARY KEY (vehicle_id, driver)
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
        """

        /**
         * 展示している車と、その場所。展示をやめると行を消す。vehicle_id が主キーなので、1 台を 2 か所には置けない。
         * 車種や見た目は vehicle から引く。server は vehicle.out_on と同じ、サーバーの ID。
         */
        const val CREATE_PARKED_TABLE = """
            CREATE TABLE IF NOT EXISTS parked_vehicle (
                vehicle_id CHAR(36)     PRIMARY KEY,
                server     CHAR(36)     NOT NULL,
                world      VARCHAR(255) NOT NULL,
                x          DOUBLE       NOT NULL,
                y          DOUBLE       NOT NULL,
                z          DOUBLE       NOT NULL,
                yaw        FLOAT        NOT NULL,
                parked_by  CHAR(36)     NOT NULL,
                parked_at  DATETIME     NOT NULL,
                KEY idx_server (server),
                KEY idx_parked_by (parked_by)
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
        """
    }
}

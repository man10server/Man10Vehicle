package red.man10.man10vehicle.storage

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import red.man10.man10vehicle.config.MysqlSettings
import java.sql.Connection
import java.sql.Driver
import java.sql.SQLException
import java.util.Properties
import java.util.logging.Level
import java.util.logging.Logger

/**
 * データベースの接続プール。プールがないこともある。データベースがなくてもプラグインは有効なままで、
 * データベースが必要な操作だけを断る。
 */
class Database(private val logger: Logger) {

    @Volatile
    private var pool: HikariDataSource? = null

    // 直前に接続できなかった理由。つながるまで試し続ける間、同じ理由をログに出し続けないために覚えておく。
    private var lastFailure: String? = null

    val isConnected: Boolean get() = pool != null

    /**
     * 接続プールを開き、テーブルを作る。データベースに接続できなければ、理由をログに出して false を返す。
     * 続けて呼んで、同じ理由でまた接続できなかったときは、ログには出さない。
     */
    @Synchronized
    fun connect(target: MysqlSettings): Boolean {
        close()
        try {
            // 接続プールは、つながらないと自分でもログを出すので、つながると分かってから作る。
            prepare(target)
            pool = HikariDataSource(hikariConfig(target))
        } catch (e: Exception) {
            val reason = generateSequence<Throwable>(e) { it.cause }.last().toString()
            if (reason != lastFailure) logger.log(Level.SEVERE, "データベースに接続できませんでした: ${target.jdbcUrl}", e)
            lastFailure = reason
            return false
        }
        lastFailure = null
        logger.info("データベースに接続しました: ${target.host}:${target.port}/${target.database}")
        return true
    }

    /** [target] に 1 度だけつないで、テーブルを作る。 */
    private fun prepare(target: MysqlSettings) {
        val driver = Class.forName(DRIVER).getDeclaredConstructor().newInstance() as Driver
        val properties = Properties().apply {
            setProperty("user", target.user)
            setProperty("password", target.password)
            setProperty("connectTimeout", "$CONNECTION_TIMEOUT_MILLIS")
            // 起動を待たせるので、つながっても返事のないデータベースは、早めにあきらめる。
            setProperty("socketTimeout", "$CONNECTION_TIMEOUT_MILLIS")
        }
        driver.connect(target.jdbcUrl, properties).use { connection ->
            connection.createStatement().use { statement ->
                for (table in listOf(CREATE_VEHICLE_TABLE, CREATE_DRIVER_TABLE, CREATE_PARKING_TABLE, CREATE_PAYMENT_TABLE, CREATE_SPARE_KEY_TABLE)) statement.executeUpdate(table)
            }
        }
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
        driverClassName = DRIVER
        maximumPoolSize = POOL_SIZE
        // 落ちているデータベースを待っているプレイヤーには、30 秒も待たせずに数秒で知らせる。
        connectionTimeout = CONNECTION_TIMEOUT_MILLIS
        addDataSourceProperty("connectTimeout", "$CONNECTION_TIMEOUT_MILLIS")
        addDataSourceProperty("socketTimeout", "$SOCKET_TIMEOUT_MILLIS")
        poolName = "Man10Vehicle"
    }

    private companion object {
        const val POOL_SIZE = 4
        const val CONNECTION_TIMEOUT_MILLIS = 5_000L

        // 1 つの問い合わせの返事を待つ時間。通信が黙って切れたときに、いつまでも待たないためのもの。
        // どの問い合わせもふだんは一瞬で終わる。データベースが重いときの問い合わせまで切らないように、長めにする。
        const val SOCKET_TIMEOUT_MILLIS = 30_000L

        const val DRIVER = "com.mysql.cj.jdbc.Driver"

        // 列の説明は COMMENT に書く。データベースを直接見る人も、SHOW FULL COLUMNS FROM vehicle; で読める。
        // 「_by」で終わる列と driver_id はプレイヤーの UUID、server_id で終わる列はサーバーの ID（VehicleLocks.serverId）。

        /** 登録された車。1 行が 1 台。_level の列名は Upgrade.key から付ける。 */
        const val CREATE_VEHICLE_TABLE = """
            CREATE TABLE IF NOT EXISTS vehicle (
                id                 CHAR(36)     NOT NULL COMMENT '車の ID（UUID）。鍵のアイテムにも書かれている',
                number             SMALLINT     NOT NULL COMMENT 'ナンバー（0〜9999）。同じ登録者の車どうしでは重ならない',
                name               VARCHAR(64)  NOT NULL COMMENT '車の名前',
                model              VARCHAR(32)  NOT NULL COMMENT '車種。config.yml の models に書いた名前',
                registered_by      CHAR(36)     NOT NULL COMMENT '登録者。買った人か、管理者から渡された人',
                registered_at      DATETIME     NOT NULL COMMENT '登録日時',
                key_version        INT          NOT NULL DEFAULT 1 COMMENT '有効な鍵の番号。鍵を再発行すると 1 増え、前の鍵は使えなくなる',

                speed_level        TINYINT      NOT NULL DEFAULT 0 COMMENT '強化レベル: 最高速度',
                acceleration_level TINYINT      NOT NULL DEFAULT 0 COMMENT '強化レベル: 加速性能',
                handling_level     TINYINT      NOT NULL DEFAULT 0 COMMENT '強化レベル: まがりやすさ',
                braking_level      TINYINT      NOT NULL DEFAULT 0 COMMENT '強化レベル: 止まりやすさ',
                toughness_level    TINYINT      NOT NULL DEFAULT 0 COMMENT '強化レベル: 壊れにくさ',
                key_glint_level    TINYINT      NOT NULL DEFAULT 0 COMMENT '強化レベル: 鍵のエフェクト',

                colors             VARCHAR(255) NOT NULL DEFAULT '' COMMENT '塗装。RGB の 16 進数を、車種の colors の順にカンマで区切る。空は初期の色',
                choices            VARCHAR(512) NOT NULL DEFAULT '' COMMENT 'パーツ。選んだ選択肢の id を、車種の options の順にカンマで区切る。空は初期のパーツ',
                damage             INT          NOT NULL DEFAULT 0 COMMENT '最後に修理してから受けたダメージの回数。車種の durability に達すると走れない',
                distance           DOUBLE       NOT NULL DEFAULT 0 COMMENT '走行距離（ブロック = m）',

                lock_server_id     CHAR(36)     NULL COMMENT '車をいま出しているサーバーの ID。出ていなければ NULL',
                lock_expires_at    DATETIME     NULL COMMENT 'ロックの期限。過ぎていれば、lock_server_id が残っていても出ていないものとして扱う',

                PRIMARY KEY (id),
                UNIQUE KEY uq_registrant_number (registered_by, number)
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='登録された車'
        """

        /** 車を運転したことのある人。同じ人は何度運転しても 1 行なので、行数が「運転した人数」になる。 */
        const val CREATE_DRIVER_TABLE = """
            CREATE TABLE IF NOT EXISTS vehicle_driver (
                vehicle_id CHAR(36) NOT NULL COMMENT '車の ID',
                driver_id  CHAR(36) NOT NULL COMMENT '運転した人',
                PRIMARY KEY (vehicle_id, driver_id),
                CONSTRAINT fk_driver_vehicle FOREIGN KEY (vehicle_id) REFERENCES vehicle (id) ON DELETE CASCADE
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='車を運転したことのある人'
        """

        /** 展示中の車と、その場所。展示をやめると行を消す。vehicle_id が主キーなので、1 台を 2 か所には展示できない。 */
        const val CREATE_PARKING_TABLE = """
            CREATE TABLE IF NOT EXISTS vehicle_parking (
                vehicle_id CHAR(36)     NOT NULL COMMENT '車の ID',
                server_id  CHAR(36)     NOT NULL COMMENT '展示しているサーバーの ID',
                world      VARCHAR(255) NOT NULL COMMENT 'ワールドの名前',
                x          DOUBLE       NOT NULL COMMENT '車の底面の中心の X 座標',
                y          DOUBLE       NOT NULL COMMENT '車の底面の中心の Y 座標',
                z          DOUBLE       NOT NULL COMMENT '車の底面の中心の Z 座標',
                yaw        FLOAT        NOT NULL COMMENT '車の前が向いている方角',
                parked_by  CHAR(36)     NOT NULL COMMENT '展示した人。1 人が展示できる台数は、この列で数える',
                parked_at  DATETIME     NOT NULL COMMENT '展示した日時',
                PRIMARY KEY (vehicle_id),
                KEY idx_server_id (server_id),
                KEY idx_parked_by (parked_by),
                CONSTRAINT fk_parking_vehicle FOREIGN KEY (vehicle_id) REFERENCES vehicle (id) ON DELETE CASCADE
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='展示中の車'
        """

        /** 車への支払いの履歴。1 行が 1 回の支払い。kind は PaymentKind.key。無料のものと、納車券や管理者から受け取った車の代金は残らない。 */
        const val CREATE_PAYMENT_TABLE = """
            CREATE TABLE IF NOT EXISTS vehicle_payment (
                id         BIGINT      NOT NULL AUTO_INCREMENT COMMENT '支払いの番号',
                vehicle_id CHAR(36)    NOT NULL COMMENT '車の ID',
                kind       VARCHAR(16) NOT NULL COMMENT '種類。purchase: 購入、upgrade: 強化、downgrade: ダウングレード、repair: 修理、paint: 塗装、part: パーツ',
                money      DOUBLE      NOT NULL COMMENT '払ったお金',
                tickets    INT         NOT NULL COMMENT '払ったカーチケットの枚数',
                paid_by    CHAR(36)    NOT NULL COMMENT '払った人',
                paid_at    DATETIME    NOT NULL COMMENT '払った日時',
                PRIMARY KEY (id),
                KEY idx_vehicle_id (vehicle_id),
                CONSTRAINT fk_payment_vehicle FOREIGN KEY (vehicle_id) REFERENCES vehicle (id) ON DELETE CASCADE
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='車への支払いの履歴'
        """

        /** 合鍵。使えなくなったものも、番号を使い回さないために残す。 */
        const val CREATE_SPARE_KEY_TABLE = """
            CREATE TABLE IF NOT EXISTS vehicle_spare_key (
                id           CHAR(36)   NOT NULL COMMENT '合鍵の ID（UUID）。合鍵のアイテムにも書かれている',
                vehicle_id   CHAR(36)   NOT NULL COMMENT '車の ID',
                number       INT        NOT NULL COMMENT '合鍵の番号。車ごとに 1 から数える',
                key_version  INT        NOT NULL COMMENT '作ったときの vehicle.key_version。いまの番号と違えば使えない',
                enabled      TINYINT(1) NOT NULL DEFAULT 1 COMMENT 'マスターキーで無効にすると 0',
                created_by   CHAR(36)   NOT NULL COMMENT '作った人',
                created_at   DATETIME   NOT NULL COMMENT '作った日時',
                expires_at   DATETIME   NULL COMMENT '期限。過ぎると使えない。期限がなければ NULL',
                last_used_by CHAR(36)   NULL COMMENT '最後に車を出したか運転した人',
                last_used_at DATETIME   NULL COMMENT '最後に車を出したか運転した日時',
                PRIMARY KEY (id),
                UNIQUE KEY uq_vehicle_number (vehicle_id, number),
                CONSTRAINT fk_spare_key_vehicle FOREIGN KEY (vehicle_id) REFERENCES vehicle (id) ON DELETE CASCADE
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='車の合鍵'
        """
    }
}

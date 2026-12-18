package red.man10.man10vehicle.storage

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import red.man10.man10vehicle.config.MysqlSettings
import java.sql.Connection
import java.sql.SQLException
import java.util.logging.Level
import java.util.logging.Logger

/**
 * The connection pool. It may be absent: the plugin stays enabled without a database
 * and only refuses what needs one.
 */
class Database(private val logger: Logger) {

    @Volatile
    private var pool: HikariDataSource? = null

    /** Opens the pool and creates the tables. Returns false, after logging why, when the database is unreachable. */
    @Synchronized
    fun connect(target: MysqlSettings): Boolean {
        close()
        val opened = try {
            HikariDataSource(hikariConfig(target))
        } catch (e: Exception) {
            logger.log(Level.SEVERE, "could not connect to ${target.jdbcUrl}", e)
            return false
        }
        try {
            opened.connection.use { connection ->
                connection.createStatement().use { it.executeUpdate(CREATE_VEHICLE_TABLE) }
            }
        } catch (e: SQLException) {
            logger.log(Level.SEVERE, "could not create the tables", e)
            opened.close()
            return false
        }
        pool = opened
        logger.info("connected to ${target.host}:${target.port}/${target.database}")
        return true
    }

    @Synchronized
    fun close() {
        pool?.close()
        pool = null
    }

    /** Throws [SQLException] when there is no pool, so callers treat an outage like any other database error. */
    fun <T> withConnection(block: (Connection) -> T): T {
        val source = pool ?: throw SQLException("the database is not connected")
        return source.connection.use(block)
    }

    private fun hikariConfig(target: MysqlSettings) = HikariConfig().apply {
        jdbcUrl = target.jdbcUrl
        username = target.user
        password = target.password
        driverClassName = "com.mysql.cj.jdbc.Driver"
        maximumPoolSize = POOL_SIZE
        // A player waiting on a dead database should hear about it in seconds, not half a minute.
        connectionTimeout = CONNECTION_TIMEOUT_MILLIS
        poolName = "Man10Vehicle"
    }

    private companion object {
        const val POOL_SIZE = 4
        const val CONNECTION_TIMEOUT_MILLIS = 5_000L

        /**
         * number is 0 to 9999 and what players tell the vehicles one player registered apart by. model is
         * the vehicle's model by its name in config.yml. A key opens the vehicle only while its version matches.
         * The _level columns are named after Upgrade.key. damage counts the crashes the body has taken
         * since it was last repaired. colors and choices are how the vehicle has been made to look,
         * as Appearance encodes them. trunk is what the vehicle carries, as the server packs a list of items
         * into bytes, and null until something is put in it.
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
                nitro_level        TINYINT NOT NULL DEFAULT 0,
                toughness_level    TINYINT NOT NULL DEFAULT 0,
                key_glint_level    TINYINT NOT NULL DEFAULT 0,
                damage      INT         NOT NULL DEFAULT 0,
                colors      VARCHAR(255) NOT NULL DEFAULT '',
                choices     VARCHAR(255) NOT NULL DEFAULT '',
                trunk       MEDIUMBLOB  NULL,
                registered_by CHAR(36)  NOT NULL,
                registered_at DATETIME  NOT NULL,
                UNIQUE KEY uq_registrant_number (registered_by, number)
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
        """
    }
}

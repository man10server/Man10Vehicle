package red.man10.man10vehicle.storage

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import red.man10.man10vehicle.config.MysqlSettings
import java.net.ServerSocket
import java.sql.SQLException
import java.util.UUID
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger

class DatabaseTest {

    private val logged = ArrayList<LogRecord>()
    private val logger = Logger.getAnonymousLogger().apply {
        useParentHandlers = false
        addHandler(object : Handler() {
            override fun publish(record: LogRecord) = Unit.also { logged += record }
            override fun flush() = Unit
            override fun close() = Unit
        })
    }
    private val database = Database(logger)

    // だれも待ち受けていないポート。
    private val nobody = MysqlSettings(enabled = true, "127.0.0.1", ServerSocket(0).use { it.localPort }, "man10_vehicle", "root", "")

    @AfterEach
    fun close() = database.close()

    @Test
    fun `つながらない間、何度試しても、同じ理由は 1 度しかログに出さない`() {
        repeat(3) { assertFalse(database.connect(nobody)) }
        assertEquals(1, logged.count { it.level == Level.SEVERE })
        assertFalse(database.isConnected)
        assertThrows(SQLException::class.java) { database.withConnection { } }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = TestMysql.VARIABLE, matches = ".+")
    fun `つながらなかった後でも、つなぎ直せば使える`() {
        val repository = MysqlVehicleRepository(database)
        assertFalse(database.connect(nobody))
        assertThrows(SQLException::class.java) { repository.find(UUID.randomUUID()) }

        assertTrue(database.connect(TestMysql.settings))
        assertEquals(null, repository.find(UUID.randomUUID()))
        assertEquals(1, logged.count { it.level == Level.INFO })
    }
}

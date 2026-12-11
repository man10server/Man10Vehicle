package red.man10.man10vehicle.storage

import red.man10.man10vehicle.body.BodyType
import red.man10.man10vehicle.upgrade.Tuning
import red.man10.man10vehicle.upgrade.Upgrade
import java.sql.Connection
import java.sql.ResultSet
import java.sql.SQLException
import java.sql.SQLIntegrityConstraintViolationException
import java.time.LocalDateTime
import java.util.UUID

/** A registered vehicle. [design] is its body as BodyDesign.toBytes makes it. */
class VehicleRecord(
    val id: UUID,
    /** What players know the vehicle by, next to its creator: 0 to 9999, and no two vehicles of one creator share it. */
    val number: Int,
    val name: String,
    val type: BodyType,
    val design: ByteArray,
    /** Keys issued for the vehicle carry this count, and only those that still match it work. */
    val keyVersion: Int,
    val createdBy: UUID,
    val tuning: Tuning,
    /** How many damaging crashes the body has taken since it was last repaired. */
    val damage: Int,
) {
    /** [number] the way players see it, always four digits. */
    val plate: String get() = formatPlate(number)
}

/** A registered vehicle without its design, for listing. */
class VehicleSummary(val number: Int, val name: String, val type: BodyType, val keyVersion: Int) {
    val plate: String get() = formatPlate(number)
}

private fun formatPlate(number: Int): String = number.toString().padStart(4, '0')

/** The vehicle table. Every call blocks on the database, so none of them belongs on the server thread. */
class VehicleRepository(private val db: Database) {

    /**
     * Stores a new vehicle and returns it with the number it was given, picked at random
     * from those [createdBy] has no vehicle with yet. Throws [SQLException] when they have none left.
     */
    fun insert(
        id: UUID,
        name: String,
        type: BodyType,
        design: ByteArray,
        createdBy: UUID,
        createdAt: LocalDateTime,
    ): VehicleRecord = db.withConnection { connection ->
        repeat(INSERT_ATTEMPTS) {
            val taken = numbersOf(connection, createdBy)
            val free = (0 until NUMBERS).filter { it !in taken }
            if (free.isEmpty()) throw SQLException("$createdBy has a vehicle with every number already")
            val record = VehicleRecord(id, free.random(), name, type, design, FIRST_KEY_VERSION, createdBy, Tuning.STOCK, damage = 0)
            try {
                connection.prepareStatement(INSERT).use { statement ->
                    statement.setString(1, record.id.toString())
                    statement.setInt(2, record.number)
                    statement.setString(3, record.name)
                    statement.setString(4, record.type.name)
                    statement.setBytes(5, record.design)
                    statement.setInt(6, record.keyVersion)
                    statement.setString(7, record.createdBy.toString())
                    statement.setObject(8, createdAt)
                    statement.executeUpdate()
                }
                return@withConnection record
            } catch (e: SQLIntegrityConstraintViolationException) {
                // The same creator registered another vehicle elsewhere in between and got this number; pick again.
            }
        }
        throw SQLException("could not find a free number for $createdBy")
    }

    fun find(id: UUID): VehicleRecord? = db.withConnection { connection ->
        connection.prepareStatement("$SELECT_RECORD WHERE id = ?").use { statement ->
            statement.setString(1, id.toString())
            statement.executeQuery().use { rows -> if (rows.next()) rows.toRecord() else null }
        }
    }

    /** The vehicles [creator] registered, oldest first, without their designs. */
    fun listByCreator(creator: UUID): List<VehicleSummary> = db.withConnection { connection ->
        connection.prepareStatement(SELECT_BY_CREATOR).use { statement ->
            statement.setString(1, creator.toString())
            statement.executeQuery().use { rows ->
                buildList {
                    while (rows.next()) {
                        add(
                            VehicleSummary(
                                number = rows.getInt("number"),
                                name = rows.getString("name"),
                                type = BodyType.valueOf(rows.getString("body_type")),
                                keyVersion = rows.getInt("key_version"),
                            ),
                        )
                    }
                }
            }
        }
    }

    /**
     * Makes every key issued so far for the vehicle [creator] registered under [number] stop working, and returns
     * the vehicle as it is now, for a new key to be made from. Null when there is no such vehicle.
     */
    fun reissueKey(creator: UUID, number: Int): VehicleRecord? = db.withConnection { connection ->
        val updated = connection.prepareStatement(BUMP_KEY_VERSION).use { statement ->
            statement.setString(1, creator.toString())
            statement.setInt(2, number)
            statement.executeUpdate()
        }
        if (updated == 0) return@withConnection null
        connection.prepareStatement("$SELECT_RECORD WHERE created_by = ? AND number = ?").use { statement ->
            statement.setString(1, creator.toString())
            statement.setInt(2, number)
            statement.executeQuery().use { rows -> if (rows.next()) rows.toRecord() else null }
        }
    }

    /**
     * Raises [upgrade] of vehicle [id] from level [from] to the next. False when the vehicle is not
     * at that level any more, as when the same upgrade was bought twice at once.
     */
    fun raise(id: UUID, upgrade: Upgrade, from: Int): Boolean = db.withConnection { connection ->
        val column = levelColumn(upgrade)
        connection.prepareStatement("UPDATE vehicle SET $column = ? WHERE id = ? AND $column = ?").use { statement ->
            statement.setInt(1, from + 1)
            statement.setString(2, id.toString())
            statement.setInt(3, from)
            statement.executeUpdate() == 1
        }
    }

    fun setDamage(id: UUID, damage: Int) = db.withConnection { connection ->
        connection.prepareStatement("UPDATE vehicle SET damage = ? WHERE id = ?").use { statement ->
            statement.setInt(1, damage)
            statement.setString(2, id.toString())
            statement.executeUpdate()
        }
    }

    private fun numbersOf(connection: Connection, creator: UUID): Set<Int> =
        connection.prepareStatement("SELECT number FROM vehicle WHERE created_by = ?").use { statement ->
            statement.setString(1, creator.toString())
            statement.executeQuery().use { rows ->
                buildSet {
                    while (rows.next()) add(rows.getInt(1))
                }
            }
        }

    private fun ResultSet.toRecord() = VehicleRecord(
        id = UUID.fromString(getString("id")),
        number = getInt("number"),
        name = getString("name"),
        type = BodyType.valueOf(getString("body_type")),
        design = getBytes("design"),
        keyVersion = getInt("key_version"),
        createdBy = UUID.fromString(getString("created_by")),
        tuning = Tuning(Upgrade.entries.associateWith { getInt(levelColumn(it)) }),
        damage = getInt("damage"),
    )

    private fun levelColumn(upgrade: Upgrade): String = "${upgrade.key}_level"

    companion object {
        /** Vehicle numbers run from 0 to one less than this. */
        const val NUMBERS = 10_000

        private const val FIRST_KEY_VERSION = 1
        private const val INSERT_ATTEMPTS = 5

        private const val INSERT = """
            INSERT INTO vehicle (id, number, name, body_type, design, key_version, created_by, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
        """

        private const val SELECT_RECORD = "SELECT * FROM vehicle"

        private const val BUMP_KEY_VERSION = "UPDATE vehicle SET key_version = key_version + 1 WHERE created_by = ? AND number = ?"

        private const val SELECT_BY_CREATOR =
            "SELECT number, name, body_type, key_version FROM vehicle WHERE created_by = ? ORDER BY created_at"
    }
}

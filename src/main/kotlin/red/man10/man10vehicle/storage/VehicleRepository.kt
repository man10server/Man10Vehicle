package red.man10.man10vehicle.storage

import red.man10.man10vehicle.model.Appearance
import red.man10.man10vehicle.upgrade.Tuning
import red.man10.man10vehicle.upgrade.Upgrade
import java.sql.Connection
import java.sql.ResultSet
import java.sql.SQLException
import java.sql.SQLIntegrityConstraintViolationException
import java.time.LocalDateTime
import java.util.UUID

/** A registered vehicle. */
class VehicleRecord(
    val id: UUID,
    /** What players know the vehicle by, next to who registered it: 0 to 9999, and no two vehicles of one player share it. */
    val number: Int,
    val name: String,
    /** The vehicle's model, by its name in config.yml. */
    val model: String,
    /** Keys issued for the vehicle carry this count, and only those that still match it work. */
    val keyVersion: Int,
    /** The player the vehicle was registered for, when it was bought or handed out. */
    val registeredBy: UUID,
    val tuning: Tuning,
    /** How many damaging crashes the body has taken since it was last repaired. */
    val damage: Int,
    val appearance: Appearance,
) {
    /** [number] the way players see it, always four digits. */
    val plate: String get() = formatPlate(number)
}

/** What a list of registered vehicles says of each. */
class VehicleSummary(val number: Int, val name: String, val model: String, val keyVersion: Int) {
    val plate: String get() = formatPlate(number)
}

private fun formatPlate(number: Int): String = number.toString().padStart(4, '0')

/** The vehicle table. Every call blocks on the database, so none of them belongs on the server thread. */
class VehicleRepository(private val db: Database) {

    /**
     * Stores a new vehicle of [model] and returns it with the number it was given, picked at random
     * from those [registeredBy] has no vehicle with yet. Throws [SQLException] when they have none left.
     */
    fun insert(id: UUID, name: String, model: String, registeredBy: UUID, registeredAt: LocalDateTime): VehicleRecord =
        db.withConnection { connection ->
            repeat(INSERT_ATTEMPTS) {
                val taken = numbersOf(connection, registeredBy)
                val free = (0 until NUMBERS).filter { it !in taken }
                if (free.isEmpty()) throw SQLException("$registeredBy has a vehicle with every number already")
                val record = VehicleRecord(
                    id, free.random(), name, model, FIRST_KEY_VERSION, registeredBy, Tuning.STOCK, damage = 0, Appearance.STOCK,
                )
                try {
                    connection.prepareStatement(INSERT).use { statement ->
                        statement.setString(1, record.id.toString())
                        statement.setInt(2, record.number)
                        statement.setString(3, record.name)
                        statement.setString(4, record.model)
                        statement.setInt(5, record.keyVersion)
                        statement.setString(6, record.registeredBy.toString())
                        statement.setObject(7, registeredAt)
                        statement.executeUpdate()
                    }
                    return@withConnection record
                } catch (e: SQLIntegrityConstraintViolationException) {
                    // The same player had another vehicle registered elsewhere in between, with this number; pick again.
                }
            }
            throw SQLException("could not find a free number for $registeredBy")
        }

    fun find(id: UUID): VehicleRecord? = db.withConnection { connection ->
        connection.prepareStatement("$SELECT_RECORD WHERE id = ?").use { statement ->
            statement.setString(1, id.toString())
            statement.executeQuery().use { rows -> if (rows.next()) rows.toRecord() else null }
        }
    }

    /** The vehicles registered for [registrant], oldest first. */
    fun listByRegistrant(registrant: UUID): List<VehicleSummary> = db.withConnection { connection ->
        connection.prepareStatement(SELECT_BY_REGISTRANT).use { statement ->
            statement.setString(1, registrant.toString())
            statement.executeQuery().use { rows ->
                buildList {
                    while (rows.next()) {
                        add(
                            VehicleSummary(
                                number = rows.getInt("number"),
                                name = rows.getString("name"),
                                model = rows.getString("model"),
                                keyVersion = rows.getInt("key_version"),
                            ),
                        )
                    }
                }
            }
        }
    }

    /**
     * Makes every key issued so far for the vehicle registered for [registrant] under [number] stop working, and
     * returns the vehicle as it is now, for a new key to be made from. Null when there is no such vehicle.
     */
    fun reissueKey(registrant: UUID, number: Int): VehicleRecord? = db.withConnection { connection ->
        val updated = connection.prepareStatement(BUMP_KEY_VERSION).use { statement ->
            statement.setString(1, registrant.toString())
            statement.setInt(2, number)
            statement.executeUpdate()
        }
        if (updated == 0) return@withConnection null
        connection.prepareStatement("$SELECT_RECORD WHERE registered_by = ? AND number = ?").use { statement ->
            statement.setString(1, registrant.toString())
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

    fun setAppearance(id: UUID, appearance: Appearance) = db.withConnection { connection ->
        connection.prepareStatement("UPDATE vehicle SET colors = ?, choices = ? WHERE id = ?").use { statement ->
            statement.setString(1, appearance.encodedColors)
            statement.setString(2, appearance.encodedChoices)
            statement.setString(3, id.toString())
            statement.executeUpdate()
        }
    }

    /** What is in the trunk of vehicle [id], as [setTrunk] was given it. Null when nothing was ever put in it. */
    fun trunk(id: UUID): ByteArray? = db.withConnection { connection ->
        connection.prepareStatement("SELECT trunk FROM vehicle WHERE id = ?").use { statement ->
            statement.setString(1, id.toString())
            statement.executeQuery().use { rows -> if (rows.next()) rows.getBytes(1) else null }
        }
    }

    fun setTrunk(id: UUID, packed: ByteArray) = db.withConnection { connection ->
        connection.prepareStatement("UPDATE vehicle SET trunk = ? WHERE id = ?").use { statement ->
            statement.setBytes(1, packed)
            statement.setString(2, id.toString())
            statement.executeUpdate()
        }
    }

    private fun numbersOf(connection: Connection, registrant: UUID): Set<Int> =
        connection.prepareStatement("SELECT number FROM vehicle WHERE registered_by = ?").use { statement ->
            statement.setString(1, registrant.toString())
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
        model = getString("model"),
        keyVersion = getInt("key_version"),
        registeredBy = UUID.fromString(getString("registered_by")),
        tuning = Tuning(Upgrade.entries.associateWith { getInt(levelColumn(it)) }),
        damage = getInt("damage"),
        appearance = Appearance.decode(getString("colors"), getString("choices")),
    )

    private fun levelColumn(upgrade: Upgrade): String = "${upgrade.key}_level"

    companion object {
        /** Vehicle numbers run from 0 to one less than this. */
        const val NUMBERS = 10_000

        private const val FIRST_KEY_VERSION = 1
        private const val INSERT_ATTEMPTS = 5

        private const val INSERT = """
            INSERT INTO vehicle (id, number, name, model, key_version, registered_by, registered_at)
            VALUES (?, ?, ?, ?, ?, ?, ?)
        """

        // Everything but the trunk, which is large and only wanted when it is opened.
        private val SELECT_RECORD =
            "SELECT id, number, name, model, key_version, registered_by, damage, colors, choices, " +
                Upgrade.entries.joinToString { "${it.key}_level" } + " FROM vehicle"

        private const val BUMP_KEY_VERSION = "UPDATE vehicle SET key_version = key_version + 1 WHERE registered_by = ? AND number = ?"

        private const val SELECT_BY_REGISTRANT =
            "SELECT number, name, model, key_version FROM vehicle WHERE registered_by = ? ORDER BY registered_at"
    }
}

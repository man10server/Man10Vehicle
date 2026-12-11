package red.man10.man10vehicle.storage

import red.man10.man10vehicle.body.BodyType
import java.time.LocalDateTime
import java.util.UUID

/** A registered vehicle. [design] is its body as BodyDesign.toBytes makes it. */
class VehicleRecord(
    val id: UUID,
    val name: String,
    val type: BodyType,
    val design: ByteArray,
    /** Keys issued for the vehicle carry this number, and only those that still match it work. */
    val keyVersion: Int,
    val createdBy: UUID,
)

/** The vehicle table. Every call blocks on the database, so none of them belongs on the server thread. */
class VehicleRepository(private val db: Database) {

    fun insert(record: VehicleRecord, createdAt: LocalDateTime) = db.withConnection { connection ->
        connection.prepareStatement(INSERT).use { statement ->
            statement.setString(1, record.id.toString())
            statement.setString(2, record.name)
            statement.setString(3, record.type.name)
            statement.setBytes(4, record.design)
            statement.setInt(5, record.keyVersion)
            statement.setString(6, record.createdBy.toString())
            statement.setObject(7, createdAt)
            statement.executeUpdate()
        }
    }

    fun find(id: UUID): VehicleRecord? = db.withConnection { connection ->
        connection.prepareStatement(SELECT_BY_ID).use { statement ->
            statement.setString(1, id.toString())
            statement.executeQuery().use { rows ->
                if (!rows.next()) return@use null
                VehicleRecord(
                    id = id,
                    name = rows.getString("name"),
                    type = BodyType.valueOf(rows.getString("body_type")),
                    design = rows.getBytes("design"),
                    keyVersion = rows.getInt("key_version"),
                    createdBy = UUID.fromString(rows.getString("created_by")),
                )
            }
        }
    }

    private companion object {
        const val INSERT = """
            INSERT INTO vehicle (id, name, body_type, design, key_version, created_by, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?)
        """

        const val SELECT_BY_ID = "SELECT name, body_type, design, key_version, created_by FROM vehicle WHERE id = ?"
    }
}

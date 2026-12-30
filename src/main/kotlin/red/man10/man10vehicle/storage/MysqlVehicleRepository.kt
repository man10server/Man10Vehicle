package red.man10.man10vehicle.storage

import red.man10.man10vehicle.model.Appearance
import red.man10.man10vehicle.payment.Cost
import red.man10.man10vehicle.payment.Payment
import red.man10.man10vehicle.upgrade.Tuning
import red.man10.man10vehicle.upgrade.Upgrade
import java.sql.Connection
import java.sql.ResultSet
import java.sql.SQLException
import java.sql.SQLIntegrityConstraintViolationException
import java.time.LocalDateTime
import java.util.UUID

/** MySQL の vehicle テーブルに車を保存する。データベースに届かなかったときは [SQLException] を投げる。 */
class MysqlVehicleRepository(private val db: Database) : VehicleRepository {

    override fun insert(
        id: UUID,
        name: String,
        model: String,
        registeredBy: UUID,
        registeredAt: LocalDateTime,
        payment: Payment?,
    ): VehicleRecord {
        repeat(INSERT_ATTEMPTS) {
            try {
                // 選び直すときに、ほかの場所で登録されたばかりのナンバーも見えるように、トランザクションは 1 回ごとに始め直す。
                return db.inTransaction { connection ->
                    val taken = numbersOf(connection, registeredBy)
                    val free = (0 until VehicleRepository.NUMBERS).filter { it !in taken }
                    if (free.isEmpty()) throw SQLException("$registeredBy の車がすべてのナンバーを使い切っています")
                    val record = VehicleRecord(
                        id, free.random(), name, model, VehicleRepository.FIRST_KEY_VERSION, registeredBy, Tuning.STOCK, damage = 0, Appearance.STOCK,
                        History(registeredAt, distance = 0.0, drivers = 0, spent = payment?.cost ?: Cost.FREE),
                    )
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
                    if (payment != null) logPayment(connection, id, payment)
                    record
                }
            } catch (e: SQLIntegrityConstraintViolationException) {
                // その間に、同じプレイヤーの別の車がほかの場所でこのナンバーで登録された。選び直す。
            }
        }
        throw SQLException("$registeredBy の車に空きナンバーを割り当てられませんでした")
    }

    override fun find(id: UUID): VehicleRecord? = db.withConnection { find(it, id) }

    private fun find(connection: Connection, id: UUID): VehicleRecord? =
        connection.prepareStatement("$SELECT_RECORD WHERE id = ?").use { statement ->
            statement.setString(1, id.toString())
            statement.executeQuery().use { rows -> if (rows.next()) rows.toRecord() else null }
        }

    override fun listByRegistrant(registrant: UUID): List<VehicleSummary> = db.withConnection { connection ->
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

    override fun reissueKey(registrant: UUID, number: Int): VehicleRecord? = db.withConnection { connection ->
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

    override fun raise(id: UUID, upgrade: Upgrade, from: Int, payment: Payment): Boolean =
        moveLevel(id, upgrade, from, from + 1, payment)

    override fun lower(id: UUID, upgrade: Upgrade, from: Int, payment: Payment): Boolean =
        moveLevel(id, upgrade, from, from - 1, payment)

    /** 車 [id] の [upgrade] を、レベル [from] から [to] にする。車がもう [from] でなければ false を返す。 */
    private fun moveLevel(id: UUID, upgrade: Upgrade, from: Int, to: Int, payment: Payment): Boolean = db.inTransaction { connection ->
        val column = levelColumn(upgrade)
        val moved = connection.prepareStatement("UPDATE vehicle SET $column = ? WHERE id = ? AND $column = ?").use { statement ->
            statement.setInt(1, to)
            statement.setString(2, id.toString())
            statement.setInt(3, from)
            statement.executeUpdate() == 1
        }
        if (moved) logPayment(connection, id, payment)
        moved
    }

    override fun addDamage(id: UUID, amount: Int): Unit = db.withConnection { connection ->
        connection.prepareStatement("UPDATE vehicle SET damage = damage + ? WHERE id = ?").use { statement ->
            statement.setInt(1, amount)
            statement.setString(2, id.toString())
            statement.executeUpdate()
        }
    }

    override fun wreck(id: UUID, durability: Int): Unit = db.withConnection { connection ->
        connection.prepareStatement("UPDATE vehicle SET damage = GREATEST(damage, ?) WHERE id = ?").use { statement ->
            statement.setInt(1, durability)
            statement.setString(2, id.toString())
            statement.executeUpdate()
        }
    }

    override fun repair(id: UUID, payment: Payment): Unit = db.inTransaction { connection ->
        connection.prepareStatement("UPDATE vehicle SET damage = 0 WHERE id = ?").use { statement ->
            statement.setString(1, id.toString())
            statement.executeUpdate()
        }
        logPayment(connection, id, payment)
    }

    override fun setAppearance(id: UUID, appearance: Appearance, payment: Payment): Unit = db.inTransaction { connection ->
        connection.prepareStatement("UPDATE vehicle SET colors = ?, choices = ? WHERE id = ?").use { statement ->
            statement.setString(1, appearance.encodedColors)
            statement.setString(2, appearance.encodedChoices)
            statement.setString(3, id.toString())
            statement.executeUpdate()
        }
        logPayment(connection, id, payment)
    }

    /** 車 [id] への [payment] を、[connection] のトランザクションの中で記録する。 */
    private fun logPayment(connection: Connection, id: UUID, payment: Payment) {
        if (payment.cost.isFree) return
        connection.prepareStatement(INSERT_PAYMENT).use { statement ->
            statement.setString(1, id.toString())
            statement.setString(2, payment.kind.key)
            statement.setDouble(3, payment.cost.money)
            statement.setInt(4, payment.cost.tickets)
            statement.setString(5, payment.paidBy.toString())
            statement.setObject(6, payment.paidAt)
            statement.executeUpdate()
        }
    }

    // 距離と運転した人は、両方とも残すか、どちらも残さない。片方だけ残ると、失敗した分を保存し直したときに距離が二重に足される。
    override fun logDrive(id: UUID, distance: Double, drivers: Set<UUID>): Unit = db.inTransaction { connection ->
        connection.prepareStatement("UPDATE vehicle SET distance = distance + ? WHERE id = ?").use { statement ->
            statement.setDouble(1, distance)
            statement.setString(2, id.toString())
            statement.executeUpdate()
        }
        connection.prepareStatement("INSERT IGNORE INTO vehicle_driver (vehicle_id, driver_id) VALUES (?, ?)").use { statement ->
            for (driver in drivers) {
                statement.setString(1, id.toString())
                statement.setString(2, driver.toString())
                statement.executeUpdate()
            }
        }
    }

    override fun lock(id: UUID, server: UUID, unpark: Boolean): VehicleRecord? = db.inTransaction { connection ->
        if (unpark) unpark(connection, id)
        val locked = connection.prepareStatement(LOCK).use { statement ->
            statement.setString(1, server.toString())
            statement.setString(2, id.toString())
            statement.setString(3, server.toString())
            statement.executeUpdate()
        }
        if (locked == 0) null else find(connection, id)
    }

    override fun extendLocks(ids: Set<UUID>, server: UUID): Map<UUID, Int> = db.withConnection { connection ->
        val kept = connection.prepareStatement("UPDATE vehicle SET lock_expires_at = $LOCK_EXPIRES_AT WHERE id = ? AND lock_server_id = ?").use { statement ->
            ids.filter { id ->
                statement.setString(1, id.toString())
                statement.setString(2, server.toString())
                statement.executeUpdate() == 1
            }
        }
        connection.prepareStatement("SELECT key_version FROM vehicle WHERE id = ?").use { statement ->
            kept.associateWith { id ->
                statement.setString(1, id.toString())
                statement.executeQuery().use { rows ->
                    rows.next()
                    rows.getInt(1)
                }
            }
        }
    }

    override fun unlock(id: UUID, server: UUID): Unit = db.withConnection { connection ->
        connection.prepareStatement("UPDATE vehicle SET lock_server_id = NULL, lock_expires_at = NULL WHERE id = ? AND lock_server_id = ?").use { statement ->
            statement.setString(1, id.toString())
            statement.setString(2, server.toString())
            statement.executeUpdate()
        }
    }

    override fun park(id: UUID, spot: ParkingSpot, limit: Int?): ParkResult = db.inTransaction { connection ->
        if (limit != null) {
            val count = connection.prepareStatement("SELECT COUNT(*) FROM vehicle_parking WHERE parked_by = ?").use { statement ->
                statement.setString(1, spot.parkedBy.toString())
                statement.executeQuery().use { rows ->
                    rows.next()
                    rows.getInt(1)
                }
            }
            if (count >= limit) return@inTransaction ParkResult.LIMIT
        }
        val parked = connection.prepareStatement(PARK).use { statement ->
            statement.setString(1, spot.serverId.toString())
            statement.setString(2, spot.world)
            statement.setDouble(3, spot.x)
            statement.setDouble(4, spot.y)
            statement.setDouble(5, spot.z)
            statement.setFloat(6, spot.yaw)
            statement.setString(7, spot.parkedBy.toString())
            statement.setObject(8, spot.parkedAt)
            statement.setString(9, id.toString())
            statement.setString(10, spot.serverId.toString())
            statement.executeUpdate()
        }
        if (parked == 0) ParkResult.NOT_ACTIVE else ParkResult.PARKED
    }

    override fun unpark(id: UUID): Boolean = db.withConnection { unpark(it, id) }

    private fun unpark(connection: Connection, id: UUID): Boolean =
        connection.prepareStatement("DELETE FROM vehicle_parking WHERE vehicle_id = ?").use { statement ->
            statement.setString(1, id.toString())
            statement.executeUpdate() == 1
        }

    override fun listParked(server: UUID): List<VehicleRecord> = db.withConnection { connection ->
        connection.prepareStatement("$SELECT_RECORD WHERE server_id = ?").use { statement ->
            statement.setString(1, server.toString())
            statement.executeQuery().use { rows ->
                buildList {
                    while (rows.next()) add(rows.toRecord())
                }
            }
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
        history = History(
            getObject("registered_at", LocalDateTime::class.java),
            getDouble("distance"),
            getInt("drivers"),
            Cost(getDouble("spent_money"), getInt("spent_tickets")),
        ),
        parkingSpot = getString("server_id")?.let { serverId ->
            ParkingSpot(
                UUID.fromString(serverId),
                getString("world"),
                getDouble("x"),
                getDouble("y"),
                getDouble("z"),
                getFloat("yaw"),
                UUID.fromString(getString("parked_by")),
                getObject("parked_at", LocalDateTime::class.java),
            )
        },
    )

    private fun levelColumn(upgrade: Upgrade): String = "${upgrade.key}_level"

    private companion object {
        const val INSERT_ATTEMPTS = 5

        const val INSERT = """
            INSERT INTO vehicle (id, number, name, model, key_version, registered_by, registered_at)
            VALUES (?, ?, ?, ?, ?, ?, ?)
        """

        const val INSERT_PAYMENT = """
            INSERT INTO vehicle_payment (vehicle_id, kind, money, tickets, paid_by, paid_at)
            VALUES (?, ?, ?, ?, ?, ?)
        """

        // すべての列と、展示中ならその場所。
        val SELECT_RECORD =
            "SELECT id, number, name, model, key_version, registered_by, registered_at, damage, colors, choices, distance, " +
                "(SELECT COUNT(*) FROM vehicle_driver WHERE vehicle_id = vehicle.id) AS drivers, " +
                "(SELECT COALESCE(SUM(money), 0) FROM vehicle_payment WHERE vehicle_id = vehicle.id) AS spent_money, " +
                "(SELECT COALESCE(SUM(tickets), 0) FROM vehicle_payment WHERE vehicle_id = vehicle.id) AS spent_tickets, " +
                "server_id, world, x, y, z, yaw, parked_by, parked_at, " +
                Upgrade.entries.joinToString { "${it.key}_level" } +
                " FROM vehicle LEFT JOIN vehicle_parking ON vehicle_parking.vehicle_id = vehicle.id"

        // 期限はデータベースの時計で決める。サーバーどうしの時計がずれていても影響しない。
        const val LOCK_EXPIRES_AT = "NOW() + INTERVAL ${VehicleRepository.LOCK_MINUTES} MINUTE"
        const val LOCK =
            "UPDATE vehicle SET lock_server_id = ?, lock_expires_at = $LOCK_EXPIRES_AT " +
                "WHERE id = ? AND (lock_server_id IS NULL OR lock_server_id = ? OR lock_expires_at < NOW()) " +
                "AND NOT EXISTS (SELECT 1 FROM vehicle_parking WHERE vehicle_id = vehicle.id)"

        // vehicle の行を読みながら入れるので、同じ車をロックする処理（LOCK）とは、どちらかが終わるまで重ならない。
        const val PARK = """
            INSERT INTO vehicle_parking (vehicle_id, server_id, world, x, y, z, yaw, parked_by, parked_at)
            SELECT id, ?, ?, ?, ?, ?, ?, ?, ? FROM vehicle WHERE id = ? AND lock_server_id = ?
        """

        const val BUMP_KEY_VERSION = "UPDATE vehicle SET key_version = key_version + 1 WHERE registered_by = ? AND number = ?"

        const val SELECT_BY_REGISTRANT =
            "SELECT number, name, model, key_version FROM vehicle WHERE registered_by = ? ORDER BY registered_at"
    }
}

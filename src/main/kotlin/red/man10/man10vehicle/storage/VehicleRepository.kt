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

/** 登録された車。 */
class VehicleRecord(
    val id: UUID,
    /** 登録者と組み合わせて、プレイヤーが車を見分けるためのナンバー。0〜9999 で、同じプレイヤーの車どうしでは重ならない。 */
    val number: Int,
    val name: String,
    /** 車の車種。config.yml での名前で持つ。 */
    val model: String,
    /** 車に発行した鍵はこの数を持ち、今もこの数と一致する鍵だけが使える。 */
    val keyVersion: Int,
    /** 車の登録者。車が買われたとき、または渡されたときに、その人の車として登録される。 */
    val registeredBy: UUID,
    val tuning: Tuning,
    /** 最後に修理してから、車体がダメージを受けた衝突の回数。 */
    val damage: Int,
    val appearance: Appearance,
) {
    /** プレイヤーに見せる形の [number]。常に 4 桁。 */
    val plate: String get() = formatPlate(number)
}

/** 登録された車の一覧で、1 台ごとに表示する内容。 */
class VehicleSummary(val number: Int, val name: String, val model: String, val keyVersion: Int) {
    val plate: String get() = formatPlate(number)
}

private fun formatPlate(number: Int): String = number.toString().padStart(4, '0')

/** vehicle テーブル。どの呼び出しもデータベースを待ってブロックするので、サーバースレッドから呼んではいけない。 */
class VehicleRepository(private val db: Database) {

    /**
     * [model] の車を新しく保存し、割り当てたナンバーとともに返す。ナンバーは、[registeredBy] の車がまだ
     * 使っていないものから無作為に選ぶ。空いているナンバーがなければ [SQLException] を投げる。
     */
    fun insert(id: UUID, name: String, model: String, registeredBy: UUID, registeredAt: LocalDateTime): VehicleRecord =
        db.withConnection { connection ->
            repeat(INSERT_ATTEMPTS) {
                val taken = numbersOf(connection, registeredBy)
                val free = (0 until NUMBERS).filter { it !in taken }
                if (free.isEmpty()) throw SQLException("$registeredBy の車がすべてのナンバーを使い切っています")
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
                    // その間に、同じプレイヤーの別の車がほかの場所でこのナンバーで登録された。選び直す。
                }
            }
            throw SQLException("$registeredBy の車に空きナンバーを割り当てられませんでした")
        }

    fun find(id: UUID): VehicleRecord? = db.withConnection { connection ->
        connection.prepareStatement("$SELECT_RECORD WHERE id = ?").use { statement ->
            statement.setString(1, id.toString())
            statement.executeQuery().use { rows -> if (rows.next()) rows.toRecord() else null }
        }
    }

    /** 登録者 [registrant] の車。登録の古い順に並べる。 */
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
     * 登録者 [registrant] のナンバー [number] の車について、これまでに発行した鍵をすべて使えなくする。
     * 新しい鍵を作れるように、今の状態の車を返す。そのような車がなければ null。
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
     * 車 [id] の [upgrade] を、レベル [from] から次のレベルに上げる。車がもうそのレベルでなければ false を返す
     * （同じ強化が同時に 2 回買われたときなど）。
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

    /** 車 [id] のトランクの中身。[setTrunk] に渡されたままの形で返す。一度も何も入れていなければ null。 */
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
        /** 車のナンバーは、0 からこの数より 1 小さい数まで。 */
        const val NUMBERS = 10_000

        private const val FIRST_KEY_VERSION = 1
        private const val INSERT_ATTEMPTS = 5

        private const val INSERT = """
            INSERT INTO vehicle (id, number, name, model, key_version, registered_by, registered_at)
            VALUES (?, ?, ?, ?, ?, ?, ?)
        """

        // トランク以外のすべての列。トランクは大きく、開けるときにしか要らないので外す。
        private val SELECT_RECORD =
            "SELECT id, number, name, model, key_version, registered_by, damage, colors, choices, " +
                Upgrade.entries.joinToString { "${it.key}_level" } + " FROM vehicle"

        private const val BUMP_KEY_VERSION = "UPDATE vehicle SET key_version = key_version + 1 WHERE registered_by = ? AND number = ?"

        private const val SELECT_BY_REGISTRANT =
            "SELECT number, name, model, key_version FROM vehicle WHERE registered_by = ? ORDER BY registered_at"
    }
}

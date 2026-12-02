package dev.nativeclients.harbor.core.storage

import dev.nativeclients.harbor.core.model.AccountSnapshot
import dev.nativeclients.harbor.core.model.PendingOrderIntent
import dev.nativeclients.harbor.core.model.Position
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet

class HarborDatabaseMigrationTest {
    @Test
    fun migratesV1RowsWithoutLossAndMatchesExportedV2Schema() {
        val v1 = schema(1)
        val v2 = schema(2)
        val legacyOrders = listOf(
            PendingOrderIntent("client-0001", "preview-1", "user-1", "HK.00700", "BUY", "430.00", 200, 100),
            PendingOrderIntent("client-0002", "preview-2", "user-2", "HK.00005", "SELL", "71.25", 400, 200),
        )

        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            db.createStatement().use { sql ->
                for (entity in v1.objects("entities")) {
                    val table = entity.getString("tableName")
                    sql.execute(entity.getString("createSql").replace("\${TABLE_NAME}", table))
                    for (index in entity.objects("indices")) {
                        sql.execute(index.getString("createSql").replace("\${TABLE_NAME}", table))
                    }
                }
                val setup = v1.getJSONArray("setupQueries")
                for (i in 0 until setup.length()) sql.execute(setup.getString(i))

                sql.execute("""
                    INSERT INTO cached_instruments (id, symbol, name, englishName, sector, lotSize,
                        catalogPosition, watchlistPosition)
                    VALUES ('HK.00700', '00700', '腾讯控股', 'Tencent', 'Technology', 100, 0, 0)
                """.trimIndent())
                sql.execute("""
                    INSERT INTO cached_quotes (instrumentId, price, change, changePercent, asOf, open, previousClose,
                        high, low, volume, turnover, bid, ask)
                    VALUES ('HK.00700', '430.00', '1.00', '0.23', 100, '429.00', '429.00',
                        '431.00', '428.50', 5000, '2150000.00', '429.99', '430.01')
                """.trimIndent())
                sql.execute("""INSERT INTO user_watchlist VALUES ('user-1', '["HK.00700"]', 3)""")
            }
            db.prepareStatement("INSERT INTO user_account_snapshots VALUES (?, ?, ?)").use { sql ->
                sql.setString(1, "user-1")
                sql.setString(2, accountJson)
                sql.setInt(3, 4)
                sql.executeUpdate()
            }
            db.prepareStatement("""
                INSERT INTO pending_orders (clientOrderId, previewId, userId, instrumentId, side,
                    limitPrice, quantity, createdAt)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent()).use { sql ->
                for (order in legacyOrders) {
                    sql.setString(1, order.clientOrderId)
                    sql.setString(2, order.previewId)
                    sql.setString(3, order.userId)
                    sql.setString(4, order.instrumentId)
                    sql.setString(5, order.side)
                    sql.setString(6, order.limitPrice)
                    sql.setLong(7, order.quantity)
                    sql.setLong(8, order.createdAt)
                    sql.executeUpdate()
                }
            }

            val cachedRows = listOf("cached_instruments", "cached_quotes", "user_watchlist", "user_account_snapshots")
                .associateWith { db.tableRows(it) }
            db.createStatement().use { sql -> MIGRATION_1_2_STATEMENTS.forEach(sql::execute) }

            val v2Entities = v2.objects("entities")
            val actualTables = db.query("SELECT name FROM sqlite_master WHERE type = 'table'") { getString("name") }
            assertEquals(v2Entities.map { it.getString("tableName") }.toSet() + "room_master_table", actualTables.toSet())
            for (entity in v2Entities) assertTableMatchesSchema(db, entity)
            for ((table, rows) in cachedRows) assertEquals(table, rows, db.tableRows(table))
            assertEquals(legacyOrders, db.query("SELECT * FROM pending_orders ORDER BY clientOrderId") {
                PendingOrderIntent(
                    getString("clientOrderId"), getString("previewId"), getString("userId"),
                    getString("instrumentId"), getString("side"), getString("limitPrice"),
                    getLong("quantity"), getLong("createdAt"), getLong("expiresAt"), getLong("lastCheckedAt"),
                )
            })
            val recoveryDefaults = db.query("PRAGMA table_info(pending_orders)") {
                getString("name") to getString("dflt_value")
            }.toMap().filterKeys { it == "expiresAt" || it == "lastCheckedAt" }
            assertEquals(mapOf("expiresAt" to "0", "lastCheckedAt" to "0"), recoveryDefaults)
        }
    }

    @Test
    fun readsAccountSnapshotWithUnknownFields() {
        val expected = AccountSnapshot(
            currency = "HKD", cash = "1200.00", availableCash = "1100.00", frozenCash = "100.00",
            marketValue = "43000.00", totalAssets = "44200.00", unrealizedPnL = "250.00", dailyPnL = "100.00",
            positions = listOf(Position("HK.00700", 100, 80, "427.50", "42750.00", "43000.00", "250.00", "100.00")),
            version = 4, valuationVersion = 9, serverTime = 1_700_000_000_000,
        )
        val json = JSONObject(accountJson).put("futureTag", "account-v3")
        json.getJSONArray("positions").getJSONObject(0).put("extraNested", JSONObject().put("venue", "HKEX"))
        assertEquals(expected, JSONObject(json.toString()).toAccount())
    }

    private fun schema(version: Int): JSONObject {
        val directory = File(System.getProperty("harbor.room.schemas"), HarborDatabase::class.java.name)
        return JSONObject(directory.resolve("$version.json").readText()).getJSONObject("database").also {
            assertEquals(version, it.getInt("version"))
        }
    }

    private fun assertTableMatchesSchema(db: Connection, entity: JSONObject) {
        val table = entity.getString("tableName")
        val primaryKey = entity.getJSONObject("primaryKey").getJSONArray("columnNames")
        val pkPositions = (0 until primaryKey.length()).associate { primaryKey.getString(it) to it + 1 }
        val expectedColumns = entity.objects("fields").associate { field ->
            val name = field.getString("columnName")
            name to Column(field.getString("affinity"), field.optBoolean("notNull"), pkPositions[name] ?: 0)
        }
        val actualColumns = db.query("PRAGMA table_info(`$table`)") {
            getString("name") to Column(getString("type"), getInt("notnull") == 1, getInt("pk"))
        }.toMap()
        assertEquals("$table columns", expectedColumns, actualColumns)

        val expectedIndices = entity.objects("indices").associate { index ->
            val columns = index.getJSONArray("columnNames")
            val orders = index.optJSONArray("orders")
            index.getString("name") to Index(
                index.getBoolean("unique"),
                List(columns.length(), columns::getString),
                List(columns.length()) { orders?.optString(it, "ASC") ?: "ASC" },
            )
        }
        val actualIndices = db.query("PRAGMA index_list(`$table`)") {
            if (getString("origin") == "pk") return@query null
            val name = getString("name")
            val unique = getInt("unique") == 1
            assertEquals("$name partial", 0, getInt("partial"))
            val columns = db.query("PRAGMA index_info(`$name`)") { getInt("seqno") to getString("name") }
                .sortedBy { it.first }.map { it.second }
            val orders = db.query("PRAGMA index_xinfo(`$name`)") {
                if (getInt("key") == 1) getInt("seqno") to if (getInt("desc") == 1) "DESC" else "ASC"
                else null
            }.filterNotNull().sortedBy { it.first }.map { it.second }
            name to Index(unique, columns, orders)
        }.filterNotNull().toMap()
        assertEquals("$table indices", expectedIndices, actualIndices)
    }

    private fun Connection.tableRows(table: String) = query("SELECT * FROM `$table`") {
        (1..metaData.columnCount).associate { metaData.getColumnName(it) to getObject(it) }
    }

    private fun <T> Connection.query(sql: String, read: ResultSet.() -> T): List<T> =
        createStatement().use { statement ->
            statement.executeQuery(sql).use { rows ->
                buildList { while (rows.next()) add(rows.read()) }
            }
        }

    private fun JSONObject.objects(key: String): List<JSONObject> =
        optJSONArray(key)?.let { List(it.length(), it::getJSONObject) }.orEmpty()

    private data class Column(val type: String, val notNull: Boolean, val primaryKeyPosition: Int)
    private data class Index(val unique: Boolean, val columns: List<String>, val orders: List<String>)

    private val accountJson = """
        {
          "currency": "HKD", "cash": "1200.00", "availableCash": "1100.00", "frozenCash": "100.00",
          "marketValue": "43000.00", "totalAssets": "44200.00", "unrealizedPnL": "250.00", "dailyPnL": "100.00",
          "positions": [{"instrumentId": "HK.00700", "quantity": 100, "availableQuantity": 80,
            "averageCost": "427.50", "cost": "42750.00", "marketValue": "43000.00",
            "unrealizedPnL": "250.00", "dailyPnL": "100.00"}],
          "version": 4, "valuationVersion": 9, "serverTime": 1700000000000
        }
    """.trimIndent()
}

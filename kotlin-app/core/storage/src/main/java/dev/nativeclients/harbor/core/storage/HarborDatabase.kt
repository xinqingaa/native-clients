package dev.nativeclients.harbor.core.storage

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import dev.nativeclients.harbor.core.model.Instrument
import dev.nativeclients.harbor.core.model.PendingOrderIntent
import dev.nativeclients.harbor.core.model.Quote

@Entity(tableName = "cached_quotes")
internal data class CachedQuoteEntity(
    @PrimaryKey val instrumentId: String,
    val price: String,
    val change: String,
    val changePercent: String,
    val asOf: Long,
    val open: String,
    val previousClose: String,
    val high: String,
    val low: String,
    val volume: Long,
    val turnover: String,
    val bid: String,
    val ask: String,
) {
    fun toQuote() = Quote(
        instrumentId, price, change, changePercent, asOf, open, previousClose, high, low, volume, turnover, bid, ask,
    )
}

internal fun Quote.toEntity() = CachedQuoteEntity(
    instrumentId, price, change, changePercent, asOf, open, previousClose, high, low, volume, turnover, bid, ask,
)

@Entity(tableName = "cached_instruments", primaryKeys = ["id"])
internal data class CachedInstrumentEntity(
    @Embedded val instrument: Instrument,
    val catalogPosition: Int,
    val watchlistPosition: Int?,
)

@Entity(tableName = "user_watchlist")
internal data class UserWatchlistEntity(
    @PrimaryKey val userId: String,
    val instrumentIds: String,
    val version: Int,
)

@Entity(tableName = "user_account_snapshots")
internal data class UserAccountEntity(
    @PrimaryKey val userId: String,
    val snapshotJson: String,
    val version: Int,
)

@Entity(
    tableName = "pending_orders",
    primaryKeys = ["clientOrderId"],
    indices = [Index("userId"), Index(value = ["userId", "createdAt"])],
)
internal data class PendingOrderEntity(@Embedded val order: PendingOrderIntent)

@Dao
internal interface HarborCacheDao {
    @Query("SELECT * FROM cached_instruments ORDER BY catalogPosition")
    suspend fun instruments(): List<CachedInstrumentEntity>

    @Query("DELETE FROM cached_instruments")
    suspend fun clearInstruments()

    @Upsert
    suspend fun saveInstruments(instruments: List<CachedInstrumentEntity>)

    @Query("SELECT * FROM cached_quotes")
    suspend fun quotes(): List<CachedQuoteEntity>

    @Query("SELECT asOf FROM cached_quotes WHERE instrumentId = :id")
    suspend fun quoteTime(id: String): Long?

    @Upsert
    suspend fun saveQuotes(quotes: List<CachedQuoteEntity>)

    @Query("SELECT * FROM user_watchlist WHERE userId = :userId")
    suspend fun watchlist(userId: String): UserWatchlistEntity?

    @Upsert
    suspend fun saveWatchlist(watchlist: UserWatchlistEntity)

    @Query("SELECT * FROM user_account_snapshots WHERE userId = :userId")
    suspend fun account(userId: String): UserAccountEntity?

    @Upsert
    suspend fun saveAccount(account: UserAccountEntity)

    @Query("SELECT * FROM pending_orders WHERE userId = :userId ORDER BY createdAt")
    suspend fun pendingOrders(userId: String): List<PendingOrderEntity>

    @Query("SELECT * FROM pending_orders WHERE clientOrderId = :clientOrderId")
    suspend fun pendingOrder(clientOrderId: String): PendingOrderEntity?

    @Upsert
    suspend fun savePendingOrder(order: PendingOrderEntity)

    @Query("DELETE FROM pending_orders WHERE userId = :userId AND clientOrderId = :clientOrderId")
    suspend fun removePendingOrder(userId: String, clientOrderId: String)
}

@Database(
    entities = [
        CachedInstrumentEntity::class,
        CachedQuoteEntity::class,
        UserWatchlistEntity::class,
        UserAccountEntity::class,
        PendingOrderEntity::class,
    ],
    version = 2,
    exportSchema = true,
)
internal abstract class HarborDatabase : RoomDatabase() {
    abstract fun cache(): HarborCacheDao
}

// SQLite supplies zero for legacy rows. Room inserts both fields explicitly for new rows.
internal val MIGRATION_1_2_STATEMENTS = listOf(
    "ALTER TABLE pending_orders ADD COLUMN expiresAt INTEGER NOT NULL DEFAULT 0",
    "ALTER TABLE pending_orders ADD COLUMN lastCheckedAt INTEGER NOT NULL DEFAULT 0",
    "CREATE INDEX IF NOT EXISTS index_pending_orders_userId_createdAt ON pending_orders (userId, createdAt)",
)

internal val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        MIGRATION_1_2_STATEMENTS.forEach(db::execSQL)
    }
}

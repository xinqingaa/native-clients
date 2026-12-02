package dev.nativeclients.harbor.core.storage

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import dev.nativeclients.harbor.core.model.AccountSnapshot
import dev.nativeclients.harbor.core.model.LocalCacheStore
import dev.nativeclients.harbor.core.model.PendingOrderIntent
import dev.nativeclients.harbor.core.model.Position
import dev.nativeclients.harbor.core.model.Quote
import dev.nativeclients.harbor.core.model.WatchlistSeed
import dev.nativeclients.harbor.core.model.WatchlistSnapshot
import org.json.JSONArray
import org.json.JSONObject

class RoomLocalCacheStore(context: Context) : LocalCacheStore {
    private val database by lazy {
        Room.databaseBuilder(context.applicationContext, HarborDatabase::class.java, "harbor.db")
            .addMigrations(MIGRATION_1_2)
            .build()
    }
    private val dao get() = database.cache()

    override suspend fun loadMarketSeed(): WatchlistSeed? = database.withTransaction {
        val instruments = dao.instruments()
        if (instruments.isEmpty()) return@withTransaction null
        val quotes = dao.quotes().associate { it.instrumentId to it.toQuote() }
        val watchlist = instruments.filter { it.watchlistPosition != null }
            .sortedBy { it.watchlistPosition }.map { it.instrument }
        if (watchlist.any { it.id !in quotes }) return@withTransaction null
        WatchlistSeed(instruments.map { it.instrument }, watchlist, quotes)
    }

    override suspend fun saveMarketSeed(seed: WatchlistSeed) = database.withTransaction {
        val watchlistOrder = seed.watchlist.mapIndexed { index, instrument -> instrument.id to index }.toMap()
        dao.clearInstruments()
        dao.saveInstruments(seed.catalog.mapIndexed { index, instrument ->
            CachedInstrumentEntity(instrument, index, watchlistOrder[instrument.id])
        })
        val cached = dao.quotes().associate { it.instrumentId to it.asOf }
        dao.saveQuotes(seed.quotes.values
            .filter { quote -> cached[quote.instrumentId]?.let { quote.asOf >= it } ?: true }
            .map(Quote::toEntity))
    }

    override suspend fun saveQuote(quote: Quote) = database.withTransaction {
        val cachedTime = dao.quoteTime(quote.instrumentId)
        if (cachedTime == null || quote.asOf >= cachedTime) dao.saveQuotes(listOf(quote.toEntity()))
    }

    override suspend fun loadWatchlist(userId: String): WatchlistSnapshot? =
        dao.watchlist(userId)?.let { cached ->
            val ids = JSONArray(cached.instrumentIds)
            WatchlistSnapshot(List(ids.length(), ids::getString), cached.version)
        }

    override suspend fun saveWatchlist(userId: String, watchlist: WatchlistSnapshot) =
        dao.saveWatchlist(UserWatchlistEntity(userId, JSONArray(watchlist.instrumentIds).toString(), watchlist.version))

    override suspend fun loadAccount(userId: String): AccountSnapshot? =
        dao.account(userId)?.let { JSONObject(it.snapshotJson).toAccount() }

    override suspend fun saveAccount(userId: String, account: AccountSnapshot) =
        dao.saveAccount(UserAccountEntity(userId, account.toJson().toString(), account.version))

    override suspend fun loadPendingOrders(userId: String): List<PendingOrderIntent> =
        dao.pendingOrders(userId).map(PendingOrderEntity::order)

    override suspend fun savePendingOrder(order: PendingOrderIntent) = database.withTransaction {
        val existing = dao.pendingOrder(order.clientOrderId)?.order
        check(
            existing == null || existing.copy(expiresAt = order.expiresAt, lastCheckedAt = order.lastCheckedAt) == order,
        ) { "Pending order ID already in use" }
        if (existing != order) dao.savePendingOrder(PendingOrderEntity(order))
    }

    override suspend fun removePendingOrder(userId: String, clientOrderId: String) =
        dao.removePendingOrder(userId, clientOrderId)
}

private fun AccountSnapshot.toJson() = JSONObject()
    .put("currency", currency).put("cash", cash).put("availableCash", availableCash)
    .put("frozenCash", frozenCash).put("marketValue", marketValue).put("totalAssets", totalAssets)
    .put("unrealizedPnL", unrealizedPnL).put("dailyPnL", dailyPnL)
    .put("positions", JSONArray(positions.map { it.toJson() }))
    .put("version", version).put("valuationVersion", valuationVersion).put("serverTime", serverTime)

private fun Position.toJson() = JSONObject()
    .put("instrumentId", instrumentId).put("quantity", quantity).put("availableQuantity", availableQuantity)
    .put("averageCost", averageCost).put("cost", cost).put("marketValue", marketValue)
    .put("unrealizedPnL", unrealizedPnL).put("dailyPnL", dailyPnL)

internal fun JSONObject.toAccount(): AccountSnapshot {
    val positions = getJSONArray("positions")
    return AccountSnapshot(
        getString("currency"), getString("cash"), getString("availableCash"), getString("frozenCash"),
        getString("marketValue"), getString("totalAssets"), getString("unrealizedPnL"), getString("dailyPnL"),
        List(positions.length()) { positions.getJSONObject(it).toPosition() },
        getInt("version"), getLong("valuationVersion"), getLong("serverTime"),
    )
}

private fun JSONObject.toPosition() = Position(
    getString("instrumentId"), getLong("quantity"), getLong("availableQuantity"), getString("averageCost"),
    getString("cost"), getString("marketValue"), getString("unrealizedPnL"), getString("dailyPnL"),
)

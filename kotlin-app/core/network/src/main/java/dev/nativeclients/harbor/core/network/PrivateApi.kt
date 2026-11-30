package dev.nativeclients.harbor.core.network

import dev.nativeclients.harbor.core.model.AccountSnapshot
import dev.nativeclients.harbor.core.model.Position
import dev.nativeclients.harbor.core.model.WatchlistSnapshot
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

interface PrivateDataSource {
    suspend fun loadWatchlist(accessToken: String): WatchlistSnapshot
    suspend fun updateWatchlist(accessToken: String, instrumentIds: List<String>, version: Int): WatchlistSnapshot
    suspend fun loadAccount(accessToken: String): AccountSnapshot
}

class PrivateApi(origin: HttpUrl, private val client: () -> OkHttpClient) : PrivateDataSource {
    private val url = origin.newBuilder().addPathSegments("api/v1").build()

    override suspend fun loadWatchlist(accessToken: String): WatchlistSnapshot =
        client().readData(request("watchlist", accessToken).build()).toWatchlist()

    override suspend fun updateWatchlist(
        accessToken: String,
        instrumentIds: List<String>,
        version: Int,
    ): WatchlistSnapshot {
        val body = JSONObject().put("instrumentIds", JSONArray(instrumentIds)).put("version", version).asBody()
        return client().readData(request("watchlist", accessToken).put(body).build()).toWatchlist()
    }

    override suspend fun loadAccount(accessToken: String): AccountSnapshot =
        client().readData(request("account", accessToken).build()).toAccount()

    private fun request(path: String, token: String) =
        Request.Builder().url(url.newBuilder().addPathSegment(path).build()).bearer(token)
}

internal fun JSONObject.toWatchlist(): WatchlistSnapshot {
    val ids = getJSONArray("instrumentIds")
    return WatchlistSnapshot(List(ids.length(), ids::getString), getInt("version"))
}

internal fun JSONObject.toAccount() = AccountSnapshot(
    currency = getString("currency"),
    cash = getString("cash"),
    availableCash = getString("availableCash"),
    frozenCash = getString("frozenCash"),
    marketValue = getString("marketValue"),
    totalAssets = getString("totalAssets"),
    unrealizedPnL = getString("unrealizedPnL"),
    dailyPnL = getString("dailyPnL"),
    positions = objects("positions").map {
        Position(
            it.getString("instrumentId"), it.getLong("quantity"), it.getLong("availableQuantity"),
            it.getString("averageCost"), it.getString("cost"), it.getString("marketValue"),
            it.getString("unrealizedPnL"), it.getString("dailyPnL"),
        )
    },
    version = getInt("version"),
    valuationVersion = getLong("valuationVersion"),
    serverTime = getLong("serverTime"),
)

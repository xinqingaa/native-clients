package dev.nativeclients.harbor.core.network

import dev.nativeclients.harbor.core.model.ApiException
import dev.nativeclients.harbor.core.model.Candle
import dev.nativeclients.harbor.core.model.CandleSeries
import dev.nativeclients.harbor.core.model.ChartPeriod
import dev.nativeclients.harbor.core.model.ChartSelection
import dev.nativeclients.harbor.core.model.FundCategory
import dev.nativeclients.harbor.core.model.Funds
import dev.nativeclients.harbor.core.model.Instrument
import dev.nativeclients.harbor.core.model.MarketIndex
import dev.nativeclients.harbor.core.model.MarketSummary
import dev.nativeclients.harbor.core.model.Quote
import dev.nativeclients.harbor.core.model.WatchlistSeed
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import kotlin.coroutines.resumeWithException

interface MarketDataSource {
    suspend fun loadWatchlistSeed(): WatchlistSeed
    suspend fun loadMarketSummary(): MarketSummary
    suspend fun loadChart(selection: ChartSelection, limit: Int? = null): CandleSeries
    suspend fun loadFunds(id: String, range: String): Funds
}

class MarketApi(private val origin: HttpUrl, private val client: () -> OkHttpClient) : MarketDataSource {
    override suspend fun loadWatchlistSeed(): WatchlistSeed = coroutineScope {
        val catalog = async {
            read("instruments").objects("items").map {
                Instrument(
                    it.getString("id"), it.getString("symbol"), it.getString("name"),
                    it.getString("englishName"), it.getString("sector"), it.getInt("lotSize"),
                )
            }
        }
        val quotes = async { read("quotes").objects("items").map(JSONObject::toQuote).associateBy(Quote::instrumentId) }
        val watchlistIds = async {
            val ids = read("watchlist/example").getJSONArray("instrumentIds")
            List(ids.length(), ids::getString)
        }
        val instruments = catalog.await()
        val byId = instruments.associateBy(Instrument::id)
        val watchlist = watchlistIds.await().map(byId::getValue)
        val prices = quotes.await()
        if (watchlist.any { it.id !in prices }) throw IOException("Watchlist quote missing")
        WatchlistSeed(instruments, watchlist, prices)
    }

    override suspend fun loadMarketSummary(): MarketSummary = read("market").toMarketSummary()

    override suspend fun loadChart(selection: ChartSelection, limit: Int?): CandleSeries {
        val params = buildList {
            add("period" to selection.period.wireValue)
            limit?.let { add("limit" to it.toString()) }
        }
        return read("instruments/${selection.instrumentId}/candles", *params.toTypedArray()).toCandleSeries()
    }

    override suspend fun loadFunds(id: String, range: String): Funds {
        val data = read("instruments/$id/funds", "range" to range)
        return Funds(data.getString("net"), data.objects("categories").map {
            FundCategory(it.getString("name"), it.getString("net"))
        })
    }

    private suspend fun read(path: String, vararg query: Pair<String, String>): JSONObject {
        val url = origin.newBuilder().addPathSegments("api/v1/$path").apply {
            query.forEach { (name, value) -> addQueryParameter(name, value) }
        }.build()
        val request = Request.Builder().url(url).build()
        return client().readData(request)
    }
}

internal suspend fun OkHttpClient.readData(request: Request): JSONObject =
    suspendCancellableCoroutine { continuation ->
        val call = newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)

            override fun onResponse(call: Call, response: Response) {
                val result = runCatching {
                    response.use {
                        val body = it.body?.string().orEmpty()
                        if (!it.isSuccessful) {
                            val error = runCatching { JSONObject(body).optJSONObject("error") }.getOrNull()
                            throw ApiException(
                                error?.optString("code", "HTTP_ERROR") ?: "HTTP_ERROR",
                                error?.optString("message")?.takeIf(String::isNotBlank)
                                    ?: "HTTP ${it.code} for ${request.url.encodedPath}",
                                it.code,
                            )
                        }
                        JSONObject(body).getJSONObject("data")
                    }
                }
                continuation.resumeWith(result)
            }
        })
    }

internal fun JSONObject.objects(name: String): List<JSONObject> =
    getJSONArray(name).let { array -> List(array.length()) { index -> array.getJSONObject(index) } }

internal fun JSONObject.toQuote() = Quote(
    instrumentId = getString("instrumentId"),
    price = getString("price"),
    change = getString("change"),
    changePercent = getString("changePercent"),
    asOf = getLong("asOf"),
    open = getString("open"),
    previousClose = getString("previousClose"),
    high = getString("high"),
    low = getString("low"),
    volume = getLong("volume"),
    turnover = getString("turnover"),
    bid = getString("bid"),
    ask = getString("ask"),
)

internal fun JSONObject.toCandleSeries() = CandleSeries(
    selection = ChartSelection(
        getString("instrumentId"),
        ChartPeriod.entries.first { it.wireValue == getString("period") },
    ),
    candles = objects("items").map {
        Candle(
            it.getLong("time"),
            it.getDouble("open").toFloat(),
            it.getDouble("high").toFloat(),
            it.getDouble("low").toFloat(),
            it.getDouble("close").toFloat(),
            it.getLong("volume"),
        )
    },
)


internal fun JSONObject.toMarketSummary() = MarketSummary(
    open = getString("marketStatus") == "OPEN",
    indices = objects("indices").map {
        MarketIndex(it.getString("name"), it.getString("value"), it.getString("changePercent"))
    },
)

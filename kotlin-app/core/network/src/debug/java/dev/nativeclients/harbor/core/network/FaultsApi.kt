package dev.nativeclients.harbor.core.network

import dev.nativeclients.harbor.core.model.FaultConfig
import dev.nativeclients.harbor.core.model.RouteFaultRule
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

class FaultsApi(origin: HttpUrl, private val client: () -> OkHttpClient) {
    private val url = origin.newBuilder().addPathSegments("api/v1/dev/faults").build()
    private val routeRulesLock = Mutex()

    suspend fun get(): FaultConfig = request(Request.Builder().url(url).get().build())

    suspend fun setMarketClosed(closed: Boolean): FaultConfig = put("marketClosed", closed)

    suspend fun setAllowOrderFill(allowed: Boolean): FaultConfig = put("allowOrderFill", allowed)

    suspend fun setQuoteTickInterval(intervalMs: Int): FaultConfig = put("quoteTickIntervalMs", intervalMs)

    suspend fun setMarketSlow(enabled: Boolean): FaultConfig =
        updateMarketRule { it.copy(delayMs = if (enabled) MARKET_DELAY_MS else null) }

    suspend fun setMarketError(enabled: Boolean): FaultConfig =
        updateMarketRule { it.copy(statusCode = if (enabled) MARKET_ERROR_STATUS else null) }

    suspend fun setSilentHeartbeat(enabled: Boolean): FaultConfig = put("wsDropPong", enabled)

    suspend fun skipNextSequence(): FaultConfig = put("wsSkipNextSequence", true)

    suspend fun setDropOrderReceipt(enabled: Boolean): FaultConfig = put("dropNextOrderCommitResponse", enabled)

    suspend fun reset(): FaultConfig = routeRulesLock.withLock {
        request(Request.Builder().url(url).delete().build())
    }

    private suspend fun updateMarketRule(update: (RouteFaultRule) -> RouteFaultRule): FaultConfig =
        routeRulesLock.withLock {
            val config = get()
            val rule = update(config.marketRule ?: RouteFaultRule(MARKET_PATH, method = "GET"))
            // The mock applies only the first matching rule, so use one rule for both faults.
            val otherRules = config.routeRules.filterNot { it.matchesMarketGet() }
            val rules = if (rule.delayMs == null && rule.statusCode == null) otherRules else otherRules + rule
            if (rules == config.routeRules) config else put("routeRules", JSONArray(rules.map { it.toJson() }))
        }

    private suspend fun put(key: String, value: Any): FaultConfig {
        val body = JSONObject().put(key, value).toString().toRequestBody(JSON_MEDIA_TYPE)
        return request(Request.Builder().url(url).put(body).build())
    }

    private suspend fun request(request: Request): FaultConfig {
        val data = client().readData(request)
        return FaultConfig(
            routeRules = data.objects("routeRules").map {
                RouteFaultRule(
                    path = it.getString("path"),
                    method = if (it.has("method")) it.getString("method") else null,
                    delayMs = if (it.has("delayMs")) it.getInt("delayMs") else null,
                    statusCode = if (it.has("statusCode")) it.getInt("statusCode") else null,
                    once = if (it.has("once")) it.getBoolean("once") else null,
                )
            },
            quoteTickIntervalMs = data.getInt("quoteTickIntervalMs"),
            wsDropPong = data.getBoolean("wsDropPong"),
            wsSkipNextSequence = data.getBoolean("wsSkipNextSequence"),
            dropNextOrderCommitResponse = data.getBoolean("dropNextOrderCommitResponse"),
            marketClosed = data.optBoolean("marketClosed", false),
            allowOrderFill = data.optBoolean("allowOrderFill", true),
        )
    }

    private fun RouteFaultRule.toJson() = JSONObject()
        .put("path", path)
        .put("method", method)
        .put("delayMs", delayMs)
        .put("statusCode", statusCode)
        .put("once", once)

    private companion object {
        val JSON_MEDIA_TYPE = "application/json".toMediaType()
    }
}

private const val MARKET_PATH = "/api/v1/market"
const val MARKET_DELAY_MS = 5_000
const val MARKET_ERROR_STATUS = 500

val FaultConfig.marketRule: RouteFaultRule?
    get() = routeRules.firstOrNull { it.matchesMarketGet() }

private fun RouteFaultRule.matchesMarketGet() =
    path == MARKET_PATH && (method == null || method.equals("GET", ignoreCase = true))

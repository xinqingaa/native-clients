package dev.nativeclients.harbor.core.network

import dev.nativeclients.harbor.core.model.FaultConfig
import dev.nativeclients.harbor.core.model.RouteFaultRule
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

class FaultsApi(origin: HttpUrl, private val client: () -> OkHttpClient) {
    private val url = origin.newBuilder().addPathSegments("api/v1/dev/faults").build()

    suspend fun get(): FaultConfig = request(Request.Builder().url(url).get().build())

    suspend fun delayMarket(): FaultConfig =
        setMarketRule(RouteFaultRule(MARKET_PATH, method = "GET", delayMs = 5_000))

    suspend fun failMarket(): FaultConfig =
        setMarketRule(RouteFaultRule(MARKET_PATH, method = "GET", statusCode = 500))

    suspend fun enableHighFrequency(): FaultConfig = put("quoteTickIntervalMs", 50)

    suspend fun silenceHeartbeat(): FaultConfig = put("wsDropPong", true)

    suspend fun skipNextSequence(): FaultConfig = put("wsSkipNextSequence", true)

    suspend fun dropNextOrderReceipt(): FaultConfig = put("dropNextOrderCommitResponse", true)

    suspend fun reset(): FaultConfig = request(Request.Builder().url(url).delete().build())

    private suspend fun setMarketRule(rule: RouteFaultRule): FaultConfig {
        val otherRules = get().routeRules.filterNot {
            it.path == MARKET_PATH && (it.method == null || it.method.equals("GET", ignoreCase = true))
        }
        return put("routeRules", JSONArray((otherRules + rule).map { it.toJson() }))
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
        )
    }

    private fun RouteFaultRule.toJson() = JSONObject()
        .put("path", path)
        .put("method", method)
        .put("delayMs", delayMs)
        .put("statusCode", statusCode)
        .put("once", once)

    private companion object {
        const val MARKET_PATH = "/api/v1/market"
        val JSON_MEDIA_TYPE = "application/json".toMediaType()
    }
}

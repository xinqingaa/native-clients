package dev.nativeclients.harbor.core.network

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
        updateRouteRule(MARKET_PATH) { it.copy(delayMs = if (enabled) MARKET_DELAY_MS else null) }

    suspend fun setMarketError(enabled: Boolean): FaultConfig =
        updateRouteRule(MARKET_PATH) { it.copy(statusCode = if (enabled) MARKET_ERROR_STATUS else null) }

    suspend fun setSilentHeartbeat(enabled: Boolean): FaultConfig = put("wsDropPong", enabled)

    suspend fun skipNextSequence(): FaultConfig = put("wsSkipNextSequence", true)

    suspend fun setDropOrderReceipt(enabled: Boolean): FaultConfig = put("dropNextOrderCommitResponse", enabled)

    suspend fun reset(): FaultConfig = routeRulesLock.withLock {
        request(Request.Builder().url(url).delete().build())
    }

    suspend fun setFeedError(enabled: Boolean): FaultConfig = updateRouteRule(POSTS_PATH) {
        it.copy(statusCode = if (enabled) MARKET_ERROR_STATUS else null)
    }

    suspend fun setRoadshowError(enabled: Boolean): FaultConfig = updateRouteRule(VIDEOS_PATH) {
        it.copy(statusCode = if (enabled) MARKET_ERROR_STATUS else null)
    }

    suspend fun setImageFailure(enabled: Boolean): FaultConfig = updateMedia("mediaImages") {
        it.copy(statusCode = if (enabled) 503 else null)
    }

    suspend fun setVideoFailure(enabled: Boolean): FaultConfig = updateMedia("mediaVideos") {
        it.copy(statusCode = if (enabled) 503 else null)
    }

    suspend fun setVideoLimit(enabled: Boolean): FaultConfig = updateMedia("mediaVideos") {
        it.copy(bytesPerSecond = if (enabled) VIDEO_LIMIT_BYTES_PER_SECOND else null)
    }

    private suspend fun updateMedia(key: String, update: (MediaFault) -> MediaFault): FaultConfig =
        routeRulesLock.withLock {
            val config = get()
            val previous = if (key == "mediaImages") config.mediaImages else config.mediaVideos
            val next = update(previous ?: MediaFault(null, null, null))
            val json = JSONObject().put("delayMs", next.delayMs)
                .put("bytesPerSecond", next.bytesPerSecond).put("statusCode", next.statusCode)
            put(key, if (json.length() == 0) JSONObject.NULL else json)
        }

    private suspend fun updateRouteRule(path: String, update: (RouteFaultRule) -> RouteFaultRule): FaultConfig =
        routeRulesLock.withLock {
            val config = get()
            val rule = update(config.routeRules.firstOrNull { it.matchesGet(path) } ?: RouteFaultRule(path, method = "GET"))
            // The mock applies only the first matching rule, so use one rule for both faults.
            val otherRules = config.routeRules.filterNot { it.matchesGet(path) }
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
            mediaImages = data.optJSONObject("mediaImages")?.toMediaFault(),
            mediaVideos = data.optJSONObject("mediaVideos")?.toMediaFault(),
        )
    }

    private fun JSONObject.toMediaFault() = MediaFault(
        optInt("delayMs").takeIf { has("delayMs") },
        optInt("bytesPerSecond").takeIf { has("bytesPerSecond") },
        optInt("statusCode").takeIf { has("statusCode") },
    )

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
private const val POSTS_PATH = "/api/v1/community/posts"
private const val VIDEOS_PATH = "/api/v1/community/videos"
const val VIDEO_LIMIT_BYTES_PER_SECOND = 150_000
const val MARKET_DELAY_MS = 5_000
const val MARKET_ERROR_STATUS = 500

val FaultConfig.marketRule: RouteFaultRule?
    get() = routeRules.firstOrNull { it.matchesGet(MARKET_PATH) }

val FaultConfig.feedRule: RouteFaultRule? get() = routeRules.firstOrNull { it.matchesGet(POSTS_PATH) }
val FaultConfig.roadshowRule: RouteFaultRule? get() = routeRules.firstOrNull { it.matchesGet(VIDEOS_PATH) }

private fun RouteFaultRule.matchesGet(target: String) =
    path == target && (method == null || method.equals("GET", ignoreCase = true))

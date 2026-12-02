package dev.nativeclients.harbor.core.network

import dev.nativeclients.harbor.core.model.AccountSnapshot
import dev.nativeclients.harbor.core.model.AuthSession
import dev.nativeclients.harbor.core.model.CommunityAuthor
import dev.nativeclients.harbor.core.model.CommunityFilter
import dev.nativeclients.harbor.core.model.CommunityImage
import dev.nativeclients.harbor.core.model.CommunityPage
import dev.nativeclients.harbor.core.model.CommunityPost
import dev.nativeclients.harbor.core.model.Order
import dev.nativeclients.harbor.core.model.OrderSide
import dev.nativeclients.harbor.core.model.OrderStatus
import dev.nativeclients.harbor.core.model.OrdersSnapshot
import dev.nativeclients.harbor.core.model.PendingOrderIntent
import dev.nativeclients.harbor.core.model.PendingRecoveryOutcome
import dev.nativeclients.harbor.core.model.Position
import dev.nativeclients.harbor.core.model.Quote
import dev.nativeclients.harbor.core.model.UserProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue

class SchemaCompatibilityTest {
    private val origin = "https://harbor.example.test/".toHttpUrl()
    private val responses = mutableMapOf<String, String>()
    private val requests = ConcurrentLinkedQueue<Pair<String, String>>()
    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val path = request.url.encodedPath
        requests.add(request.method to path)
        val data = responses[path]?.takeIf { request.method == "GET" }
            ?: throw IOException("Unexpected ${request.method} $path")
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body("""{"data":$data}""".toResponseBody("application/json".toMediaType()))
            .build()
    }.build()

    @After
    fun closeHttpClient() {
        http.dispatcher.cancelAll()
        http.dispatcher.executorService.shutdown()
        http.connectionPool.evictAll()
    }

    @Test
    fun readsAllKnownFieldsWhenServerAddsUnknownFields() = runBlocking {
        withTimeout(5_000) {
            val futureOrder = JSONObject(legacyOrderJson).put("futureTag", "order-v2")
            responses += mapOf(
                "/api/v1/instruments" to """
                    {"items":[{"id":"HK.00700","symbol":"00700","name":"腾讯控股",
                        "englishName":"Tencent","sector":"Technology","lotSize":100}]}
                """.trimIndent(),
                "/api/v1/watchlist/example" to """{"instrumentIds":["HK.00700"]}""",
                "/api/v1/quotes" to """
                    {"futureTag":"quote-v2","items":[{"instrumentId":"HK.00700","price":"430.00",
                        "change":"1.00","changePercent":"0.23","asOf":100,"open":"429.00",
                        "previousClose":"429.00","high":"431.00","low":"428.50","volume":5000,
                        "turnover":"2150000.00","bid":"429.99","ask":"430.01",
                        "v2Metrics":{"marketDepth":[100,200]}}]}
                """.trimIndent(),
                "/api/v1/orders" to """{"items":[$futureOrder],"version":2,"v2Metrics":{"count":1}}""",
                "/api/v1/account" to """
                    {"currency":"HKD","cash":"1200.00","availableCash":"1100.00","frozenCash":"100.00",
                        "marketValue":"43000.00","totalAssets":"44200.00","unrealizedPnL":"250.00","dailyPnL":"100.00",
                        "positions":[{"instrumentId":"HK.00700","quantity":100,"availableQuantity":80,
                            "averageCost":"427.50","cost":"42750.00","marketValue":"43000.00",
                            "unrealizedPnL":"250.00","dailyPnL":"100.00","extraNested":{"venue":"HKEX"}}],
                        "version":4,"valuationVersion":9,"serverTime":1700000000000,"futureTag":"account-v2"}
                """.trimIndent(),
                "/api/v1/community/posts" to """
                    {"nextCursor":"page-2","futureTag":"community-v2","items":[{"id":"post-1","category":"research",
                        "author":{"id":"user-2","name":"Harbor Research","badge":"研究","color":"blue",
                            "extraNested":{"verified":true}},
                        "text":"腾讯港股行情","createdAt":123,"instrumentIds":["HK.00700"],
                        "images":[{"title":"报价","subtitle":"腾讯","width":640,"height":320,
                            "thumbnailUrl":"/media/images/quote-thumb.png","originalUrl":"/media/images/quote.png",
                            "darkThumbnailUrl":"/media/images/quote-dark-thumb.png",
                            "darkOriginalUrl":"/media/images/quote-dark.png","v2Metrics":{"views":13}}],
                        "likeCount":7,"commentCount":3,"following":false,"liked":true,"saved":false,
                        "sharePath":"/api/v1/community/posts/post-1","futureTag":"post-v2"}]}
                """.trimIndent(),
            )

            val quote = Quote(
                "HK.00700", "430.00", "1.00", "0.23", 100, "429.00", "429.00", "431.00",
                "428.50", 5000, "2150000.00", "429.99", "430.01",
            )
            val seed = MarketApi(origin) { http }.loadWatchlistSeed()
            assertEquals(mapOf(quote.instrumentId to quote), seed.quotes)
            assertEquals(OrdersSnapshot(listOf(order), 2), TradeApi(origin) { http }.loadOrders("access"))
            assertEquals(
                AccountSnapshot(
                    "HKD", "1200.00", "1100.00", "100.00", "43000.00", "44200.00", "250.00", "100.00",
                    listOf(Position("HK.00700", 100, 80, "427.50", "42750.00", "43000.00", "250.00", "100.00")),
                    4, 9, 1_700_000_000_000,
                ),
                PrivateApi(origin) { http }.loadAccount("access"),
            )

            val sessions = SessionManager(
                null, null, OrderRecoveryTest.MemoryCredentials(), OrderRecoveryTest.MemoryCache(),
            )
            val posts = CommunityRepository(origin, { http }, sessions).posts(CommunityFilter.RECOMMEND, null, null)
            val image = CommunityImage(
                "报价", "腾讯", 640, 320,
                "${origin}media/images/quote-thumb.png", "${origin}media/images/quote.png",
                "${origin}media/images/quote-dark-thumb.png", "${origin}media/images/quote-dark.png",
            )
            val post = CommunityPost(
                "post-1", "research", CommunityAuthor("user-2", "Harbor Research", "研究", "blue"),
                "腾讯港股行情", 123, listOf("HK.00700"), listOf(image), 7, 3, false, true, false,
                "${origin}api/v1/community/posts/post-1",
            )
            assertEquals(CommunityPage(listOf(post), "page-2"), posts)
        }
    }

    @Test
    fun recoversMigratedV1IntentAgainstLegacyServerWithoutSubmittingAgain() = runBlocking {
        withTimeout(5_000) {
            val user = UserProfile("user-1", "user@example.test", "User")
            val intent = PendingOrderIntent(
                order.clientOrderId, "preview-1", user.id, order.instrumentId, order.side.name,
                order.limitPrice, order.quantity, 1, expiresAt = 0L, lastCheckedAt = 0L,
            )
            val cache = OrderRecoveryTest.MemoryCache()
            cache.savePendingOrder(intent)
            val credentials = OrderRecoveryTest.MemoryCredentials()
            credentials.save(AuthSession(user.id, "access", "refresh", Long.MAX_VALUE, Long.MAX_VALUE, user))
            val lookupPath = "/api/v1/orders/by-client-id/${intent.clientOrderId}"
            responses += mapOf(
                lookupPath to legacyOrderJson,
                "/api/v1/orders" to """{"items":[$legacyOrderJson],"version":2}""",
                "/api/v1/trades" to """{"items":[],"version":1}""",
            )

            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val sessions = SessionManager(AuthApi(origin) { http }, null, credentials, cache)
            try {
                val trade = TradeManager(TradeApi(origin) { http }, sessions, cache, scope)
                sessions.restore()

                assertEquals(PendingRecoveryOutcome.Recovered(order), trade.recoverPendingOrder(intent.clientOrderId))
                val lookups = requests.filter { it.second.startsWith("/api/v1/orders/by-client-id/") }
                assertEquals(listOf("GET" to lookupPath), lookups)
                assertTrue(requests.none { it.first == "POST" })
                assertTrue(cache.loadPendingOrders(user.id).isEmpty())
                assertTrue(trade.pendingIntents.value.isEmpty())
            } finally {
                scope.cancel()
                sessions.activeSession.value?.close()
            }
        }
    }

    private val order = Order(
        id = "order-1", clientOrderId = "client-0001", instrumentId = "HK.00700", side = OrderSide.BUY,
        limitPrice = "430.00", quantity = 200, filledQuantity = 0, averageFillPrice = null, fee = "0.00",
        status = OrderStatus.OPEN, createdAt = 1, updatedAt = 2, expiresAt = 100, timeInForce = "DAY",
        marketCreatedAt = 10, marketUpdatedAt = 20, marketExpiresAt = 200,
    )

    private val legacyOrderJson = """
        {"id":"order-1","clientOrderId":"client-0001","instrumentId":"HK.00700","side":"BUY",
            "limitPrice":"430.00","quantity":200,"filledQuantity":0,"averageFillPrice":null,"fee":"0.00",
            "status":"OPEN","createdAt":1,"updatedAt":2,"expiresAt":100,"timeInForce":"DAY",
            "marketCreatedAt":10,"marketUpdatedAt":20,"marketExpiresAt":200}
    """.trimIndent()
}

package dev.nativeclients.harbor.core.network

import android.net.Network
import dev.nativeclients.harbor.core.model.AccountSnapshot
import dev.nativeclients.harbor.core.model.CandleSeries
import dev.nativeclients.harbor.core.model.MARKET_TOPIC
import dev.nativeclients.harbor.core.model.MarketSummary
import dev.nativeclients.harbor.core.model.NetworkRoute
import dev.nativeclients.harbor.core.model.ORDERS_TOPIC
import dev.nativeclients.harbor.core.model.OrdersSnapshot
import dev.nativeclients.harbor.core.model.Quote
import dev.nativeclients.harbor.core.model.TopicSequences
import dev.nativeclients.harbor.core.model.WatchlistSnapshot
import dev.nativeclients.harbor.core.model.quoteTopic
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.InetAddress
import kotlin.time.TimeSource

internal sealed interface MarketFrame {
    sealed interface Public : MarketFrame

    data class Price(val value: Quote) : Public
    data class Chart(val value: CandleSeries) : Public
    data class Summary(val value: MarketSummary) : Public
    data class Watchlist(val value: WatchlistSnapshot) : MarketFrame
    data class Account(val value: AccountSnapshot) : MarketFrame
    data class Orders(val value: OrdersSnapshot) : MarketFrame
}

internal const val WATCHLIST_TOPIC = "watchlist"
internal const val ACCOUNT_TOPIC = "account"
internal val PRIVATE_TOPICS = setOf(WATCHLIST_TOPIC, ACCOUNT_TOPIC, ORDERS_TOPIC)

internal class StreamAuthenticationExpired : IOException("WebSocket session expired")

internal fun interface MarketConnection {
    suspend fun receive(
        route: Long,
        topics: StateFlow<Set<String>>,
        accessTokenProvider: (suspend () -> String)?,
        onHello: (String) -> Unit,
        onSubscriptionsRemoved: (Set<String>) -> Unit,
        onFrame: suspend (MarketFrame, isSnapshot: Boolean) -> Unit,
    )
}

class MarketStream(origin: HttpUrl, private val client: () -> OkHttpClient) {
    private val request by lazy {
        Request.Builder().url(origin.newBuilder().addPathSegment("stream").build()).build()
    }

    internal suspend fun receive(
        route: Long,
        topics: StateFlow<Set<String>>,
        accessTokenProvider: (suspend () -> String)?,
        onHello: (String) -> Unit,
        onSubscriptionsRemoved: (Set<String>) -> Unit,
        onFrame: suspend (MarketFrame, isSnapshot: Boolean) -> Unit,
    ): Unit = coroutineScope {
        val packets = Channel<String>(64)
        val socket = clientForRoute(route).newWebSocket(request, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                if (packets.trySend(text).isFailure) {
                    packets.close(IOException("Incoming WebSocket buffer exhausted"))
                    webSocket.cancel()
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, null)
                packets.close(if (code == 4001) StreamAuthenticationExpired() else IOException("WebSocket closing: $code"))
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                response?.close()
                packets.close(t)
            }
        })
        val changes = Channel<Set<String>>(Channel.CONFLATED)
        try {
            val hello = withTimeoutOrNull(8_000) { JSONObject(packets.receive()) }
                ?: throw IOException("WebSocket hello timed out")
            if (hello.getString("type") != "hello") throw IOException("Expected WebSocket hello")
            val epoch = hello.getString("epoch")
            onHello(epoch)
            val privateTopics = if (accessTokenProvider == null) emptySet() else {
                socket.authenticate(packets, accessTokenProvider())
                PRIVATE_TOPICS
            }
            launch { topics.collect { changes.send(it + privateTopics) } }
            val heartbeat = hello.getLong("heartbeatInterval").coerceIn(5_000L, 60_000L)
            socket.readFrames(packets, changes, epoch, heartbeat, onSubscriptionsRemoved, onFrame)
        } finally {
            socket.cancel()
            packets.cancel()
        }
    }

    private fun clientForRoute(route: Long): OkHttpClient {
        val base = client()
        if (route == NetworkRoute.Loopback.id || request.url.host in setOf("localhost", "127.0.0.1", "::1")) return base
        val network = Network.fromNetworkHandle(route)
        return base.newBuilder()
            .socketFactory(network.socketFactory)
            .dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> = network.getAllByName(hostname).toList()
            })
            .connectionPool(ConnectionPool())
            .build()
    }

    private suspend fun WebSocket.authenticate(packets: ReceiveChannel<String>, accessToken: String) {
        sendJson(JSONObject().put("type", "authenticate").put("accessToken", accessToken))
        val response = withTimeoutOrNull(8_000L) { JSONObject(packets.receive()) }
            ?: throw IOException("WebSocket authentication timed out")
        when (response.getString("type")) {
            "authenticated" -> Unit
            "error" -> throw response.streamError()
            else -> throw IOException("Expected authenticated WebSocket response")
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun WebSocket.readFrames(
        packets: ReceiveChannel<String>,
        changes: ReceiveChannel<Set<String>>,
        epoch: String,
        heartbeat: Long,
        onSubscriptionsRemoved: (Set<String>) -> Unit,
        onFrame: suspend (MarketFrame, isSnapshot: Boolean) -> Unit,
    ) {
        val sequences = TopicSequences()
        val started = TimeSource.Monotonic.markNow()
        var nextPing = heartbeat
        var pongDeadline: Long? = null
        var snapshotDeadline: Long? = null

        while (true) {
            val now = started.elapsedNow().inWholeMilliseconds
            if (pongDeadline?.let { now >= it } == true) throw IOException("WebSocket pong timed out")
            if (snapshotDeadline?.let { now >= it } == true) throw IOException("Subscription snapshot timed out")
            if (pongDeadline == null && now >= nextPing) {
                sendJson(JSONObject().put("type", "ping"))
                pongDeadline = now + 10_000
            }
            val deadline = minOf(pongDeadline ?: nextPing, snapshotDeadline ?: Long.MAX_VALUE)
            select<Unit> {
                changes.onReceive { desired ->
                    val (added, removed) = sequences.replace(desired)
                    if (removed.isNotEmpty()) {
                        onSubscriptionsRemoved(removed)
                        sendTopics("unsubscribe", removed)
                    }
                    if (added.isNotEmpty()) {
                        // The mock accepts up to 40 topics in one subscribe message.
                        added.chunked(40).forEach { sendTopics("subscribe", it) }
                    }
                    snapshotDeadline = when {
                        !sequences.hasPending -> null
                        snapshotDeadline == null -> started.elapsedNow().inWholeMilliseconds + 8_000
                        else -> snapshotDeadline
                    }
                }
                packets.onReceive { text ->
                    val message = JSONObject(text)
                    when (val type = message.getString("type")) {
                        "pong" -> if (pongDeadline != null) {
                            pongDeadline = null
                            nextPing = started.elapsedNow().inWholeMilliseconds + heartbeat
                        }
                        "error" -> throw message.streamError()
                        "snapshot", "event" -> {
                            if (message.getString("epoch") != epoch) throw IOException("Stream epoch changed")
                            val topic = message.getString("topic")
                            if (sequences.accept(topic, type == "snapshot", message.getLong("sequence"))) {
                                onFrame(message.getJSONObject("data").toFrame(topic), type == "snapshot")
                            }
                            if (!sequences.hasPending) snapshotDeadline = null
                        }
                    }
                }
                onTimeout((deadline - now).coerceAtLeast(0)) { }
            }
        }
    }

    private fun WebSocket.sendTopics(type: String, topics: Collection<String>) =
        sendJson(JSONObject().put("type", type).put("topics", JSONArray(topics)))

    private fun WebSocket.sendJson(message: JSONObject) {
        if (!send(message.toString())) throw IOException("WebSocket send failed")
    }

    private fun JSONObject.toFrame(topic: String): MarketFrame = when {
        topic == MARKET_TOPIC -> MarketFrame.Summary(toMarketSummary())
        topic == WATCHLIST_TOPIC -> MarketFrame.Watchlist(toWatchlist())
        topic == ACCOUNT_TOPIC -> MarketFrame.Account(toAccount())
        topic == ORDERS_TOPIC -> MarketFrame.Orders(toOrdersSnapshot())
        topic.startsWith("quote:") -> {
            val quote = toQuote()
            if (quoteTopic(quote.instrumentId) != topic) throw IOException("Quote identity mismatch")
            MarketFrame.Price(quote)
        }
        else -> {
            val chart = toCandleSeries()
            if (chart.selection.topic != topic) throw IOException("Chart identity mismatch")
            MarketFrame.Chart(chart)
        }
    }

    private fun JSONObject.streamError(): IOException = when (val code = optString("code")) {
        "SESSION_EXPIRED", "AUTH_REQUIRED" -> StreamAuthenticationExpired()
        else -> IOException("Stream error: $code")
    }
}

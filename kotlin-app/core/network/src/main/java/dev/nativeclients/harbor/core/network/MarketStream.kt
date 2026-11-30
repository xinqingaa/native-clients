package dev.nativeclients.harbor.core.network

import dev.nativeclients.harbor.core.model.CandleSeries
import dev.nativeclients.harbor.core.model.MARKET_TOPIC
import dev.nativeclients.harbor.core.model.MarketSummary
import dev.nativeclients.harbor.core.model.Quote
import dev.nativeclients.harbor.core.model.TopicSequences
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
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import kotlin.time.TimeSource

internal sealed interface MarketFrame {
    data class Price(val value: Quote) : MarketFrame
    data class Chart(val value: CandleSeries) : MarketFrame
    data class Summary(val value: MarketSummary) : MarketFrame
}

class MarketStream(origin: HttpUrl, private val client: () -> OkHttpClient) {
    private val request by lazy {
        Request.Builder().url(origin.newBuilder().addPathSegment("stream").build()).build()
    }

    internal suspend fun receive(
        topics: StateFlow<Set<String>>,
        onHello: (String) -> Unit,
        onSubscriptionsRemoved: (Set<String>) -> Unit,
        onFrame: (MarketFrame, isSnapshot: Boolean) -> Unit,
    ): Unit = coroutineScope {
        val packets = Channel<String>(64)
        val socket = client().newWebSocket(request, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                if (packets.trySend(text).isFailure) {
                    packets.close(IOException("Incoming WebSocket buffer exhausted"))
                    webSocket.cancel()
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, null)
                packets.close(IOException("WebSocket closing: $code"))
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                response?.close()
                packets.close(t)
            }
        })
        val changes = Channel<Set<String>>(Channel.CONFLATED)
        val topicUpdates = launch { topics.collect { changes.send(it) } }
        try {
            val hello = withTimeoutOrNull(8_000) { JSONObject(packets.receive()) }
                ?: throw IOException("WebSocket hello timed out")
            if (hello.getString("type") != "hello") throw IOException("Expected WebSocket hello")
            val epoch = hello.getString("epoch")
            onHello(epoch)
            val heartbeat = hello.getLong("heartbeatInterval").coerceIn(5_000L, 60_000L)
            socket.readFrames(packets, changes, epoch, heartbeat, onSubscriptionsRemoved, onFrame)
        } finally {
            topicUpdates.cancel()
            socket.cancel()
            packets.cancel()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun WebSocket.readFrames(
        packets: ReceiveChannel<String>,
        changes: ReceiveChannel<Set<String>>,
        epoch: String,
        heartbeat: Long,
        onSubscriptionsRemoved: (Set<String>) -> Unit,
        onFrame: (MarketFrame, isSnapshot: Boolean) -> Unit,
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
                        "error" -> throw IOException("Stream error: ${message.optString("code")}")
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
}

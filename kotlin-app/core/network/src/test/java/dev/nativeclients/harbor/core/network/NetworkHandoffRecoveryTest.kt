package dev.nativeclients.harbor.core.network

import dev.nativeclients.harbor.core.model.CandleSeries
import dev.nativeclients.harbor.core.model.ChartSelection
import dev.nativeclients.harbor.core.model.Instrument
import dev.nativeclients.harbor.core.model.MarketSummary
import dev.nativeclients.harbor.core.model.Quote
import dev.nativeclients.harbor.core.model.StreamStatus
import dev.nativeclients.harbor.core.model.WatchlistSeed
import dev.nativeclients.harbor.core.model.quoteTopic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkHandoffRecoveryTest {
    @Test
    fun replacementDefaultRouteCancelsOldSocketAndRecoversFromNewSnapshot() = runBlocking {
        val routes = MutableStateFlow<Long?>(101L)
        val oldSocketCancelled = CompletableDeferred<Unit>()
        val newSocketStarted = CompletableDeferred<Unit>()
        val releaseNewSnapshot = CompletableDeferred<Unit>()
        val instrument = Instrument("HK.00700", "00700", "腾讯控股", "Tencent", "科技", 100)
        val topic = quoteTopic(instrument.id)
        val seedQuote = Quote(instrument.id, "300", "1", "0.33", 1L, "299", "299", "302", "298", 8L, "2400", "299", "301")
        val wifiQuote = seedQuote.copy(price = "301", asOf = 2L)
        val cellularQuote = wifiQuote.copy(price = "302", asOf = 3L)
        val api = object : MarketDataSource {
            override suspend fun loadWatchlistSeed() =
                WatchlistSeed(listOf(instrument), listOf(instrument), mapOf(instrument.id to seedQuote))
            override suspend fun loadMarketSummary() = MarketSummary(true, emptyList())
            override suspend fun loadChart(selection: ChartSelection, limit: Int?) = CandleSeries(selection, emptyList())
            override suspend fun loadFunds(id: String, range: String) = error("Unexpected funds request")
        }
        val connection = MarketConnection { route, topics, _, onHello, _, onFrame ->
            topics.first { topic in it }
            when (route) {
                101L -> try {
                    onHello("wifi")
                    onFrame(MarketFrame.Price(wifiQuote), true)
                    awaitCancellation()
                } finally {
                    oldSocketCancelled.complete(Unit)
                }
                202L -> {
                    onHello("cellular")
                    newSocketStarted.complete(Unit)
                    releaseNewSnapshot.await()
                    onFrame(MarketFrame.Price(cellularQuote), true)
                    awaitCancellation()
                }
                else -> error("Unexpected route $route")
            }
        }

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val store = PublicMarketStore(api, connection, routes, scope)
        try {
            withTimeout(5_000) {
                store.setForeground(true)
                val liveOnWifi = store.state.first { topic in it.liveTopics }
                assertEquals(StreamStatus.CONNECTED, liveOnWifi.status)
                assertEquals(wifiQuote, liveOnWifi.quotes[instrument.id])

                routes.value = 202L
                newSocketStarted.await()
                assertTrue(oldSocketCancelled.isCompleted)
                val handoff = store.state.value
                assertEquals(liveOnWifi.networkGeneration + 1, handoff.networkGeneration)
                assertEquals(StreamStatus.CONNECTING, handoff.status)
                assertEquals(wifiQuote, handoff.quotes[instrument.id])
                assertTrue(handoff.liveTopics.isEmpty())

                releaseNewSnapshot.complete(Unit)
                val liveOnCellular = store.state.first { topic in it.liveTopics }
                assertEquals(StreamStatus.CONNECTED, liveOnCellular.status)
                assertEquals("cellular", liveOnCellular.epoch)
                assertEquals(cellularQuote, liveOnCellular.quotes[instrument.id])
            }
        } finally {
            scope.cancel()
        }
    }
}

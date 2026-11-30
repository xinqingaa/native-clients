package dev.nativeclients.harbor.core.network

import dev.nativeclients.harbor.core.model.Candle
import dev.nativeclients.harbor.core.model.CandleSeries
import dev.nativeclients.harbor.core.model.ChartPeriod
import dev.nativeclients.harbor.core.model.ChartSelection
import dev.nativeclients.harbor.core.model.Quote
import dev.nativeclients.harbor.core.model.StreamStatus
import dev.nativeclients.harbor.core.model.WatchlistSeed
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class BackpressureCoalescingTest {
    @Test
    fun burstPublishesLatestPricePerInstrumentInOneBatch() = withStore(windowMs = 20) {
        val prices = (1..60).map { tick -> price("id-${tick % 3}", tick) }
        val latest = prices.map { it.value }.associateBy { it.instrumentId }

        send(prices)
        store.state.first { it.quotes == latest }

        assertEquals(listOf(latest), quotePublications)
        assertEquals(57L, store.telemetry.value.coalescedFrames)
    }

    @Test
    fun snapshotPublishesImmediatelyAndSupersedesBufferedPrice() = withStore {
        val buffered = price("quote", 1)
        val snapshot = price("quote", 2)
        send(listOf(buffered))
        assertTrue(quotePublications.isEmpty())

        send(listOf(snapshot), isSnapshot = true)
        assertEquals(snapshot.value, store.state.value.quotes["quote"])
        store.setCoalescingEnabled(false)

        assertEquals(listOf(mapOf("quote" to snapshot.value)), quotePublications)
    }

    @Test
    fun disablingFlushesFirstThenPublishesEveryPriceImmediately() = withStore {
        val id = "quote"
        send(listOf(price(id, 1), price(id, 2)))
        assertTrue(quotePublications.isEmpty())
        val merged = store.telemetry.value.coalescedFrames
        assertEquals(1L, merged)

        store.setCoalescingEnabled(false)
        assertFalse(store.telemetry.value.coalescingEnabled)
        assertEquals(price(id, 2).value, store.state.value.quotes[id])
        for (tick in 3..8) {
            val frame = price(id, tick)
            send(listOf(frame))
            assertEquals(frame.value, store.state.value.quotes[id])
        }

        assertEquals((2..8).map { mapOf(id to price(id, it).value) }, quotePublications)
        assertEquals(merged, store.telemetry.value.coalescedFrames)
    }

    @Test
    fun chartSelectionDiscardsOldFramesEvenWhenSwitchingBackBeforeFlush() = withStore {
        val day = ChartSelection("quote", ChartPeriod.DAY)
        val week = ChartSelection("quote", ChartPeriod.WEEK)
        val retainedPrice = price(day.instrumentId, 1)

        store.selectChart(day)
        send(listOf(chart(day, 1), retainedPrice))
        store.selectChart(week)
        send(listOf(chart(day, 2), chart(week, 2)))
        store.selectChart(day)
        store.setCoalescingEnabled(false)

        assertEquals(day, store.state.value.selection)
        assertNull(store.state.value.chart)
        assertFalse(day.topic in store.state.value.liveTopics)
        assertFalse(week.topic in store.state.value.liveTopics)
        assertEquals(retainedPrice.value, store.state.value.quotes[day.instrumentId])

        val currentChart = chart(day, 3)
        send(listOf(currentChart))
        assertEquals(currentChart.value, store.state.value.chart)
    }

    @Test
    fun routeChangeAndBackgroundDiscardPendingPrices() = withStore {
        send(listOf(price("quote", 1)))
        routes.value = 102L
        store.state.first { it.epoch == "102" }
        store.setCoalescingEnabled(false)
        assertTrue(quotePublications.isEmpty())

        store.setCoalescingEnabled(true)
        send(listOf(price("quote", 2)))
        store.setForeground(false)
        store.setCoalescingEnabled(false)
        assertTrue(quotePublications.isEmpty())
    }

    @Test
    fun disconnectDiscardsPendingPricesBeforeRetry() = withStore {
        send(listOf(price("quote", 1)))
        disconnect()
        store.state.first { it.status == StreamStatus.RETRYING }
        store.setCoalescingEnabled(false)

        assertTrue(quotePublications.isEmpty())
    }

    private fun withStore(windowMs: Long = 60_000, test: suspend Fixture.() -> Unit) = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext.job))
        try {
            withTimeout(5_000) { Fixture(scope, windowMs).test() }
        } finally {
            scope.cancel()
        }
    }

    private class Fixture(scope: CoroutineScope, windowMs: Long) {
        private data class Delivery(
            val frames: List<MarketFrame>, val isSnapshot: Boolean, val handled: CompletableDeferred<Unit>,
        )

        val routes = MutableStateFlow<Long?>(101L)
        private val deliveries = Channel<Delivery?>()
        private val api = object : MarketDataSource {
            override suspend fun loadWatchlistSeed() = WatchlistSeed(emptyList(), emptyList(), emptyMap())
            override suspend fun loadMarketSummary(): Nothing = awaitCancellation()
            override suspend fun loadChart(selection: ChartSelection, limit: Int?): Nothing = awaitCancellation()
            override suspend fun loadFunds(id: String, range: String) = error("No funds in this test")
        }
        private val connection = MarketConnection { route, _, _, onHello, _, onFrame ->
            onHello(route.toString())
            for (delivery in deliveries) {
                if (delivery == null) throw IOException("Test socket disconnected")
                for (frame in delivery.frames) onFrame(frame, delivery.isSnapshot)
                delivery.handled.complete(Unit)
            }
        }
        val store = PublicMarketStore(api, connection, routes, scope, coalescingWindowMs = windowMs)
        val quotePublications = mutableListOf<Map<String, Quote>>()

        init {
            // Observe every quote emission inline, including several publications in one receive loop.
            scope.launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                store.state.map { it.quotes }.distinctUntilChanged().collect {
                    if (it.isNotEmpty()) quotePublications.add(it)
                }
            }
            store.setForeground(true)
        }

        suspend fun send(frames: List<MarketFrame>, isSnapshot: Boolean = false) {
            val handled = CompletableDeferred<Unit>()
            deliveries.send(Delivery(frames, isSnapshot, handled))
            handled.await()
        }

        suspend fun disconnect() = deliveries.send(null)
    }

    private fun price(id: String, tick: Int) = MarketFrame.Price(
        Quote(id, tick.toString(), "1", "0.33", tick.toLong(), "10", "10", "70", "1", 8L, "2400", "9", "11"),
    )

    private fun chart(selection: ChartSelection, close: Int) = MarketFrame.Chart(
        CandleSeries(selection, listOf(Candle(1, 1f, 10f, 1f, close.toFloat(), 1))),
    )
}

package dev.nativeclients.harbor.core.network

import dev.nativeclients.harbor.core.model.CandleSeries
import dev.nativeclients.harbor.core.model.ChartSelection
import dev.nativeclients.harbor.core.model.Instrument
import dev.nativeclients.harbor.core.model.MarketSummary
import dev.nativeclients.harbor.core.model.Quote
import dev.nativeclients.harbor.core.model.WatchlistSeed
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class PublicMarketStoreTest {
    @Test
    fun watchlistPublishesWhileMarketSummaryIsBlockedAndSurvivesItsFailure() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val summaryStarted = CompletableDeferred<Unit>()
        val releaseSummary = CompletableDeferred<Unit>()
        val instrument = Instrument("hk-00700", "00700", "腾讯控股", "Tencent", "科技", 100)
        val quote = Quote(instrument.id, "300", "1", "0.33", 1L, "299", "299", "302", "298", 8L, "2400", "299", "301")
        val seed = WatchlistSeed(listOf(instrument), listOf(instrument), mapOf(instrument.id to quote))
        val api = object : MarketDataSource {
            override suspend fun loadWatchlistSeed(): WatchlistSeed {
                summaryStarted.await()
                return seed
            }

            override suspend fun loadMarketSummary(): MarketSummary {
                summaryStarted.complete(Unit)
                releaseSummary.await()
                throw IOException("HTTP 500 for /api/v1/market")
            }

            override suspend fun loadChart(selection: ChartSelection, limit: Int?) = CandleSeries(selection, emptyList())

            override suspend fun loadFunds(id: String, range: String) = error("Funds are not part of startup")
        }

        try {
            withTimeout(5_000) {
                val store = PublicMarketStore(api, stream = null, routes = flowOf(101L), scope = scope)
                store.setForeground(true)
                val firstScreen = store.state.first { it.watchlistLoaded }
                assertEquals(seed.watchlist, firstScreen.watchlist)
                assertEquals(seed.quotes, firstScreen.quotes)
                assertFalse(firstScreen.summaryFailed)
                assertFalse(releaseSummary.isCompleted)

                releaseSummary.complete(Unit)
                val afterFailure = store.state.first { it.summaryFailed }
                assertTrue(afterFailure.watchlistLoaded)
                assertEquals(seed.watchlist, afterFailure.watchlist)
                assertEquals(seed.quotes, afterFailure.quotes)
            }
        } finally {
            scope.cancel()
        }
    }
}

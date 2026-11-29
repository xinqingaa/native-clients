package dev.nativeclients.harbor.market

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.nativeclients.harbor.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.random.Random

class MarketViewModel(application: Application) : AndroidViewModel(application) {
    private val origin = BuildConfig.MARKET_BASE_URL.toHttpUrlOrNull()
    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()
    private val foreground = MutableStateFlow(false)
    private val retry = MutableStateFlow(0)
    private val mutableState = MutableStateFlow(
        MarketState(status = if (origin == null) StreamStatus.UNCONFIGURED else StreamStatus.PAUSED),
    )
    val state = mutableState.asStateFlow()
    private val topics = MutableStateFlow<Set<String>>(emptySet())

    init {
        origin?.let { url ->
            val api = MarketApi(url, http)
            val stream = MarketStream(url, http)
            val connectivity = application.getSystemService(ConnectivityManager::class.java)

            viewModelScope.launch {
                state.map { value ->
                    buildSet {
                        if (value.watchlistLoaded) add(MARKET_TOPIC)
                        value.catalog.forEach { add(quoteTopic(it.id)) }
                        value.selection?.let { add(it.topic) }
                    }
                }.collect { topics.value = it }
            }
            viewModelScope.launch {
                foreground.collectLatest { active ->
                    if (!active) {
                        updateStatus(StreamStatus.PAUSED)
                        return@collectLatest
                    }
                    combine(connectivity.defaultRoutes(), retry) { route, _ -> route }
                        .collectLatest { route ->
                            if (route == null && url.host != "127.0.0.1") {
                                updateStatus(StreamStatus.WAITING_FOR_NETWORK)
                            } else {
                                connect(api, stream)
                            }
                        }
                }
            }
            viewModelScope.launch {
                val selection = state.map { it.selection }.distinctUntilChanged()
                combine(foreground, selection, retry) { active, chart, _ -> chart.takeIf { active } }
                    .collectLatest { chart -> chart?.let { loadChart(api, it) } }
            }
            viewModelScope.launch {
                val instruments = state.map { it.watchlist }.distinctUntilChanged()
                combine(foreground, instruments, retry) { active, watchlist, _ ->
                    if (active) watchlist else emptyList()
                }.collectLatest { watchlist ->
                    withContext(Dispatchers.IO) {
                        watchlist.filterNot { it.id in state.value.sparklines }.forEach { item ->
                            launch {
                                try {
                                    val series = api.loadChart(ChartSelection(item.id, ChartPeriod.MINUTE), limit = 22)
                                    if (series.selection.instrumentId != item.id) throw IOException("Sparkline identity mismatch")
                                    mutableState.update { it.copy(sparklines = it.sparklines + (item.id to series.candles.map(Candle::close))) }
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (error: Exception) {
                                    Log.d("HarborMarket", "Sparkline request failed", error)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    fun setForeground(active: Boolean) {
        foreground.value = active
    }

    fun selectChart(selection: ChartSelection?) {
        mutableState.update { current ->
            if (current.selection == selection) current else current.withSelection(selection)
        }
    }

    suspend fun loadFunds(id: String, range: String): Funds =
        withContext(Dispatchers.IO) {
            val url = origin ?: throw IOException("Market origin is missing")
            MarketApi(url, http).loadFunds(id, range)
        }

    fun retry() {
        retry.update { it + 1 }
    }

    private fun MarketState.withSelection(selection: ChartSelection?): MarketState =
        copy(
            selection = selection,
            chart = null,
            chartFailed = false,
            liveTopics = liveTopics - listOfNotNull(this.selection?.topic),
        )

    private suspend fun connect(api: MarketApi, stream: MarketStream) = withContext(Dispatchers.IO) {
        var backoff = 1_000L
        updateStatus(StreamStatus.CONNECTING)
        while (isActive) {
            try {
                if (!state.value.watchlistLoaded) {
                    val snapshot = api.loadOverview()
                    mutableState.update {
                        it.copy(
                            catalog = snapshot.catalog,
                            watchlist = snapshot.watchlist,
                            quotes = snapshot.quotes,
                            summary = snapshot.summary,
                            watchlistLoaded = true,
                        )
                    }
                }
                stream.receive(topics, onSubscriptionsRemoved = { removed ->
                    mutableState.update { it.copy(liveTopics = it.liveTopics - removed) }
                }) { frame ->
                    applyFrame(frame)
                    val current = state.value
                    if (current.liveTopics.containsAll(topics.value)) backoff = 1_000L
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.d("HarborMarket", "Stream interrupted", error)
                updateStatus(StreamStatus.RETRYING)
                delay(backoff + Random.nextLong(0, minOf(backoff / 3, 2_000L)))
                backoff = minOf(backoff * 2, 28_000L)
                updateStatus(StreamStatus.CONNECTING)
            }
        }
    }

    private suspend fun loadChart(api: MarketApi, selection: ChartSelection) {
        if (state.value.chart?.selection == selection) return
        mutableState.update { if (it.selection == selection) it.copy(chartFailed = false) else it }
        try {
            val series = withContext(Dispatchers.IO) { api.loadChart(selection) }
            if (series.selection != selection) throw IOException("HTTP chart identity mismatch")
            mutableState.update { it.withChartSeed(series) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.d("HarborMarket", "Chart request failed", error)
            mutableState.update {
                if (it.selection == selection && it.chart == null) it.copy(chartFailed = true) else it
            }
        }
    }

    private fun applyFrame(frame: MarketFrame) {
        mutableState.update { current ->
            when (frame) {
                is MarketFrame.Price -> {
                    val quote = frame.value
                    val changed = current.quotes[quote.instrumentId] != quote
                    current.copy(
                        quotes = if (changed) current.quotes + (quote.instrumentId to quote) else current.quotes,
                        liveTopics = current.liveTopics + quoteTopic(quote.instrumentId),
                        status = StreamStatus.CONNECTED,
                    )
                }
                is MarketFrame.Summary -> {
                    val summary = frame.value
                    val mainIndex = summary.indices.firstOrNull()?.value?.toFloatOrNull()
                    val trend = when {
                        mainIndex == null || mainIndex == current.indexTrend.lastOrNull() -> current.indexTrend
                        else -> (current.indexTrend + mainIndex).takeLast(22)
                    }
                    current.copy(
                        summary = summary,
                        indexTrend = trend,
                        liveTopics = current.liveTopics + MARKET_TOPIC,
                        status = StreamStatus.CONNECTED,
                    )
                }
                is MarketFrame.Chart -> {
                    val series = frame.value
                    if (current.selection != series.selection) current else {
                        current.copy(
                            chart = series,
                            chartFailed = false,
                            liveTopics = current.liveTopics + series.selection.topic,
                            status = StreamStatus.CONNECTED,
                        )
                    }
                }
            }
        }
    }

    private fun updateStatus(status: StreamStatus) {
        mutableState.update { it.copy(status = status, liveTopics = emptySet()) }
    }
}

private fun ConnectivityManager.defaultRoutes() = callbackFlow<Network?> {
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            trySend(network)
        }

        override fun onLost(network: Network) {
            trySend(null)
        }
    }
    registerDefaultNetworkCallback(callback, Handler(Looper.getMainLooper()))
    trySend(activeNetwork)
    awaitClose { unregisterNetworkCallback(callback) }
}.distinctUntilChanged()

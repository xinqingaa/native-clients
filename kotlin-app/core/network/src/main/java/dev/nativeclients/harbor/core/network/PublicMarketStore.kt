package dev.nativeclients.harbor.core.network

import dev.nativeclients.harbor.core.model.Candle
import dev.nativeclients.harbor.core.model.ChartPeriod
import dev.nativeclients.harbor.core.model.ChartSelection
import dev.nativeclients.harbor.core.model.Funds
import dev.nativeclients.harbor.core.model.LocalCacheStore
import dev.nativeclients.harbor.core.model.MARKET_TOPIC
import dev.nativeclients.harbor.core.model.MarketState
import dev.nativeclients.harbor.core.model.MarketStore
import dev.nativeclients.harbor.core.model.ORDERS_TOPIC
import dev.nativeclients.harbor.core.model.Quote
import dev.nativeclients.harbor.core.model.StreamStatus
import dev.nativeclients.harbor.core.model.quoteTopic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.random.Random

class PublicMarketStore internal constructor(
    private val api: MarketDataSource?,
    private val connection: MarketConnection?,
    private val routes: Flow<Long?>,
    scope: CoroutineScope,
    private val cache: LocalCacheStore? = null,
    private val sessions: SessionManager? = null,
    private val onFreshQuote: () -> Unit = {},
    private val onDiagnostic: (String, Throwable?) -> Unit = { _, _ -> },
    private val tradeManager: TradeManager? = null,
) : MarketStore {
    constructor(
        api: MarketDataSource?,
        stream: MarketStream?,
        routes: Flow<Long?>,
        scope: CoroutineScope,
        cache: LocalCacheStore? = null,
        sessions: SessionManager? = null,
        onFreshQuote: () -> Unit = {},
        onDiagnostic: (String, Throwable?) -> Unit = { _, _ -> },
        tradeManager: TradeManager? = null,
    ) : this(
        api, stream?.let { MarketConnection(it::receive) }, routes, scope, cache, sessions,
        onFreshQuote, onDiagnostic, tradeManager,
    )

    private val foreground = MutableStateFlow(false)
    private val retry = MutableStateFlow(0)
    private val summaryRetry = MutableStateFlow(0)
    private val mutableState = MutableStateFlow(
        MarketState(status = if (api == null) StreamStatus.UNCONFIGURED else StreamStatus.PAUSED),
    )
    override val state = mutableState.asStateFlow()
    private val topics = MutableStateFlow<Set<String>>(emptySet())
    private val quoteWrites = cache?.let { Channel<Quote>(64, BufferOverflow.DROP_OLDEST) }
    private var networkSeedLoaded = false

    init {
        if (cache != null) {
            scope.launch {
                foreground.first { it }
                cacheAccess("Read public market cache") {
                    cache.loadMarketSeed()?.let { seed ->
                        mutableState.update {
                            if (it.watchlistLoaded) it else it.copy(
                                catalog = seed.catalog, watchlist = seed.watchlist,
                                quotes = seed.quotes, watchlistLoaded = true,
                            )
                        }
                    }
                }
            }
            scope.launch {
                for (quote in checkNotNull(quoteWrites)) {
                    cacheAccess("Write quote cache") { cache.saveQuote(quote) }
                }
            }
        }
        if (api != null) {
            scope.launch {
                state.map { value ->
                    buildSet {
                        if (value.watchlistLoaded) add(MARKET_TOPIC)
                        value.catalog.forEach { add(quoteTopic(it.id)) }
                        value.selection?.let { add(it.topic) }
                    }
                }.distinctUntilChanged().collect { topics.value = it }
            }
            scope.launch { runPublicMarket(api) }
            scope.launch {
                val selection = state.map { it.selection }.distinctUntilChanged()
                combine(foreground, selection, retry) { active, chart, _ -> chart.takeIf { active } }
                    .collectLatest { chart -> chart?.let { loadChart(api, it) } }
            }
            scope.launch {
                val instruments = state.map { it.watchlist }.distinctUntilChanged()
                combine(foreground, instruments, retry) { active, watchlist, _ ->
                    if (active) watchlist else emptyList()
                }.collectLatest { watchlist -> loadSparklines(api, watchlist.map { it.id }) }
            }
        }
    }

    fun setForeground(active: Boolean) {
        foreground.value = active
    }

    override fun selectChart(selection: ChartSelection?) {
        mutableState.update { current ->
            if (current.selection == selection) current else current.copy(
                selection = selection,
                chart = null,
                chartFailed = false,
                liveTopics = current.liveTopics - listOfNotNull(current.selection?.topic),
            )
        }
    }

    override suspend fun loadFunds(id: String, range: String): Funds = withContext(Dispatchers.IO) {
        (api ?: throw IOException("Market origin is missing")).loadFunds(id, range)
    }

    override fun retry() {
        retry.update { it + 1 }
    }

    override fun retryMarketSummary() {
        summaryRetry.update { it + 1 }
    }

    private suspend fun runPublicMarket(api: MarketDataSource) {
        var lastSuccessfulSummaryRequest: Int? = null
        foreground.collectLatest { active ->
            if (!active) {
                updateStatus(StreamStatus.PAUSED)
                return@collectLatest
            }
            routes.distinctUntilChanged().collectLatest route@{ handle ->
                mutableState.update {
                    it.copy(
                        networkGeneration = it.networkGeneration + 1,
                        status = if (handle == null) StreamStatus.WAITING_FOR_NETWORK else StreamStatus.CONNECTING,
                        liveTopics = emptySet(),
                    )
                }
                if (handle == null) return@route
                coroutineScope {
                    launch { retry.collectLatest { loadWatchlist(api) } }
                    launch {
                        summaryRetry.collectLatest { generation ->
                            if (lastSuccessfulSummaryRequest != generation && loadSummary(api)) {
                                lastSuccessfulSummaryRequest = generation
                            }
                        }
                    }
                    connection?.let { socket ->
                        launch {
                            val activeSession = sessions?.activeSession ?: flowOf(null)
                            combine(retry, activeSession) { _, session -> session }
                                .collectLatest { session -> connectForSession(socket, handle, session) }
                        }
                    }
                }
            }
        }
    }

    private suspend fun loadWatchlist(api: MarketDataSource) {
        var backoff = 1_000L
        while (!networkSeedLoaded) {
            if (!state.value.watchlistLoaded) updateStatus(StreamStatus.CONNECTING)
            onDiagnostic("watchlistSeed start", null)
            try {
                val seed = api.loadWatchlistSeed()
                currentCoroutineContext().ensureActive()
                mutableState.update {
                    val quotes = seed.quotes.mapValues { (id, quote) ->
                        val current = it.quotes[id]
                        if (current != null && (quoteTopic(id) in it.liveTopics || current.asOf > quote.asOf)) current
                        else quote
                    }
                    it.copy(
                        catalog = seed.catalog,
                        watchlist = seed.watchlist,
                        quotes = quotes,
                        watchlistLoaded = true,
                    )
                }
                cacheAccess("Write public market cache") { cache?.saveMarketSeed(seed) }
                networkSeedLoaded = true
                onDiagnostic("watchlistSeed ready", null)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                onDiagnostic("watchlistSeed failed", error)
                if (!state.value.watchlistLoaded) updateStatus(StreamStatus.RETRYING)
                delay(retryDelay(backoff))
                backoff = nextBackoff(backoff)
            }
        }
    }

    private suspend fun loadSummary(api: MarketDataSource): Boolean {
        val previous = state.value.summary
        mutableState.update { it.copy(summaryFailed = false) }
        onDiagnostic("marketSummary start", null)
        return try {
            val summary = api.loadMarketSummary()
            mutableState.update {
                // A late HTTP response must not replace a WebSocket update.
                val useSeed = it.summary === previous && MARKET_TOPIC !in it.liveTopics
                it.copy(summary = if (useSeed) summary else it.summary, summaryFailed = false)
            }
            onDiagnostic("marketSummary ready", null)
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            mutableState.update { it.copy(summaryFailed = true) }
            onDiagnostic("marketSummary failed", error)
            false
        }
    }

    private suspend fun connectForSession(stream: MarketConnection, route: Long, session: SessionContainer?) {
        if (session == null) {
            state.first { it.watchlistLoaded }
            connect(stream, route, null)
            return
        }
        val manager = checkNotNull(sessions)
        val socket = session.sessionScope.launch { connect(stream, route, session) }
        try {
            socket.join()
        } finally {
            withContext(NonCancellable) {
                socket.cancelAndJoin()
                manager.markPrivateStale(session.sessionId, true)
            }
        }
    }

    private suspend fun connect(stream: MarketConnection, route: Long, session: SessionContainer?) {
        var backoff = 1_000L
        val requiredPrivateTopics = if (tradeManager == null) PRIVATE_TOPICS - ORDERS_TOPIC else PRIVATE_TOPICS
        updateStatus(StreamStatus.CONNECTING)
        while (currentCoroutineContext().isActive) {
            var socketToken: String? = null
            val privateSnapshots = mutableSetOf<String>()
            val tokenProvider: (suspend () -> String)? = session?.let { captured ->
                { checkNotNull(sessions).accessToken(captured).also { socketToken = it } }
            }
            try {
                stream.receive(
                    route,
                    topics,
                    tokenProvider,
                    onHello = { epoch -> mutableState.update { it.copy(epoch = epoch) } },
                    onSubscriptionsRemoved = { removed ->
                        mutableState.update { it.copy(liveTopics = it.liveTopics - removed) }
                    },
                ) { frame, isSnapshot ->
                    currentCoroutineContext().ensureActive()
                    when (frame) {
                        is MarketFrame.Watchlist -> if (session != null) {
                            sessions?.acceptWatchlist(session.sessionId, frame.value)
                            if (isSnapshot) privateSnapshots.add(WATCHLIST_TOPIC)
                        }
                        is MarketFrame.Account -> if (session != null) {
                            sessions?.acceptAccount(session.sessionId, frame.value)
                            if (isSnapshot) privateSnapshots.add(ACCOUNT_TOPIC)
                        }
                        is MarketFrame.Orders -> if (session != null) {
                            tradeManager?.acceptOrders(session.sessionId, frame.value)
                            if (isSnapshot) privateSnapshots.add(ORDERS_TOPIC)
                        }
                        else -> applyFrame(frame)
                    }
                    val privateReady = session == null || privateSnapshots.containsAll(requiredPrivateTopics)
                    if (session != null && privateReady && isSnapshot) {
                        sessions?.markPrivateStale(session.sessionId, false)
                    }
                    if (isSnapshot && frame is MarketFrame.Price) {
                        quoteWrites?.trySend(frame.value)
                        if (state.value.watchlist.any { it.id == frame.value.instrumentId }) onFreshQuote()
                    }
                    if (privateReady && state.value.liveTopics.containsAll(topics.value)) backoff = 1_000L
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                onDiagnostic("WebSocket interrupted", error)
                updateStatus(StreamStatus.RETRYING)
                if (session != null) {
                    sessions?.markPrivateStale(session.sessionId, true)
                    val rejectedToken = socketToken
                    if (error is StreamAuthenticationExpired && rejectedToken != null) {
                        sessions?.refreshStreamToken(session, rejectedToken)
                    }
                }
                delay(retryDelay(backoff))
                backoff = nextBackoff(backoff)
                updateStatus(StreamStatus.CONNECTING)
            }
        }
    }

    private fun retryDelay(backoff: Long): Long =
        backoff + Random.nextLong(0, minOf(backoff / 3, 2_000L))

    private fun nextBackoff(backoff: Long): Long = minOf(backoff * 2, 28_000L)

    private suspend fun loadChart(api: MarketDataSource, selection: ChartSelection) {
        if (state.value.chart?.selection == selection) return
        mutableState.update { if (it.selection == selection) it.copy(chartFailed = false) else it }
        try {
            val series = api.loadChart(selection)
            if (series.selection != selection) throw IOException("HTTP chart identity mismatch")
            mutableState.update { it.withChartSeed(series) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            onDiagnostic("Chart request failed", error)
            mutableState.update {
                if (it.selection == selection && it.chart == null) it.copy(chartFailed = true) else it
            }
        }
    }

    private suspend fun loadSparklines(api: MarketDataSource, ids: List<String>) = coroutineScope {
        ids.filterNot { it in state.value.sparklines }.forEach { id ->
            launch {
                try {
                    val selection = ChartSelection(id, ChartPeriod.MINUTE)
                    val series = api.loadChart(selection, limit = 22)
                    if (series.selection != selection) throw IOException("Sparkline identity mismatch")
                    mutableState.update { it.copy(sparklines = it.sparklines + (id to series.candles.map(Candle::close))) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    onDiagnostic("Sparkline request failed", error)
                }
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
                is MarketFrame.Watchlist, is MarketFrame.Account, is MarketFrame.Orders -> current
            }
        }
    }

    private suspend fun cacheAccess(task: String, action: suspend () -> Unit) {
        try {
            action()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            onDiagnostic(task, error)
        }
    }

    private fun updateStatus(status: StreamStatus) {
        mutableState.update { it.copy(status = status, liveTopics = emptySet()) }
    }
}

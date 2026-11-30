package dev.nativeclients.harbor.core.network

import dev.nativeclients.harbor.core.model.Candle
import dev.nativeclients.harbor.core.model.CandleSeries
import dev.nativeclients.harbor.core.model.ChartPeriod
import dev.nativeclients.harbor.core.model.ChartSelection
import dev.nativeclients.harbor.core.model.Funds
import dev.nativeclients.harbor.core.model.LocalCacheStore
import dev.nativeclients.harbor.core.model.MARKET_TOPIC
import dev.nativeclients.harbor.core.model.MarketState
import dev.nativeclients.harbor.core.model.MarketStore
import dev.nativeclients.harbor.core.model.MarketSummary
import dev.nativeclients.harbor.core.model.ORDERS_TOPIC
import dev.nativeclients.harbor.core.model.Quote
import dev.nativeclients.harbor.core.model.StreamStatus
import dev.nativeclients.harbor.core.model.StreamTelemetry
import dev.nativeclients.harbor.core.model.quoteTopic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.random.Random

class PublicMarketStore internal constructor(
    private val api: MarketDataSource?,
    private val connection: MarketConnection?,
    private val routes: Flow<Long?>,
    private val scope: CoroutineScope,
    private val cache: LocalCacheStore? = null,
    private val sessions: SessionManager? = null,
    private val onFreshQuote: () -> Unit = {},
    private val onDiagnostic: (String, Throwable?) -> Unit = { _, _ -> },
    private val tradeManager: TradeManager? = null,
    private val coalescingWindowMs: Long = 160L,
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

    // A new lifetime on resume keeps a suspended socket from becoming valid again.
    private class Foreground(val active: Boolean)
    private class StreamLifetime(val visibility: Foreground, val owner: Job, val socket: Job)

    private val foreground = MutableStateFlow(Foreground(false))
    private val retry = MutableStateFlow(0)
    private val summaryRetry = MutableStateFlow(0)
    private val mutableState = MutableStateFlow(
        MarketState(status = if (api == null) StreamStatus.UNCONFIGURED else StreamStatus.PAUSED),
    )
    override val state = mutableState.asStateFlow()
    private val mutableTelemetry = MutableStateFlow(StreamTelemetry())
    override val telemetry = mutableTelemetry.asStateFlow()

    // Serialize frame receipt, publication and invalidation so a drained batch cannot outlive its stream.
    private val frameLock = Any()
    private val coalescer = MarketFrameCoalescer()
    private var flushJob: Job? = null
    private var bufferedStream: StreamLifetime? = null
    private var telemetryJob: Job? = null
    private var lastSampledIncoming = 0L
    private var publishedSinceSample = 0
    private val topics = MutableStateFlow<Set<String>>(emptySet())
    private val quoteWrites = cache?.let { Channel<Quote>(64, BufferOverflow.DROP_OLDEST) }
    private var networkSeedLoaded = false

    init {
        require(coalescingWindowMs > 0)
        if (cache != null) {
            scope.launch {
                foreground.first { it.active }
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
                combine(foreground, selection, retry) { visibility, chart, _ -> chart.takeIf { visibility.active } }
                    .collectLatest { chart -> chart?.let { loadChart(api, it) } }
            }
            scope.launch {
                val instruments = state.map { it.watchlist }.distinctUntilChanged()
                combine(foreground, instruments, retry) { visibility, watchlist, _ ->
                    if (visibility.active) watchlist else emptyList()
                }.collectLatest { watchlist -> loadSparklines(api, watchlist.map { it.id }) }
            }
        }
    }

    fun setForeground(active: Boolean) {
        synchronized(frameLock) {
            if (foreground.value.active == active) return
            if (!active) clearBufferedFrames()
            foreground.value = Foreground(active)
        }
    }

    override fun setCoalescingEnabled(enabled: Boolean) {
        synchronized(frameLock) {
            if (mutableTelemetry.value.coalescingEnabled == enabled) return
            if (!enabled) flushBufferedFrames()
            mutableTelemetry.value = mutableTelemetry.value.copy(coalescingEnabled = enabled)
        }
    }

    override fun selectChart(selection: ChartSelection?) {
        synchronized(frameLock) {
            if (state.value.selection == selection) return
            coalescer.discardChart()
            mutableState.update { current ->
                current.copy(
                    selection = selection,
                    chart = null,
                    chartFailed = false,
                    liveTopics = current.selection?.let { current.liveTopics - it.topic } ?: current.liveTopics,
                )
            }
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
        foreground.collectLatest { visibility ->
            if (!visibility.active) {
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
                                .collectLatest { session -> connectForSession(socket, handle, session, visibility) }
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

    private suspend fun connectForSession(
        stream: MarketConnection, route: Long, session: SessionContainer?, visibility: Foreground,
    ) {
        val owner = currentCoroutineContext().job
        if (session == null) {
            state.first { it.watchlistLoaded }
            connect(stream, route, null, visibility, owner)
            return
        }
        val manager = checkNotNull(sessions)
        val socket = session.sessionScope.launch { connect(stream, route, session, visibility, owner) }
        try {
            socket.join()
        } finally {
            withContext(NonCancellable) {
                socket.cancelAndJoin()
                manager.markPrivateStale(session.sessionId, true)
            }
        }
    }

    private suspend fun connect(
        stream: MarketConnection, route: Long, session: SessionContainer?, visibility: Foreground, owner: Job,
    ) {
        val lifetime = StreamLifetime(visibility, owner, currentCoroutineContext().job)
        var backoff = 1_000L
        val requiredPrivateTopics = if (tradeManager == null) PRIVATE_TOPICS - ORDERS_TOPIC else PRIVATE_TOPICS
        updateStatus(StreamStatus.CONNECTING)
        while (lifetime.isActive()) {
            var socketToken: String? = null
            val privateSnapshots = mutableSetOf<String>()
            val tokenProvider: (suspend () -> String)? = session?.let { captured ->
                { checkNotNull(sessions).accessToken(captured).also { socketToken = it } }
            }
            val interruption = try {
                stream.receive(
                    route,
                    topics,
                    tokenProvider,
                    onHello = { epoch ->
                        synchronized(frameLock) {
                            if (lifetime.isActive()) mutableState.update { it.copy(epoch = epoch) }
                        }
                    },
                    onSubscriptionsRemoved = { removed ->
                        synchronized(frameLock) {
                            if (lifetime.isActive()) {
                                coalescer.discardTopics(removed)
                                mutableState.update { it.copy(liveTopics = it.liveTopics - removed) }
                            }
                        }
                    },
                ) { frame, isSnapshot ->
                    currentCoroutineContext().ensureActive()
                    if (!lifetime.isActive()) return@receive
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
                        is MarketFrame.Public -> if (!acceptPublicFrame(frame, isSnapshot, lifetime)) return@receive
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
                null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                error
            } finally {
                synchronized(frameLock) { clearBufferedFrames() }
            }
            if (interruption != null && lifetime.isActive()) {
                onDiagnostic("WebSocket interrupted", interruption)
                updateStatus(StreamStatus.RETRYING)
                if (session != null) {
                    sessions?.markPrivateStale(session.sessionId, true)
                    val rejectedToken = socketToken
                    if (interruption is StreamAuthenticationExpired && rejectedToken != null) {
                        sessions?.refreshStreamToken(session, rejectedToken)
                    }
                }
                delay(retryDelay(backoff))
                backoff = nextBackoff(backoff)
                updateStatus(StreamStatus.CONNECTING)
            }
        }
    }

    private fun StreamLifetime.isActive(): Boolean =
        visibility === foreground.value && owner.isActive && socket.isActive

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

    private fun acceptPublicFrame(frame: MarketFrame.Public, isSnapshot: Boolean, lifetime: StreamLifetime): Boolean =
        synchronized(frameLock) {
            if (!lifetime.isActive()) return@synchronized false
            val shouldBuffer = !isSnapshot && mutableTelemetry.value.coalescingEnabled
            val buffered = coalescer.record(frame, state.value.selection, buffer = shouldBuffer)
            when {
                isSnapshot -> {
                    coalescer.discardSnapshotTopic(frame)
                    publishFrame(frame)
                }
                !shouldBuffer -> publishFrame(frame)
                buffered -> scheduleFlush(lifetime)
            }
            val coalesced = coalescer.coalescedFrames
            if (coalesced != mutableTelemetry.value.coalescedFrames) {
                mutableTelemetry.value = mutableTelemetry.value.copy(coalescedFrames = coalesced)
            }
            scheduleTelemetry()
            true
        }

    private fun scheduleFlush(lifetime: StreamLifetime) {
        if (flushJob != null) return
        bufferedStream = lifetime
        flushJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            delay(coalescingWindowMs)
            val scheduled = currentCoroutineContext().job
            synchronized(frameLock) {
                if (flushJob === scheduled) {
                    flushJob = null
                    flushBufferedFrames()
                }
            }
        }
    }

    private fun flushBufferedFrames() {
        val batch = if (bufferedStream?.isActive() == true) coalescer.drain() else null
        clearBufferedFrames()
        if (batch != null) publishPublicFrames(batch.quotes.values, batch.summary, batch.chart)
    }

    private fun clearBufferedFrames() {
        flushJob?.cancel()
        flushJob = null
        bufferedStream = null
        coalescer.clear()
    }

    private fun scheduleTelemetry() {
        if (telemetryJob != null) return
        telemetryJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            while (true) {
                delay(1_000)
                val idle = synchronized(frameLock) {
                    val incoming = coalescer.incomingFrames
                    val sampled = mutableTelemetry.value.copy(
                        incomingEventsPerSec = (incoming - lastSampledIncoming).toInt(),
                        publishedBatchesPerSec = publishedSinceSample,
                    )
                    lastSampledIncoming = incoming
                    publishedSinceSample = 0
                    val noActivity = sampled.incomingEventsPerSec == 0 && sampled.publishedBatchesPerSec == 0
                    if (noActivity) telemetryJob = null
                    mutableTelemetry.value = sampled
                    noActivity
                }
                if (idle) break
            }
        }
    }

    private fun publishFrame(frame: MarketFrame.Public) = when (frame) {
        is MarketFrame.Price -> publishPublicFrames(quotes = listOf(frame.value))
        is MarketFrame.Summary -> publishPublicFrames(summary = frame.value)
        is MarketFrame.Chart -> publishPublicFrames(chart = frame.value)
    }

    private fun publishPublicFrames(
        quotes: Collection<Quote> = emptyList(),
        summary: MarketSummary? = null,
        chart: CandleSeries? = null,
    ) {
        var changed = false
        mutableState.update { current ->
            val selectedChart = chart?.takeIf { it.selection == current.selection }
            if (quotes.isEmpty() && summary == null && selectedChart == null) return@update current
            val latestQuotes = if (quotes.any { current.quotes[it.instrumentId] != it }) {
                current.quotes.toMutableMap().apply {
                    for (quote in quotes) put(quote.instrumentId, quote)
                }
            } else current.quotes
            val mainIndex = summary?.indices?.firstOrNull()?.value?.toFloatOrNull()
            val trend = if (mainIndex == null || mainIndex == current.indexTrend.lastOrNull()) {
                current.indexTrend
            } else (current.indexTrend + mainIndex).takeLast(22)
            val liveTopics = buildSet {
                addAll(current.liveTopics)
                for (quote in quotes) add(quoteTopic(quote.instrumentId))
                if (summary != null) add(MARKET_TOPIC)
                if (selectedChart != null) add(selectedChart.selection.topic)
            }
            val next = current.copy(
                quotes = latestQuotes,
                summary = summary ?: current.summary,
                indexTrend = trend,
                chart = selectedChart ?: current.chart,
                chartFailed = selectedChart == null && current.chartFailed,
                liveTopics = liveTopics,
                status = StreamStatus.CONNECTED,
            )
            changed = next != current
            next
        }
        if (changed) {
            publishedSinceSample++
            scheduleTelemetry()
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

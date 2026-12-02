package dev.nativeclients.harbor

import android.app.Application
import dev.nativeclients.harbor.core.chartnative.NativeChartIndicators
import dev.nativeclients.harbor.core.model.AppDependencies
import dev.nativeclients.harbor.core.model.ChartIndicatorCalculator
import dev.nativeclients.harbor.core.model.ChartIndicators
import dev.nativeclients.harbor.core.model.SessionStore
import dev.nativeclients.harbor.core.model.TradeStore
import dev.nativeclients.harbor.core.network.AuthApi
import dev.nativeclients.harbor.core.network.CommunityRepository
import dev.nativeclients.harbor.core.network.MarketApi
import dev.nativeclients.harbor.core.network.MarketStream
import dev.nativeclients.harbor.core.network.PrivateApi
import dev.nativeclients.harbor.core.network.PublicMarketStore
import dev.nativeclients.harbor.core.network.SessionManager
import dev.nativeclients.harbor.core.network.TradeApi
import dev.nativeclients.harbor.core.network.TradeManager
import dev.nativeclients.harbor.core.network.defaultNetworkRoutes
import dev.nativeclients.harbor.core.storage.AppPreferences
import dev.nativeclients.harbor.core.storage.EncryptedCredentialStore
import dev.nativeclients.harbor.core.storage.RoomLocalCacheStore
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient

class AppContainer internal constructor(
    application: Application,
    internal val startupTracker: StartupTracker,
) : AppDependencies {
    private val scope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.IO) }
    private val origin by lazy { BuildConfig.MARKET_BASE_URL.toHttpUrlOrNull() }
    private val http by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .followRedirects(false)
            .build()
    }
    private val cache by lazy { RoomLocalCacheStore(application) }
    private val credentials by lazy { EncryptedCredentialStore(application) }
    private val marketApi by lazy { origin?.let { MarketApi(it, ::http) } }
    private val marketStream by lazy { origin?.let { MarketStream(it, ::http) } }
    private val authApi by lazy { origin?.let { AuthApi(it, ::http) } }
    private val privateApi by lazy { origin?.let { PrivateApi(it, ::http) } }
    private val tradeApi by lazy { origin?.let { TradeApi(it, ::http) } }
    private val sessionManager by lazy {
        SessionManager(authApi, privateApi, credentials, cache, startupTracker::recordTask)
    }
    override val session: SessionStore get() = sessionManager
    override val community by lazy { CommunityRepository(origin, ::http, sessionManager) }
    private val tradeManager by lazy { TradeManager(tradeApi, sessionManager, cache, scope, startupTracker::recordTask) }
    override val trade: TradeStore get() = tradeManager
    override val preferences by lazy { AppPreferences(application) }
    @Volatile internal var nativeChartEnabled = false
    override val chartIndicators = ChartIndicatorCalculator { candles ->
        val engine = if (nativeChartEnabled) NativeChartIndicators else ChartIndicators
        engine.compute(candles)
    }

    override val market: PublicMarketStore by lazy {
        PublicMarketStore(
            api = marketApi,
            stream = marketStream,
            routes = application.defaultNetworkRoutes(allowLoopback = origin?.host in setOf("localhost", "127.0.0.1", "::1")),
            scope = scope,
            cache = cache,
            sessions = sessionManager,
            tradeManager = tradeManager,
            onFreshQuote = startupTracker::markFreshQuote,
            onDiagnostic = startupTracker::recordTask,
        )
    }
    internal val startupGraph by lazy { StartupGraph(scope, preferences, market, sessionManager, startupTracker) }
    internal val devToolsEntry = createDevToolsEntry(this, { origin }, ::http)
}

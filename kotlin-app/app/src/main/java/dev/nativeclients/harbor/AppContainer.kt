package dev.nativeclients.harbor

import android.app.Application
import dev.nativeclients.harbor.core.model.AppDependencies
import dev.nativeclients.harbor.core.network.MarketApi
import dev.nativeclients.harbor.core.network.MarketStream
import dev.nativeclients.harbor.core.network.PublicMarketStore
import dev.nativeclients.harbor.core.network.defaultNetworkRoutes
import dev.nativeclients.harbor.core.storage.AppPreferences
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
    private val marketApi by lazy { origin?.let { MarketApi(it, ::http) } }
    private val marketStream by lazy { origin?.let { MarketStream(it, ::http) } }
    private val preferences by lazy { AppPreferences(application) }

    override val market: PublicMarketStore by lazy {
        PublicMarketStore(
            api = marketApi,
            stream = marketStream,
            routes = application.defaultNetworkRoutes(allowLoopback = origin?.host == "127.0.0.1"),
            scope = scope,
            onFreshQuote = startupTracker::markFreshQuote,
            onDiagnostic = startupTracker::recordTask,
        )
    }
    internal val startupGraph by lazy { StartupGraph(scope, preferences, market, startupTracker) }
    internal val devToolsEntry by lazy {
        createDevToolsEntry(origin, ::http, startupTracker.metrics, preferences, market)
    }
}

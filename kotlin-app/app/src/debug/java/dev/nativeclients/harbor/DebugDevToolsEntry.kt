package dev.nativeclients.harbor

import android.view.ViewGroup
import androidx.lifecycle.LifecycleOwner
import dev.nativeclients.harbor.core.design.DevToolsEntry
import dev.nativeclients.harbor.core.model.MarketStore
import dev.nativeclients.harbor.core.model.SessionStore
import dev.nativeclients.harbor.core.model.StartupMetrics
import dev.nativeclients.harbor.core.network.FaultsApi
import dev.nativeclients.harbor.core.storage.AppPreferences
import dev.nativeclients.harbor.feature.devtools.DevToolsDependencies
import dev.nativeclients.harbor.feature.devtools.DevToolsFragment
import dev.nativeclients.harbor.feature.devtools.installDebugHud
import kotlinx.coroutines.flow.StateFlow
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import dev.nativeclients.harbor.feature.devtools.R as DevToolsR

internal fun createDevToolsEntry(
    origin: HttpUrl?,
    client: () -> OkHttpClient,
    metrics: StateFlow<StartupMetrics>,
    preferences: AppPreferences,
    market: MarketStore,
    session: SessionStore,
): DevToolsEntry = DebugDevToolsEntry(
    origin?.toString(), origin?.let { FaultsApi(it, client) }, metrics, preferences, market, session,
)

internal class DebugDevToolsEntry(
    override val baseUrl: String?,
    override val faultsApi: FaultsApi?,
    override val startupMetrics: StateFlow<StartupMetrics>,
    override val preferences: AppPreferences,
    override val market: MarketStore,
    override val session: SessionStore,
) : DevToolsEntry, DevToolsDependencies {
    override val isAvailable = true
    override val label = DevToolsR.string.developer_options

    override fun createDevToolsFragment() = DevToolsFragment()

    override fun installHud(container: ViewGroup, owner: LifecycleOwner) {
        installDebugHud(container, owner, this)
    }
}

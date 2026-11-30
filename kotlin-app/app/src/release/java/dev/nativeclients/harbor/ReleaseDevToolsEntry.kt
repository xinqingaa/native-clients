package dev.nativeclients.harbor

import dev.nativeclients.harbor.core.design.DevToolsEntry
import dev.nativeclients.harbor.core.model.MarketStore
import dev.nativeclients.harbor.core.model.SessionStore
import dev.nativeclients.harbor.core.model.StartupMetrics
import dev.nativeclients.harbor.core.storage.AppPreferences
import kotlinx.coroutines.flow.StateFlow
import okhttp3.HttpUrl
import okhttp3.OkHttpClient

@Suppress("UNUSED_PARAMETER")
internal fun createDevToolsEntry(
    origin: HttpUrl?,
    client: () -> OkHttpClient,
    metrics: StateFlow<StartupMetrics>,
    preferences: AppPreferences,
    market: MarketStore,
    session: SessionStore,
): DevToolsEntry = ReleaseDevToolsEntry

internal object ReleaseDevToolsEntry : DevToolsEntry {
    override val isAvailable = false
    override fun createDevToolsFragment() = null
}

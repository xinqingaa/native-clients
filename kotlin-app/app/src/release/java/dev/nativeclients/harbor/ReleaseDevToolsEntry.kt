package dev.nativeclients.harbor

import dev.nativeclients.harbor.core.design.DevToolsEntry
import okhttp3.HttpUrl
import okhttp3.OkHttpClient

@Suppress("UNUSED_PARAMETER")
internal fun createDevToolsEntry(
    container: AppContainer,
    origin: () -> HttpUrl?,
    client: () -> OkHttpClient,
): DevToolsEntry = ReleaseDevToolsEntry

internal object ReleaseDevToolsEntry : DevToolsEntry {
    override val isAvailable = false
    override fun createDevToolsFragment() = null
}

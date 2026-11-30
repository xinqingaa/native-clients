package dev.nativeclients.harbor

import dev.nativeclients.harbor.core.network.PublicMarketStore
import dev.nativeclients.harbor.core.network.SessionManager
import dev.nativeclients.harbor.core.storage.AppPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal class StartupGraph(
    scope: CoroutineScope,
    preferences: AppPreferences,
    market: PublicMarketStore,
    session: SessionManager,
    private val tracker: StartupTracker,
) {
    private val firstFrame = MutableStateFlow(false)
    private val foreground = MutableStateFlow(false)

    init {
        // First frame -> preferences. Disk reads stay on the process IO scope.
        scope.launch {
            firstFrame.first { it }
            tracker.recordTask("preferences start")
            preferences.load()
            tracker.recordTask("preferences ready")
        }

        scope.launch {
            firstFrame.first { it }
            session.restore()
        }

        // First frame + foreground -> public market DAG. The store owns its cancellable branches.
        scope.launch {
            combine(firstFrame, foreground) { drawn, active -> drawn && active }
                .collect(market::setForeground)
        }
    }

    fun onFirstFrame() {
        tracker.markTtid()
        firstFrame.value = true
    }

    fun setForeground(active: Boolean) {
        foreground.value = active
    }
}

package dev.nativeclients.harbor.feature.devtools

import android.app.Activity
import android.content.Context
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dev.nativeclients.harbor.core.model.MarketStore
import dev.nativeclients.harbor.core.model.SessionState
import dev.nativeclients.harbor.core.model.SessionStore
import dev.nativeclients.harbor.core.model.StartupMetrics
import dev.nativeclients.harbor.core.model.StreamStatus
import dev.nativeclients.harbor.core.model.StreamTelemetry
import dev.nativeclients.harbor.core.network.FaultsApi
import dev.nativeclients.harbor.core.storage.AppPreferences
import dev.nativeclients.harbor.feature.devtools.databinding.DebugHudBinding
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import dev.nativeclients.harbor.core.design.R as DesignR

interface DevToolsDependencies {
    val startupMetrics: StateFlow<StartupMetrics>
    val market: MarketStore
    val session: SessionStore
    val preferences: AppPreferences
    val baseUrl: String?
    val faultsApi: FaultsApi?
}

fun installDebugHud(container: ViewGroup, owner: LifecycleOwner, dependencies: DevToolsDependencies) {
    val frameMetrics = (owner as Activity).window.frameMetricsTracker(owner)
    val hud by lazy {
        DebugHudBinding.inflate(LayoutInflater.from(container.context), container, true).root
    }
    owner.lifecycleScope.launch {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            dependencies.preferences.debugHudEnabled.collectLatest { enabled ->
                container.isVisible = enabled
                if (!enabled) return@collectLatest
                val rates = dependencies.market.telemetry.distinctUntilChanged { before, after ->
                    before.incomingEventsPerSec == after.incomingEventsPerSec &&
                        before.publishedBatchesPerSec == after.publishedBatchesPerSec
                }
                val jank = frameMetrics.snapshot.map { it.slowPercent.roundToInt() }.distinctUntilChanged()
                combine(
                    dependencies.market.streamMetrics(),
                    dependencies.startupMetrics,
                    dependencies.session.sessionState,
                    rates,
                    jank,
                    ::HudSnapshot,
                ).collect { (stream, startup, session, telemetry, slowPercent) ->
                    val dash = hud.context.getString(DesignR.string.dash)
                    hud.text = hud.context.getString(
                        R.string.hud_metrics,
                        startup.ttidMs?.toString() ?: dash,
                        startup.ttfdMs?.toString() ?: dash,
                        stream.label(hud.context),
                        session.debugLabel(hud.context),
                        stream.networkGeneration,
                        telemetry.incomingEventsPerSec,
                        telemetry.publishedBatchesPerSec,
                        slowPercent,
                    )
                }
            }
        }
    }
}

private data class HudSnapshot(
    val stream: StreamMetrics,
    val startup: StartupMetrics,
    val session: SessionState,
    val telemetry: StreamTelemetry,
    val slowPercent: Int,
)

internal fun MarketStore.streamMetrics() =
    state.map { StreamMetrics(it.status, it.epoch, it.liveTopics.size, it.networkGeneration) }.distinctUntilChanged()

internal data class StreamMetrics(
    val status: StreamStatus,
    val epoch: String?,
    val subscriptions: Int,
    val networkGeneration: Long,
) {
    fun label(context: Context): String =
        context.getString(R.string.stream_metrics, status.name, epoch ?: context.getText(DesignR.string.dash), subscriptions)
}

internal fun SessionState.debugLabel(context: Context): String = when (this) {
    SessionState.Guest -> context.getString(R.string.session_guest)
    is SessionState.Authenticated -> context.getString(R.string.session_id, sessionId)
}

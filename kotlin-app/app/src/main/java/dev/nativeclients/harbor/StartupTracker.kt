package dev.nativeclients.harbor

import android.os.SystemClock
import android.util.Log
import dev.nativeclients.harbor.core.model.StartupMetrics
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class StartupTracker {
    private var start = 0L
    private val mutableMetrics = MutableStateFlow(StartupMetrics())
    val metrics = mutableMetrics.asStateFlow()

    fun markAppCreate() {
        start = SystemClock.elapsedRealtime()
        recordTask("appCreate")
    }

    fun markActivityCreate() = mark("activityCreate", StartupMetrics::activityCreateMs) { copy(activityCreateMs = it) }
    fun markTtid() = mark("TTID", StartupMetrics::ttidMs) { copy(ttidMs = it) }
    fun markTtfd() = mark("TTFD", StartupMetrics::ttfdMs) { copy(ttfdMs = it) }

    fun markFreshQuote() {
        mark("FreshQuote", StartupMetrics::freshQuoteMs) { copy(freshQuoteMs = it) }
    }

    private inline fun mark(
        name: String,
        timeOf: (StartupMetrics) -> Long?,
        update: StartupMetrics.(Long) -> StartupMetrics,
    ): Boolean {
        val elapsed = elapsedMs()
        while (true) {
            val previous = mutableMetrics.value
            if (timeOf(previous) != null) return false
            if (mutableMetrics.compareAndSet(previous, previous.update(elapsed))) {
                Log.d(TAG, "$name +${elapsed}ms")
                return true
            }
        }
    }

    fun recordTask(name: String, error: Throwable? = null) {
        Log.d(TAG, "$name +${elapsedMs()}ms", error)
    }

    private fun elapsedMs() = SystemClock.elapsedRealtime() - start

    private companion object {
        const val TAG = "HarborStartup"
    }
}

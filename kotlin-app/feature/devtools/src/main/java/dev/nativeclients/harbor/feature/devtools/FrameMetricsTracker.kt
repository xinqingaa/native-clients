package dev.nativeclients.harbor.feature.devtools

import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.Window
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Arrays

internal data class FrameMetricsSnapshot(
    val totalFrames: Int = 0,
    val slowFrames: Int = 0,
    val frozenFrames: Int = 0,
    val slowPercent: Double = 0.0,
    val p95Ms: Double = 0.0,
    val framesPerSecond: Int = 0,
)

internal class FrameMetricsTracker(private val window: Window) : DefaultLifecycleObserver {
    private val thread = HandlerThread("HarborFrameMetrics")
    private var handler: Handler? = null
    private val lock = Any()
    private var listener: Window.OnFrameMetricsAvailableListener? = null
    private val durations = LongArray(120)
    private val sortedDurations = LongArray(durations.size)
    private var nextIndex = 0
    private var count = 0
    private var resetAtNanos = 0L
    private var reportPending = false
    private var reportStartedAtMs = 0L
    private var framesSinceReport = 0
    private val mutableSnapshot = MutableStateFlow(FrameMetricsSnapshot())
    val snapshot = mutableSnapshot.asStateFlow()

    // Report once per second while frames arrive so the HUD does not redraw at frame rate.
    private val report = Runnable {
        synchronized(lock) {
            reportPending = false
            if (listener == null || count == 0) return@synchronized
            var slow = 0
            var frozen = 0
            for (index in 0 until count) {
                val duration = durations[index]
                if (duration > 16_670_000L) slow++
                if (duration > 700_000_000L) frozen++
            }
            System.arraycopy(durations, 0, sortedDurations, 0, count)
            Arrays.sort(sortedDurations, 0, count)
            val p95 = sortedDurations[(95 * count + 99) / 100 - 1]
            val elapsedMs = (SystemClock.elapsedRealtime() - reportStartedAtMs).coerceAtLeast(1L)
            val fps = ((framesSinceReport * 1_000L + elapsedMs / 2) / elapsedMs).toInt()
            framesSinceReport = 0
            mutableSnapshot.value = FrameMetricsSnapshot(
                count, slow, frozen, 100.0 * slow / count, p95 / 1_000_000.0, fps,
            )
        }
    }

    override fun onStart(owner: LifecycleOwner) {
        val worker = handler ?: Handler(thread.also { it.start() }.looper).also { handler = it }
        val registration = object : Window.OnFrameMetricsAvailableListener {
            override fun onFrameMetricsAvailable(window: Window, metrics: FrameMetrics, dropCountSinceLastInvocation: Int) {
                synchronized(lock) {
                    if (listener !== this) return
                    if (resetAtNanos != 0L) {
                        val intendedVsync = metrics.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP)
                        if (intendedVsync > 0L && intendedVsync < resetAtNanos) return
                    }
                    val duration = metrics.getMetric(FrameMetrics.TOTAL_DURATION)
                    if (duration < 0) return
                    durations[nextIndex] = duration
                    nextIndex = (nextIndex + 1) % durations.size
                    if (count < durations.size) count++
                    framesSinceReport++
                    if (!reportPending) {
                        reportStartedAtMs = SystemClock.elapsedRealtime()
                        reportPending = worker.postDelayed(report, 1_000)
                    }
                }
            }
        }
        synchronized(lock) { listener = registration }
        window.addOnFrameMetricsAvailableListener(registration, worker)
    }

    override fun onStop(owner: LifecycleOwner) {
        val registration = synchronized(lock) {
            val current = listener
            listener = null
            cancelReport()
            current
        }
        registration?.let(window::removeOnFrameMetricsAvailableListener)
    }

    override fun onDestroy(owner: LifecycleOwner) {
        thread.quitSafely()
        handler = null
        window.decorView.setTag(R.id.frame_metrics_tracker, null)
        owner.lifecycle.removeObserver(this)
    }

    fun reset() {
        synchronized(lock) {
            resetAtNanos = System.nanoTime()
            nextIndex = 0
            count = 0
            cancelReport()
            mutableSnapshot.value = FrameMetricsSnapshot()
        }
    }

    private fun cancelReport() {
        handler?.removeCallbacks(report)
        reportPending = false
        framesSinceReport = 0
    }
}

internal fun Window.frameMetricsTracker(owner: LifecycleOwner): FrameMetricsTracker {
    val decor = decorView
    return (decor.getTag(R.id.frame_metrics_tracker) as? FrameMetricsTracker) ?: FrameMetricsTracker(this).also {
        decor.setTag(R.id.frame_metrics_tracker, it)
        owner.lifecycle.addObserver(it)
    }
}

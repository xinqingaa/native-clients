package dev.nativeclients.harbor.feature.devtools

import android.os.Handler
import android.os.Looper
import android.os.StrictMode
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

fun installStrictMode() {
    check(Looper.myLooper() == Looper.getMainLooper())
    StrictMode.setThreadPolicy(
        StrictMode.ThreadPolicy.Builder()
            .detectDiskReads()
            .detectDiskWrites()
            .detectNetwork()
            .penaltyLog()
            .build(),
    )
    StrictMode.setVmPolicy(
        StrictMode.VmPolicy.Builder()
            .detectLeakedClosableObjects()
            .detectActivityLeaks()
            .penaltyLog()
            .build(),
    )
}

data class MainThreadStallSnapshot(
    val stallCount: Int = 0,
    val lastStallMs: Long = 0,
    val lastStackSummary: String = "",
)

class MainThreadStallWatchdog {
    private val mainLooper = Looper.getMainLooper()
    private val handler = Handler(mainLooper)
    private val updates = MutableStateFlow(MainThreadStallSnapshot())
    val snapshot = updates.asStateFlow()

    @Volatile private var consumedAt = PENDING
    private val heartbeat = Runnable { consumedAt = SystemClock.uptimeMillis() }
    private val worker = Thread(::watch, TAG).apply { isDaemon = true }

    fun start() = worker.start()

    private fun watch() {
        while (!Thread.currentThread().isInterrupted) {
            consumedAt = PENDING
            val postedAt = SystemClock.uptimeMillis()
            if (!handler.post(heartbeat)) return

            // 每次只保留一条待处理心跳。卡顿期间持续轮询，恢复后再投递下一条。
            var sampled: MainThreadStallSnapshot? = null
            while (!Thread.currentThread().isInterrupted) {
                SystemClock.sleep(POLL_INTERVAL_MS)
                val acknowledgedAt = consumedAt
                if (acknowledgedAt != PENDING) {
                    sampled?.let { updates.value = it.copy(lastStallMs = acknowledgedAt - postedAt) }
                    break
                }
                val elapsed = SystemClock.uptimeMillis() - postedAt
                if (elapsed >= STALL_THRESHOLD_MS && sampled == null) {
                    sampled = capture(elapsed)
                }
            }
        }
    }

    private fun capture(elapsed: Long): MainThreadStallSnapshot {
        val timestamp = System.currentTimeMillis()
        val frames = mainLooper.thread.stackTrace.take(12)
        Log.w(TAG, "main thread stalled ${elapsed}ms, epochMs=$timestamp\n" +
            frames.joinToString("\n") { "  at $it" })
        return MainThreadStallSnapshot(
            stallCount = updates.value.stallCount + 1,
            lastStallMs = elapsed,
            lastStackSummary = frames.joinToString("\n") {
                "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}"
            },
        ).also { updates.value = it }
    }

    private companion object {
        const val TAG = "HarborStall"
        const val POLL_INTERVAL_MS = 50L
        const val STALL_THRESHOLD_MS = 150L
        const val PENDING = -1L
    }
}

package dev.nativeclients.harbor.feature.community

import dev.nativeclients.harbor.core.model.RoadshowVideo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

internal fun prefetchWindowIds(
    videos: List<RoadshowVideo>,
    current: Int,
    ahead: Int = 3,
): List<RoadshowVideo> {
    if (current !in videos.indices || ahead <= 0) return emptyList()
    val first = current + 1
    return videos.subList(first, first + minOf(ahead, videos.size - first))
}

/** The playback controller updates this queue on the main thread. */
internal class RoadshowPrefetchQueue(
    private val dataSources: RoadshowCacheDataSources,
    private val onReady: (videoId: String, cachedBytes: Long) -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var jobs = linkedMapOf<String, Job>()
    private var worker: Job? = null

    fun updateWindow(videos: List<RoadshowVideo>) {
        if (videos.map { it.id } == jobs.keys.toList()) return

        val previous = jobs
        jobs = linkedMapOf()
        for (video in videos) {
            jobs[video.id] = previous.remove(video.id) ?: scope.launch(start = CoroutineStart.LAZY) {
                val cachedBytes = dataSources.prefetchPrefix(video.videoUrl)
                if (cachedBytes >= PREFETCH_BYTES) onReady(video.id, cachedBytes)
            }
        }
        previous.values.forEach { it.cancel() }

        if (jobs.isNotEmpty() && worker?.isActive != true) {
            worker = scope.launch {
                while (true) {
                    val next = jobs.values.firstOrNull { !it.isCompleted } ?: break
                    // Joining a lazy job starts it and waits for its HTTP read to finish or cancel.
                    next.join()
                }
            }
        }
    }

    fun close() {
        scope.cancel()
        jobs.clear()
    }
}

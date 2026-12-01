package dev.nativeclients.harbor.feature.community

import android.content.Context
import android.os.SystemClock
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.preload.DefaultPreloadManager
import dev.nativeclients.harbor.core.model.RoadshowVideo
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

internal fun neighborPreloadMs(index: Int, current: Int, currentReady: Boolean): Long =
    if (currentReady && index == current + 1) 1_500 else 0

internal fun trackedVideoIndices(size: Int, current: Int): IntRange =
    (current - 1).coerceAtLeast(0)..(current + 1).coerceAtMost(size - 1)

internal fun shouldShowBuffering(
    isBuffering: Boolean,
    paused: Boolean,
    failed: Boolean,
    bufferingSinceMs: Long?,
    nowMs: Long,
    delayMs: Long = 350L,
): Boolean = isBuffering && !paused && !failed && bufferingSinceMs != null && nowMs - bufferingSinceMs >= delayMs

internal data class PlaybackState(
    val firstFrame: Boolean = false,
    val paused: Boolean = false,
    val buffering: Boolean = false,
    val failed: Boolean = false,
    val position: Long = 0,
    val buffered: Long = 0,
    val duration: Long = 0,
)

@androidx.annotation.OptIn(UnstableApi::class)
internal class RoadshowPlayback(context: Context) {
    private val appContext = context.applicationContext
    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()
    private val dataSources = RoadshowCacheDataSources(appContext, client)
    private val prefetch = RoadshowPrefetchQueue(dataSources, ::onPrefetchReady)
    private val tracked = mutableMapOf<Int, MediaItem>()
    private var videos = emptyList<RoadshowVideo>()
    private var playingIndex = -1
    private var currentReady = false
    private var nextCachedId: String? = null
    private val builder = DefaultPreloadManager.Builder(appContext) { index: Int ->
        val prefixReady = nextCachedId != null && nextCachedId == tracked[index]?.mediaId
        val duration = neighborPreloadMs(index, playingIndex, currentReady && prefixReady)
        if (duration > 0) DefaultPreloadManager.PreloadStatus.specifiedRangeLoaded(duration)
        else DefaultPreloadManager.PreloadStatus.PRELOAD_STATUS_NOT_PRELOADED
    }
        .setMediaSourceFactory(DefaultMediaSourceFactory(dataSources.factory))
        .setLoadControl(DefaultLoadControl.Builder()
            .setBufferDurationsMs(4000, 9000, 450, 900)
            .setPlayerTargetBufferBytes("preload", 4 * 1024 * 1024)
            .build())
    private val manager = builder.build().also(CommunityMediaHooks::observePreloads)
    private val available = ArrayDeque<ExoPlayer>()
    private var created = 0
    private var active: Active? = null

    fun attach(
        videos: List<RoadshowVideo>,
        index: Int,
        holder: RoadshowHolder,
        previous: PlaybackMark?,
    ) {
        val video = videos[index]
        val player = acquire()
        val mark = previous?.takeIf { it.id == video.id }
        val session = Active(video, holder, player, mark?.paused == true)
        active = session
        this.videos = videos
        playingIndex = index
        holder.attachPlayer(player)
        player.addListener(session)
        player.addAnalyticsListener(session)
        trackWindow(videos)
        val media = checkNotNull(tracked[index])
        val mediaSource = manager.getMediaSource(media)
        val start = mark?.position ?: 0
        if (mediaSource == null) player.setMediaItem(media, start)
        else player.setMediaSource(mediaSource, start)
        player.playWhenReady = !session.paused
        player.prepare()
        manager.invalidate()
        session.render()
    }

    fun updateWindow(videos: List<RoadshowVideo>) {
        this.videos = videos
        if (playingIndex in videos.indices && trackWindow(videos)) manager.invalidate()
        active?.let(::refreshPreload)
    }

    private fun trackWindow(videos: List<RoadshowVideo>): Boolean {
        var changed = false
        val indices = trackedVideoIndices(videos.size, playingIndex)
        val entries = tracked.toMap()
        for ((index, media) in entries) {
            if (index !in indices || media.mediaId != videos[index].id) {
                manager.remove(media)
                tracked.remove(index)
                changed = true
            }
        }
        for (index in indices) {
            if (index !in tracked) {
                val video = videos[index]
                val media = MediaItem.Builder().setMediaId(video.id).setUri(video.videoUrl).build()
                manager.add(media, index)
                tracked[index] = media
                changed = true
            }
        }
        manager.setCurrentPlayingIndex(playingIndex)
        return changed
    }

    fun suspendWhileDragging(dragging: Boolean) {
        active?.let { it.player.playWhenReady = !dragging && !it.paused }
    }

    fun tap() {
        val current = active ?: return
        if (current.failed) {
            current.failed = false
            current.firstFrame = false
            current.startedAt = CommunityMediaHooks.startVideoClock()
            current.player.prepare()
        } else {
            current.paused = !current.paused
            current.player.playWhenReady = !current.paused
        }
        current.render()
    }

    fun updateProgress() {
        val current = active ?: return
        refreshPreload(current)
        current.render()
    }

    fun detach(): PlaybackMark? {
        val session = active ?: return null
        active = null
        playingIndex = -1
        currentReady = false
        nextCachedId = null
        prefetch.updateWindow(emptyList())
        val player = session.player
        val mark = PlaybackMark(session.video.id, player.currentPosition, session.paused)
        player.removeListener(session)
        player.removeAnalyticsListener(session)
        player.pause()
        session.holder.detachPlayer()
        player.stop()
        player.clearMediaItems()
        available.addLast(player)
        return mark
    }

    fun close() {
        detach()
        prefetch.close()
        available.forEach(ExoPlayer::release)
        available.clear()
        manager.release()
        tracked.clear()
        client.dispatcher.cancelAll()
        client.connectionPool.evictAll()
        CommunityMediaHooks.poolReleased(created)
    }

    private fun acquire(): ExoPlayer {
        val pooled = available.removeFirstOrNull()
        if (pooled != null) return pooled
        check(created < 2) { "Roadshow player pool exhausted" }
        created++
        return builder.buildExoPlayer().apply {
            repeatMode = Player.REPEAT_MODE_ONE
            setAudioAttributes(AudioAttributes.DEFAULT, true)
            setHandleAudioBecomingNoisy(true)
        }
    }

    private fun refreshPreload(session: Active) {
        val ready = !session.failed && session.player.playbackState == Player.STATE_READY &&
            (session.firstFrame || session.player.totalBufferedDuration >= 1_800 || session.player.bufferedPercentage >= 95)
        val enabled = ready && CommunityMediaHooks.preloadEnabled()
        if (currentReady != enabled) {
            currentReady = enabled
            if (!enabled) nextCachedId = null
            manager.invalidate()
        }
        prefetch.updateWindow(if (enabled) prefetchWindowIds(videos, playingIndex) else emptyList())
    }

    private fun onPrefetchReady(videoId: String, cachedBytes: Long) {
        CommunityMediaHooks.prefetchReady(videoId, cachedBytes)
        if (currentReady && videoId == tracked[playingIndex + 1]?.mediaId && videoId != nextCachedId) {
            nextCachedId = videoId
            manager.invalidate()
        }
    }

    private inner class Active(
        val video: RoadshowVideo,
        val holder: RoadshowHolder,
        val player: ExoPlayer,
        var paused: Boolean,
    ) : Player.Listener, AnalyticsListener {
        var startedAt = CommunityMediaHooks.startVideoClock()
        var firstFrame = false
        var failed = false
        private var bufferingSinceMs: Long? = null
        private var decoder: String? = null

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (active !== this) return
            refreshPreload(this)
            render()
        }

        override fun onPlayerError(error: PlaybackException) {
            if (active !== this) return
            failed = true
            refreshPreload(this)
            CommunityMediaHooks.playbackError(video.id, error.errorCodeName)
            render()
        }

        override fun onVideoDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
            if (active === this) decoder = decoderName
        }

        override fun onRenderedFirstFrame(eventTime: AnalyticsListener.EventTime, output: Any, renderTimeMs: Long) {
            if (active !== this || firstFrame || player.currentMediaItem?.mediaId != video.id) return
            if (!eventTime.timeline.isEmpty &&
                eventTime.timeline.getWindow(eventTime.windowIndex, Timeline.Window()).mediaItem.mediaId != video.id
            ) return
            firstFrame = true
            CommunityMediaHooks.firstFrame(holder, video.id, startedAt, renderTimeMs, decoder, player)
            refreshPreload(this)
            render()
        }

        fun render() {
            val now = SystemClock.elapsedRealtime()
            val waiting = player.playbackState == Player.STATE_BUFFERING || !firstFrame
            bufferingSinceMs = if (waiting && !paused && !failed) bufferingSinceMs ?: now else null
            holder.renderPlayback(PlaybackState(
                firstFrame = firstFrame,
                paused = paused,
                buffering = shouldShowBuffering(waiting, paused, failed, bufferingSinceMs, now),
                failed = failed,
                position = player.currentPosition,
                buffered = player.bufferedPosition,
                duration = player.duration.takeIf { it > 0 } ?: video.durationMs,
            ))
        }
    }
}

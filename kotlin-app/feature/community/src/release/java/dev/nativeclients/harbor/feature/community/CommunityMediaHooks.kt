package dev.nativeclients.harbor.feature.community

import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.preload.DefaultPreloadManager
import android.widget.FrameLayout
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import dev.nativeclients.harbor.core.model.CommunityImage

@Suppress("UNUSED_PARAMETER")
@androidx.annotation.OptIn(UnstableApi::class)
internal object CommunityMediaHooks {
    fun startVideoClock() = 0L
    fun observePreloads(manager: DefaultPreloadManager) = Unit
    fun preloadEnabled() = true
    fun prefetchReady(videoId: String, cachedBytes: Long) = Unit
    fun playerView(inflater: LayoutInflater, parent: ViewGroup) =
        inflater.inflate(R.layout.roadshow_player, parent, false) as PlayerView
    fun firstFrame(holder: RoadshowHolder, id: String, startedAt: Long, renderedAt: Long, decoder: String?, player: Player) = Unit
    fun playbackError(id: String, code: String) = Unit
    fun poolReleased(count: Int) = Unit
    fun videoLabel(parent: LinearLayout, label: String) = Unit
    fun clearVideoLabel(parent: LinearLayout) = Unit

    fun useSharedPool() = true
    fun tileUrl(image: CommunityImage, dark: Boolean) = image.thumbnail(dark)
    fun configureTile(request: ImageRequest.Builder) = Unit
    fun imageLoaded(tile: FrameLayout, image: CommunityImage, result: SuccessResult) = Unit
    fun clearImageLabel(tile: FrameLayout) = Unit
}

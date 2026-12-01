package dev.nativeclients.harbor.feature.community

import android.graphics.Color
import android.util.Log
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.source.preload.PreloadManagerListener
import android.view.Gravity
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.preload.DefaultPreloadManager
import android.widget.FrameLayout
import android.widget.TextView
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import dev.nativeclients.harbor.core.model.CommunityImage

object CommunityLab {
    var imageBaseline = false
    var cache = true
    var sharedPool = true
    var preload = true
    var texture = false
    var hud = false
}

@androidx.annotation.OptIn(UnstableApi::class)
internal object CommunityMediaHooks {
    fun startVideoClock() = SystemClock.elapsedRealtime()
    fun observePreloads(manager: DefaultPreloadManager) {
        manager.addListener(object : PreloadManagerListener {
            override fun onCompleted(mediaItem: MediaItem) {
                Log.d("HarborRoadshow", "preloadReady id=${mediaItem.mediaId}")
            }
        })
    }
    fun preloadEnabled() = CommunityLab.preload
    fun prefetchReady(videoId: String, cachedBytes: Long) {
        Log.d("HarborRoadshow", "prefetchReady id=$videoId cachedBytes=$cachedBytes")
    }
    fun playerView(inflater: LayoutInflater, parent: ViewGroup) =
        inflater.inflate(if (CommunityLab.texture) R.layout.roadshow_texture_player else R.layout.roadshow_player, parent, false) as PlayerView

    fun firstFrame(holder: RoadshowHolder, id: String, startedAt: Long, renderedAt: Long, decoder: String?, player: Player) {
        val ms = (renderedAt - startedAt).coerceAtLeast(0)
        val surface = if (CommunityLab.texture) "TextureView" else "SurfaceView"
        Log.d("HarborRoadshow", "firstFrame id=$id ms=$ms preload=${CommunityLab.preload} surface=$surface player=${System.identityHashCode(player)} decoder=$decoder")
        if (CommunityLab.hud) holder.showTechnicalLabel("$ms ms · $surface · ${decoder ?: "Media3"}")
    }

    fun playbackError(id: String, code: String) { Log.d("HarborRoadshow", "playbackError id=$id code=$code") }
    fun poolReleased(count: Int) { Log.d("HarborRoadshow", "released players=$count") }
    fun videoLabel(parent: LinearLayout, label: String) {
        clearVideoLabel(parent)
        val view = TextView(parent.context).apply {
            tag = videoLabelTag
            text = label
            textSize = 10f
            setTextColor(0xFF93C5FD.toInt())
            setPadding(6, 3, 6, 3)
            background = tintShape(0xB80F172A.toInt(), context.dp(6).toFloat())
        }
        parent.addView(view, 0, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = parent.context.dp(8) })
    }
    fun clearVideoLabel(parent: LinearLayout) {
        parent.findViewWithTag<TextView>(videoLabelTag)?.let(parent::removeView)
    }

    private const val videoLabelTag = "harbor-video-metrics"

    fun useSharedPool() = CommunityLab.sharedPool
    fun tileUrl(image: CommunityImage, dark: Boolean) =
        if (CommunityLab.imageBaseline) image.original(dark) else image.thumbnail(dark)

    fun configureTile(request: ImageRequest.Builder) {
        if (CommunityLab.imageBaseline) request.size(coil3.size.Size.ORIGINAL)
        if (!CommunityLab.cache) {
            request.memoryCachePolicy(CachePolicy.DISABLED)
            request.diskCachePolicy(CachePolicy.DISABLED)
        }
    }

    fun imageLoaded(tile: FrameLayout, image: CommunityImage, result: SuccessResult) {
        if (!CommunityLab.hud) return
        clearImageLabel(tile)
        val label = "${result.image.width}×${result.image.height} · ${result.dataSource}"
        Log.d("HarborCommunityImages", "${image.title} · $label")
        val badge = TextView(tile.context).apply {
            tag = imageLabelTag
            text = label
            textSize = 9f
            setPadding(4, 1, 4, 1)
            setTextColor(Color.WHITE)
            setBackgroundColor(0x99000000.toInt())
        }
        tile.addView(badge, FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.BOTTOM))
    }

    fun clearImageLabel(tile: FrameLayout) {
        tile.findViewWithTag<TextView>(imageLabelTag)?.let(tile::removeView)
    }

    private const val imageLabelTag = "harbor-image-size"
}

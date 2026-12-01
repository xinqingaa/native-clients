package dev.nativeclients.harbor.feature.community

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.isVisible
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import coil3.load
import coil3.request.Disposable
import dev.nativeclients.harbor.core.design.HarborHost
import dev.nativeclients.harbor.core.model.CommunityFlag
import dev.nativeclients.harbor.core.model.MarketState
import dev.nativeclients.harbor.core.model.PriceColorScheme
import dev.nativeclients.harbor.core.model.RoadshowVideo
import dev.nativeclients.harbor.feature.community.databinding.RowRoadshowVideoBinding
import java.text.NumberFormat
import dev.nativeclients.harbor.core.design.R as DesignR

@androidx.annotation.OptIn(UnstableApi::class)
internal class RoadshowView(
    private val root: LinearLayout,
    private val model: CommunityViewModel,
    host: HarborHost,
) {
    private val ctx = root.context
    private val pager = ViewPager2(ctx).apply {
        orientation = ViewPager2.ORIENTATION_VERTICAL
        offscreenPageLimit = 1
    }
    private val adapter = RoadshowAdapter(
        market = host.dependencies.market.state.value,
        scheme = host.dependencies.preferences.priceColorScheme.value,
        onBound = { root.post(activate) },
        actions = ::act,
    )
    private val status = TextView(ctx).apply {
        gravity = Gravity.CENTER
        textSize = 13f
        setTextColor(Color.WHITE)
        setPadding(ctx.dp(15), ctx.dp(9), ctx.dp(15), ctx.dp(9))
        background = tintShape(0xB7141B29.toInt(), ctx.dp(10).toFloat())
        setOnClickListener { model.dispatch(CommunityAction.LoadPage) }
    }
    private val paginationRetry = TextView(ctx).apply {
        setText(R.string.community_roadshow_retry)
        gravity = Gravity.CENTER
        textSize = 12f
        setTextColor(Color.WHITE)
        setPadding(ctx.dp(16), ctx.dp(8), ctx.dp(16), ctx.dp(8))
        minHeight = ctx.dp(48)
        background = tintShape(0xFF141B29.toInt(), ctx.dp(100).toFloat())
        isVisible = false
        setOnClickListener { model.dispatch(CommunityAction.LoadPage) }
    }
    private var playable: RoadshowPlayback? = null
    private var activeHolder: RoadshowHolder? = null
    private var activeId: String? = null
    private var page: FeedPage<RoadshowVideo> = FeedPage()
    private var visible = false
    private var restore = true
    private var closed = false
    private val activate = Runnable { activateCurrent() }
    private val progress = object : Runnable {
        override fun run() {
            if (!visible || closed) return
            playable?.updateProgress()
            root.postDelayed(this, 200)
        }
    }
    private val callback = object : ViewPager2.OnPageChangeCallback() {
        override fun onPageSelected(position: Int) {
            renderPaginationRetry()
            if (pager.scrollState == ViewPager2.SCROLL_STATE_IDLE) root.post(activate)
        }

        override fun onPageScrollStateChanged(state: Int) {
            playable?.suspendWhileDragging(state != ViewPager2.SCROLL_STATE_IDLE)
            renderPaginationRetry()
            if (state == ViewPager2.SCROLL_STATE_IDLE) activateCurrent()
        }
    }

    init {
        pager.adapter = adapter
        (pager.getChildAt(0) as RecyclerView).itemAnimator = null
        val stage = FrameLayout(ctx).apply {
            addView(pager, FrameLayout.LayoutParams(-1, -1))
            addView(status, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        }
        root.addView(stage, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(paginationRetry, LinearLayout.LayoutParams(-2, -2).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = ctx.dp(4)
            bottomMargin = ctx.dp(4)
        })
        pager.registerOnPageChangeCallback(callback)
    }

    fun setVisible(value: Boolean) {
        if (visible == value || closed) return
        visible = value
        if (value) {
            root.post(activate)
            root.post(progress)
        } else {
            root.removeCallbacks(progress)
            releasePlayback()
        }
    }

    fun updateMarket(market: MarketState, scheme: PriceColorScheme) = adapter.updateMarket(market, scheme)

    fun render(value: FeedPage<RoadshowVideo>) {
        page = value
        val empty = value.items.isEmpty()
        status.text = when {
            value.failed -> "视频加载失败 · 重试"
            value.loaded -> ctx.getText(R.string.community_video_empty)
            else -> "正在加载路演…"
        }
        status.isVisible = empty
        status.isClickable = value.failed
        renderPaginationRetry()
        adapter.submitList(value.items) {
            if (closed) return@submitList
            if (restore && value.items.isNotEmpty()) {
                val id = model.playbackMark?.id
                val index = value.items.indexOfFirst { it.id == id }
                if (index >= 0) {
                    pager.setCurrentItem(index, false)
                    restore = false
                } else if (id != null && value.nextCursor != null && !value.failed) {
                    model.dispatch(CommunityAction.LoadPage)
                    return@submitList
                } else {
                    restore = false
                }
            }
            renderPaginationRetry()
            playable?.updateWindow(value.items)
            if (empty) releasePlayback() else root.post(activate)
        }
    }

    private fun renderPaginationRetry() {
        if (pager.scrollState != ViewPager2.SCROLL_STATE_IDLE) {
            // Keep the pager height steady until the swipe settles.
            if (paginationRetry.isVisible) paginationRetry.visibility = View.INVISIBLE
            return
        }
        paginationRetry.isVisible = page.failed && page.nextCursor != null &&
            page.items.isNotEmpty() && adapter.itemCount == page.items.size &&
            pager.currentItem == page.items.lastIndex
    }

    private fun activateCurrent() {
        if (!visible || closed || restore || pager.scrollState != ViewPager2.SCROLL_STATE_IDLE) return
        val index = pager.currentItem
        val video = adapter.currentList.getOrNull(index) ?: return
        val holder = (pager.getChildAt(0) as RecyclerView).findViewHolderForAdapterPosition(index) as? RoadshowHolder ?: return
        if (holder.video?.id != video.id) return
        if (activeHolder !== holder || activeId != video.id) {
            deactivate()
            val playback = playable ?: RoadshowPlayback(ctx).also { playable = it }
            activeId = video.id
            activeHolder = holder
            playback.attach(adapter.currentList, index, holder, model.playbackMark)
        }
        if (index >= page.items.size - 3 && adapter.itemCount == page.items.size &&
            page.nextCursor != null && !page.loading && !page.failed
        ) model.dispatch(CommunityAction.LoadPage)
    }

    private fun releasePlayback() {
        deactivate()
        playable?.close()
        playable = null
    }

    private fun deactivate() {
        playable?.detach()?.let { model.playbackMark = it }
        activeId = null
        activeHolder = null
    }

    private fun act(action: RoadshowAction, video: RoadshowVideo) {
        when (action) {
            RoadshowAction.PLAY -> if (activeId == video.id && pager.scrollState == ViewPager2.SCROLL_STATE_IDLE) playable?.tap()
            RoadshowAction.LIKE -> model.dispatch(CommunityAction.ChangeFlag(CommunityFlag.LIKE_VIDEO, video.id, !video.liked))
            RoadshowAction.COMMENTS -> Toast.makeText(ctx, "评论区 (${video.commentCount})", Toast.LENGTH_SHORT).show()
            RoadshowAction.INSTRUMENT -> model.dispatch(CommunityAction.OpenInstrument(video.instrumentId))
        }
    }

    fun close() {
        if (closed) return
        setVisible(false)
        closed = true
        root.removeCallbacks(activate)
        pager.unregisterOnPageChangeCallback(callback)
        pager.adapter = null
        root.removeAllViews()
    }
}

internal enum class RoadshowAction { PLAY, LIKE, COMMENTS, INSTRUMENT }

private class RoadshowAdapter(
    private var market: MarketState,
    private var scheme: PriceColorScheme,
    private val onBound: () -> Unit,
    private val actions: (RoadshowAction, RoadshowVideo) -> Unit,
) : ListAdapter<RoadshowVideo, RoadshowHolder>(VideoDiff) {
    private val attached = mutableSetOf<RoadshowHolder>()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        RoadshowHolder(RowRoadshowVideoBinding.inflate(LayoutInflater.from(parent.context), parent, false), actions)

    override fun onBindViewHolder(holder: RoadshowHolder, position: Int) {
        holder.bind(getItem(position))
        holder.renderQuote(market, scheme)
        onBound()
    }

    override fun onViewAttachedToWindow(holder: RoadshowHolder) {
        attached += holder
        holder.loadCover()
        onBound()
    }

    override fun onViewDetachedFromWindow(holder: RoadshowHolder) {
        attached -= holder
        holder.clearCover()
    }

    override fun onViewRecycled(holder: RoadshowHolder) = holder.recycle()

    fun updateMarket(value: MarketState, color: PriceColorScheme) {
        market = value
        scheme = color
        attached.forEach { it.renderQuote(market, scheme) }
    }
}

private object VideoDiff : DiffUtil.ItemCallback<RoadshowVideo>() {
    override fun areItemsTheSame(old: RoadshowVideo, new: RoadshowVideo) = old.id == new.id
    override fun areContentsTheSame(old: RoadshowVideo, new: RoadshowVideo) = old == new
}

@androidx.annotation.OptIn(UnstableApi::class)
internal class RoadshowHolder(
    private val views: RowRoadshowVideoBinding,
    private val action: (RoadshowAction, RoadshowVideo) -> Unit,
) : RecyclerView.ViewHolder(views.root) {
    private val ctx = views.root.context
    private var player: PlayerView? = null
    private var coverRequest: Disposable? = null
    private var quoteLabel: Triple<String, String, Int>? = null
    var video: RoadshowVideo? = null
        private set

    private val like = railButton("♥", RoadshowAction.LIKE)
    private val comments = railButton("💬", RoadshowAction.COMMENTS)
    private val chart = railButton("↗", RoadshowAction.INSTRUMENT)

    init {
        views.playTap.setOnClickListener { fire(RoadshowAction.PLAY) }
        views.ticker.setOnClickListener { fire(RoadshowAction.INSTRUMENT) }
        views.ticker.background = tintShape(0xD1111827.toInt(), ctx.dp(9).toFloat()).apply {
            setStroke(1, 0x29FFFFFF)
        }
        views.playIcon.background = tintShape(0x7A000000, ctx.dp(60).toFloat())
        views.playerStatus.background = tintShape(0xB7141B29.toInt(), ctx.dp(10).toFloat())
        chart.label.text = "行情"
    }

    fun bind(item: RoadshowVideo) {
        val changed = video?.id != item.id
        video = item
        views.author.text = "@${item.author}"
        views.caption.text = item.title
        like.label.text = NumberFormat.getIntegerInstance().format(item.likeCount)
        like.host.contentDescription = if (item.liked) "取消点赞" else "点赞"
        like.icon.setTextColor(if (item.liked) 0xFFF0525E.toInt() else Color.WHITE)
        like.icon.background = tintShape(if (item.liked) 0x38F0525E else 0x24FFFFFF, ctx.dp(50).toFloat())
        comments.label.text = NumberFormat.getIntegerInstance().format(item.commentCount)
        if (changed) {
            quoteLabel = null
            clearCover()
            views.cover.isVisible = true
            views.playIcon.isVisible = false
            views.playerStatus.isVisible = false
            if (itemView.isAttachedToWindow) loadCover()
        }
    }

    fun loadCover() {
        val item = video ?: return
        if (coverRequest == null) coverRequest = views.cover.load(item.coverUrl)
    }

    fun clearCover() {
        coverRequest?.dispose()
        coverRequest = null
        views.cover.setImageDrawable(null)
    }

    fun attachPlayer(active: Player) {
        val view = player ?: CommunityMediaHooks.playerView(LayoutInflater.from(ctx), views.playerSurface).also {
            views.playerSurface.addView(it, FrameLayout.LayoutParams(-1, -1))
            player = it
        }
        views.cover.isVisible = true
        view.isVisible = true
        view.player = active
    }

    fun detachPlayer() {
        player?.player = null
        player?.isVisible = false
        views.cover.isVisible = true
        views.playerStatus.isVisible = false
        views.playIcon.isVisible = false
        CommunityMediaHooks.clearVideoLabel(views.captionBlock)
    }

    fun recycle() {
        clearCover()
        // The playback controller releases its lease on page selection and view exit.
        detachPlayer()
        video = null
    }

    fun renderQuote(market: MarketState, scheme: PriceColorScheme) {
        val item = video ?: return
        val id = item.instrumentId
        val quote = market.quotes[id]
        val name = market.catalog.firstOrNull { it.id == id }?.name ?: id
        val price = quote?.let { "  ${it.price}  ${it.changePercent.signedPercent()}" }.orEmpty()
        val color = quote?.let { ctx.quoteColor(it.changePercent, scheme) } ?: Color.WHITE
        val next = Triple(name, price, color)
        if (quoteLabel == next) return
        quoteLabel = next
        val quoteText = SpannableStringBuilder(name)
        if (price.isNotEmpty()) quoteText.append(price, ForegroundColorSpan(color), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        quoteText.append("  行情 ›", ForegroundColorSpan(ctx.getColor(DesignR.color.roadshow_link)), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        views.ticker.text = quoteText
    }

    fun renderPlayback(state: PlaybackState) {
        views.cover.isVisible = !state.firstFrame || state.failed
        views.playIcon.isVisible = state.paused && !state.failed
        views.playTap.contentDescription = if (state.paused) "播放视频" else "暂停视频"
        views.playerStatus.isVisible = state.failed || state.buffering && !state.paused
        if (views.playerStatus.isVisible) {
            views.playerStatus.text = if (state.failed) "播放失败 · 重试" else if (state.firstFrame) "缓冲中…" else "正在缓冲…"
            views.playerStatus.setOnClickListener(if (state.failed) View.OnClickListener { fire(RoadshowAction.PLAY) } else null)
            views.playerStatus.isClickable = state.failed
        }
        val width = views.progress.width
        if (state.duration > 0 && width > 0) {
            progressWidth(views.buffered, width, state.buffered, state.duration)
            progressWidth(views.played, width, state.position, state.duration)
        }
    }

    fun showTechnicalLabel(text: String) = CommunityMediaHooks.videoLabel(views.captionBlock, text)

    private fun progressWidth(view: View, width: Int, position: Long, duration: Long) {
        val target = ((position.coerceIn(0, duration).toDouble() / duration) * width).toInt()
        if (view.layoutParams.width != target) view.layoutParams = view.layoutParams.apply { this.width = target }
    }

    private fun fire(which: RoadshowAction) { video?.let { action(which, it) } }

    private data class Rail(val host: LinearLayout, val icon: TextView, val label: TextView)

    private fun railButton(symbol: String, which: RoadshowAction): Rail {
        val host = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setOnClickListener { fire(which) }
        }
        val icon = TextView(ctx).apply {
            gravity = Gravity.CENTER
            text = symbol
            textSize = 17f
            setTextColor(Color.WHITE)
            background = tintShape(0x24FFFFFF, ctx.dp(50).toFloat())
        }
        val label = TextView(ctx).apply {
            gravity = Gravity.CENTER
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            fontFeatureSettings = "tnum"
            setTextColor(Color.WHITE)
            setShadowLayer(3f, 0f, 1f, Color.BLACK)
        }
        host.addView(icon, LinearLayout.LayoutParams(ctx.dp(42), ctx.dp(42)))
        host.addView(label, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dp(4) })
        views.rail.addView(host, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = if (views.rail.childCount == 0) 0 else ctx.dp(16)
        })
        return Rail(host, icon, label)
    }
}

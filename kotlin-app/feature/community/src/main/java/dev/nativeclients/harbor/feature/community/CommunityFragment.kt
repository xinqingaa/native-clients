package dev.nativeclients.harbor.feature.community

import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputFilter
import android.view.GestureDetector
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import coil3.load
import coil3.request.Disposable
import dev.nativeclients.harbor.core.design.HarborHost
import dev.nativeclients.harbor.core.model.CommunityFilter
import dev.nativeclients.harbor.core.model.CommunityImage
import dev.nativeclients.harbor.feature.community.databinding.DialogCommunityPreviewBinding
import dev.nativeclients.harbor.feature.community.databinding.FragmentCommunityBinding
import dev.nativeclients.harbor.feature.community.databinding.PageCommunityPreviewBinding
import kotlinx.coroutines.launch
import dev.nativeclients.harbor.core.design.R as DesignR

class CommunityFragment : Fragment(R.layout.fragment_community) {
    private val host get() = requireActivity() as HarborHost
    private val model by viewModels<CommunityViewModel> {
        viewModelFactory {
            initializer {
                CommunityViewModel(host.dependencies.community, host.dependencies.session.sessionState, createSavedStateHandle())
            }
        }
    }
    private var binding: FragmentCommunityBinding? = null
    private var roadshow: RoadshowView? = null
    private var mediaVisible = false
    private var sheet: CommunitySheet? = null
    private var preview: CommunityPreview? = null
    private var filter: CommunityFilter? = null
    private var renderedTab: CommunityTab? = null
    private var restoringAnchor = false

    val isRoadshowSelected: Boolean
        get() = (renderedTab ?: if (isAdded) model.state.value.tab else null) == CommunityTab.VIDEO

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val views = FragmentCommunityBinding.bind(view)
        binding = views
        filter = null
        renderedTab = null
        restoringAnchor = false
        val dark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val adapter = CommunityPostAdapter(dark, model::dispatch)
        val footer = FeedFooter { model.dispatch(CommunityAction.LoadPage) }
        val layout = LinearLayoutManager(requireContext())
        views.posts.layoutManager = layout
        views.posts.itemAnimator = null
        views.posts.adapter = ConcatAdapter(adapter, footer)
        val selectors = CommunityFilter.entries.associateWith { category ->
            val label = layoutInflater.inflate(R.layout.community_filter, views.filters, false) as TextView
            label.text = when (category) {
                CommunityFilter.RECOMMEND -> "推荐"
                CommunityFilter.FOLLOWING -> "关注"
                CommunityFilter.RESEARCH -> "研报"
                CommunityFilter.SHOWCASE -> "晒单"
                CommunityFilter.TRENDING -> "热议"
            }
            label.setOnClickListener { model.dispatch(CommunityAction.SelectFilter(category)) }
            views.filters.addView(label)
            label
        }
        views.publish.chip(true)
        views.publish.setOnClickListener { model.dispatch(CommunityAction.OpenComposer) }
        views.feed.setOnClickListener { model.dispatch(CommunityAction.SelectTab(CommunityTab.FEED)) }
        views.video.setOnClickListener { model.dispatch(CommunityAction.SelectTab(CommunityTab.VIDEO)) }
        views.posts.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                val current = model.state.value
                if (dy > 0 && current.tab == CommunityTab.FEED && !current.posts.failed &&
                    current.posts.nextCursor != null && layout.findLastVisibleItemPosition() >= adapter.itemCount - 2
                ) model.dispatch(CommunityAction.LoadPage)
            }
        })

        fun render(state: CommunityUiState) {
            val video = state.tab == CommunityTab.VIDEO
            val tabChanged = renderedTab != state.tab
            renderedTab = state.tab
            if (tabChanged) {
                views.feedContent.isVisible = !video
                views.videoContent.isVisible = video
                views.publish.isVisible = !video
                views.segments.check(if (video) R.id.video else R.id.feed)
                views.feed.setTypeface(Typeface.DEFAULT, if (video) Typeface.NORMAL else Typeface.BOLD)
                views.video.setTypeface(Typeface.DEFAULT, if (video) Typeface.BOLD else Typeface.NORMAL)
                val ink = resources.getColorStateList(if (video) R.color.community_tab_ink_video else R.color.community_tab_ink, requireContext().theme)
                val selector = if (video) R.drawable.community_tab_indicator_video else R.drawable.community_tab_indicator
                for (tab in listOf(views.feed, views.video)) {
                    tab.setTextColor(ink)
                    tab.setBackgroundResource(selector)
                }
                views.header.background = if (video) GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(0xAD000000.toInt(), Color.TRANSPARENT)) else ColorDrawable(requireContext().getColor(DesignR.color.raised))
                host.onCommunityAppearanceChanged()
            }
            if (video && roadshow == null) {
                roadshow = RoadshowView(views.videoContent, model, host).also { it.setVisible(mediaVisible) }
            } else if (!video) {
                roadshow?.close()
                roadshow = null
            }
            roadshow?.render(state.videos)
            if (filter != state.filter) {
                if (filter != null) restoringAnchor = false
                filter = state.filter
                selectors.forEach { (category, button) -> button.chip(category == state.filter) }
            }
            adapter.submitList(state.posts.items) {
                if (state.posts.items.isNotEmpty() && !restoringAnchor) {
                    restoringAnchor = true
                    layout.scrollToPositionWithOffset(model.postAnchor.coerceAtMost(adapter.itemCount - 1), model.postOffset)
                }
            }
            footer.render(state.posts)
            renderSheet(state)
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { model.state.collect(::render) }
                launch {
                    host.dependencies.market.state.collect {
                        adapter.updateMarket(it)
                        roadshow?.updateMarket(it, host.dependencies.preferences.priceColorScheme.value)
                    }
                }
                launch {
                    host.dependencies.preferences.priceColorScheme.collect {
                        roadshow?.updateMarket(host.dependencies.market.state.value, it)
                    }
                }
                launch { model.effects.collect { effect -> handleEffect(effect, dark) } }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        model.dispatch(CommunityAction.Visible(true))
    }

    override fun onResume() {
        super.onResume()
        mediaVisible = true
        roadshow?.setVisible(true)
    }

    override fun onPause() {
        mediaVisible = false
        roadshow?.setVisible(false)
        super.onPause()
    }

    override fun onStop() {
        val posts = binding?.posts
        val layout = posts?.layoutManager as? LinearLayoutManager
        val position = layout?.findFirstVisibleItemPosition() ?: RecyclerView.NO_POSITION
        if (position != RecyclerView.NO_POSITION) {
            model.postAnchor = position
            model.postOffset = layout?.findViewByPosition(position)?.top ?: 0
        }
        model.dispatch(CommunityAction.Visible(false))
        super.onStop()
    }

    override fun onDestroyView() {
        sheet?.close()
        sheet = null
        preview?.close()
        roadshow?.close()
        roadshow = null
        binding?.posts?.adapter = null
        binding = null
        super.onDestroyView()
    }

    private fun handleEffect(effect: CommunityEffect, dark: Boolean) {
        when (effect) {
            is CommunityEffect.Login -> {
                host.navigator.openAuth { model.dispatch(effect.retry) }
            }
            is CommunityEffect.Instrument -> {
                val instrument = host.dependencies.market.state.value.catalog.firstOrNull { it.id == effect.id }
                if (instrument == null) message("行情资料暂不可用，请稍后重试") else host.navigator.openDetail(instrument)
            }
            is CommunityEffect.Preview -> showPreview(effect.images, effect.index, dark)
            is CommunityEffect.Copy -> {
                val clipboard = requireContext().getSystemService(ClipboardManager::class.java)
                clipboard.setPrimaryClip(ClipData.newPlainText("海港动态", effect.url))
                if (android.os.Build.VERSION.SDK_INT < 33) message("已复制帖子链接")
            }
            is CommunityEffect.Message -> message(effect.text)
        }
    }

    private fun message(text: String) = Toast.makeText(requireContext(), text, Toast.LENGTH_SHORT).show()

    private fun renderSheet(state: CommunityUiState) {
        val dialog = state.dialog
        if (dialog == null) {
            sheet?.close()
            sheet = null
            return
        }
        val key = (dialog as? CommunityDialog.Comments)?.postId ?: "compose"
        val active = sheet?.takeIf { it.key == key } ?: CommunitySheet(requireContext(), key, model::dispatch).also {
            sheet?.close()
            sheet = it
        }
        active.render(dialog, state.writing)
    }

    private fun showPreview(images: List<CommunityImage>, index: Int, dark: Boolean) {
        preview?.close()
        val gallery = CommunityPreview(requireContext(), images, dark) { preview = null }
        preview = gallery
        gallery.show(index)
    }
}

private class CommunityPreview(
    private val context: Context,
    private val images: List<CommunityImage>,
    dark: Boolean,
    private val onClosed: () -> Unit,
) {
    private val dialog = Dialog(context, android.R.style.Theme_Material_NoActionBar)
    private val views = DialogCommunityPreviewBinding.inflate(dialog.layoutInflater)
    private val callback = object : ViewPager2.OnPageChangeCallback() {
        override fun onPageSelected(position: Int) = renderPage(position)
    }
    private var closed = false

    init {
        views.pager.adapter = PreviewAdapter(images, dark, ::close)
        views.close.setOnClickListener { close() }
        ViewCompat.setOnApplyWindowInsetsListener(views.root) { view, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            insets
        }
        dialog.setContentView(views.root)
        dialog.setOnDismissListener { close() }
    }

    fun show(index: Int) {
        views.pager.registerOnPageChangeCallback(callback)
        views.pager.setCurrentItem(index, false)
        renderPage(index)
        dialog.window?.let { WindowCompat.setDecorFitsSystemWindows(it, false) }
        dialog.show()
        dialog.window?.let { window ->
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            WindowCompat.getInsetsController(window, window.decorView).apply {
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    private fun renderPage(position: Int) {
        val image = images[position]
        views.pageNumber.text = context.getString(R.string.community_preview_page, position + 1, images.size)
        views.caption.text = context.getString(R.string.community_preview_caption, image.title, image.subtitle)
    }

    fun close() {
        if (closed) return
        closed = true
        views.pager.unregisterOnPageChangeCallback(callback)
        views.pager.adapter = null
        dialog.setOnDismissListener(null)
        dialog.dismiss()
        onClosed()
    }
}

private class PreviewAdapter(
    private val images: List<CommunityImage>,
    private val dark: Boolean,
    private val close: () -> Unit,
) : RecyclerView.Adapter<PreviewAdapter.Holder>() {
    override fun getItemCount() = images.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(PageCommunityPreviewBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(images[position])
        if (holder.itemView.isAttachedToWindow) holder.load()
    }

    override fun onViewAttachedToWindow(holder: Holder) = holder.load()
    override fun onViewDetachedFromWindow(holder: Holder) = holder.clear()
    override fun onViewRecycled(holder: Holder) = holder.clear()

    inner class Holder(private val views: PageCommunityPreviewBinding) : RecyclerView.ViewHolder(views.root) {
        private var image: CommunityImage? = null
        private var request: Disposable? = null

        init {
            views.root.setOnClickListener { close() }
            val backgroundTap = GestureDetector(views.root.context, object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(event: MotionEvent) = true

                override fun onSingleTapUp(event: MotionEvent): Boolean {
                    val artwork = views.artwork
                    val bounds = artwork.drawable?.bounds?.let(::RectF)
                    if (bounds != null) {
                        artwork.imageMatrix.mapRect(bounds)
                        bounds.offset(
                            (artwork.left + artwork.paddingLeft).toFloat(),
                            (artwork.top + artwork.paddingTop).toFloat(),
                        )
                        if (bounds.contains(event.x, event.y)) return true
                    }
                    return views.root.performClick()
                }
            })
            views.root.setOnTouchListener { _, event ->
                backgroundTap.onTouchEvent(event)
                true
            }
            views.retry.chip(true)
            views.retry.setOnClickListener {
                clear()
                load()
            }
        }

        fun bind(value: CommunityImage) {
            clear()
            image = value
            views.artwork.contentDescription = value.title
        }

        fun load() {
            val current = image ?: return
            if (request != null) return
            request = views.artwork.load(current.original(dark)) {
                listener(onError = { _, _ -> views.retry.isVisible = true })
            }
        }

        fun clear() {
            request?.dispose()
            request = null
            views.artwork.setImageDrawable(null)
            views.retry.isVisible = false
        }
    }
}

private class FeedFooter(private val load: () -> Unit) : RecyclerView.Adapter<FeedFooter.Holder>() {
    private var label = ""
    private var actionable = false
    fun render(page: FeedPage<*>) {
        val next = when {
            page.loading -> "正在加载…"
            page.failed -> if (page.items.isEmpty()) "动态加载失败 · 重试" else "加载更多失败 · 重试"
            !page.loaded -> ""
            page.items.isEmpty() -> "暂无社区动态"
            page.nextCursor != null -> "加载更多动态"
            else -> "已看完全部动态"
        }
        if (next == label) return
        label = next
        actionable = page.failed || page.nextCursor != null && !page.loading
        notifyItemChanged(0)
    }
    override fun getItemCount() = 1
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val ctx = parent.context
        val root = FrameLayout(ctx).apply {
            layoutParams = RecyclerView.LayoutParams(-1, -2)
            setPadding(ctx.dp(12), ctx.dp(12), ctx.dp(12), ctx.dp(24))
        }
        val label = TextView(ctx).apply {
            textSize = 12f
            gravity = Gravity.CENTER
            minHeight = ctx.dp(32)
            setPadding(ctx.dp(11), 0, ctx.dp(11), 0)
        }
        root.addView(label, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        return Holder(root, label)
    }
    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.label.text = label
        holder.label.chip(false)
        if (!actionable) {
            holder.label.background = null
            holder.label.setTextColor(holder.label.context.getColor(DesignR.color.ink_muted))
        }
        holder.label.setOnClickListener(if (actionable) View.OnClickListener { load() } else null)
        holder.label.isClickable = actionable
    }
    class Holder(view: View, val label: TextView) : RecyclerView.ViewHolder(view)
}

private class CommunitySheet(
    private val ctx: Context,
    val key: String,
    private val dispatch: (CommunityAction) -> Unit,
) {
    private val composer = key == "compose"
    private val dialog = Dialog(ctx)
    private val container = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(ctx.dp(16), ctx.dp(14), ctx.dp(16), ctx.dp(16))
        background = tintShape(ctx.getColor(DesignR.color.raised), ctx.dp(16).toFloat())
    }
    private val title = TextView(ctx).apply {
        textSize = 17f
        setTypeface(null, Typeface.BOLD)
        setTextColor(ctx.getColor(DesignR.color.ink))

    }
    private val commentList = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val input = EditText(ctx).apply {
        hint = if (composer) "分享港股观点，用 \$HK.00700\$ 引用标的…" else "输入观点…"
        setTextColor(ctx.getColor(DesignR.color.ink))
        setHintTextColor(ctx.getColor(DesignR.color.ink_muted))
        textSize = 13f
        setPadding(ctx.dp(10), ctx.dp(8), ctx.dp(10), ctx.dp(8))
        background = tintShape(ctx.getColor(DesignR.color.sunken), ctx.dp(10).toFloat())
        gravity = Gravity.TOP or Gravity.START
        maxLines = if (composer) 6 else 3
        filters = arrayOf(InputFilter.LengthFilter(if (composer) 1000 else 300))
    }
    private val send = TextView(ctx).apply {
        text = if (composer) "发布到动态广场" else "发送"
        textSize = 14f
        gravity = Gravity.CENTER
        minHeight = ctx.dp(42)
        chip(true)
        setOnClickListener { dispatch(CommunityAction.SubmitDraft) }
    }
    private var syncing = false
    private var renderedComments: Pair<List<dev.nativeclients.harbor.core.model.CommunityComment>?, Boolean>? = null

    init {
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val header = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, ctx.dp(8))
            addView(title, LinearLayout.LayoutParams(0, -2, 1f))
            addView(TextView(ctx).apply {
                text = "✕"
                contentDescription = "关闭"
                textSize = 15f
                gravity = Gravity.CENTER
                setTextColor(ctx.getColor(DesignR.color.ink_secondary))
                setOnClickListener { dispatch(CommunityAction.DismissDialog) }
            }, LinearLayout.LayoutParams(ctx.dp(36), ctx.dp(36)))
        }
        container.addView(header, LinearLayout.LayoutParams(-1, -2))
        if (!composer) {
            val scroll = ScrollView(ctx).apply {
                addView(commentList)
                isFillViewport = true
            }
            container.addView(scroll, LinearLayout.LayoutParams(-1, ctx.dp(160)))
        }
        container.addView(input, LinearLayout.LayoutParams(-1, if (composer) ctx.dp(96) else -2))
        container.addView(send, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dp(12) })
        container.isFocusableInTouchMode = true
        container.requestFocus()
        input.doAfterTextChanged { if (!syncing) dispatch(CommunityAction.ChangeDraft(it.toString())) }
        dialog.setContentView(container)
        dialog.setOnDismissListener { dispatch(CommunityAction.DismissDialog) }
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.window?.setGravity(Gravity.BOTTOM)
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        dialog.show()
        dialog.window?.setLayout(-1, -2)
    }

    fun render(value: CommunityDialog, writing: Boolean) {
        val text = when (value) {
            is CommunityDialog.ComposePost -> {
                title.text = "发布投研动态"
                value.text
            }
            is CommunityDialog.Comments -> {
                title.text = "评论 (${value.items?.size ?: 0})"
                renderComments(value)
                value.text
            }
        }
        if (input.text.toString() != text) {
            syncing = true
            input.setText(text)
            input.setSelection(text.length)
            syncing = false
        }
        input.isEnabled = !writing
        send.isEnabled = !writing && text.isNotBlank()
        send.alpha = if (send.isEnabled) 1f else .55f
    }

    private fun renderComments(value: CommunityDialog.Comments) {
        val current = value.items to value.failed
        if (current == renderedComments) return
        renderedComments = current
        commentList.removeAllViews()
        if (value.items.isNullOrEmpty()) {
            val label = TextView(ctx).apply {
                text = when {
                    value.failed -> "评论加载失败 · 重试"
                    value.items == null -> "正在加载评论…"
                    else -> "暂无评论，发一条观点吧"
                }
                textSize = 12f
                setTextColor(ctx.getColor(DesignR.color.ink_secondary))
                setPadding(0, ctx.dp(8), 0, ctx.dp(8))
                if (value.failed) setOnClickListener { dispatch(CommunityAction.OpenComments(value.postId)) }
            }
            commentList.addView(label)
            return
        }
        value.items.forEach { comment ->
            commentList.addView(TextView(ctx).apply {
                text = "${comment.author}\n${comment.text}"
                textSize = 13f
                setTextColor(ctx.getColor(DesignR.color.ink))
                setPadding(0, ctx.dp(8), 0, ctx.dp(8))
            })
            commentList.addView(View(ctx).apply {
                setBackgroundColor(ctx.getColor(DesignR.color.divider))
            }, LinearLayout.LayoutParams(-1, 1))
        }
    }

    fun close() {
        dialog.setOnDismissListener(null)
        dialog.dismiss()
    }
}

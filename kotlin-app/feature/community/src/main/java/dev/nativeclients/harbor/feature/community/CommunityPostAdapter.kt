package dev.nativeclients.harbor.feature.community

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.format.DateUtils
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.text.style.ReplacementSpan
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil3.request.Disposable
import coil3.request.crossfade
import coil3.load
import dev.nativeclients.harbor.core.model.CommunityFlag
import dev.nativeclients.harbor.core.model.CommunityImage
import dev.nativeclients.harbor.core.model.CommunityPost
import dev.nativeclients.harbor.core.model.MarketState
import dev.nativeclients.harbor.core.model.PriceColorScheme
import dev.nativeclients.harbor.feature.community.databinding.RowCommunityPostBinding
import java.text.NumberFormat
import kotlin.math.roundToInt
import dev.nativeclients.harbor.core.design.R as DesignR

internal fun Context.dp(value: Int): Int = (resources.displayMetrics.density * value).roundToInt()

internal fun tintShape(fill: Int, radius: Float) = GradientDrawable().apply {
    setColor(fill)
    cornerRadius = radius
}

internal fun TextView.chip(accent: Boolean) {
    val ctx = context
    setTextColor(ctx.getColor(if (accent) DesignR.color.accent else DesignR.color.ink_secondary))
    background = tintShape(ctx.getColor(if (accent) DesignR.color.accent_soft else DesignR.color.sunken), ctx.dp(100).toFloat())
    isSelected = accent
}

internal fun String.signedPercent(): String = if (startsWith("-") || startsWith("+")) "$this%" else "+$this%"

internal fun Context.quoteColor(change: String, scheme: PriceColorScheme): Int {
    val up = !change.startsWith("-")
    val rise = if (scheme == PriceColorScheme.CN_RED_UP) up else !up
    return getColor(if (rise) DesignR.color.rise else DesignR.color.fall)
}

internal fun galleryColumns(count: Int): Int = when (count) {
    in 0..1 -> 1
    in 2..4 -> 2
    else -> 3
}

internal class CommunityPostAdapter(
    private val dark: Boolean,
    private val dispatch: (CommunityAction) -> Unit,
) : ListAdapter<CommunityPost, CommunityPostAdapter.PostHolder>(PostDiff) {
    private val imagePool = RecyclerView.RecycledViewPool().apply { setMaxRecycledViews(0, 22) }
    private val activeHolders = mutableSetOf<PostHolder>()
    private var market = MarketState()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PostHolder =
        PostHolder(RowCommunityPostBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: PostHolder, position: Int) = holder.bind(getItem(position))
    override fun onBindViewHolder(holder: PostHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isEmpty()) super.onBindViewHolder(holder, position, payloads)
        else holder.bindActions(getItem(position))
    }

    override fun onViewAttachedToWindow(holder: PostHolder) {
        activeHolders += holder
        holder.setAttached(true)
        holder.updateQuoteText()
    }

    override fun onViewDetachedFromWindow(holder: PostHolder) {
        activeHolders -= holder
        holder.setAttached(false)
    }

    override fun onViewRecycled(holder: PostHolder) = holder.recycle()

    fun updateMarket(value: MarketState) {
        market = value
        activeHolders.forEach(PostHolder::updateQuoteText)
    }

    inner class PostHolder(private val binding: RowCommunityPostBinding) : RecyclerView.ViewHolder(binding.root) {
        private val ctx = binding.root.context
        private val layout = GridLayoutManager(ctx, 1)
        private val gallery = GalleryAdapter(dark, dispatch)
        private var post: CommunityPost? = null
        private var quoteLabel: List<String>? = null

        init {
            binding.gallery.layoutManager = layout
            binding.gallery.adapter = gallery
            if (CommunityMediaHooks.useSharedPool()) binding.gallery.setRecycledViewPool(imagePool)
            binding.gallery.setItemViewCacheSize(0)
            binding.gallery.itemAnimator = null
            binding.gallery.addItemDecoration(object : RecyclerView.ItemDecoration() {
                override fun getItemOffsets(outRect: Rect, view: View, parent: RecyclerView, state: RecyclerView.State) {
                    val index = parent.getChildAdapterPosition(view)
                    if (index < 0) return
                    val gap = ctx.dp(5)
                    val column = index % layout.spanCount
                    outRect.left = column * gap / layout.spanCount
                    outRect.right = gap - (column + 1) * gap / layout.spanCount
                    outRect.top = if (index < layout.spanCount) 0 else gap
                }
            })
            binding.body.movementMethod = LinkMovementMethod.getInstance()
        }

        fun bind(item: CommunityPost) {
            post = item
            quoteLabel = null
            binding.avatar.text = item.author.name.take(1)
            val color = runCatching { Color.parseColor(item.author.color) }.getOrDefault(ctx.getColor(DesignR.color.accent))
            binding.avatar.background = tintShape(color, ctx.dp(50).toFloat())
            binding.author.text = item.author.name
            binding.badge.isVisible = item.author.badge.isNotBlank()
            binding.badge.text = item.author.badge
            binding.badge.background = tintShape(ctx.getColor(DesignR.color.accent_soft), ctx.dp(4).toFloat())
            val time = DateUtils.getRelativeTimeSpanString(item.createdAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
            val category = when (item.category) {
                "research" -> "研报"
                "showcase" -> "晒单"
                else -> "热议"
            }
            binding.meta.text = "$time · $category"
            binding.gallery.isVisible = item.images.isNotEmpty()
            layout.spanCount = galleryColumns(item.images.size)
            gallery.replace(item.images)
            bindActions(item)
            updateQuoteText()
        }

        fun bindActions(item: CommunityPost) {
            post = item
            binding.follow.text = if (item.following) "已关注" else "+ 关注"
            binding.follow.chip(!item.following)
            binding.follow.setOnClickListener { dispatch(CommunityAction.ChangeFlag(CommunityFlag.FOLLOW_AUTHOR, item.author.id, !item.following)) }
            binding.like.text = "♥ ${NumberFormat.getIntegerInstance().format(item.likeCount)}"
            binding.like.contentDescription = if (item.liked) "取消点赞" else "点赞"
            binding.like.setTextColor(ctx.getColor(if (item.liked) DesignR.color.rise else DesignR.color.ink_secondary))
            binding.like.setOnClickListener { dispatch(CommunityAction.ChangeFlag(CommunityFlag.LIKE_POST, item.id, !item.liked)) }
            binding.comments.text = "💬 ${item.commentCount}"
            binding.comments.contentDescription = "评论 ${item.commentCount}"
            binding.comments.setOnClickListener { dispatch(CommunityAction.OpenComments(item.id)) }
            binding.save.text = if (item.saved) "★ 已藏" else "★ 收藏"
            binding.save.setTextColor(ctx.getColor(if (item.saved) DesignR.color.warn else DesignR.color.ink_secondary))
            binding.save.setOnClickListener { dispatch(CommunityAction.ChangeFlag(CommunityFlag.SAVE_POST, item.id, !item.saved)) }
            binding.share.setOnClickListener { dispatch(CommunityAction.CopyShare(item.shareUrl)) }
        }

        fun setAttached(value: Boolean) {
            gallery.setRowAttached(binding.gallery, value)
        }

        fun recycle() {
            post = null
            quoteLabel = null
            gallery.replace(emptyList())
        }

        fun updateQuoteText() {
            val item = post ?: return
            val labels = item.instrumentIds.map { id ->
                val name = market.catalog.firstOrNull { it.id == id }?.name ?: id
                val change = market.quotes[id]?.changePercent?.signedPercent()
                if (change == null) name else "$name $change"
            }
            if (quoteLabel == labels) return
            quoteLabel = labels
            val references = item.instrumentIds.zip(labels).toMap()
            val text = SpannableStringBuilder()
            var from = 0
            for (tag in tickerPattern.findAll(item.text)) {
                val id = tag.groupValues[1]
                val label = references[id] ?: continue
                text.append(item.text.substring(from, tag.range.first))
                val start = text.length
                text.append(label)
                text.setSpan(TickerSpan(ctx), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                text.setSpan(object : ClickableSpan() {
                    override fun onClick(widget: View) = dispatch(CommunityAction.OpenInstrument(id))
                    override fun updateDrawState(ds: TextPaint) { ds.isUnderlineText = false }
                }, start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                from = tag.range.last + 1
            }
            text.append(item.text.substring(from))
            binding.body.text = text
        }
    }
}

private val tickerPattern = Regex("""\$(HK\.\d{5})\$""")

private object PostDiff : DiffUtil.ItemCallback<CommunityPost>() {
    override fun areItemsTheSame(old: CommunityPost, new: CommunityPost) = old.id == new.id
    override fun areContentsTheSame(old: CommunityPost, new: CommunityPost) = old == new
    override fun getChangePayload(old: CommunityPost, new: CommunityPost): Any? =
        Unit.takeIf {
            old.copy(liked = new.liked, saved = new.saved, following = new.following,
                likeCount = new.likeCount, commentCount = new.commentCount) == new
        }
}

private class TickerSpan(context: Context) : ReplacementSpan() {
    private val background = context.getColor(DesignR.color.accent_soft)
    private val foreground = context.getColor(DesignR.color.accent)
    private val gap = context.dp(6)
    private val radius = context.dp(5).toFloat()
    private val styled = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bold = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)

    private fun style(source: Paint) {
        styled.set(source)
        styled.textSize = source.textSize * 12f / 14f
        styled.typeface = bold
    }

    override fun getSize(paint: Paint, text: CharSequence, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
        style(paint)
        return styled.measureText(text, start, end).roundToInt() + gap * 2
    }

    override fun draw(canvas: Canvas, text: CharSequence, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
        style(paint)
        styled.color = background
        canvas.drawRoundRect(x, y + styled.ascent() - 2, x + styled.measureText(text, start, end) + gap * 2, y + styled.descent() + 2, radius, radius, styled)
        styled.color = foreground
        canvas.drawText(text, start, end, x + gap, y.toFloat(), styled)
    }
}

private class GalleryAdapter(
    private val dark: Boolean,
    private val dispatch: (CommunityAction) -> Unit,
) : RecyclerView.Adapter<GalleryAdapter.TileHolder>() {
    private var images: List<CommunityImage> = emptyList()
    private var rowAttached = false

    fun replace(items: List<CommunityImage>) {
        if (images == items) return
        images = items
        notifyDataSetChanged()
    }

    fun setRowAttached(view: RecyclerView, attached: Boolean) {
        if (rowAttached == attached) return
        rowAttached = attached
        for (i in 0 until view.childCount) {
            val holder = view.getChildViewHolder(view.getChildAt(i)) as? TileHolder ?: continue
            if (attached) holder.load(dark) else holder.clear()
        }
    }

    override fun getItemCount(): Int = images.size
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = TileHolder(ImageTile(parent.context))
    override fun onBindViewHolder(holder: TileHolder, position: Int) {
        val item = images[position]
        holder.bind(item, galleryColumns(images.size)) { clicked ->
            if (clicked != RecyclerView.NO_POSITION && clicked in images.indices) {
                dispatch(CommunityAction.OpenImage(images.toList(), clicked))
            }
        }
        if (rowAttached && holder.itemView.isAttachedToWindow) holder.load(dark)
    }
    override fun onViewAttachedToWindow(holder: TileHolder) { if (rowAttached) holder.load(dark) }
    override fun onViewDetachedFromWindow(holder: TileHolder) = holder.clear()
    override fun onViewRecycled(holder: TileHolder) = holder.recycle()

    class TileHolder(private val tile: ImageTile) : RecyclerView.ViewHolder(tile) {
        private var request: Disposable? = null
        private var image: CommunityImage? = null
        private var failed = false
        private var loaded = false

        fun bind(value: CommunityImage, columns: Int, openImage: (Int) -> Unit) {
            clear()
            image = value
            tile.ratio = when (columns) { 1 -> 1.6f; 2 -> 4f / 3f; else -> 1f }
            tile.requestLayout()
            tile.contentDescription = value.title
            tile.setOnClickListener {
                if (failed) {
                    request?.dispose()
                    request = null
                    load(tile.dark)
                } else if (loaded) {
                    openImage(bindingAdapterPosition)
                }
            }
        }

        fun load(dark: Boolean) {
            val current = image ?: return
            if (request != null) return
            tile.dark = dark
            failed = false
            tile.status.isVisible = false
            tile.contentDescription = current.title
            request = tile.image.load(CommunityMediaHooks.tileUrl(current, dark)) {
                crossfade(false)
                CommunityMediaHooks.configureTile(this)
                listener(
                    onSuccess = { _, result ->
                        loaded = true
                        CommunityMediaHooks.imageLoaded(tile, current, result)
                    },
                    onError = { _, _ ->
                        failed = true
                        tile.status.isVisible = true
                        tile.contentDescription = "${current.title}，图片失败，轻点重试"
                    },
                )
            }
        }

        fun clear() {
            request?.dispose()
            request = null
            failed = false
            loaded = false
            tile.image.setImageDrawable(null)
            tile.status.isVisible = false
            CommunityMediaHooks.clearImageLabel(tile)
        }

        fun recycle() {
            clear()
            image = null
            tile.setOnClickListener(null)
        }
    }
}

private class ImageTile(context: Context) : FrameLayout(context) {
    var ratio = 1f
    var dark = false
    val image = ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    val status = TextView(context).apply {
        gravity = Gravity.CENTER
        setTextColor(context.getColor(DesignR.color.ink_secondary))
        textSize = 11f
        text = "轻点重试"
        visibility = View.GONE
    }

    init {
        layoutParams = RecyclerView.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        background = tintShape(context.getColor(DesignR.color.sunken), context.dp(8).toFloat())
        clipToOutline = true
        addView(image, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(status, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec((width / ratio).roundToInt(), MeasureSpec.EXACTLY))
    }
}

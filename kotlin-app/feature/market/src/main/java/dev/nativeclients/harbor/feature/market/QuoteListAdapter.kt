package dev.nativeclients.harbor.feature.market

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import dev.nativeclients.harbor.core.design.changeColor
import dev.nativeclients.harbor.core.design.signed
import dev.nativeclients.harbor.core.model.Instrument
import dev.nativeclients.harbor.core.model.PriceColorScheme
import dev.nativeclients.harbor.core.model.Quote
import dev.nativeclients.harbor.feature.market.databinding.RowQuoteBinding
import dev.nativeclients.harbor.core.design.R as DesignR

private const val PAYLOAD_PRICE = 1
private const val PAYLOAD_SPARK = 2

internal data class QuoteRow(
    val instrument: Instrument,
    val metadata: String,
    val price: String?,
    val percent: String?,
    val direction: Int,
    val points: List<Float>? = null,
    val rank: Int? = null,
    val scheme: PriceColorScheme = PriceColorScheme.CN_RED_UP,
    val starred: Boolean = false,
) {
    val priceFloat: Float? = price?.toFloatOrNull()

    constructor(
        instrument: Instrument,
        metadata: String,
        quote: Quote?,
        points: List<Float>? = null,
        rank: Int? = null,
        scheme: PriceColorScheme = PriceColorScheme.CN_RED_UP,
        starred: Boolean = false,
    ) : this(instrument, metadata, quote?.price, quote?.changePercent, quote?.direction ?: 0, points, rank, scheme, starred)
}

internal class QuoteListAdapter(
    private val open: (Instrument) -> Unit,
    private val onStar: ((QuoteRow) -> Unit)? = null,
) : ListAdapter<QuoteRow, QuoteListAdapter.Holder>(Diff) {
    init {
        stateRestorationPolicy = StateRestorationPolicy.PREVENT_WHEN_EMPTY
    }

    class Holder(val binding: RowQuoteBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bindPrice(row: QuoteRow) = with(binding) {
            val context = root.context
            price.text = row.price ?: context.getText(DesignR.string.dash)
            change.text = row.percent?.let { context.getString(R.string.percent, signed(it)) }
                ?: context.getText(DesignR.string.dash)
            change.setTextColor(context.changeColor(row.direction, row.scheme))
        }

        fun bindSpark(row: QuoteRow) = with(binding) {
            val config = root.resources.configuration
            spark.isVisible = row.points != null && config.screenWidthDp >= 360 && config.fontScale <= 1.3f
            spark.show(row.points.orEmpty(), row.priceFloat, row.direction, row.scheme)
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(RowQuoteBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val row = getItem(position)
        with(holder.binding) {
            name.text = row.instrument.name
            symbol.text = row.metadata
            rank.isVisible = row.rank != null
            rank.text = row.rank?.let { root.context.getString(R.string.rank_number, it) }
            root.setOnClickListener { open(row.instrument) }
            star.isVisible = onStar != null
            star.showWatchlistStar(row.starred)
            star.setOnClickListener { onStar?.invoke(row) }
        }
        holder.bindPrice(row)
        holder.bindSpark(row)
    }

    override fun onBindViewHolder(holder: Holder, position: Int, payloads: MutableList<Any>) {
        var mask = 0
        for (index in payloads.indices) {
            val payload = payloads[index] as? Int ?: return onBindViewHolder(holder, position)
            mask = mask or payload
        }
        if (mask == 0) return onBindViewHolder(holder, position)
        val row = getItem(position)
        if (mask and PAYLOAD_PRICE != 0) holder.bindPrice(row)
        if (mask and PAYLOAD_SPARK != 0) holder.bindSpark(row)
    }

    private object Diff : DiffUtil.ItemCallback<QuoteRow>() {
        override fun areItemsTheSame(oldItem: QuoteRow, newItem: QuoteRow) =
            oldItem.instrument.id == newItem.instrument.id

        override fun areContentsTheSame(oldItem: QuoteRow, newItem: QuoteRow) = oldItem == newItem

        override fun getChangePayload(oldItem: QuoteRow, newItem: QuoteRow): Int? {
            if (oldItem.instrument != newItem.instrument || oldItem.metadata != newItem.metadata ||
                oldItem.rank != newItem.rank || oldItem.starred != newItem.starred
            ) return null

            val commonChange = oldItem.price != newItem.price || oldItem.direction != newItem.direction ||
                oldItem.scheme != newItem.scheme
            var mask = 0
            if (commonChange || oldItem.percent != newItem.percent) mask = mask or PAYLOAD_PRICE
            if (commonChange || oldItem.points != newItem.points) mask = mask or PAYLOAD_SPARK
            return mask
        }
    }
}

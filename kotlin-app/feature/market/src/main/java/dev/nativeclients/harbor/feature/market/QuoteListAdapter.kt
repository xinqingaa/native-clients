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
    constructor(instrument: Instrument, metadata: String, quote: Quote?, points: List<Float>? = null, rank: Int? = null) :
        this(instrument, metadata, quote?.price, quote?.changePercent, quote?.direction ?: 0, points, rank)
}

internal class QuoteListAdapter(
    private val open: (Instrument) -> Unit,
    private val onStar: ((QuoteRow) -> Unit)? = null,
) : ListAdapter<QuoteRow, QuoteListAdapter.Holder>(Diff) {
    init {
        stateRestorationPolicy = StateRestorationPolicy.PREVENT_WHEN_EMPTY
    }

    class Holder(val binding: RowQuoteBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bindMarket(row: QuoteRow) = with(binding) {
            val context = root.context
            price.text = row.price ?: context.getText(DesignR.string.dash)
            change.text = row.percent?.let { context.getString(R.string.percent, signed(it)) }
                ?: context.getText(DesignR.string.dash)
            change.setTextColor(context.changeColor(row.direction, row.scheme))
            spark.show(row.points.orEmpty(), row.price?.toFloatOrNull(), row.direction, row.scheme)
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
            val config = root.resources.configuration
            spark.isVisible = row.points != null && config.screenWidthDp >= 360 && config.fontScale <= 1.3f
            root.setOnClickListener { open(row.instrument) }
            star.isVisible = onStar != null
            star.showWatchlistStar(row.starred)
            star.setOnClickListener { onStar?.invoke(row) }
        }
        holder.bindMarket(row)
    }

    override fun onBindViewHolder(holder: Holder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isEmpty()) super.onBindViewHolder(holder, position, payloads)
        else holder.bindMarket(getItem(position))
    }

    private object Diff : DiffUtil.ItemCallback<QuoteRow>() {
        override fun areItemsTheSame(oldItem: QuoteRow, newItem: QuoteRow) =
            oldItem.instrument.id == newItem.instrument.id

        override fun areContentsTheSame(oldItem: QuoteRow, newItem: QuoteRow) = oldItem == newItem

        override fun getChangePayload(oldItem: QuoteRow, newItem: QuoteRow): Any? =
            if (
                oldItem.instrument == newItem.instrument && oldItem.metadata == newItem.metadata &&
                oldItem.rank == newItem.rank && oldItem.starred == newItem.starred &&
                (oldItem.points == null) == (newItem.points == null)
            ) Unit else null
    }
}

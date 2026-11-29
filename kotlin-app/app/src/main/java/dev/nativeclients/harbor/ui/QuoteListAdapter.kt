package dev.nativeclients.harbor.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import dev.nativeclients.harbor.R
import dev.nativeclients.harbor.databinding.RowQuoteBinding
import dev.nativeclients.harbor.market.Instrument
import dev.nativeclients.harbor.market.Quote

internal data class QuoteRow(
    val instrument: Instrument,
    val metadata: String,
    val price: String?,
    val percent: String?,
    val direction: Int,
    val points: List<Float>? = null,
    val rank: Int? = null,
) {
    constructor(instrument: Instrument, metadata: String, quote: Quote?, points: List<Float>? = null, rank: Int? = null) :
        this(instrument, metadata, quote?.price, quote?.changePercent, quote?.direction ?: 0, points, rank)
}

internal class QuoteListAdapter(
    private val open: (Instrument) -> Unit,
    private val onStar: (() -> Unit)? = null,
) : ListAdapter<QuoteRow, QuoteListAdapter.Holder>(Diff) {
    init {
        stateRestorationPolicy = StateRestorationPolicy.PREVENT_WHEN_EMPTY
    }

    class Holder(val binding: RowQuoteBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bindMarket(row: QuoteRow) = with(binding) {
            val context = root.context
            price.text = row.price ?: context.getText(R.string.dash)
            change.text = row.percent?.let { context.getString(R.string.percent, signed(it)) }
                ?: context.getText(R.string.dash)
            change.setTextColor(context.changeColor(row.direction))
            spark.show(row.points.orEmpty(), row.price?.toFloatOrNull(), row.direction)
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
            star.setOnClickListener { onStar?.invoke() }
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
                oldItem.rank == newItem.rank && (oldItem.points == null) == (newItem.points == null)
            ) Unit else null
    }
}

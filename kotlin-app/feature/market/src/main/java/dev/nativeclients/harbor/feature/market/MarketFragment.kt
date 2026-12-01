package dev.nativeclients.harbor.feature.market

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import dev.nativeclients.harbor.core.design.HarborHost
import dev.nativeclients.harbor.core.design.changeColor
import dev.nativeclients.harbor.core.design.signed
import dev.nativeclients.harbor.core.model.Instrument
import dev.nativeclients.harbor.core.model.MARKET_TOPIC
import dev.nativeclients.harbor.core.model.MarketSummary
import dev.nativeclients.harbor.core.model.PriceColorScheme
import dev.nativeclients.harbor.core.model.Quote
import dev.nativeclients.harbor.core.model.StreamStatus
import dev.nativeclients.harbor.feature.market.databinding.FragmentMarketBinding
import dev.nativeclients.harbor.feature.market.databinding.MarketOverviewBinding
import dev.nativeclients.harbor.feature.market.databinding.TileMarketSectorBinding
import java.math.RoundingMode
import kotlin.math.sign
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import dev.nativeclients.harbor.core.design.R as DesignR

class MarketFragment : Fragment(R.layout.fragment_market) {
    private val rank = MutableStateFlow(R.id.gainers)
    private val market get() = (requireActivity() as HarborHost).dependencies.market

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        rank.value = savedInstanceState?.getInt(RANK, R.id.gainers) ?: R.id.gainers
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(RANK, rank.value)
        super.onSaveInstanceState(outState)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val binding = FragmentMarketBinding.bind(view)
        binding.ranked.layoutManager = LinearLayoutManager(requireContext())
        val host = requireActivity() as HarborHost
        val colorScheme = host.dependencies.preferences.priceColorScheme
        val caption = MarketCaption(binding.marketHours)
        ViewCompat.setAccessibilityHeading(binding.heading, true)
        val adapter = QuoteListAdapter(host.navigator::openDetail)
        val overview = OverviewAdapter(
            OverviewState(rank.value, colorScheme.value),
            onRankChanged = { rank.value = it },
            onRetrySummary = { market.retryMarketSummary() },
        )
        binding.ranked.itemAnimator = null
        binding.ranked.adapter = ConcatAdapter(overview, adapter)
        binding.search.setOnClickListener { host.navigator.openSearch() }
        binding.status.setOnRetryClick { market.retry() }

        var rendered = emptyList<QuoteRow>()
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(market.state, rank, colorScheme, ::Triple).collect { (state, order, scheme) ->
                    val quotes = state.catalog.mapNotNull { instrument ->
                        state.quotes[instrument.id]?.let { RankedQuote(instrument, it) }
                    }
                    val ranked = when (order) {
                        R.id.decliners -> quotes.sortedBy { it.quote.percent }
                        R.id.turnover_rank -> quotes.sortedByDescending { it.turnover }
                        else -> quotes.sortedByDescending { it.quote.percent }
                    }
                    val rows = ranked.mapIndexed { index, item ->
                        val turnover = item.turnover.movePointLeft(8).setScale(2, RoundingMode.HALF_UP).toPlainString()
                        QuoteRow(
                            item.instrument, getString(R.string.rank_row_meta, item.instrument.symbol, turnover),
                            item.quote, rank = index + 1, scheme = scheme,
                        )
                    }
                    if (rows != rendered) {
                        rendered = rows
                        adapter.submitList(rows)
                    }
                    overview.submit(OverviewState(
                        rank = order,
                        scheme = scheme,
                        summary = state.summary,
                        quotes = quotes,
                        summaryFailed = state.summaryFailed,
                        emptyRank = state.watchlistLoaded && rows.isEmpty(),
                    ))
                    val live = state.status == StreamStatus.CONNECTED && MARKET_TOPIC in state.liveTopics
                    val hasQuote = state.summary != null || quotes.isNotEmpty()
                    caption.showMarket(state.status, live, hasQuote, state.summary?.open)
                    binding.status.render(state.status, live, hasQuote)
                    binding.status.isVisible = state.status.canRetry
                }
            }
        }
    }

    private data class OverviewState(
        val rank: Int,
        val scheme: PriceColorScheme,
        val summary: MarketSummary? = null,
        val quotes: List<RankedQuote> = emptyList(),
        val summaryFailed: Boolean = false,
        val emptyRank: Boolean = false,
    )

    private class OverviewAdapter(
        private var state: OverviewState,
        private val onRankChanged: (Int) -> Unit,
        private val onRetrySummary: () -> Unit,
    ) : RecyclerView.Adapter<OverviewAdapter.Holder>() {
        fun submit(next: OverviewState) {
            if (state == next) return
            state = next
            notifyItemChanged(0)
        }

        override fun getItemCount() = 1

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder = Holder(
            MarketOverviewBinding.inflate(LayoutInflater.from(parent.context), parent, false),
            onRankChanged,
            onRetrySummary,
        )

        override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(state)

        class Holder(
            private val binding: MarketOverviewBinding,
            onRankChanged: (Int) -> Unit,
            onRetrySummary: () -> Unit,
        ) : RecyclerView.ViewHolder(binding.root) {
            private val indices = IndexTiles(binding.indexGrid, mini = false)
            private val breadth = Breadth(binding)
            private val sectors = SectorTiles(binding)
            private var displayedIndices: Pair<MarketSummary?, PriceColorScheme>? = null
            private var bindingRank = false

            init {
                binding.rank.setOnCheckedChangeListener { _, checked ->
                    if (!bindingRank && checked != View.NO_ID) onRankChanged(checked)
                }
                binding.summaryError.setOnClickListener { onRetrySummary() }
            }

            fun bind(state: OverviewState) {
                if (binding.rank.checkedRadioButtonId != state.rank) {
                    bindingRank = true
                    binding.rank.check(state.rank)
                    bindingRank = false
                }
                binding.emptyRank.isVisible = state.emptyRank
                binding.summaryError.isVisible = state.summaryFailed
                val indexState = state.summary to state.scheme
                if (displayedIndices != indexState) {
                    displayedIndices = indexState
                    indices.show(state.summary, state.scheme)
                }
                val rising = state.quotes.count { it.quote.direction > 0 }
                val flat = state.quotes.count { it.quote.direction == 0 }
                breadth.show(rising, flat, state.quotes.size - rising - flat, state.scheme)
                sectors.show(state.quotes, state.scheme)
            }
        }
    }

    private class Breadth(private val binding: MarketOverviewBinding) {
        private val views = List(3) {
            View(binding.root.context).apply {
                binding.breadthBar.addView(this, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT))
            }
        }
        private var previous: List<Int> = emptyList()
        private var previousScheme: PriceColorScheme? = null

        fun show(up: Int, flat: Int, down: Int, scheme: PriceColorScheme) = with(binding) {
            val counts = listOf(up, flat, down)
            if (counts == previous && scheme == previousScheme) return@with
            previous = counts
            previousScheme = scheme
            val context = root.context
            val riseColor = context.changeColor(1, scheme)
            val fallColor = context.changeColor(-1, scheme)
            val colors = intArrayOf(riseColor, context.getColor(DesignR.color.ink_muted), fallColor)
            var hasSegment = false
            views.forEachIndexed { index, segment ->
                val count = counts[index]
                segment.isVisible = count > 0
                segment.updateLayoutParams<LinearLayout.LayoutParams> {
                    weight = count.toFloat()
                    marginStart = if (hasSegment) root.dp(2) else 0
                }
                segment.setBackgroundColor(colors[index])
                segment.alpha = if (index == 1) 0.4f else 1f
                hasSegment = hasSegment || count > 0
            }
            breadthTotal.text = context.getString(R.string.breadth_total, up + flat + down)
            upCount.text = context.getString(R.string.breadth_up, up)
            flatCount.text = context.getString(R.string.breadth_flat, flat)
            downCount.text = context.getString(R.string.breadth_down, down)
            upCount.setTextColor(riseColor)
            downCount.setTextColor(fallColor)
        }
    }

    private data class RankedQuote(val instrument: Instrument, val quote: Quote) {
        val turnover = quote.turnover.toBigDecimal()
    }

    private class SectorTiles(private val binding: MarketOverviewBinding) {
        private val rows = List(2) { index ->
            LinearLayout(binding.root.context).apply {
                isBaselineAligned = false
                binding.sectorsGrid.addView(this, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { if (index > 0) topMargin = binding.root.dp(8) })
            }
        }
        private val tiles = rows.flatMap { row ->
            List(3) { index ->
                TileMarketSectorBinding.inflate(LayoutInflater.from(row.context), row, true).also { tile ->
                    if (index > 0) tile.root.updateLayoutParams<LinearLayout.LayoutParams> { marginStart = row.dp(8) }
                }
            }
        }
        private var previous = emptyList<Sector>()
        private var previousScheme: PriceColorScheme? = null

        fun show(quotes: List<RankedQuote>, scheme: PriceColorScheme) {
            val sectors = quotes.groupBy { it.instrument.sector }.map { (sector, members) ->
                val change = members.map { it.quote.percent.toDouble() }.average()
                val leader = members.maxBy { it.quote.percent }.instrument.name
                Sector(sector, change, leader)
            }.sortedByDescending { it.change }.take(tiles.size)
            if (previous == sectors && previousScheme == scheme) return
            previous = sectors
            previousScheme = scheme
            binding.sectorsHeading.isVisible = sectors.isNotEmpty()
            rows.forEachIndexed { index, row -> row.isVisible = sectors.size > index * 3 }
            tiles.forEachIndexed { index, tile ->
                val sector = sectors.getOrNull(index)
                tile.root.visibility = if (sector != null) View.VISIBLE else View.INVISIBLE
                if (sector != null) {
                    val context = tile.root.context
                    tile.sectorName.text = sector.name
                    tile.sectorChange.text = context.getString(R.string.percent, signed("%.2f".format(java.util.Locale.ROOT, sector.change)))
                    tile.sectorChange.setTextColor(context.changeColor(sector.change.sign.toInt(), scheme))
                    tile.sectorLeader.text = context.getString(R.string.sector_leader, sector.leader)
                }
            }
        }

        private data class Sector(val name: String, val change: Double, val leader: String)
    }

    private companion object {
        const val RANK = "marketRank"
    }
}

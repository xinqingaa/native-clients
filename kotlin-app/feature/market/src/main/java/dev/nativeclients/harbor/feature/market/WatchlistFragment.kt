package dev.nativeclients.harbor.feature.market

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import dev.nativeclients.harbor.core.design.HarborHost
import dev.nativeclients.harbor.core.design.afterNextDraw
import dev.nativeclients.harbor.core.model.MarketState
import dev.nativeclients.harbor.core.model.MarketSummary
import dev.nativeclients.harbor.core.model.PriceColorScheme
import dev.nativeclients.harbor.core.model.SessionState
import dev.nativeclients.harbor.core.model.StreamStatus
import dev.nativeclients.harbor.core.model.quoteTopic
import dev.nativeclients.harbor.feature.market.databinding.FragmentWatchlistBinding
import dev.nativeclients.harbor.feature.market.databinding.WatchlistFooterBinding
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class WatchlistFragment : Fragment(R.layout.fragment_watchlist) {
    private val filter = MutableStateFlow(Filter.ALL)
    private val sort = MutableStateFlow(Sort.DEFAULT)
    private val market get() = (requireActivity() as HarborHost).dependencies.market

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        savedInstanceState?.getString(FILTER)?.let { filter.value = Filter.valueOf(it) }
        savedInstanceState?.getString(SORT)?.let { sort.value = Sort.valueOf(it) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(FILTER, filter.value.name)
        outState.putString(SORT, sort.value.name)
        super.onSaveInstanceState(outState)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val binding = FragmentWatchlistBinding.bind(view)
        val host = requireActivity() as HarborHost
        val session = host.dependencies.session
        val navigator = host.navigator
        val owner = viewLifecycleOwner
        ViewCompat.setAccessibilityHeading(binding.heading, true)
        binding.search.setOnClickListener { navigator.openSearch() }
        binding.manage.setOnClickListener { navigator.openAuth { navigator.openManageWatchlist() } }
        binding.status.setOnRetryClick { market.retry() }

        val caption = MarketCaption(binding.marketHours)
        val indices by lazy { IndexTiles(binding.indexStrip, mini = true, host::showMarketTab) }
        binding.watchGroups.check(filter.value.buttonId)
        binding.watchGroups.setOnCheckedChangeListener { _, checked ->
            Filter.entries.firstOrNull { it.buttonId == checked }?.let { filter.value = it }
        }
        binding.sortPercent.setOnClickListener {
            sort.value = Sort.entries[(sort.value.ordinal + 1) % Sort.entries.size]
        }

        val adapter = QuoteListAdapter(navigator::openDetail)
        val footer = FooterAdapter(host, owner)
        binding.watchlist.layoutManager = LinearLayoutManager(requireContext())
        binding.watchlist.itemAnimator = null
        binding.watchlist.adapter = ConcatAdapter(adapter, footer)

        var rendered: List<QuoteRow>? = null
        var renderedReady = false
        var firstFrameScheduled = false
        var shownCount = 0
        var shownSort = Sort.DEFAULT
        owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                val source = combine(
                    market.state, session.sessionState, session.userWatchlist, session.account,
                    host.dependencies.preferences.priceColorScheme,
                ) { state, identity, personal, account, scheme ->
                    val guest = identity is SessionState.Guest
                    val instruments = if (guest) state.watchlist else {
                        val catalog = state.catalog.associateBy { it.id }
                        personal?.instrumentIds.orEmpty().mapNotNull(catalog::get)
                    }
                    val held = if (guest) emptyMap() else account?.positions.orEmpty()
                        .filter { it.quantity > 0 }.associate { it.instrumentId to it.quantity }
                    val rows = instruments.map { instrument ->
                        QuoteRow(
                            instrument, getString(R.string.market_row_meta, instrument.symbol, instrument.sector),
                            state.quotes[instrument.id], state.sparklines[instrument.id].orEmpty(),
                            scheme = scheme, heldQuantity = held[instrument.id] ?: 0,
                        )
                    }
                    WatchlistViewState(state, guest, state.watchlistLoaded && (guest || personal != null), rows, scheme)
                }
                var displayedIndices: Pair<MarketSummary?, PriceColorScheme>? = null
                combine(source, filter, sort, ::Triple).collect { (snapshot, group, order) ->
                    val (state, guest, ready, all, scheme) = snapshot
                    val filtered = when (group) {
                        Filter.ALL -> all
                        Filter.HELD -> all.filter { it.heldQuantity > 0 }
                        Filter.ACTIVE -> {
                            val activeIds = all.filter { it.price != null }
                                .sortedByDescending { state.quotes[it.instrument.id]?.turnover?.toBigDecimalOrNull() }
                                .take((all.size + 1) / 2)
                                .mapTo(mutableSetOf()) { it.instrument.id }
                            all.filter { it.instrument.id in activeIds }
                        }
                    }
                    val rows = when (order) {
                        Sort.DEFAULT -> filtered
                        Sort.DOWN -> filtered.sortedByDescending { state.quotes[it.instrument.id]?.percent }
                        Sort.UP -> filtered.sortedWith(compareBy(nullsLast()) { state.quotes[it.instrument.id]?.percent })
                    }
                    footer.show(ready && guest)
                    val live = state.status == StreamStatus.CONNECTED && ready &&
                        all.all { quoteTopic(it.instrument.id) in state.liveTopics }
                    val hasQuote = all.any { it.price != null }
                    caption.showMarket(state.status, live, hasQuote, state.summary?.open)
                    binding.status.render(state.status, live, hasQuote)
                    binding.status.isVisible = state.status.canRetry
                    val indexState = state.summary to scheme
                    if (displayedIndices != indexState) {
                        displayedIndices = indexState
                        binding.indexStrip.isVisible = state.summary != null
                        if (state.summary != null) indices.show(state.summary, scheme)
                    }
                    if (shownCount != all.size) {
                        shownCount = all.size
                        binding.watchAll.text = getString(R.string.watch_all, all.size)
                    }
                    if (shownSort != order) {
                        shownSort = order
                        binding.sortPercent.setText(order.label)
                    }
                    binding.emptyMessage.isVisible = ready && rows.isEmpty()
                    if (rows != rendered || ready != renderedReady) {
                        rendered = rows
                        renderedReady = ready
                        adapter.submitList(rows) {
                            if (ready && !firstFrameScheduled && rows.all { it.price != null }) {
                                firstFrameScheduled = true
                                view.afterNextDraw {
                                    if (view.isShown && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                                        host.onWatchlistDrawn()
                                    } else {
                                        firstFrameScheduled = false
                                        rendered = null
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private data class WatchlistViewState(
        val market: MarketState,
        val guest: Boolean,
        val ready: Boolean,
        val rows: List<QuoteRow>,
        val scheme: PriceColorScheme,
    )

    private class FooterAdapter(private val host: HarborHost, private val owner: LifecycleOwner) :
        RecyclerView.Adapter<FooterAdapter.Holder>() {
        private var visible = false
        private var demoLoading = false

        class Holder(val binding: WatchlistFooterBinding) : RecyclerView.ViewHolder(binding.root)

        fun show(show: Boolean) {
            if (visible == show) return
            visible = show
            if (show) notifyItemInserted(0) else notifyItemRemoved(0)
        }

        override fun getItemCount() = if (visible) 1 else 0

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
            Holder(WatchlistFooterBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) = with(holder.binding) {
            demo.isEnabled = !demoLoading
            demo.setOnClickListener {
                if (demoLoading) return@setOnClickListener
                demoLoading = true
                notifyItemChanged(0)
                val session = host.dependencies.session
                owner.lifecycleScope.launch {
                    try {
                        session.loginDemo()
                        session.sessionError.value?.let {
                            Toast.makeText(root.context.applicationContext, it, Toast.LENGTH_LONG).show()
                        }
                    } finally {
                        demoLoading = false
                        if (visible) notifyItemChanged(0)
                    }
                }
            }
        }
    }
    private enum class Filter(val buttonId: Int) {
        ALL(R.id.watch_all), HELD(R.id.watch_held), ACTIVE(R.id.watch_active),
    }

    private enum class Sort(val label: Int) {
        DEFAULT(R.string.sort_default), DOWN(R.string.sort_down), UP(R.string.sort_up),
    }

    private companion object {
        const val FILTER = "watchFilter"
        const val SORT = "watchSort"
    }

}

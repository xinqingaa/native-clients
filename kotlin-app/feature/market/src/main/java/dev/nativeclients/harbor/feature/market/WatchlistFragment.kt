package dev.nativeclients.harbor.feature.market

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import dev.nativeclients.harbor.core.design.HarborHost
import dev.nativeclients.harbor.core.design.afterNextDraw
import dev.nativeclients.harbor.core.model.StreamStatus
import dev.nativeclients.harbor.core.model.quoteTopic
import dev.nativeclients.harbor.feature.market.databinding.FragmentWatchlistBinding
import dev.nativeclients.harbor.feature.market.databinding.WatchlistFooterBinding
import kotlinx.coroutines.launch
import dev.nativeclients.harbor.core.design.R as DesignR

class WatchlistFragment : Fragment(R.layout.fragment_watchlist) {
    private val market get() = (requireActivity() as HarborHost).dependencies.market

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val binding = FragmentWatchlistBinding.bind(view)
        val host = requireActivity() as HarborHost
        ViewCompat.setAccessibilityHeading(binding.heading, true)
        binding.search.setOnClickListener { host.navigator.openSearch() }
        binding.manage.setOnClickListener { host.navigator.showNotice(R.string.manage_watchlist, R.string.watchlist_gate) }
        binding.status.setOnRetryClick { market.retry() }

        val adapter = QuoteListAdapter(host.navigator::openDetail)
        val footer = FooterAdapter(host)
        binding.watchlist.layoutManager = LinearLayoutManager(requireContext())
        binding.watchlist.itemAnimator = null
        binding.watchlist.adapter = ConcatAdapter(adapter, footer)

        var rendered: List<QuoteRow>? = null
        var firstFrameScheduled = false
        val owner = viewLifecycleOwner
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                market.state.collect { state ->
                    val rows = state.watchlist.map { instrument ->
                        QuoteRow(instrument, instrument.symbol, state.quotes[instrument.id], state.sparklines[instrument.id].orEmpty())
                    }
                    footer.show(state.watchlistLoaded)
                    val live = state.status == StreamStatus.CONNECTED &&
                        state.watchlist.all { quoteTopic(it.id) in state.liveTopics }
                    binding.status.render(state.status, live || state.watchlistLoaded && rows.isEmpty(), rows.any { it.price != null })
                    binding.listHeadings.isVisible = rows.isNotEmpty()
                    binding.emptyMessage.isVisible = state.watchlistLoaded && rows.isEmpty()
                    if (state.watchlistLoaded && rows != rendered) {
                        rendered = rows
                        adapter.submitList(rows) {
                            if (!firstFrameScheduled && rows.all { it.price != null }) {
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

    private class FooterAdapter(private val host: HarborHost) : RecyclerView.Adapter<FooterAdapter.Holder>() {
        private var visible = false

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
            add.setOnClickListener { host.navigator.openSearch() }
            login.setOnClickListener { host.navigator.showNotice(R.string.login, DesignR.string.login_gate) }
            demo.setOnClickListener { host.navigator.showNotice(DesignR.string.demo_account, DesignR.string.demo_gate) }
        }
    }
}

package dev.nativeclients.harbor.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import dev.nativeclients.harbor.R
import dev.nativeclients.harbor.databinding.FragmentWatchlistBinding
import dev.nativeclients.harbor.databinding.WatchlistFooterBinding
import dev.nativeclients.harbor.market.MarketViewModel
import dev.nativeclients.harbor.market.StreamStatus
import dev.nativeclients.harbor.market.quoteTopic
import kotlinx.coroutines.launch

class WatchlistFragment : Fragment(R.layout.fragment_watchlist) {
    private val market: MarketViewModel by activityViewModels()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val binding = FragmentWatchlistBinding.bind(view)
        val host = requireActivity() as MainActivity
        ViewCompat.setAccessibilityHeading(binding.heading, true)
        binding.search.setOnClickListener { host.openSearch() }
        binding.manage.setOnClickListener { host.showGuestGate(R.string.manage_watchlist, R.string.watchlist_gate) }
        binding.status.retry.setOnClickListener { market.retry() }

        val adapter = QuoteListAdapter(host::openDetail)
        val footer = FooterAdapter(host)
        binding.watchlist.layoutManager = LinearLayoutManager(requireContext())
        binding.watchlist.itemAnimator = null
        binding.watchlist.adapter = ConcatAdapter(adapter, footer)

        var rendered = emptyList<QuoteRow>()
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                market.state.collect { state ->
                    val rows = state.watchlist.map { instrument ->
                        QuoteRow(instrument, instrument.symbol, state.quotes[instrument.id], state.sparklines[instrument.id].orEmpty())
                    }
                    if (rows != rendered) {
                        rendered = rows
                        adapter.submitList(rows)
                    }
                    footer.show(state.watchlistLoaded)
                    val live = state.status == StreamStatus.CONNECTED &&
                        state.watchlist.all { quoteTopic(it.id) in state.liveTopics }
                    binding.status.render(state.status, live || state.watchlistLoaded && rows.isEmpty(), rows.any { it.price != null })
                    binding.listHeadings.isVisible = rows.isNotEmpty()
                    binding.emptyMessage.isVisible = state.watchlistLoaded && rows.isEmpty()
                }
            }
        }
    }

    private class FooterAdapter(private val host: MainActivity) : RecyclerView.Adapter<FooterAdapter.Holder>() {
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
            add.setOnClickListener { host.openSearch() }
            login.setOnClickListener { host.showGuestGate(R.string.login, R.string.login_gate) }
            demo.setOnClickListener { host.showGuestGate(R.string.demo_account, R.string.demo_gate) }
        }
    }
}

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
import dev.nativeclients.harbor.core.model.SessionState
import dev.nativeclients.harbor.core.model.StreamStatus
import dev.nativeclients.harbor.core.model.quoteTopic
import dev.nativeclients.harbor.feature.market.databinding.FragmentWatchlistBinding
import dev.nativeclients.harbor.feature.market.databinding.WatchlistFooterBinding
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.combine

class WatchlistFragment : Fragment(R.layout.fragment_watchlist) {
    private val market get() = (requireActivity() as HarborHost).dependencies.market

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

        val adapter = QuoteListAdapter(navigator::openDetail)
        val footer = FooterAdapter(host, owner)
        binding.watchlist.layoutManager = LinearLayoutManager(requireContext())
        binding.watchlist.itemAnimator = null
        binding.watchlist.adapter = ConcatAdapter(adapter, footer)

        var rendered: List<QuoteRow>? = null
        var renderedReady = false
        var firstFrameScheduled = false
        owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(
                    market.state, session.sessionState, session.userWatchlist, session.account,
                    host.dependencies.preferences.priceColorScheme,
                ) { state, identity, personal, account, scheme ->
                    val guest = identity is SessionState.Guest
                    val instruments = if (guest) {
                        state.watchlist
                    } else {
                        val catalog = state.catalog.associateBy { it.id }
                        personal?.instrumentIds.orEmpty().mapNotNull(catalog::get)
                    }
                    val held = if (guest) emptySet() else account?.positions.orEmpty()
                        .filter { it.quantity > 0 }.mapTo(mutableSetOf()) { it.instrumentId }
                    val rows = instruments.map { instrument ->
                        val label = if (instrument.id in held) getString(R.string.held_symbol, instrument.symbol) else instrument.symbol
                        QuoteRow(
                            instrument, label, state.quotes[instrument.id], state.sparklines[instrument.id].orEmpty(),
                            scheme = scheme,
                        )
                    }
                    val ready = state.watchlistLoaded && (guest || personal != null)
                    WatchlistViewState(state, guest, ready, rows)
                }.collect { (state, guest, ready, rows) ->
                    footer.show(state.watchlistLoaded, guest)
                    val live = state.status == StreamStatus.CONNECTED &&
                        ready && rows.all { quoteTopic(it.instrument.id) in state.liveTopics }
                    binding.status.render(state.status, live || ready && rows.isEmpty(), rows.any { it.price != null })
                    binding.listLabel.setText(if (guest) R.string.example_watchlist else R.string.personal_watchlist)
                    binding.listHeadings.isVisible = rows.isNotEmpty()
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
    )

    private class FooterAdapter(private val host: HarborHost, private val owner: LifecycleOwner) :
        RecyclerView.Adapter<FooterAdapter.Holder>() {
        private var visible = false
        private var guest = true
        private var demoLoading = false

        class Holder(val binding: WatchlistFooterBinding) : RecyclerView.ViewHolder(binding.root)

        fun show(show: Boolean, guest: Boolean) {
            val wasVisible = visible
            val wasGuest = this.guest
            visible = show
            this.guest = guest
            when {
                !wasVisible && show -> notifyItemInserted(0)
                wasVisible && !show -> notifyItemRemoved(0)
                show && guest != wasGuest -> notifyItemChanged(0)
            }
        }

        override fun getItemCount() = if (visible) 1 else 0

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
            Holder(WatchlistFooterBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) = with(holder.binding) {
            guestPrompt.isVisible = guest
            demo.isEnabled = !demoLoading
            login.isEnabled = !demoLoading
            add.setOnClickListener { host.navigator.openSearch() }
            login.setOnClickListener { host.navigator.openAuth() }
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
}

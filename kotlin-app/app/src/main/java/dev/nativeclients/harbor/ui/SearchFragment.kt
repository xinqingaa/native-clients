package dev.nativeclients.harbor.ui

import android.os.Bundle
import android.view.View
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import dev.nativeclients.harbor.R
import dev.nativeclients.harbor.databinding.FragmentSearchBinding
import dev.nativeclients.harbor.market.MarketViewModel
import dev.nativeclients.harbor.market.StreamStatus
import dev.nativeclients.harbor.market.quoteTopic
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class SearchFragment : Fragment(R.layout.fragment_search) {
    private val market: MarketViewModel by activityViewModels()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val binding = FragmentSearchBinding.bind(view)
        val host = requireActivity() as MainActivity
        val query = MutableStateFlow(binding.query.text.toString())
        fun hideKeyboard() = WindowCompat.getInsetsController(host.window, binding.query).hide(WindowInsetsCompat.Type.ime())
        val adapter = QuoteListAdapter(open = {
            hideKeyboard()
            host.openDetail(it)
        }, onStar = { host.showGuestGate(R.string.add_watchlist, R.string.watchlist_gate) })
        binding.results.layoutManager = LinearLayoutManager(requireContext())
        binding.results.itemAnimator = null
        binding.results.adapter = adapter
        binding.query.doAfterTextChanged { query.value = it.toString() }
        binding.close.setOnClickListener {
            hideKeyboard()
            host.onBackPressedDispatcher.onBackPressed()
        }
        binding.status.retry.setOnClickListener { market.retry() }
        if (savedInstanceState == null && !requireArguments().getBoolean(BROWSE)) {
            binding.query.requestFocus()
            binding.query.post {
                if (binding.query.isAttachedToWindow && binding.query.hasFocus()) {
                    WindowCompat.getInsetsController(host.window, binding.query).show(WindowInsetsCompat.Type.ime())
                }
            }
        }
        var rendered = emptyList<QuoteRow>()
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(market.state, query) { state, input -> state to input.trim() }.collect { (state, input) ->
                    val result = state.catalog.filter { instrument ->
                        listOf(instrument.name, instrument.symbol, instrument.englishName, instrument.sector)
                            .any { it.contains(input, ignoreCase = true) }
                    }
                    val rows = result.map { instrument ->
                        QuoteRow(instrument, getString(R.string.market_row_meta, instrument.symbol, instrument.sector), state.quotes[instrument.id])
                    }
                    if (rows != rendered) {
                        rendered = rows
                        adapter.submitList(rows)
                    }
                    val live = state.status == StreamStatus.CONNECTED &&
                        result.all { quoteTopic(it.id) in state.liveTopics }
                    binding.status.render(state.status, live, state.quotes.isNotEmpty())
                    binding.heading.setText(if (input.isEmpty()) R.string.all_hk_stocks else R.string.search_results)
                    binding.count.text = getString(R.string.stock_count, rows.size)
                    binding.empty.isVisible = state.watchlistLoaded && rows.isEmpty()
                }
            }
        }
    }

    companion object {
        private const val BROWSE = "browse"
        internal fun create(browse: Boolean) = SearchFragment().apply {
            arguments = Bundle().apply { putBoolean(BROWSE, browse) }
        }
    }
}

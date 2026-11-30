package dev.nativeclients.harbor.feature.market

import android.os.Bundle
import android.view.View
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import dev.nativeclients.harbor.core.design.HarborHost
import dev.nativeclients.harbor.core.model.StreamStatus
import dev.nativeclients.harbor.core.model.quoteTopic
import dev.nativeclients.harbor.feature.market.databinding.FragmentSearchBinding
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class SearchFragment : Fragment(R.layout.fragment_search) {
    private val market get() = (requireActivity() as HarborHost).dependencies.market

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val binding = FragmentSearchBinding.bind(view)
        val host = requireActivity() as HarborHost
        val session = host.dependencies.session
        val actions = ViewModelProvider(this)[WatchlistActions::class.java]
        val query = MutableStateFlow(binding.query.text.toString())
        fun hideKeyboard() = WindowCompat.getInsetsController(requireActivity().window, binding.query).hide(WindowInsetsCompat.Type.ime())
        val adapter = QuoteListAdapter(open = {
            hideKeyboard()
            host.navigator.openDetail(it)
        }, onStar = { row ->
            hideKeyboard()
            actions.setMembership(host, requireContext(), row.instrument.id, !row.starred)
        })
        binding.results.layoutManager = LinearLayoutManager(requireContext())
        binding.results.itemAnimator = null
        binding.results.adapter = adapter
        binding.query.doAfterTextChanged { query.value = it.toString() }
        binding.close.setOnClickListener {
            hideKeyboard()
            requireActivity().onBackPressedDispatcher.onBackPressed()
        }
        binding.status.setOnRetryClick { market.retry() }
        if (savedInstanceState == null && !requireArguments().getBoolean(BROWSE)) {
            binding.query.requestFocus()
            binding.query.post {
                if (binding.query.isAttachedToWindow && binding.query.hasFocus()) {
                    WindowCompat.getInsetsController(requireActivity().window, binding.query).show(WindowInsetsCompat.Type.ime())
                }
            }
        }
        var rendered = emptyList<QuoteRow>()
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(
                    market.state, query, session.userWatchlist, host.dependencies.preferences.priceColorScheme,
                ) { state, queryText, personal, scheme ->
                    val input = queryText.trim()
                    val starred = personal?.instrumentIds.orEmpty().toSet()
                    val result = state.catalog.filter { instrument ->
                        listOf(instrument.name, instrument.symbol, instrument.englishName, instrument.sector)
                            .any { it.contains(input, ignoreCase = true) }
                    }
                    val rows = result.map { instrument ->
                        QuoteRow(
                            instrument, getString(R.string.market_row_meta, instrument.symbol, instrument.sector),
                            state.quotes[instrument.id],
                        ).copy(scheme = scheme, starred = instrument.id in starred)
                    }
                    Triple(state, input, rows)
                }.collect { (state, input, rows) ->
                    if (rows != rendered) {
                        rendered = rows
                        adapter.submitList(rows)
                    }
                    val live = state.status == StreamStatus.CONNECTED &&
                        rows.all { quoteTopic(it.instrument.id) in state.liveTopics }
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
        fun create(browse: Boolean) = SearchFragment().apply {
            arguments = Bundle().apply { putBoolean(BROWSE, browse) }
        }
    }
}

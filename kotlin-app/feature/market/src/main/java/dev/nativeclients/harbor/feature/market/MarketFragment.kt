package dev.nativeclients.harbor.feature.market

import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import dev.nativeclients.harbor.core.design.HarborHost
import dev.nativeclients.harbor.core.design.changeColor
import dev.nativeclients.harbor.core.design.signed
import dev.nativeclients.harbor.core.model.MARKET_TOPIC
import dev.nativeclients.harbor.core.model.MarketIndex
import dev.nativeclients.harbor.core.model.MarketSummary
import dev.nativeclients.harbor.core.model.PriceColorScheme
import dev.nativeclients.harbor.core.model.StreamStatus
import dev.nativeclients.harbor.core.model.quoteTopic
import dev.nativeclients.harbor.feature.market.databinding.FragmentMarketBinding
import java.text.NumberFormat
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import dev.nativeclients.harbor.core.design.R as DesignR

class MarketFragment : Fragment(R.layout.fragment_market) {
    private val market get() = (requireActivity() as HarborHost).dependencies.market
    private val indexNumbers = NumberFormat.getNumberInstance(Locale.forLanguageTag("en-HK")).apply {
        minimumFractionDigits = 2
        maximumFractionDigits = 2
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val binding = FragmentMarketBinding.bind(view)
        val host = requireActivity() as HarborHost
        ViewCompat.setAccessibilityHeading(binding.heading, true)
        val adapter = QuoteListAdapter(host.navigator::openDetail)
        binding.ranked.layoutManager = LinearLayoutManager(requireContext())
        binding.ranked.itemAnimator = null
        binding.ranked.adapter = adapter
        binding.search.setOnClickListener { host.navigator.openSearch() }
        binding.browse.setOnClickListener { host.navigator.openSearch(browse = true) }
        binding.status.setOnRetryClick { market.retry() }
        binding.summaryError.setOnClickListener { market.retryMarketSummary() }
        val gainers = MutableStateFlow(binding.rank.checkedRadioButtonId != R.id.decliners)
        binding.rank.setOnCheckedChangeListener { _, checked ->
            gainers.value = checked != R.id.decliners
        }
        binding.indexSpark.isVisible = resources.configuration.screenWidthDp >= 360 && resources.configuration.fontScale <= 1.3f

        var rendered = emptyList<QuoteRow>()
        var previousSummary: MarketSummary? = null
        var previousBreadth: Pair<Int, Int>? = null
        val colorScheme = host.dependencies.preferences.priceColorScheme
        var previousScheme = colorScheme.value
        binding.renderIndices(null, previousScheme)
        binding.renderBreadthColors(previousScheme)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(market.state, gainers, colorScheme, ::Triple).collect { (state, up, scheme) ->
                    val catalog = state.catalog.mapNotNull { instrument ->
                        state.quotes[instrument.id]?.let { instrument to it }
                    }
                    val rising = catalog.count { (_, quote) -> quote.direction >= 0 }
                    val falling = catalog.size - rising
                    if (previousBreadth != (rising to falling)) {
                        previousBreadth = rising to falling
                        binding.renderBreadth(rising, falling)
                    }
                    val rows = catalog
                        .filter { (_, quote) -> (quote.direction >= 0) == up }
                        .sortedBy { (_, quote) -> if (up) quote.percent.negate() else quote.percent }
                        .take(5)
                        .mapIndexed { index, (item, quote) ->
                            QuoteRow(
                                item, getString(R.string.market_row_meta, item.symbol, item.sector), quote,
                                rank = index + 1, scheme = scheme,
                            )
                        }
                    if (rows != rendered) {
                        rendered = rows
                        adapter.submitList(rows)
                    }
                    binding.emptyRank.isVisible = state.watchlistLoaded && rows.isEmpty()
                    binding.summaryError.isVisible = state.summaryFailed
                    if (state.summary != previousSummary || scheme != previousScheme) {
                        previousSummary = state.summary
                        binding.renderIndices(state.summary, scheme)
                    }
                    if (scheme != previousScheme) {
                        previousScheme = scheme
                        binding.renderBreadthColors(scheme)
                    }
                    val mainDirection = state.summary?.indices?.firstOrNull()?.changePercent?.toBigDecimal()?.signum() ?: 0
                    binding.indexSpark.show(state.indexTrend, null, mainDirection, scheme)
                    val live = state.status == StreamStatus.CONNECTED &&
                        MARKET_TOPIC in state.liveTopics && state.catalog.all { quoteTopic(it.id) in state.liveTopics }
                    binding.status.render(state.status, live, state.summary != null)
                }
            }
        }
    }

    private fun FragmentMarketBinding.renderBreadth(rising: Int, falling: Int) {
        upCount.text = getString(R.string.breadth_up, rising)
        downCount.text = getString(R.string.breadth_down, falling)
        upBar.isVisible = rising > 0
        downBar.isVisible = falling > 0
        upBar.updateLayoutParams<LinearLayout.LayoutParams> { weight = rising.toFloat() }
        downBar.updateLayoutParams<LinearLayout.LayoutParams> { weight = falling.toFloat() }
    }

    private fun FragmentMarketBinding.renderBreadthColors(scheme: PriceColorScheme) {
        upBar.setBackgroundColor(requireContext().changeColor(1, scheme))
        downBar.setBackgroundColor(requireContext().changeColor(-1, scheme))
    }

    private fun FragmentMarketBinding.renderIndices(summary: MarketSummary?, scheme: PriceColorScheme) {
        marketHours.isVisible = summary != null
        if (summary != null) {
            marketHours.setText(if (summary.open) R.string.hk_open else R.string.hk_closed)
            val dot = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(requireContext().getColor(if (summary.open) DesignR.color.fall else DesignR.color.ink_muted))
                val size = (6 * resources.displayMetrics.density).toInt()
                setBounds(0, 0, size, size)
            }
            marketHours.setCompoundDrawablesRelative(dot, null, null, null)
        }
        val indices = summary?.indices.orEmpty()
        renderIndex(mainValue, mainChange, indices.getOrNull(0), scheme)
        renderIndex(techValue, techChange, indices.getOrNull(1), scheme)
        renderIndex(enterprisesValue, enterprisesChange, indices.getOrNull(2), scheme)
    }

    private fun renderIndex(value: TextView, change: TextView, index: MarketIndex?, scheme: PriceColorScheme) {
        value.text = index?.value?.toBigDecimalOrNull()?.let(indexNumbers::format) ?: getText(DesignR.string.dash)
        change.text = index?.let { getString(R.string.percent, signed(it.changePercent)) } ?: getText(DesignR.string.dash)
        change.setTextColor(requireContext().changeColor(index?.changePercent?.toBigDecimal()?.signum() ?: 0, scheme))
    }
}

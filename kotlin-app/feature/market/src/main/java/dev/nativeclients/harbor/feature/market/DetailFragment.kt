package dev.nativeclients.harbor.feature.market

import android.content.res.ColorStateList
import android.os.Bundle
import android.view.View
import androidx.core.os.bundleOf
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dev.nativeclients.harbor.core.design.HarborHost
import dev.nativeclients.harbor.core.design.changeColor
import dev.nativeclients.harbor.core.design.signed
import dev.nativeclients.harbor.core.model.Candle
import dev.nativeclients.harbor.core.model.CandleSeries
import dev.nativeclients.harbor.core.model.ChartPeriod
import dev.nativeclients.harbor.core.model.ChartSelection
import dev.nativeclients.harbor.core.model.Funds
import dev.nativeclients.harbor.core.model.Instrument
import dev.nativeclients.harbor.core.model.Position
import dev.nativeclients.harbor.core.model.PriceColorScheme
import dev.nativeclients.harbor.core.model.Quote
import dev.nativeclients.harbor.core.model.SessionState
import dev.nativeclients.harbor.core.model.StreamStatus
import dev.nativeclients.harbor.core.model.quoteTopic
import dev.nativeclients.harbor.feature.market.databinding.FragmentDetailBinding
import dev.nativeclients.harbor.feature.market.databinding.FragmentFundsPanelBinding
import java.math.BigDecimal
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import dev.nativeclients.harbor.core.design.R as DesignR

class DetailFragment : Fragment(R.layout.fragment_detail) {
    private val market get() = (requireActivity() as HarborHost).dependencies.market
    private var period = ChartPeriod.DAY
    private var fundsExpanded = false
    private var fundsRange = R.id.funds_day

    val selection: ChartSelection
        get() = ChartSelection(requireNotNull(requireArguments().getString(ARG_ID)), period)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        period = savedInstanceState?.getString(PERIOD)?.let(ChartPeriod::valueOf) ?: ChartPeriod.DAY
        fundsExpanded = savedInstanceState?.getBoolean(FUNDS_EXPANDED) ?: false
        fundsRange = savedInstanceState?.getInt(FUNDS_RANGE, R.id.funds_day) ?: R.id.funds_day
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(PERIOD, period.name)
        outState.putBoolean(FUNDS_EXPANDED, fundsExpanded)
        outState.putInt(FUNDS_RANGE, fundsRange)
        super.onSaveInstanceState(outState)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val binding = FragmentDetailBinding.bind(view)
        val host = requireActivity() as HarborHost
        val session = host.dependencies.session
        val colorScheme = host.dependencies.preferences.priceColorScheme
        val actions = ViewModelProvider(this)[WatchlistActions::class.java]
        val id = selection.instrumentId
        val args = requireArguments()
        ViewCompat.setAccessibilityHeading(binding.heading, true)
        binding.heading.text = args.getString(ARG_NAME)
        binding.symbol.text = getString(R.string.hk_symbol, args.getString(ARG_SYMBOL))
        binding.lotSize.text = getString(R.string.lot_size, args.getInt(ARG_LOT))
        binding.back.setOnClickListener { requireActivity().onBackPressedDispatcher.onBackPressed() }
        binding.trade.setOnClickListener { host.navigator.showNotice(DesignR.string.trade, DesignR.string.trade_gate) }
        binding.star.setOnClickListener {
            actions.setMembership(host, requireContext(), id, !binding.star.isSelected)
        }
        binding.status.setOnRetryClick { market.retry() }
        binding.periods.check(PERIODS.entries.first { it.value == period }.key)
        binding.periods.setOnCheckedChangeListener { _, checked ->
            if (isResumed) {
                val next = PERIODS[checked]
                if (next != null && next != period) {
                    period = next
                    market.selectChart(selection)
                }
            }
        }
        binding.latest.setOnClickListener { binding.chart.clearReading() }
        binding.chart.onReadingChanged = { selected, latest, chartPeriod ->
            binding.showReading(selected, latest, chartPeriod)
        }
        bindFunds(binding, id, colorScheme)

        var displayedQuote: Quote? = null
        var displayedSeries: CandleSeries? = null
        var displayedScheme = colorScheme.value
        binding.showQuote(null, displayedScheme)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    session.userWatchlist.collect { binding.star.showWatchlistStar(id in it?.instrumentIds.orEmpty()) }
                }
                launch {
                    combine(session.sessionState, session.account, colorScheme) { identity, account, scheme ->
                        val position = if (identity is SessionState.Authenticated) {
                            account?.positions?.firstOrNull { it.instrumentId == id && it.quantity > 0 }
                        } else null
                        position to scheme
                    }.collect { (position, scheme) ->
                        binding.showPosition(position, scheme)
                    }
                }
                launch {
                    combine(market.state, colorScheme, ::Pair).collect { (state, scheme) ->
                        val chartSelection = state.selection?.takeIf { it.instrumentId == id } ?: return@collect
                        val quote = state.quotes[id]
                        if (quote != displayedQuote || scheme != displayedScheme) {
                            displayedQuote = quote
                            displayedScheme = scheme
                            binding.showQuote(quote, scheme)
                        }
                        binding.chart.setPriceColorScheme(scheme)
                        val live = state.status == StreamStatus.CONNECTED &&
                            quoteTopic(id) in state.liveTopics && chartSelection.topic in state.liveTopics
                        binding.status.render(state.status, live, quote != null)

                        val series = state.chart?.takeIf { it.selection == chartSelection }
                        val showChart = !series?.candles.isNullOrEmpty()
                        binding.chart.isVisible = showChart
                        binding.chartDates.isVisible = showChart
                        binding.chartStatus.isVisible = !showChart
                        if (!showChart) {
                            val message = when {
                                series != null -> R.string.chart_empty
                                state.chartFailed || state.status == StreamStatus.UNCONFIGURED -> R.string.chart_unavailable
                                else -> R.string.chart_loading
                            }
                            val text = getText(message)
                            if (binding.chartStatus.text != text) binding.chartStatus.text = text
                        }
                        if (displayedSeries != series) {
                            displayedSeries = series
                            val visible = series?.let { it.copy(candles = it.candles.takeLast(32)) }
                            binding.chart.submitSeries(visible)
                            visible?.candles?.takeIf { it.isNotEmpty() }?.let { candles ->
                                val formatter = chartFormatter(visible.selection.period)
                                binding.startDate.text = formatter.format(Instant.ofEpochMilli(candles.first().time))
                                binding.endDate.text = formatter.format(Instant.ofEpochMilli(candles.last().time))
                            }
                        }
                    }
                }
            }
        }
    }

    private fun bindFunds(binding: FragmentDetailBinding, id: String, colorScheme: StateFlow<PriceColorScheme>) {
        val requests = MutableStateFlow(if (fundsExpanded) RANGES[fundsRange] else null)
        val loaded = MutableStateFlow<Funds?>(null)
        var panel: FragmentFundsPanelBinding? = null
        fun updateExpanded() {
            if (fundsExpanded && panel == null) {
                panel = FragmentFundsPanelBinding.bind(binding.fundsStub.inflate()).also { body ->
                    body.fundsRanges.check(fundsRange)
                    body.fundsRanges.setOnCheckedChangeListener { _, checked ->
                        if (checked in RANGES) {
                            fundsRange = checked
                            requests.value = RANGES[checked]
                        }
                    }
                }
            }
            panel?.root?.isVisible = fundsExpanded
            binding.fundsChevron.rotation = if (fundsExpanded) -90f else 180f
            requests.value = if (fundsExpanded) RANGES[fundsRange] else null
        }
        updateExpanded()
        binding.fundsToggle.setOnClickListener { fundsExpanded = !fundsExpanded; updateExpanded() }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    requests.collectLatest { range ->
                        val body = panel ?: return@collectLatest
                        if (range == null) return@collectLatest
                        loaded.value = null
                        binding.fundsNet.text = null
                        body.fundsValues.isVisible = false
                        body.fundsStatus.isVisible = true
                        body.fundsStatus.setText(R.string.funds_loading)
                        loaded.value = try {
                            market.loadFunds(id, range)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            body.fundsStatus.setText(R.string.funds_error)
                            null
                        }
                    }
                }
                launch {
                    combine(loaded, colorScheme, ::Pair).collect { (funds, scheme) ->
                        if (funds != null) {
                            binding.fundsNet.text = getString(R.string.funds_net, signedAmount(funds.net))
                            binding.fundsNet.setTextColor(requireContext().changeColor(funds.net.toBigDecimal().signum(), scheme))
                            panel?.showFunds(funds, scheme)
                        }
                    }
                }
            }
        }
    }

    private fun signedAmount(value: String): String {
        val amount = value.toBigDecimal()
        val grouped = MONEY.format(amount)
        return if (amount.signum() > 0) "+$grouped" else grouped
    }

    private fun FragmentFundsPanelBinding.showFunds(funds: Funds, scheme: PriceColorScheme) {
        fundsValues.isVisible = true
        fundsStatus.isVisible = false
        val labels = listOf(fundLabel1, fundLabel2, fundLabel3)
        val values = listOf(fundValue1, fundValue2, fundValue3)
        val bars = listOf(fundBar1, fundBar2, fundBar3)
        val total = funds.categories.sumOf { it.net.toBigDecimal().abs() }
        funds.categories.take(labels.size).forEachIndexed { index, category ->
            val net = category.net.toBigDecimal()
            val color = requireContext().changeColor(net.signum(), scheme)
            labels[index].text = category.name
            values[index].text = signedAmount(category.net)
            values[index].setTextColor(color)
            bars[index].progressTintList = ColorStateList.valueOf(color)
            bars[index].progress = if (total.signum() == 0) 0 else (net.abs() * BigDecimal(100)).divideToIntegralValue(total).toInt()
        }
    }

    private fun FragmentDetailBinding.showPosition(position: Position?, scheme: PriceColorScheme) {
        ownPosition.isVisible = position != null
        if (position != null) {
            ownPosition.text = getString(
                R.string.detail_position, position.quantity, position.availableQuantity, signedAmount(position.unrealizedPnL),
            )
            ownPosition.setTextColor(requireContext().changeColor(position.unrealizedPnL.toBigDecimal().signum(), scheme))
        }
    }

    private fun FragmentDetailBinding.showQuote(quote: Quote?, scheme: PriceColorScheme) {
        val dash = getText(DesignR.string.dash)
        price.text = quote?.price ?: dash
        val color = requireContext().changeColor(quote?.direction ?: 0, scheme)
        price.setTextColor(if (quote == null) requireContext().getColor(DesignR.color.ink) else color)
        change.text = quote?.let { getString(R.string.quote_change, signed(it.change), signed(it.changePercent)) } ?: dash
        change.setTextColor(color)
        updateTime.text = quote?.let { getString(R.string.quote_time, CLOCK.format(Instant.ofEpochMilli(it.asOf))) }
        open.text = quote?.open ?: dash
        high.text = quote?.high ?: dash
        low.text = quote?.low ?: dash
        previousClose.text = quote?.previousClose ?: dash
        volume.text = quote?.let { compactQuantity(it.volume.toBigDecimal()) } ?: dash
        turnover.text = quote?.let { compactQuantity(it.turnover.toBigDecimal()) } ?: dash
        bid.text = quote?.bid ?: dash
        ask.text = quote?.ask ?: dash
    }

    private fun FragmentDetailBinding.showReading(selected: Candle?, last: Candle?, period: ChartPeriod?) {
        latest.isVisible = selected != null
        chartReading.isVisible = last != null
        val formatter = chartFormatter(period)
        val text = when {
            selected != null -> getString(
                R.string.chart_reading,
                formatter.format(Instant.ofEpochMilli(selected.time)),
                selected.open.priceLabel(), selected.high.priceLabel(), selected.low.priceLabel(), selected.close.priceLabel(),
            )
            last != null -> getString(R.string.chart_summary, formatter.format(Instant.ofEpochMilli(last.time)), last.close.priceLabel())
            else -> null
        }
        if (chartReading.text != text) chartReading.text = text
    }

    private fun compactQuantity(amount: BigDecimal): String = when {
        amount >= BigDecimal(100_000_000) -> getString(R.string.units_hundred_million, COMPACT.format(amount.movePointLeft(8)))
        amount >= BigDecimal(10_000) -> getString(R.string.units_ten_thousand, COMPACT.format(amount.movePointLeft(4)))
        else -> COMPACT.format(amount)
    }

    companion object {
        private const val ARG_ID = "instrumentId"
        private const val ARG_NAME = "instrumentName"
        private const val ARG_SYMBOL = "instrumentSymbol"
        private const val ARG_LOT = "lotSize"
        private const val PERIOD = "period"
        private const val FUNDS_EXPANDED = "fundsExpanded"
        private const val FUNDS_RANGE = "fundsRange"
        private val HK = ZoneId.of("Asia/Hong_Kong")
        private val CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT).withZone(HK)
        private val MINUTE = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT).withZone(HK)
        private val DATE = DateTimeFormatter.ofPattern("MM/dd", Locale.ROOT).withZone(HK)
        private val MONEY = NumberFormat.getNumberInstance(Locale.forLanguageTag("en-HK")).apply {
            minimumFractionDigits = 2
            maximumFractionDigits = 2
        }
        private val COMPACT = NumberFormat.getNumberInstance(Locale.forLanguageTag("en-HK")).apply { maximumFractionDigits = 1 }
        private val PERIODS = mapOf(
            R.id.minute to ChartPeriod.MINUTE, R.id.day to ChartPeriod.DAY,
            R.id.week to ChartPeriod.WEEK, R.id.month to ChartPeriod.MONTH,
        )
        private val RANGES = mapOf(R.id.funds_day to "1d", R.id.funds_five to "5d", R.id.funds_twenty to "20d")

        private fun chartFormatter(period: ChartPeriod?) = if (period == ChartPeriod.MINUTE) MINUTE else DATE

        fun forInstrument(instrument: Instrument) = DetailFragment().apply {
            arguments = bundleOf(
                ARG_ID to instrument.id, ARG_NAME to instrument.name, ARG_SYMBOL to instrument.symbol, ARG_LOT to instrument.lotSize,
            )
        }
    }
}

private fun Float.priceLabel(): String = String.format(Locale.ROOT, "%.2f", this)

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
import dev.nativeclients.harbor.core.model.ChartIndicators
import dev.nativeclients.harbor.core.model.ChartOverlay
import dev.nativeclients.harbor.core.model.ChartPeriod
import dev.nativeclients.harbor.core.model.ChartSelection
import dev.nativeclients.harbor.core.model.ChartSubIndicator
import dev.nativeclients.harbor.core.model.Funds
import dev.nativeclients.harbor.core.model.Instrument
import dev.nativeclients.harbor.core.model.MarketState
import dev.nativeclients.harbor.core.model.Position
import dev.nativeclients.harbor.core.model.PriceColorScheme
import dev.nativeclients.harbor.core.model.Quote
import dev.nativeclients.harbor.core.model.SessionState
import dev.nativeclients.harbor.core.model.StreamStatus
import dev.nativeclients.harbor.core.model.quoteTopic
import dev.nativeclients.harbor.feature.market.databinding.FragmentDetailBinding
import dev.nativeclients.harbor.feature.market.databinding.FragmentFundsPanelBinding
import java.math.BigDecimal
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import dev.nativeclients.harbor.core.design.R as DesignR

class DetailFragment : Fragment(R.layout.fragment_detail) {
    private val market get() = (requireActivity() as HarborHost).dependencies.market
    private var period = ChartPeriod.DAY
    private var chartOverlay = ChartOverlay.MA
    private var chartSubIndicator = ChartSubIndicator.VOL
    private var fundsExpanded = false
    private var fundsRange = R.id.funds_day

    val selection: ChartSelection
        get() = ChartSelection(requireNotNull(requireArguments().getString(ARG_ID)), period)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        period = savedInstanceState?.getString(PERIOD)?.let(ChartPeriod::valueOf) ?: ChartPeriod.DAY
        chartOverlay = savedInstanceState?.getString(OVERLAY)?.let(ChartOverlay::valueOf) ?: ChartOverlay.MA
        chartSubIndicator = savedInstanceState?.getString(SUB_INDICATOR)?.let(ChartSubIndicator::valueOf) ?: ChartSubIndicator.VOL
        fundsExpanded = savedInstanceState?.getBoolean(FUNDS_EXPANDED) ?: false
        fundsRange = savedInstanceState?.getInt(FUNDS_RANGE, R.id.funds_day) ?: R.id.funds_day
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(PERIOD, period.name)
        outState.putString(OVERLAY, chartOverlay.name)
        outState.putString(SUB_INDICATOR, chartSubIndicator.name)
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
        bindDetailTrade(binding, host, id, viewLifecycleOwner)
        binding.star.setOnClickListener {
            actions.setMembership(host, requireContext(), id, !binding.star.isSelected)
        }
        binding.status.setOnRetryClick { market.retry() }
        bindChart(binding, id)
        bindFunds(binding, id, colorScheme)

        var displayedQuote: Quote? = null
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
                        val chartSelection = state.selection?.takeIf { it.instrumentId == id && it.period == period } ?: return@collect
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
                    }
                }
            }
        }
    }

    private fun bindChart(binding: FragmentDetailBinding, id: String) {
        binding.scroll.chart = binding.chart
        binding.periods.check(PERIODS.entries.first { it.value == period }.key)
        binding.chartOverlays.check(OVERLAYS.entries.first { it.value == chartOverlay }.key)
        binding.chartSubIndicators.check(SUB_INDICATORS.entries.first { it.value == chartSubIndicator }.key)
        binding.chartOverlays.isVisible = period != ChartPeriod.MINUTE
        binding.chart.overlay = chartOverlay
        binding.chart.subIndicator = chartSubIndicator
        binding.chartOverlays.setOnCheckedChangeListener { _, checked ->
            val next = OVERLAYS[checked] ?: return@setOnCheckedChangeListener
            chartOverlay = next
            binding.chart.overlay = next
        }
        binding.chartSubIndicators.setOnCheckedChangeListener { _, checked ->
            val next = SUB_INDICATORS[checked] ?: return@setOnCheckedChangeListener
            chartSubIndicator = next
            binding.chart.subIndicator = next
        }
        binding.latest.setOnClickListener { binding.chart.jumpToLatest() }
        var reading: ChartReadingState? = null
        binding.chart.onChartStateChanged = { state ->
            binding.showReading(state, reading)
            reading = state
        }

        val store = market
        var activeSelection = selection
        var selectionVersion = 0
        var previousClose: String? = null
        binding.periods.setOnCheckedChangeListener { _, checked ->
            val next = PERIODS[checked] ?: return@setOnCheckedChangeListener
            if (isResumed && next != period) {
                period = next
                activeSelection = selection
                selectionVersion++
                binding.chartOverlays.isVisible = period != ChartPeriod.MINUTE
                binding.chart.submitSeries(null, null)
                store.selectChart(activeSelection)
                binding.showChartStatus(store.state.value)
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    store.state.collect { state ->
                        if (state.selection != activeSelection) return@collect
                        val reference = if (period == ChartPeriod.MINUTE) state.quotes[id]?.previousClose else null
                        if (previousClose != reference) {
                            previousClose = reference
                            binding.chart.previousClose = reference?.toFloatOrNull()
                        }
                        binding.showChartStatus(state)
                    }
                }
                launch {
                    store.state.map { it.chart }.distinctUntilChanged().conflate().collect { series ->
                        if (series == null || series.selection != activeSelection) return@collect
                        val version = selectionVersion
                        val indicators = withContext(Dispatchers.Default) { ChartIndicators.compute(series.candles) }
                        val state = store.state.value
                        if (version == selectionVersion && state.selection == series.selection) {
                            binding.chart.submitSeries(series, indicators)
                            binding.showChartStatus(state)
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

    private fun FragmentDetailBinding.showChartStatus(state: MarketState) {
        chartStatus.isVisible = !chart.isVisible
        if (!chartStatus.isVisible) return
        val message = when {
            state.chart?.candles?.isEmpty() == true -> R.string.chart_empty
            state.chartFailed || state.status == StreamStatus.UNCONFIGURED -> R.string.chart_unavailable
            else -> R.string.chart_loading
        }
        val text = getText(message)
        if (chartStatus.text != text) chartStatus.text = text
    }

    private fun FragmentDetailBinding.showReading(state: ChartReadingState, previous: ChartReadingState?) {
        val candle = state.selectedCandle ?: state.latestCandle
        latest.isVisible = state.selectedCandle != null || !state.pinnedToLatest
        chart.isVisible = candle != null
        chartDates.isVisible = candle != null
        chartReading.isVisible = candle != null
        val formatter = chartFormatter(state.period)
        if (state.period != previous?.period || candle != (previous?.selectedCandle ?: previous?.latestCandle)) {
            chartReading.text = candle?.let {
                getString(
                    R.string.chart_reading,
                    formatter.format(Instant.ofEpochMilli(it.time)),
                    it.open.priceLabel(), it.high.priceLabel(), it.low.priceLabel(), it.close.priceLabel(),
                )
            }
        }
        if (state.period != previous?.period || state.visibleStartTime != previous?.visibleStartTime) {
            startDate.text = state.visibleStartTime?.let { formatter.format(Instant.ofEpochMilli(it)) }
        }
        if (state.period != previous?.period || state.visibleEndTime != previous?.visibleEndTime) {
            endDate.text = state.visibleEndTime?.let { formatter.format(Instant.ofEpochMilli(it)) }
        }

        val values = state.indicators
        val overlayText = when {
            values == null -> null
            state.period == ChartPeriod.MINUTE -> getString(R.string.chart_reading_vwap, values.vwap.priceLabel())
            chartOverlay == ChartOverlay.MA -> getString(
                R.string.chart_reading_ma, values.ma5.priceLabel(), values.ma10.priceLabel(), values.ma20.priceLabel(),
            )
            chartOverlay == ChartOverlay.BOLL -> getString(
                R.string.chart_reading_boll, values.bollUpper.priceLabel(), values.bollMid.priceLabel(), values.bollLower.priceLabel(),
            )
            else -> null
        }
        val subText = if (values == null || candle == null) null else when (chartSubIndicator) {
            ChartSubIndicator.VOL -> getString(R.string.chart_reading_vol, compactQuantity(candle.volume.toBigDecimal()))
            ChartSubIndicator.MACD -> getString(
                R.string.chart_reading_macd,
                values.macdDif.priceLabel(MACD_VALUE), values.macdDea.priceLabel(MACD_VALUE), values.macdHist.priceLabel(MACD_VALUE),
            )
            ChartSubIndicator.RSI -> getString(
                R.string.chart_reading_rsi, values.rsi6.priceLabel(), values.rsi12.priceLabel(), values.rsi24.priceLabel(),
            )
        }
        chartOverlayReading.isVisible = overlayText != null
        chartSubReading.isVisible = subText != null
        if (chartOverlayReading.text.toString() != overlayText.orEmpty()) chartOverlayReading.text = overlayText
        if (chartSubReading.text.toString() != subText.orEmpty()) chartSubReading.text = subText
    }

    private fun Float.priceLabel(format: NumberFormat = PRICE_VALUE): String =
        if (isFinite()) format.format(toDouble()) else getString(DesignR.string.dash)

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
        private const val OVERLAY = "chartOverlay"
        private const val SUB_INDICATOR = "chartSubIndicator"
        private const val FUNDS_EXPANDED = "fundsExpanded"
        private const val FUNDS_RANGE = "fundsRange"
        private val HK = ZoneId.of("Asia/Hong_Kong")
        private val CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT).withZone(HK)
        private val MINUTE = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT).withZone(HK)
        private val DATE = DateTimeFormatter.ofPattern("yyyy/MM/dd", Locale.ROOT).withZone(HK)
        private val PRICE_VALUE = DecimalFormat("0.00", DecimalFormatSymbols.getInstance(Locale.ROOT))
        private val MACD_VALUE = DecimalFormat("0.000", DecimalFormatSymbols.getInstance(Locale.ROOT))
        private val MONEY = NumberFormat.getNumberInstance(Locale.forLanguageTag("en-HK")).apply {
            minimumFractionDigits = 2
            maximumFractionDigits = 2
        }
        private val COMPACT = NumberFormat.getNumberInstance(Locale.forLanguageTag("en-HK")).apply { maximumFractionDigits = 1 }
        private val PERIODS = mapOf(
            R.id.minute to ChartPeriod.MINUTE, R.id.day to ChartPeriod.DAY,
            R.id.week to ChartPeriod.WEEK, R.id.month to ChartPeriod.MONTH,
        )
        private val OVERLAYS = mapOf(R.id.chart_ma to ChartOverlay.MA, R.id.chart_boll to ChartOverlay.BOLL, R.id.chart_none to ChartOverlay.NONE)
        private val SUB_INDICATORS = mapOf(
            R.id.chart_vol to ChartSubIndicator.VOL, R.id.chart_macd to ChartSubIndicator.MACD, R.id.chart_rsi to ChartSubIndicator.RSI,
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

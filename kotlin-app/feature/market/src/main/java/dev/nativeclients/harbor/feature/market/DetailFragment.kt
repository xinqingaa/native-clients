package dev.nativeclients.harbor.feature.market

import android.content.res.ColorStateList
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import androidx.core.os.bundleOf
import androidx.core.view.ViewCompat
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dev.nativeclients.harbor.core.design.HarborHost
import dev.nativeclients.harbor.core.design.changeColor
import dev.nativeclients.harbor.core.design.changeSoftColor
import dev.nativeclients.harbor.core.design.signed
import dev.nativeclients.harbor.core.model.ChartIndicatorCalculator
import dev.nativeclients.harbor.core.model.ChartOverlay
import dev.nativeclients.harbor.core.model.ChartPeriod
import dev.nativeclients.harbor.core.model.ChartSelection
import dev.nativeclients.harbor.core.model.ChartSubIndicator
import dev.nativeclients.harbor.core.model.Funds
import dev.nativeclients.harbor.core.model.Instrument
import dev.nativeclients.harbor.core.model.MarketState
import dev.nativeclients.harbor.core.model.MoneyMath
import dev.nativeclients.harbor.core.model.OrderSide
import dev.nativeclients.harbor.core.model.Position
import dev.nativeclients.harbor.core.model.PriceColorScheme
import dev.nativeclients.harbor.core.model.Quote
import dev.nativeclients.harbor.core.model.SessionState
import dev.nativeclients.harbor.core.model.StreamStatus
import dev.nativeclients.harbor.core.model.quoteTopic
import dev.nativeclients.harbor.feature.market.databinding.FragmentDetailBinding
import dev.nativeclients.harbor.feature.market.databinding.FragmentFundsPanelBinding
import dev.nativeclients.harbor.feature.market.databinding.RowOrderBookBinding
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
    private var displayedOverlay: ChartOverlay? = null
    private var detailPanel = R.id.detail_book
    private var fundsRange = R.id.funds_day

    val selection: ChartSelection
        get() = ChartSelection(requireNotNull(requireArguments().getString(ARG_ID)), period)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        period = savedInstanceState?.getString(PERIOD)?.let(ChartPeriod::valueOf) ?: ChartPeriod.DAY
        chartOverlay = savedInstanceState?.getString(OVERLAY)?.let(ChartOverlay::valueOf) ?: ChartOverlay.MA
        chartSubIndicator = savedInstanceState?.getString(SUB_INDICATOR)?.let(ChartSubIndicator::valueOf) ?: ChartSubIndicator.VOL
        detailPanel = savedInstanceState?.getInt(DETAIL_PANEL, R.id.detail_book) ?: R.id.detail_book
        fundsRange = savedInstanceState?.getInt(FUNDS_RANGE, R.id.funds_day) ?: R.id.funds_day
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(PERIOD, period.name)
        outState.putString(OVERLAY, chartOverlay.name)
        outState.putString(SUB_INDICATOR, chartSubIndicator.name)
        outState.putInt(DETAIL_PANEL, detailPanel)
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
        binding.symbol.text = getString(R.string.detail_subtitle, id, args.getInt(ARG_LOT))
        binding.discussionTitle.text = getString(R.string.discussion_entry_title, binding.heading.text)
        binding.back.setOnClickListener { requireActivity().onBackPressedDispatcher.onBackPressed() }
        val trade = bindDetailTrade(binding, host, id, viewLifecycleOwner)
        val orderBook = OrderBook(binding, trade)
        val caption = MarketCaption(binding.updateTime)
        val toggle = View.OnClickListener {
            actions.setMembership(host, requireContext(), id, !binding.star.isSelected)
        }
        binding.star.setOnClickListener(toggle)
        binding.footerStar.setOnClickListener(toggle)
        binding.openCommunity.setOnClickListener { host.showCommunityTab() }
        binding.footerDiscuss.contentDescription = getText(R.string.detail_discuss_action)
        binding.footerDiscuss.setOnClickListener {
            binding.detailPanels.check(R.id.detail_discussion)
            binding.scroll.post { binding.scroll.smoothScrollTo(0, binding.detailPanels.top) }
        }
        binding.status.setOnRetryClick { market.retry() }
        bindChart(binding, id, host.dependencies.chartIndicators)
        bindPanels(binding, id, colorScheme)

        var displayedQuote: Quote? = null
        var displayedScheme = colorScheme.value
        var displayedUpdate: Pair<Long?, Boolean>? = null
        binding.showQuote(null, displayedScheme)
        binding.showTradeColors(displayedScheme)
        orderBook.show(null, displayedScheme)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    session.userWatchlist.collect {
                        binding.showStar(id in it?.instrumentIds.orEmpty())
                    }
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
                        val quote = state.quotes[id]
                        if (scheme != displayedScheme) binding.showTradeColors(scheme)
                        orderBook.show(quote, scheme)
                        val live = state.status == StreamStatus.CONNECTED && quoteTopic(id) in state.liveTopics
                        val update = quote?.asOf to live
                        if (update != displayedUpdate) {
                            displayedUpdate = update
                            val context = binding.root.context
                            val clock = quote?.let { CLOCK.format(Instant.ofEpochMilli(it.asOf)) }
                            val label = if (clock == null) getText(R.string.quote_syncing) else
                                getString(if (live) R.string.quote_time else R.string.quote_time_cached, clock)
                            caption.show(label, context.getColor(if (live) DesignR.color.fall else DesignR.color.warn))
                        }
                        if (quote != displayedQuote || scheme != displayedScheme) {
                            displayedQuote = quote
                            displayedScheme = scheme
                            binding.showQuote(quote, scheme)
                        }
                        binding.chart.setPriceColorScheme(scheme)
                        binding.chart.latestPrice = quote?.price?.toFloatOrNull()
                        binding.status.render(state.status, live, quote != null)
                        binding.status.isVisible = state.status.canRetry || state.status == StreamStatus.UNCONFIGURED
                    }
                }
            }
        }
    }

    private fun bindChart(binding: FragmentDetailBinding, id: String, calculator: ChartIndicatorCalculator) {
        binding.scroll.chart = binding.chart
        binding.periods.check(PERIODS.entries.first { it.value == period }.key)
        binding.chartOverlays.check(OVERLAYS.entries.first { it.value == chartOverlay }.key)
        binding.chartSubIndicators.check(SUB_INDICATORS.entries.first { it.value == chartSubIndicator }.key)
        binding.overlayControls.isVisible = period != ChartPeriod.MINUTE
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
        binding.zoomOut.setOnClickListener { binding.chart.zoomBy(0.8f) }
        binding.zoomIn.setOnClickListener { binding.chart.zoomBy(1.25f) }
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
                binding.overlayControls.isVisible = period != ChartPeriod.MINUTE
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
                        val indicators = withContext(Dispatchers.Default) { calculator.compute(series.candles) }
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

    private fun bindPanels(binding: FragmentDetailBinding, id: String, colorScheme: StateFlow<PriceColorScheme>) {
        val requests = MutableStateFlow<String?>(null)
        val loaded = MutableStateFlow<Funds?>(null)
        var panel: FragmentFundsPanelBinding? = null
        fun showPanel() {
            val showFunds = detailPanel == R.id.detail_funds
            binding.bookPanel.isVisible = detailPanel == R.id.detail_book
            binding.discussionPanel.isVisible = detailPanel == R.id.detail_discussion
            if (showFunds && panel == null) {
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
            panel?.root?.isVisible = showFunds
            requests.value = if (showFunds) RANGES[fundsRange] else null
        }
        binding.detailPanels.check(detailPanel)
        binding.detailPanels.setOnCheckedChangeListener { _, checked ->
            if (checked != View.NO_ID) {
                detailPanel = checked
                showPanel()
            }
        }
        showPanel()
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    requests.collectLatest { range ->
                        val body = panel ?: return@collectLatest
                        if (range == null) return@collectLatest
                        loaded.value = null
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
        fundsNet.text = getString(R.string.funds_amount, signedAmount(funds.net))
        fundsNet.setTextColor(requireContext().changeColor(funds.net.toBigDecimal().signum(), scheme))
        val labels = listOf(fundLabel1, fundLabel2, fundLabel3)
        val values = listOf(fundValue1, fundValue2, fundValue3)
        val bars = listOf(fundBar1, fundBar2, fundBar3)
        val total = funds.categories.sumOf { it.net.toBigDecimal().abs() }
        labels.indices.forEach { index ->
            val category = funds.categories.getOrNull(index)
            (labels[index].parent as View).isVisible = category != null
            if (category == null) return@forEach
            val net = category.net.toBigDecimal()
            val color = requireContext().changeColor(net.signum(), scheme)
            labels[index].text = category.name
            values[index].text = signedAmount(category.net)
            values[index].setTextColor(color)
            bars[index].progressTintList = ColorStateList.valueOf(color)
            bars[index].progress = if (total.signum() == 0) 0 else (net.abs() * BigDecimal(100)).divideToIntegralValue(total).toInt()
        }
    }

    private fun FragmentDetailBinding.showStar(starred: Boolean) {
        star.showWatchlistStar(starred)
        val context = root.context
        val color = context.getColor(if (starred) DesignR.color.warn else DesignR.color.ink_secondary)
        star.imageTintList = ColorStateList.valueOf(color)
        footerStarIcon.setTextColor(color)
        footerStarIcon.setText(if (starred) R.string.star_filled else R.string.star_outline)
        footerStarLabel.setText(if (starred) R.string.detail_added_star else R.string.detail_add_star)
        footerStar.contentDescription = star.contentDescription
        footerStar.isSelected = starred
    }

    private fun FragmentDetailBinding.showTradeColors(scheme: PriceColorScheme) {
        val context = root.context
        buy.backgroundTintList = ColorStateList.valueOf(context.changeColor(1, scheme))
        sell.backgroundTintList = ColorStateList.valueOf(context.changeColor(-1, scheme))
        positionSell.backgroundTintList = ColorStateList.valueOf(context.changeSoftColor(-1, scheme))
        positionSell.setTextColor(context.changeColor(-1, scheme))
    }

    private fun FragmentDetailBinding.showPosition(position: Position?, scheme: PriceColorScheme) {
        positionCard.isVisible = position != null
        if (position != null) {
            ownPosition.text = getString(R.string.detail_position_quantity, position.quantity, position.availableQuantity)
            positionPnl.text = getString(R.string.detail_position_pnl, signedAmount(position.unrealizedPnL))
            positionPnl.setTextColor(requireContext().changeColor(position.unrealizedPnL.toBigDecimal().signum(), scheme))
        }
    }

    private fun FragmentDetailBinding.showQuote(quote: Quote?, scheme: PriceColorScheme) {
        val dash = getText(DesignR.string.dash)
        val context = root.context
        val direction = quote?.direction ?: 0
        val color = if (direction == 0) context.getColor(DesignR.color.ink) else context.changeColor(direction, scheme)
        price.text = quote?.price ?: dash
        price.setTextColor(color)
        change.text = quote?.let { getString(R.string.quote_change, signed(it.change), signed(it.changePercent)) } ?: dash
        change.setTextColor(color)
        open.text = quote?.open ?: dash
        high.text = quote?.high ?: dash
        high.setTextColor(context.changeColor(1, scheme))
        low.text = quote?.low ?: dash
        low.setTextColor(context.changeColor(-1, scheme))
        previousClose.text = quote?.previousClose ?: dash
        volume.text = quote?.let { compactQuantity(it.volume.toBigDecimal()) } ?: dash
        turnover.text = quote?.let { compactQuantity(it.turnover.toBigDecimal()) } ?: dash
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
        chart.isInvisible = candle == null
        chartDates.isVisible = candle != null
        chartReading.isVisible = candle != null
        zoomIn.isEnabled = candle != null
        zoomOut.isEnabled = candle != null
        chartStatus.isVisible = candle == null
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
        if (state.period != previous?.period || state.visibleMiddleTime != previous?.visibleMiddleTime) {
            middleDate.text = state.visibleMiddleTime
                ?.takeUnless { it == state.visibleStartTime || it == state.visibleEndTime }
                ?.let { formatter.format(Instant.ofEpochMilli(it)) }
        }
        if (state.period != previous?.period || state.visibleEndTime != previous?.visibleEndTime) {
            endDate.text = state.visibleEndTime?.let { formatter.format(Instant.ofEpochMilli(it)) }
        }

        val values = state.indicators
        if (state.period != previous?.period || values != previous?.indicators ||
            displayedOverlay != chartOverlay
        ) {
            displayedOverlay = chartOverlay
            val overlayText = values?.let { indicatorReading(state.period, it) }
            chartOverlayReading.isVisible = overlayText != null
            chartOverlayReading.text = overlayText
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
        chartSubReading.isVisible = subText != null
        if (chartSubReading.text.toString() != subText.orEmpty()) chartSubReading.text = subText
    }

    private fun indicatorReading(period: ChartPeriod?, values: ChartIndicatorSnapshot): CharSequence? {
        val readings = when {
            period == ChartPeriod.MINUTE -> listOf(R.string.chart_reading_vwap to values.vwap)
            chartOverlay == ChartOverlay.MA -> listOf(
                R.string.chart_reading_ma5 to values.ma5,
                R.string.chart_reading_ma10 to values.ma10,
                R.string.chart_reading_ma20 to values.ma20,
            )
            chartOverlay == ChartOverlay.BOLL -> listOf(
                R.string.chart_reading_upper to values.bollUpper,
                R.string.chart_reading_mid to values.bollMid,
                R.string.chart_reading_lower to values.bollLower,
            )
            else -> return null
        }
        val colors = intArrayOf(DesignR.color.chart_indicator_gold, DesignR.color.chart_ma10, DesignR.color.chart_indicator_violet)
        return SpannableStringBuilder().apply {
            readings.forEachIndexed { index, (label, value) ->
                if (index > 0) append("  ·  ")
                val start = length
                append(getString(label, value.priceLabel()))
                setSpan(ForegroundColorSpan(requireContext().getColor(colors[index])), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
    }

    private class OrderBook(
        binding: FragmentDetailBinding,
        private val openTrade: (OrderSide, String?) -> Unit,
    ) {
        private data class Snapshot(val bid: String?, val ask: String?, val last: String?, val scheme: PriceColorScheme)
        private data class Level(val priceCents: Long?, val quantity: Int)

        private val context = binding.root.context
        private val inflater = android.view.LayoutInflater.from(context)
        private val bids = (1..5).map { level ->
            RowOrderBookBinding.inflate(inflater, binding.bids, true).apply {
                this.level.text = context.getString(R.string.bid_level, level)
            }
        }
        private val asks = (1..5).map { level ->
            RowOrderBookBinding.inflate(inflater, binding.asks, true).apply {
                this.level.text = context.getString(R.string.ask_level, level)
            }
        }
        private var rendered: Snapshot? = null
        private val bidRatio = binding.bidRatio
        private val askRatio = binding.askRatio
        private val bidRatioBar = binding.bidRatioBar
        private val askRatioBar = binding.askRatioBar
        private val dash = context.getText(DesignR.string.dash)
        private val muted = context.getColor(DesignR.color.ink_muted)

        fun show(quote: Quote?, scheme: PriceColorScheme) {
            val snapshot = Snapshot(quote?.bid, quote?.ask, quote?.price, scheme)
            if (rendered == snapshot) return

            val bidColor = context.changeColor(1, scheme)
            val askColor = context.changeColor(-1, scheme)
            if (rendered?.scheme != scheme) {
                val bidDepthColor = context.changeSoftColor(1, scheme)
                val askDepthColor = context.changeSoftColor(-1, scheme)
                bids.forEach { it.setDepthColor(bidDepthColor, Gravity.RIGHT) }
                asks.forEach { it.setDepthColor(askDepthColor, Gravity.LEFT) }
                bidRatioBar.setBackgroundColor(bidColor)
                askRatioBar.setBackgroundColor(askColor)
            }
            rendered = snapshot

            // Keep this synthetic depth in step with TradeDepth; quotes only carry the best bid and ask.
            val last = snapshot.last.validPrice()
            val bid = snapshot.bid.validPrice() ?: last?.minus(PRICE_STEP)
            val ask = snapshot.ask.validPrice() ?: last?.plus(PRICE_STEP)
            val seed = ((last ?: 0L) + 50) / 100
            val bidLevels = (1..5).map { level ->
                Level(
                    bid?.minus((level - 1) * PRICE_STEP)?.coerceIn(PRICE_RANGE),
                    (3 + ((level * 11 + seed) % 19).toInt()) * LOT_SIZE,
                )
            }
            val askLevels = (1..5).map { level ->
                Level(
                    ask?.plus((level - 1) * PRICE_STEP)?.coerceIn(PRICE_RANGE),
                    (2 + ((level * 7 + seed) % 18).toInt()) * LOT_SIZE,
                )
            }
            val maxQuantity = maxOf(bidLevels.maxOf { it.quantity }, askLevels.maxOf { it.quantity })
            bids.forEachIndexed { index, row -> row.show(bidLevels[index], OrderSide.BUY, bidColor, maxQuantity) }
            asks.forEachIndexed { index, row -> row.show(askLevels[index], OrderSide.SELL, askColor, maxQuantity) }
            showRatio(
                bidLevels.sumOf { if (it.priceCents == null) 0 else it.quantity },
                askLevels.sumOf { if (it.priceCents == null) 0 else it.quantity },
                bidColor,
                askColor,
            )
        }

        private fun String?.validPrice() = this?.let(MoneyMath::parseCentsOrNull)?.takeIf { it in PRICE_RANGE }

        private fun RowOrderBookBinding.setDepthColor(color: Int, gravity: Int) {
            val surface = requireNotNull(context.getDrawable(R.drawable.order_book_row))
            val depth = ClipDrawable(ColorDrawable(color), gravity, ClipDrawable.HORIZONTAL)
            root.background = LayerDrawable(arrayOf(surface, depth))
        }

        private fun RowOrderBookBinding.show(level: Level, side: OrderSide, color: Int, maxQuantity: Int) {
            val price = level.priceCents?.let(MoneyMath::formatCents)
            levelPrice.text = price ?: dash
            levelPrice.setTextColor(if (price == null) muted else color)
            levelSize.text = if (price == null) dash else level.quantity.toString()
            val depth = (root.background as LayerDrawable).getDrawable(1)
            depth.level = if (price == null) 0 else level.quantity * 10_000 / maxQuantity
            root.setOnClickListener(if (price == null) null else View.OnClickListener { openTrade(side, price) })
            root.isClickable = price != null
            root.isFocusable = price != null
        }

        private fun showRatio(bidQuantity: Int, askQuantity: Int, bidColor: Int, askColor: Int) {
            val total = bidQuantity + askQuantity
            bidRatioBar.updateLayoutParams<LinearLayout.LayoutParams> { weight = bidQuantity.toFloat() }
            askRatioBar.updateLayoutParams<LinearLayout.LayoutParams> { weight = askQuantity.toFloat() }
            bidRatioBar.isVisible = bidQuantity > 0
            askRatioBar.isVisible = askQuantity > 0
            if (total == 0) {
                bidRatio.setText(R.string.bid_ratio_missing)
                askRatio.setText(R.string.ask_ratio_missing)
                bidRatio.setTextColor(muted)
                askRatio.setTextColor(muted)
                return
            }

            val bidTenths = (bidQuantity * 1_000 + total / 2) / total
            val askTenths = 1_000 - bidTenths
            bidRatio.text = context.getString(R.string.bid_ratio, bidTenths / 10, bidTenths % 10)
            askRatio.text = context.getString(R.string.ask_ratio, askTenths / 10, askTenths % 10)
            bidRatio.setTextColor(bidColor)
            askRatio.setTextColor(askColor)
        }

        private companion object {
            const val PRICE_STEP = 20L
            const val LOT_SIZE = 100
            val PRICE_RANGE = 100L..1_000_000L
        }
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
        private const val ARG_LOT = "lotSize"
        private const val PERIOD = "period"
        private const val OVERLAY = "chartOverlay"
        private const val SUB_INDICATOR = "chartSubIndicator"
        private const val DETAIL_PANEL = "detailPanel"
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
                ARG_ID to instrument.id, ARG_NAME to instrument.name, ARG_LOT to instrument.lotSize,
            )
        }
    }
}

package dev.nativeclients.harbor.feature.account

import android.content.res.ColorStateList
import android.graphics.drawable.LayerDrawable
import android.os.Bundle
import android.text.Spannable
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dev.nativeclients.harbor.core.design.HarborHost
import dev.nativeclients.harbor.core.design.cancelMessage
import dev.nativeclients.harbor.core.design.changeColor
import dev.nativeclients.harbor.core.design.changeSoftColor
import dev.nativeclients.harbor.core.design.labelRes
import dev.nativeclients.harbor.core.design.marketTradeTime
import dev.nativeclients.harbor.core.design.signed
import dev.nativeclients.harbor.core.model.AccountSnapshot
import dev.nativeclients.harbor.core.model.Instrument
import dev.nativeclients.harbor.core.model.MoneyMath
import dev.nativeclients.harbor.core.model.Order
import dev.nativeclients.harbor.core.model.OrderSide
import dev.nativeclients.harbor.core.model.OrderStatus
import dev.nativeclients.harbor.core.model.OrdersSnapshot
import dev.nativeclients.harbor.core.model.PriceColorScheme
import dev.nativeclients.harbor.core.model.SessionState
import dev.nativeclients.harbor.core.model.TradesSnapshot
import dev.nativeclients.harbor.core.model.isActive
import dev.nativeclients.harbor.feature.account.databinding.FragmentAccountBinding
import dev.nativeclients.harbor.feature.account.databinding.RowAccountFillBinding
import dev.nativeclients.harbor.feature.account.databinding.RowAccountTradeBinding
import dev.nativeclients.harbor.feature.account.databinding.RowPositionBinding
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import dev.nativeclients.harbor.core.design.R as DesignR

class AccountFragment : Fragment(R.layout.fragment_account) {
    private val section = MutableStateFlow(R.id.positions_tab)
    private var hideAssets = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        section.value = savedInstanceState?.getInt(SECTION, R.id.positions_tab) ?: R.id.positions_tab
        hideAssets = savedInstanceState?.getBoolean(HIDE_ASSETS) ?: false
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(SECTION, section.value)
        outState.putBoolean(HIDE_ASSETS, hideAssets)
        super.onSaveInstanceState(outState)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val binding = FragmentAccountBinding.bind(view)
        val host = requireActivity() as HarborHost
        val dependencies = host.dependencies
        val session = dependencies.session
        val owner = viewLifecycleOwner
        ViewCompat.setAccessibilityHeading(binding.heading, true)
        binding.sections.check(section.value)
        binding.sections.setOnCheckedChangeListener { _, id ->
            section.value = id
            binding.historyFeedback.isVisible = false
        }
        binding.settings.setOnClickListener { host.navigator.openSettings() }
        binding.settingsRow.setOnClickListener { host.navigator.openSettings() }
        // An empty symbol routes to the desk without supplying a replacement draft.
        binding.quickTrade.setOnClickListener { host.navigator.openTrade(instrumentId = "") }
        binding.switchAccount.setOnClickListener {
            binding.switchAccount.isEnabled = false
            owner.lifecycleScope.launch {
                try {
                    session.logout()
                    host.navigator.openAuth()
                } finally {
                    binding.switchAccount.isEnabled = true
                }
            }
        }
        binding.toggleAmounts.setOnClickListener {
            hideAssets = !hideAssets
            binding.renderAssets(session.account.value)
        }
        binding.login.setOnClickListener { host.navigator.openAuth() }
        binding.demo.setOnClickListener {
            binding.demo.isEnabled = false
            binding.login.isEnabled = false
            binding.guestError.isVisible = false
            owner.lifecycleScope.launch {
                try {
                    session.loginDemo()
                    binding.guestError.text = session.sessionError.value
                    binding.guestError.isVisible = session.sessionError.value != null
                } finally {
                    binding.demo.isEnabled = true
                    binding.login.isEnabled = true
                }
            }
        }
        val refresh = View.OnClickListener {
            binding.refresh.isEnabled = false
            binding.refreshAssets.isEnabled = false
            owner.lifecycleScope.launch {
                try {
                    coroutineScope {
                        launch { session.refreshPrivateSnapshots() }
                        dependencies.trade.refreshOrdersAndTrades()
                    }
                } finally {
                    binding.refresh.isEnabled = true
                    binding.refreshAssets.isEnabled = true
                }
            }
        }
        binding.refresh.setOnClickListener(refresh)
        binding.refreshAssets.setOnClickListener(refresh)
        val privateAccount = combine(
            session.sessionState, session.account, session.privateStale, session.sessionError,
            ::AccountState,
        )
        val catalog = dependencies.market.state.map { it.catalog }.distinctUntilChanged()
        bindHistory(binding, host, catalog)
        owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(
                    privateAccount,
                    catalog,
                    dependencies.preferences.priceColorScheme,
                ) { state, catalog, scheme -> Triple(state, catalog, scheme) }.collect { (state, catalog, scheme) ->
                    val identity = state.session as? SessionState.Authenticated
                    val user = identity?.user
                    binding.guest.isVisible = identity == null
                    binding.member.isVisible = identity != null
                    binding.simulatedBadge.isVisible = identity != null
                    binding.refresh.isVisible = identity != null
                    binding.profile.isVisible = identity != null
                    binding.heading.text = user?.let { it.name.ifBlank { it.email } } ?: getText(DesignR.string.account_tab)
                    if (identity == null) {
                        binding.positionList.removeAllViews()
                        binding.profile.text = null
                        return@collect
                    }

                    binding.guestError.isVisible = false
                    binding.profile.text = getString(R.string.account_profile, identity.user.email, identity.sessionId)
                    val snapshot = state.snapshot
                    binding.accountStatus.text = when {
                        state.stale && snapshot != null -> getText(R.string.account_cached)
                        state.error != null -> state.error
                        snapshot == null -> getText(R.string.account_loading)
                        else -> null
                    }
                    binding.accountStatus.isVisible = !binding.accountStatus.text.isNullOrEmpty()
                    binding.noPositions.isVisible = snapshot != null && snapshot.positions.none { it.quantity > 0 }
                    binding.renderAssets(snapshot)
                    binding.renderPositions(snapshot, catalog, scheme, host)
                }
            }
        }
    }

    private fun FragmentAccountBinding.renderAssets(snapshot: AccountSnapshot?) {
        val amountFormat = DecimalFormat("#,##0.00", DecimalFormatSymbols(Locale.US))
        fun amount(value: String?, showSign: Boolean = false): String {
            if (hideAssets) return getString(R.string.masked_amount)
            val cents = value?.let(MoneyMath::parseCentsOrNull) ?: return getString(DesignR.string.dash)
            val prefix = if (showSign && cents >= 0) "+" else ""
            return prefix + amountFormat.format(BigDecimal.valueOf(cents, 2))
        }
        toggleAmounts.setText(if (hideAssets) R.string.show_assets else R.string.hide_assets)
        total.text = amount(snapshot?.totalAssets)
        daily.text = amount(snapshot?.dailyPnL, showSign = true)
        unrealized.text = amount(snapshot?.unrealizedPnL, showSign = true)
        cash.text = amount(snapshot?.cash)
        available.text = amount(snapshot?.availableCash)
        frozen.text = amount(snapshot?.frozenCash)
        marketValue.text = amount(snapshot?.marketValue)
    }

    private fun FragmentAccountBinding.renderPositions(
        snapshot: AccountSnapshot?,
        catalog: List<Instrument>,
        scheme: PriceColorScheme,
        host: HarborHost,
    ) {
        val positions = snapshot?.positions.orEmpty().filter { it.quantity > 0 }
        val instruments = catalog.associateBy(Instrument::id)
        positions.forEachIndexed { index, position ->
            val row = positionList.getChildAt(index)?.let(RowPositionBinding::bind)
                ?: RowPositionBinding.inflate(layoutInflater, positionList, true)
            val instrument = instruments[position.instrumentId]
            row.instrument.text = instrument?.let { getString(R.string.position_instrument, it.name, it.symbol) }
                ?: position.instrumentId
            row.quantity.text = getString(
                R.string.position_quantity, position.quantity, position.availableQuantity, position.averageCost,
            )
            val pnlCents = MoneyMath.parseCentsOrNull(position.unrealizedPnL) ?: 0L
            val costCents = MoneyMath.parseCentsOrNull(position.cost) ?: 0L
            val percent = if (costCents > 0) BigDecimal.valueOf(pnlCents).movePointRight(2)
                .divide(BigDecimal.valueOf(costCents), 2, RoundingMode.HALF_UP).toPlainString() else "0.00"
            val valuationPrice = MoneyMath.parseCentsOrNull(position.marketValue)
                ?.let { MoneyMath.formatCents(it / position.quantity) }
            row.pnl.text = signed(position.unrealizedPnL)
            row.pnlPercent.text = getString(R.string.position_percent, signed(percent))
            val pnlColor = requireContext().changeColor(if (pnlCents >= 0) 1 else -1, scheme)
            row.pnl.setTextColor(pnlColor)
            row.pnlPercent.setTextColor(pnlColor)
            row.valuation.text = getString(R.string.position_market_value,
                valuationPrice ?: getString(DesignR.string.dash), position.marketValue)
            row.positionSummary.setOnClickListener(instrument?.let { target ->
                View.OnClickListener { host.navigator.openDetail(target) }
            })
            row.positionSummary.isClickable = instrument != null
            row.quote.isEnabled = instrument != null
            row.quote.setOnClickListener { instrument?.let(host.navigator::openDetail) }
            row.sell.isEnabled = position.availableQuantity >= (instrument?.lotSize ?: 100)
            row.sell.backgroundTintList = ColorStateList.valueOf(requireContext().changeSoftColor(-1, scheme))
            row.sell.setTextColor(requireContext().changeColor(-1, scheme))
            row.sell.setOnClickListener {
                val quotePrice = host.dependencies.market.state.value.quotes[position.instrumentId]?.price
                host.navigator.openTrade(position.instrumentId, OrderSide.SELL, quotePrice ?: valuationPrice)
            }
        }
        if (positionList.childCount > positions.size) {
            positionList.removeViews(positions.size, positionList.childCount - positions.size)
        }
    }

    private fun bindHistory(
        binding: FragmentAccountBinding,
        host: HarborHost,
        catalog: Flow<List<Instrument>>,
    ) {
        val owner = viewLifecycleOwner
        val trade = host.dependencies.trade
        val session = host.dependencies.session.sessionState
        val busy = MutableStateFlow<String?>(null)
        val cancel: (Order) -> Unit = { order ->
            val identity = session.value
            if (identity is SessionState.Authenticated && busy.value == null) {
                busy.value = order.id
                binding.historyFeedback.isVisible = false
                owner.lifecycleScope.launch {
                    try {
                        val message = requireContext().cancelMessage(trade.cancelOrder(order.id))
                        if (session.value == identity && section.value == R.id.orders_tab) {
                            binding.historyFeedback.text = message
                            binding.historyFeedback.isVisible = true
                        }
                    } finally {
                        busy.value = null
                    }
                }
            }
        }
        val selection = combine(
            session, section, catalog, host.dependencies.preferences.priceColorScheme,
        ) { identity, tab, instruments, scheme ->
            HistorySelection(identity, tab, instruments.associateBy { it.id }, scheme)
        }
        owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(selection, trade.orders, trade.trades, trade.tradeError, busy) { current, orders, trades, error, canceling ->
                    HistoryState(current, orders, trades, error, canceling)
                }.collect { state ->
                    val tab = state.selection.tab
                    val loggedIn = state.selection.identity is SessionState.Authenticated
                    binding.ordersTab.text = getString(R.string.account_orders_count, state.orders?.items?.size ?: 0)
                    binding.tradesTab.text = getString(R.string.account_trades_count, state.trades?.items?.size ?: 0)
                    binding.positionsPanel.isVisible = tab == R.id.positions_tab
                    binding.historyPanel.isVisible = loggedIn && tab != R.id.positions_tab
                    binding.historyList.removeAllViews()
                    if (!loggedIn) binding.historyFeedback.isVisible = false
                    if (!binding.historyPanel.isVisible) return@collect
                    val isOrders = tab == R.id.orders_tab
                    val status = if (isOrders) {
                        when {
                            state.orders == null -> state.error ?: getString(R.string.account_orders_loading)
                            state.orders.items.isEmpty() -> getString(R.string.account_orders_empty)
                            else -> state.error
                        }
                    } else {
                        when {
                            state.trades == null -> state.error ?: getString(R.string.account_trades_loading)
                            state.trades.items.isEmpty() -> getString(R.string.account_trades_empty)
                            else -> state.error
                        }
                    }
                    binding.historyStatus.text = status
                    binding.historyStatus.isVisible = status != null
                    val scheme = state.selection.scheme
                    val instruments = state.selection.instruments
                    if (isOrders) {
                        state.orders?.items.orEmpty().forEach { order ->
                            val row = RowAccountTradeBinding.inflate(layoutInflater, binding.historyList, true)
                            val instrument = instruments[order.instrumentId]
                            val name = instrument?.let { "${it.name}  ${it.symbol}" } ?: order.instrumentId
                            row.instrument.text = sideTitle(getString(order.side.labelRes()), name, order.side, scheme)
                            row.root.setOnClickListener { host.navigator.openOrderDetail(order.id) }
                            if (order.status == OrderStatus.FILLED) {
                                val background = row.root.background.mutate() as? LayerDrawable
                                background?.getDrawable(0)?.setTint(requireContext().changeColor(-1, scheme))
                            }
                            row.status.setText(order.status.labelRes())
                            row.summary.text = getString(R.string.order_limit_price, order.limitPrice)
                            row.filled.text = getString(DesignR.string.order_progress, order.filledQuantity, order.quantity)
                            row.meta.text = marketTradeTime(order.marketCreatedAt).substringAfter(' ')
                            row.progress.progress = (order.filledQuantity * 100 / order.quantity.coerceAtLeast(1)).toInt()
                            row.cancel.isVisible = order.status.isActive
                            row.cancel.isEnabled = state.canceling == null
                            row.cancel.setText(if (state.canceling == order.id) R.string.canceling_order else R.string.cancel_remaining)
                            row.cancel.backgroundTintList = ColorStateList.valueOf(requireContext().changeSoftColor(1, scheme))
                            row.cancel.setTextColor(requireContext().changeColor(1, scheme))
                            row.cancel.setOnClickListener { cancel(order) }
                        }
                    } else {
                        state.trades?.items.orEmpty().forEach { fill ->
                            val row = RowAccountFillBinding.inflate(layoutInflater, binding.historyList, true)
                            val name = instruments[fill.instrumentId]?.name ?: fill.instrumentId
                            row.instrument.text = sideTitle(if (fill.side == OrderSide.BUY) "买" else "卖", name, fill.side, scheme)
                            row.root.setOnClickListener { host.navigator.openOrderDetail(fill.orderId) }
                            row.summary.text = getString(R.string.fill_price_quantity, fill.price, fill.quantity)
                            row.meta.text = getString(R.string.fill_time_fee, marketTradeTime(fill.marketExecutedAt), fill.fee)
                            row.notional.text = getString(R.string.money_with_currency, "HKD", fill.notional)
                        }
                    }
                }
            }
        }
    }

    private fun sideTitle(label: String, name: String, side: OrderSide, scheme: PriceColorScheme): CharSequence {
        val tint = requireContext().changeColor(if (side == OrderSide.BUY) 1 else -1, scheme)
        return SpannableString("$label $name").apply {
            setSpan(ForegroundColorSpan(tint), 0, label.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private data class HistorySelection(
        val identity: SessionState,
        val tab: Int,
        val instruments: Map<String, Instrument>,
        val scheme: PriceColorScheme,
    )

    private data class HistoryState(
        val selection: HistorySelection,
        val orders: OrdersSnapshot?,
        val trades: TradesSnapshot?,
        val error: String?,
        val canceling: String?,
    )

    private companion object {
        const val SECTION = "accountSection"
        const val HIDE_ASSETS = "hideAssets"
    }

    private data class AccountState(
        val session: SessionState,
        val snapshot: AccountSnapshot?,
        val stale: Boolean,
        val error: String?,
    )
}

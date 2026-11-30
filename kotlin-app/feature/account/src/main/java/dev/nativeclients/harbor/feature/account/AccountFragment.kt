package dev.nativeclients.harbor.feature.account

import android.os.Bundle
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
import dev.nativeclients.harbor.core.design.labelRes
import dev.nativeclients.harbor.core.design.marketTradeTime
import dev.nativeclients.harbor.core.design.signed
import dev.nativeclients.harbor.core.model.AccountSnapshot
import dev.nativeclients.harbor.core.model.Instrument
import dev.nativeclients.harbor.core.model.Order
import dev.nativeclients.harbor.core.model.OrderSide
import dev.nativeclients.harbor.core.model.OrdersSnapshot
import dev.nativeclients.harbor.core.model.PriceColorScheme
import dev.nativeclients.harbor.core.model.SessionState
import dev.nativeclients.harbor.core.model.TradesSnapshot
import dev.nativeclients.harbor.core.model.isActive
import dev.nativeclients.harbor.feature.account.databinding.FragmentAccountBinding
import dev.nativeclients.harbor.feature.account.databinding.RowAccountTradeBinding
import dev.nativeclients.harbor.feature.account.databinding.RowPositionBinding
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        section.value = savedInstanceState?.getInt(SECTION, R.id.positions_tab) ?: R.id.positions_tab
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(SECTION, section.value)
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
        binding.refresh.setOnClickListener {
            binding.refresh.isEnabled = false
            owner.lifecycleScope.launch {
                try {
                    coroutineScope {
                        launch { session.refreshPrivateSnapshots() }
                        dependencies.trade.refreshOrdersAndTrades()
                    }
                } finally {
                    binding.refresh.isEnabled = true
                }
            }
        }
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
                    val user = (state.session as? SessionState.Authenticated)?.user
                    binding.guest.isVisible = user == null
                    binding.member.isVisible = user != null
                    if (user == null) {
                        binding.positionList.removeAllViews()
                        binding.profile.text = null
                        return@collect
                    }

                    binding.guestError.isVisible = false
                    binding.profile.text = listOf(user.name, user.email)
                        .filter(String::isNotBlank).distinct().joinToString("\n")
                    val snapshot = state.snapshot
                    binding.accountStatus.text = when {
                        state.stale && snapshot != null -> getText(R.string.account_cached)
                        state.error != null -> state.error
                        snapshot == null -> getText(R.string.account_loading)
                        else -> null
                    }
                    binding.accountStatus.isVisible = !binding.accountStatus.text.isNullOrEmpty()
                    binding.assets.isVisible = snapshot != null
                    binding.noPositions.isVisible = snapshot?.positions?.isEmpty() == true
                    if (snapshot != null) binding.renderAssets(snapshot, scheme)
                    binding.renderPositions(snapshot, catalog, scheme, host)
                }
            }
        }
    }

    private fun FragmentAccountBinding.renderAssets(snapshot: AccountSnapshot, scheme: PriceColorScheme) {
        total.text = getString(R.string.money_with_currency, snapshot.totalAssets, snapshot.currency)
        daily.text = getString(R.string.daily_pnl, signed(snapshot.dailyPnL))
        daily.setTextColor(requireContext().changeColor(snapshot.dailyPnL.toBigDecimal().signum(), scheme))
        unrealized.text = getString(R.string.unrealized_pnl, signed(snapshot.unrealizedPnL))
        unrealized.setTextColor(requireContext().changeColor(snapshot.unrealizedPnL.toBigDecimal().signum(), scheme))
        assetBreakdown.text = getString(
            R.string.asset_breakdown, snapshot.cash, snapshot.availableCash, snapshot.frozenCash, snapshot.marketValue,
        )
    }

    private fun FragmentAccountBinding.renderPositions(
        snapshot: AccountSnapshot?,
        catalog: List<Instrument>,
        scheme: PriceColorScheme,
        host: HarborHost,
    ) {
        val positions = snapshot?.positions.orEmpty()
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
            row.pnl.text = getString(R.string.position_pnl, signed(position.unrealizedPnL))
            row.pnl.setTextColor(requireContext().changeColor(position.unrealizedPnL.toBigDecimal().signum(), scheme))
            row.root.setOnClickListener(if (instrument == null) null else View.OnClickListener { host.navigator.openDetail(instrument) })
            row.root.isClickable = instrument != null
            row.sell.isEnabled = position.availableQuantity >= 100L
            row.sell.setOnClickListener { host.navigator.openTrade(position.instrumentId, OrderSide.SELL) }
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
        val selection = combine(session, section, catalog) { identity, tab, instruments ->
            HistorySelection(identity, tab, instruments.associate { it.id to it.name })
        }
        owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(selection, trade.orders, trade.trades, trade.tradeError, busy) { current, orders, trades, error, canceling ->
                    HistoryState(current, orders, trades, error, canceling)
                }.collect { state ->
                    val tab = state.selection.tab
                    val loggedIn = state.selection.identity is SessionState.Authenticated
                    binding.positionsPanel.isVisible = tab == R.id.positions_tab
                    binding.historyPanel.isVisible = loggedIn && tab != R.id.positions_tab
                    binding.historyList.removeAllViews()
                    if (!loggedIn) binding.historyFeedback.isVisible = false
                    if (!binding.historyPanel.isVisible) return@collect
                    val names = state.selection.names
                    val isOrders = tab == R.id.orders_tab
                    val status = if (isOrders) {
                        when {
                            state.orders == null -> state.error ?: getString(R.string.account_orders_loading)
                            state.orders.items.isEmpty() -> getString(R.string.account_orders_empty)
                            else -> null
                        }
                    } else {
                        when {
                            state.trades == null -> state.error ?: getString(R.string.account_trades_loading)
                            state.trades.items.isEmpty() -> getString(R.string.account_trades_empty)
                            else -> null
                        }
                    }
                    binding.historyStatus.text = status
                    binding.historyStatus.isVisible = status != null
                    if (isOrders) {
                        state.orders?.items.orEmpty().forEach { order ->
                            val row = binding.historyRow(order.id, names[order.instrumentId] ?: order.instrumentId, host)
                            row.summary.text = getString(DesignR.string.trade_order_terms,
                                getString(order.side.labelRes()), order.limitPrice, order.quantity)
                            row.meta.text = getString(order.status.labelRes()) + " · " +
                                getString(DesignR.string.order_progress, order.filledQuantity, order.quantity)
                            row.cancel.isVisible = order.status.isActive
                            row.cancel.isEnabled = state.canceling == null
                            row.cancel.setOnClickListener { cancel(order) }
                        }
                    } else {
                        state.trades?.items.orEmpty().forEach { fill ->
                            val name = names[fill.instrumentId] ?: fill.instrumentId
                            val row = binding.historyRow(fill.orderId, "$name · ${getString(fill.side.labelRes())}", host)
                            row.summary.text = getString(DesignR.string.trade_execution_terms, fill.price, fill.quantity, fill.fee)
                            row.meta.text = marketTradeTime(fill.marketExecutedAt)
                        }
                    }
                }
            }
        }
    }

    private fun FragmentAccountBinding.historyRow(orderId: String, name: String, host: HarborHost): RowAccountTradeBinding =
        RowAccountTradeBinding.inflate(layoutInflater, historyList, true).apply {
            instrument.text = name
            root.setOnClickListener { host.navigator.openOrderDetail(orderId) }
        }

    private data class HistorySelection(val identity: SessionState, val tab: Int, val names: Map<String, String>)

    private data class HistoryState(
        val selection: HistorySelection,
        val orders: OrdersSnapshot?,
        val trades: TradesSnapshot?,
        val error: String?,
        val canceling: String?,
    )

    private companion object {
        const val SECTION = "accountSection"
    }

    private data class AccountState(
        val session: SessionState,
        val snapshot: AccountSnapshot?,
        val stale: Boolean,
        val error: String?,
    )
}

package dev.nativeclients.harbor.feature.market

import android.view.LayoutInflater
import android.view.View
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dev.nativeclients.harbor.core.design.HarborHost
import dev.nativeclients.harbor.core.design.cancelMessage
import dev.nativeclients.harbor.core.design.labelRes
import dev.nativeclients.harbor.core.design.recoveryMessage
import dev.nativeclients.harbor.core.model.Order
import dev.nativeclients.harbor.core.model.OrderSide
import dev.nativeclients.harbor.core.model.PendingOrderIntent
import dev.nativeclients.harbor.core.model.PendingRecoveryOutcome
import dev.nativeclients.harbor.core.model.SessionState
import dev.nativeclients.harbor.core.model.isActive
import dev.nativeclients.harbor.feature.market.databinding.FragmentDetailBinding
import dev.nativeclients.harbor.feature.market.databinding.RowDetailTradeBinding
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import dev.nativeclients.harbor.core.design.R as DesignR

internal fun bindDetailTrade(binding: FragmentDetailBinding, host: HarborHost, instrumentId: String, owner: LifecycleOwner) {
    val dependencies = host.dependencies
    val session = dependencies.session.sessionState
    val trade = dependencies.trade
    val context = binding.root.context
    val inflater = LayoutInflater.from(context)
    val navigator = host.navigator
    val action = MutableStateFlow<TradePanelAction?>(null)

    fun openTrade(side: OrderSide) {
        val price = dependencies.market.state.value.quotes[instrumentId]?.price
        val open = { navigator.openTrade(instrumentId, side, price) }
        if (session.value is SessionState.Authenticated) open()
        else navigator.openAuth(open)
    }
    binding.buy.setOnClickListener { openTrade(OrderSide.BUY) }
    binding.sell.setOnClickListener { openTrade(OrderSide.SELL) }

    fun runAction(run: suspend () -> TradePanelResult) {
        val identity = session.value as? SessionState.Authenticated ?: return
        if (action.value?.let { it.identity == identity && it.busy } == true) return
        action.value = TradePanelAction(identity, busy = true)
        owner.lifecycleScope.launch {
            try {
                val result = run()
                if (session.value == identity) action.value = TradePanelAction(identity, result = result)
            } finally {
                if (action.value?.let { it.identity == identity && it.busy } == true) action.value = null
            }
        }
    }

    fun row(titleRes: Int, side: OrderSide, price: String, quantity: Long) =
        RowDetailTradeBinding.inflate(inflater, binding.tradeRows, true).apply {
            title.setText(titleRes)
            terms.text = context.getString(DesignR.string.trade_order_terms, context.getString(side.labelRes()), price, quantity)
        }

    owner.lifecycleScope.launch {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            combine(session, trade.orders, trade.pendingIntents, action) { identity, orders, pending, lastAction ->
                TradePanelState(
                    identity,
                    orders?.items.orEmpty().filter { it.instrumentId == instrumentId && it.status.isActive },
                    pending.filter { it.instrumentId == instrumentId },
                    lastAction?.takeIf { it.identity == identity },
                )
            }.collect { state ->
                val loggedIn = state.identity is SessionState.Authenticated
                val result = state.action?.result
                val busy = state.action?.busy == true
                binding.tradePanel.isVisible = loggedIn && (state.orders.isNotEmpty() || state.pending.isNotEmpty() || result != null)
                binding.tradeRows.removeAllViews()
                if (!binding.tradePanel.isVisible) return@collect
                state.orders.forEach { order ->
                    val row = row(R.string.detail_current_orders, order.side, order.limitPrice, order.quantity)
                    row.meta.text = context.getString(order.status.labelRes()) + " · " +
                        context.getString(DesignR.string.order_progress, order.filledQuantity, order.quantity)
                    row.detail.isVisible = true
                    row.detail.setOnClickListener { navigator.openOrderDetail(order.id) }
                    row.action.setText(DesignR.string.trade_cancel)
                    row.action.isEnabled = !busy
                    row.action.setOnClickListener {
                        runAction { TradePanelResult(context.cancelMessage(trade.cancelOrder(order.id))) }
                    }
                }
                state.pending.forEach { intent ->
                    val side = if (intent.side == OrderSide.SELL.name) OrderSide.SELL else OrderSide.BUY
                    val row = row(R.string.detail_pending_orders, side, intent.limitPrice, intent.quantity)
                    row.meta.text = context.getString(R.string.detail_pending_suffix, intent.clientOrderId.takeLast(8))
                    row.action.setText(if (busy) DesignR.string.trade_recovering else DesignR.string.trade_recover)
                    row.action.isEnabled = !busy
                    row.action.setOnClickListener {
                        runAction {
                            val outcome = trade.recoverPendingOrder(intent.clientOrderId)
                            val order = when (outcome) {
                                is PendingRecoveryOutcome.Recovered -> outcome.order
                                is PendingRecoveryOutcome.Retried -> outcome.order
                                else -> null
                            }
                            TradePanelResult(context.recoveryMessage(outcome), order?.id)
                        }
                    }
                }
                binding.tradeFeedback.text = result?.message
                binding.tradeFeedback.isVisible = result != null
                val orderId = result?.orderId
                binding.recoveredOrder.isVisible = orderId != null
                binding.recoveredOrder.setOnClickListener(orderId?.let { id ->
                    View.OnClickListener { navigator.openOrderDetail(id) }
                })
            }
        }
    }
}

private data class TradePanelResult(val message: String, val orderId: String? = null)

private data class TradePanelAction(
    val identity: SessionState.Authenticated,
    val busy: Boolean = false,
    val result: TradePanelResult? = null,
)

private data class TradePanelState(
    val identity: SessionState,
    val orders: List<Order>,
    val pending: List<PendingOrderIntent>,
    val action: TradePanelAction?,
)

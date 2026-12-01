package dev.nativeclients.harbor.feature.account

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.os.bundleOf
import androidx.fragment.app.Fragment
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.nativeclients.harbor.core.design.HarborHost
import dev.nativeclients.harbor.core.design.HarborTheme
import dev.nativeclients.harbor.core.design.cancelMessage
import dev.nativeclients.harbor.core.design.composeContent
import dev.nativeclients.harbor.core.design.labelRes
import dev.nativeclients.harbor.core.design.marketTradeTime
import dev.nativeclients.harbor.core.model.Instrument
import dev.nativeclients.harbor.core.model.Order
import dev.nativeclients.harbor.core.model.OrderSide
import dev.nativeclients.harbor.core.model.OrderStatus
import dev.nativeclients.harbor.core.model.SessionState
import dev.nativeclients.harbor.core.model.TradeRecord
import dev.nativeclients.harbor.core.model.isActive
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import dev.nativeclients.harbor.core.design.R as DesignR

class OrderDetailFragment : Fragment() {
    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val orderId = requireNotNull(requireArguments().getString(ORDER_ID))
        val host = requireActivity() as HarborHost
        return composeContent(host.dependencies.preferences) {
            OrderDetailScreen(host, orderId) { requireActivity().onBackPressedDispatcher.onBackPressed() }
        }
    }

    companion object {
        private const val ORDER_ID = "orderId"

        fun forOrder(orderId: String) = OrderDetailFragment().apply {
            arguments = bundleOf(ORDER_ID to orderId)
        }
    }
}

@Composable
private fun OrderDetailScreen(host: HarborHost, orderId: String, back: () -> Unit) {
    val dependencies = host.dependencies
    val trade = dependencies.trade
    val catalog by remember(dependencies.market) {
        dependencies.market.state.map { it.catalog }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(dependencies.market.state.value.catalog)
    val identity by dependencies.session.sessionState.collectAsStateWithLifecycle()
    val orders by trade.orders.collectAsStateWithLifecycle()
    val trades by trade.trades.collectAsStateWithLifecycle()
    val error by trade.tradeError.collectAsStateWithLifecycle()
    val order = orders?.items?.firstOrNull { it.id == orderId }
    val fills = remember(trades, orderId) {
        trades?.items.orEmpty().filter { it.orderId == orderId }.sortedBy { it.executedAt }
    }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var canceling by remember(identity, orderId) { mutableStateOf(false) }
    var cancelResult by remember(identity, orderId) { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxSize().background(HarborTheme.colors.surface)) {
        AccountHeader("委托详情", back)
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when {
                identity !is SessionState.Authenticated -> item {
                    AccountCard {
                        AccountText("登录后查看委托", 13)
                        AccountAction(stringResource(DesignR.string.login_register), { host.navigator.openAuth() })
                    }
                }
                order == null -> item {
                    AccountCard {
                        AccountText(error ?: if (orders == null) "正在同步委托…" else "未找到该委托", 13)
                        AccountAction(stringResource(DesignR.string.retry), { scope.launch { trade.refreshOrdersAndTrades() } })
                    }
                }
                else -> {
                    item {
                        OrderSummary(
                            order, catalog.firstOrNull { it.id == order.instrumentId }, canceling, cancelResult,
                            cancel = {
                                if (!canceling) {
                                    canceling = true
                                    scope.launch {
                                        try {
                                            cancelResult = context.cancelMessage(trade.cancelOrder(order.id))
                                        } finally {
                                            canceling = false
                                        }
                                    }
                                }
                            },
                        )
                    }
                    item { OrderTimeline(order, fills) }
                }
            }
        }
    }
}

@Composable
private fun OrderSummary(order: Order, instrument: Instrument?, busy: Boolean, result: String?, cancel: () -> Unit) {
    val colors = HarborTheme.colors
    Surface(
        Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), color = colors.raised, shadowElevation = 1.dp,
    ) {
        Box {
            Box(Modifier.matchParentSize()) {
                Box(Modifier.width(3.dp).fillMaxHeight()
                    .background(if (order.status == OrderStatus.FILLED) colors.fall else colors.accent))
            }
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    AccountText(stringResource(order.side.labelRes()), 16,
                        color = if (order.side == OrderSide.BUY) colors.rise else colors.fall, weight = FontWeight.ExtraBold)
                    AccountText(instrument?.let { "${it.name} (${it.symbol})" } ?: order.instrumentId, 16,
                        Modifier.weight(1f), weight = FontWeight.ExtraBold)
                    AccountText(stringResource(order.status.labelRes()), 10,
                        Modifier.background(colors.accentSoft, RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 2.dp),
                        color = colors.accent, weight = FontWeight.Bold)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OrderValue("委托价 / 数量", "${order.limitPrice} × ${order.quantity}", Modifier.weight(1f))
                    OrderValue("成交均价 / 累计佣金", "${order.averageFillPrice ?: "—"} · HKD ${order.fee}", Modifier.weight(1f))
                }
                AccountText(stringResource(DesignR.string.order_progress, order.filledQuantity, order.quantity), 12,
                    color = colors.inkSecondary)
                Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50.dp)).background(colors.sunken)) {
                    val fraction = (order.filledQuantity.toFloat() / order.quantity.coerceAtLeast(1)).coerceIn(0f, 1f)
                    Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(colors.accent))
                }
                OrderValue("委托单号", order.id)
                OrderValue("幂等标识 (clientOrderId)", order.clientOrderId)
                if (order.status.isActive) {
                    AccountAction(
                        stringResource(if (busy) R.string.canceling_order else R.string.cancel_remaining), cancel,
                        modifier = Modifier.align(Alignment.End), background = colors.riseSoft,
                        color = colors.rise, enabled = !busy,
                    )
                }
                result?.let { AccountText(it, 12, color = colors.accent) }
            }
        }
    }
}

@Composable
private fun OrderValue(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        AccountText(label, 11, color = HarborTheme.colors.inkMuted)
        AccountText(value, 12, weight = FontWeight.Bold)
    }
}

@Composable
private fun OrderTimeline(order: Order, fills: List<TradeRecord>) {
    AccountCard {
        AccountText("状态演进时间线", 13, weight = FontWeight.Bold)
        Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            // The service records submission and acceptance together at creation.
            TimelineEntry("提交委托", order.marketCreatedAt, first = true)
            TimelineEntry("受理挂单", order.marketCreatedAt, last = fills.isEmpty() && order.status.isActive)
            fills.forEachIndexed { index, fill ->
                TimelineEntry(
                    "成交 ${fill.quantity} 股", fill.marketExecutedAt,
                    last = index == fills.lastIndex && order.status.isActive,
                    description = stringResource(DesignR.string.trade_execution_terms, fill.price, fill.quantity, fill.fee),
                )
            }
            if (!order.status.isActive) {
                TimelineEntry(stringResource(order.status.labelRes()), order.marketUpdatedAt, last = true)
            }
        }
    }
}

@Composable
private fun TimelineEntry(
    title: String,
    time: Long,
    first: Boolean = false,
    last: Boolean = false,
    description: String? = null,
) {
    val colors = HarborTheme.colors
    Column(
        Modifier.fillMaxWidth().drawBehind {
            val x = 5.dp.toPx()
            val y = 9.dp.toPx()
            drawLine(colors.divider, Offset(x, if (first) y else 0f), Offset(x, if (last) y else size.height),
                strokeWidth = 1.dp.toPx())
            drawCircle(colors.accent, radius = x, center = Offset(x, y))
        }.padding(start = 20.dp, bottom = if (last) 0.dp else 14.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        AccountText(title, 13, weight = FontWeight.SemiBold)
        AccountText(marketTradeTime(time), 11, color = colors.inkMuted)
        description?.let { AccountText(it, 11, color = colors.inkSecondary) }
    }
}

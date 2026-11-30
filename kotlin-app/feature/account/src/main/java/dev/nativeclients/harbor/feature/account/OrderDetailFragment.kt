package dev.nativeclients.harbor.feature.account

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.os.bundleOf
import androidx.fragment.app.Fragment
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.nativeclients.harbor.core.design.HarborCard
import dev.nativeclients.harbor.core.design.HarborHeading
import dev.nativeclients.harbor.core.design.HarborHost
import dev.nativeclients.harbor.core.design.HarborTheme
import dev.nativeclients.harbor.core.design.HarborValue
import dev.nativeclients.harbor.core.design.cancelMessage
import dev.nativeclients.harbor.core.design.composeContent
import dev.nativeclients.harbor.core.design.labelRes
import dev.nativeclients.harbor.core.design.marketTradeTime
import dev.nativeclients.harbor.core.model.Order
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

    Surface(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = back) { Text(stringResource(DesignR.string.back)) }
                    HarborHeading("委托详情")
                }
            }
            when {
                identity !is SessionState.Authenticated -> item {
                    HarborCard {
                        Text("登录后查看委托")
                        TextButton(onClick = { host.navigator.openAuth() }) { Text(stringResource(DesignR.string.login_register)) }
                    }
                }
                order == null -> item {
                    HarborCard {
                        Text(when {
                            error != null -> error.orEmpty()
                            orders == null -> "正在同步委托…"
                            else -> "未找到该委托"
                        })
                        TextButton(onClick = { scope.launch { trade.refreshOrdersAndTrades() } }) {
                            Text(stringResource(DesignR.string.retry))
                        }
                    }
                }
                else -> {
                    item {
                        val instrument = catalog.firstOrNull { it.id == order.instrumentId }
                        OrderSummary(
                            order = order,
                            instrument = instrument?.let { "${it.name} · ${it.symbol}" } ?: order.instrumentId,
                            busy = canceling,
                            result = cancelResult,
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
                    item { HarborHeading("委托时间线") }
                    // The mock records submission and acceptance together at creation.
                    item { TimelineEntry("提交委托", order.marketCreatedAt) }
                    item { TimelineEntry("受理挂单", order.marketCreatedAt) }
                    items(fills, key = { it.id }) { fill -> FillEntry(fill) }
                    if (!order.status.isActive) item {
                        TimelineEntry(stringResource(order.status.labelRes()), order.marketUpdatedAt)
                    }
                }
            }
        }
    }
}

@Composable
private fun OrderSummary(order: Order, instrument: String, busy: Boolean, result: String?, cancel: () -> Unit) {
    HarborCard {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(instrument, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Surface(shape = CircleShape, color = HarborTheme.colors.sunken) {
                Text(stringResource(order.status.labelRes()), Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    color = if (order.status.isActive) HarborTheme.colors.accent else HarborTheme.colors.inkSecondary)
            }
        }
        HarborValue("方向", stringResource(order.side.labelRes()))
        HarborValue("限价", "HKD ${order.limitPrice}")
        HarborValue("委托量", "${order.quantity} 股")
        HarborValue("已成交量", "${order.filledQuantity} 股")
        HarborValue("成交均价", order.averageFillPrice?.let { "HKD $it" } ?: "—")
        HarborValue("累计手续费", "HKD ${order.fee}")
        HarborValue("客户委托号", order.clientOrderId)
        if (order.status.isActive) {
            Button(
                enabled = !busy,
                onClick = cancel,
            ) { Text(if (busy) "正在撤单…" else stringResource(DesignR.string.trade_cancel)) }
        }
        result?.let { Text(it, color = HarborTheme.colors.accent) }
    }
}

@Composable
private fun FillEntry(fill: TradeRecord) {
    TimelineEntry(
        "成交 ${fill.quantity} 股",
        fill.marketExecutedAt,
        stringResource(DesignR.string.trade_execution_terms, fill.price, fill.quantity, fill.fee),
    )
}

@Composable
private fun TimelineEntry(title: String, time: Long, description: String? = null) {
    HarborCard {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            HarborValue(title, marketTradeTime(time))
            description?.let { Text(it, color = HarborTheme.colors.inkSecondary) }
        }
    }
}

package dev.nativeclients.harbor.feature.trade

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.nativeclients.harbor.core.design.HarborCard
import dev.nativeclients.harbor.core.design.HarborHeading
import dev.nativeclients.harbor.core.design.HarborHost
import dev.nativeclients.harbor.core.design.HarborTheme
import dev.nativeclients.harbor.core.design.cancelMessage
import dev.nativeclients.harbor.core.design.labelRes
import dev.nativeclients.harbor.core.design.marketTradeTime
import dev.nativeclients.harbor.core.design.recoveryMessage
import dev.nativeclients.harbor.core.model.OrderSide
import dev.nativeclients.harbor.core.model.SessionState
import dev.nativeclients.harbor.core.model.isActive
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import dev.nativeclients.harbor.core.design.R as DesignR

@Composable
internal fun TradeLogin(openAuth: () -> Unit) {
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            HarborHeading(stringResource(R.string.trade_desk))
            HarborCard {
                Text(stringResource(DesignR.string.trade_gate))
                Button(onClick = openAuth) { Text(stringResource(DesignR.string.login_register)) }
            }
        }
    }
}

@Composable
internal fun TradeDeskScreen(host: HarborHost, desk: TradeDeskViewModel, state: TradeDeskState, user: SessionState.Authenticated) {
    val dependencies = host.dependencies
    val trade = dependencies.trade
    val market = dependencies.market
    val catalog by remember(market) { market.state.map { it.catalog }.distinctUntilChanged() }
        .collectAsStateWithLifecycle(market.state.value.catalog)
    val account by dependencies.session.account.collectAsStateWithLifecycle()
    val orders by trade.orders.collectAsStateWithLifecycle()
    val trades by trade.trades.collectAsStateWithLifecycle()
    val pending by trade.pendingIntents.collectAsStateWithLifecycle()
    val tradeError by trade.tradeError.collectAsStateWithLifecycle()
    val draft = state.draft
    val selected = catalog.firstOrNull { it.id == draft.instrumentId }
    // A new instrument starts with its own quote, even before the next market emission.
    val quote by key(draft.instrumentId) {
        remember(market, draft.instrumentId) {
            market.state.map { it.quotes[draft.instrumentId] }.distinctUntilChanged()
        }.collectAsStateWithLifecycle(market.state.value.quotes[draft.instrumentId])
    }
    val sellable = account?.positions?.firstOrNull { it.instrumentId == draft.instrumentId }?.availableQuantity
    val cash = account?.availableCash
    val focus = LocalFocusManager.current
    val names = remember(catalog) { catalog.associate { it.id to it.name } }

    LaunchedEffect(draft.instrumentId, catalog) {
        if (draft.instrumentId.isEmpty()) catalog.firstOrNull()?.let {
            desk.selectInitialInstrument(it.id, market.state.value.quotes[it.id]?.price)
        }
    }

    key(user.sessionId) {
        val scope = rememberCoroutineScope()
        val context = LocalContext.current
        var recovering by remember { mutableStateOf<String?>(null) }
        var canceling by remember { mutableStateOf<String?>(null) }
        var recoveryResult by remember { mutableStateOf<Pair<String, String>?>(null) }
        var cancelResult by remember { mutableStateOf<String?>(null) }
        val activeOrders = orders?.items.orEmpty().filter { it.status.isActive }

        Surface(Modifier.fillMaxSize()) {
            LazyColumn(
                modifier = Modifier.fillMaxSize().imePadding(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(16.dp),
            ) {
                item { HarborHeading(stringResource(R.string.trade_desk)) }
                item {
                    InstrumentPicker(
                        instruments = catalog,
                        current = selected,
                        instrumentId = draft.instrumentId,
                        quote = quote,
                        select = { desk.selectInstrument(it.id, market.state.value.quotes[it.id]?.price) },
                        openDetail = host.navigator::openDetail,
                    )
                }
                if (pending.isNotEmpty() || recoveryResult != null) {
                    item { Text("待确认委托", style = MaterialTheme.typography.titleMedium) }
                    items(pending, key = { it.clientOrderId }) { intent ->
                        HarborCard {
                            val side = if (intent.side == OrderSide.SELL.name) OrderSide.SELL else OrderSide.BUY
                            Text(names[intent.instrumentId] ?: intent.instrumentId, style = MaterialTheme.typography.titleSmall)
                            Text(stringResource(DesignR.string.trade_order_terms,
                                stringResource(side.labelRes()), intent.limitPrice, intent.quantity))
                            Text("委托号末段 ${intent.clientOrderId.takeLast(8)} · 等待确认",
                                color = HarborTheme.colors.inkSecondary, style = MaterialTheme.typography.bodySmall)
                            TextButton(
                                enabled = recovering == null,
                                onClick = {
                                    if (recovering != null) return@TextButton
                                    recovering = intent.clientOrderId
                                    scope.launch {
                                        try {
                                            val result = trade.recoverPendingOrder(intent.clientOrderId)
                                            recoveryResult = intent.clientOrderId.takeLast(8) to context.recoveryMessage(result)
                                        } finally {
                                            recovering = null
                                        }
                                    }
                                },
                            ) {
                                Text(stringResource(if (recovering == intent.clientOrderId) DesignR.string.trade_recovering
                                    else DesignR.string.trade_recover))
                            }
                        }
                    }
                    recoveryResult?.let { (suffix, result) ->
                        item { Text("$suffix · $result", color = HarborTheme.colors.accent) }
                    }
                }
                item {
                    HarborCard {
                        TradeInputs(draft, quote, cash, sellable, desk)
                        if (state.confirmationExpired) Text("确认已过期，请重新核对", color = MaterialTheme.colorScheme.error)
                        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        Button(
                            onClick = {
                                focus.clearFocus()
                                desk.requestPreview(trade, dependencies.session.sessionState)
                            },
                            enabled = draft.canPreview && selected != null &&
                                !state.previewing && state.confirmation == null && state.receipt == null,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(if (state.previewing) "正在核对…" else "核对委托") }
                    }
                }
                item { DepthCard(quote, desk::changePrice) }
                if (tradeError != null) item {
                    Text(tradeError.orEmpty(), color = HarborTheme.colors.inkSecondary)
                }
                item {
                    HarborCard {
                        Text("当前委托", style = MaterialTheme.typography.titleMedium)
                        if (activeOrders.isEmpty()) Text(if (orders == null) "正在同步委托" else "暂无活动委托")
                        activeOrders.forEach { order ->
                            HorizontalDivider()
                            Column(Modifier.fillMaxWidth().clickable { host.navigator.openOrderDetail(order.id) }
                                .padding(vertical = 4.dp)) {
                                Text("${names[order.instrumentId] ?: order.instrumentId} · ${stringResource(order.status.labelRes())}")
                                Text(stringResource(DesignR.string.trade_order_terms,
                                    stringResource(order.side.labelRes()), order.limitPrice, order.quantity))
                                Text(stringResource(DesignR.string.order_progress, order.filledQuantity, order.quantity),
                                    color = HarborTheme.colors.inkSecondary)
                            }
                            TextButton(
                                enabled = canceling == null,
                                onClick = {
                                    if (canceling != null) return@TextButton
                                    canceling = order.id
                                    scope.launch {
                                        try {
                                            cancelResult = context.cancelMessage(trade.cancelOrder(order.id))
                                        } finally {
                                            canceling = null
                                        }
                                    }
                                },
                            ) { Text(if (canceling == order.id) "正在撤单…" else stringResource(DesignR.string.trade_cancel)) }
                        }
                        cancelResult?.let { Text(it, color = HarborTheme.colors.accent) }
                    }
                }
                item {
                    HarborCard {
                        Text("近期成交", style = MaterialTheme.typography.titleMedium)
                        if (trades?.items.isNullOrEmpty()) Text(if (trades == null) "正在同步成交" else "暂无成交")
                        trades?.items.orEmpty().take(5).forEach { fill ->
                            HorizontalDivider()
                            Column(Modifier.fillMaxWidth().clickable { host.navigator.openOrderDetail(fill.orderId) }
                                .padding(vertical = 4.dp)) {
                                Text("${names[fill.instrumentId] ?: fill.instrumentId} · ${stringResource(fill.side.labelRes())}")
                                Text(stringResource(DesignR.string.trade_execution_terms, fill.price, fill.quantity, fill.fee))
                                Text(marketTradeTime(fill.marketExecutedAt), color = HarborTheme.colors.inkSecondary)
                            }
                        }
                    }
                }
            }
        }
    }
}

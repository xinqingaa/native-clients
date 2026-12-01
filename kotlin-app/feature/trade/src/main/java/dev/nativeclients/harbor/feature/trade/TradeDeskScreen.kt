package dev.nativeclients.harbor.feature.trade

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.nativeclients.harbor.core.design.HarborHost
import dev.nativeclients.harbor.core.design.HarborTheme
import dev.nativeclients.harbor.core.design.cancelMessage
import dev.nativeclients.harbor.core.design.labelRes
import dev.nativeclients.harbor.core.design.recoveryMessage
import dev.nativeclients.harbor.core.model.MoneyMath
import dev.nativeclients.harbor.core.model.OrderSide
import dev.nativeclients.harbor.core.model.SessionState
import dev.nativeclients.harbor.core.model.isActive
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private val hongKong = ZoneId.of("Asia/Hong_Kong")
private fun sessionDate(time: Long) = Instant.ofEpochMilli(time).atZone(hongKong).toLocalDate()

@Composable
internal fun TradeDeskScreen(host: HarborHost, desk: TradeDeskViewModel, state: TradeDeskState, user: SessionState.Authenticated?) {
    val dependencies = host.dependencies
    val market = dependencies.market
    val session = dependencies.session
    val trade = dependencies.trade
    val catalog by remember(market) { market.state.map { it.catalog }.distinctUntilChanged() }
        .collectAsStateWithLifecycle(market.state.value.catalog)
    val account by session.account.collectAsStateWithLifecycle()
    val draft = state.draft
    val selected = catalog.firstOrNull { it.id == draft.instrumentId }
    val quote by key(draft.instrumentId) {
        remember(market, draft.instrumentId) {
            market.state.map { it.quotes[draft.instrumentId] }.distinctUntilChanged()
        }.collectAsStateWithLifecycle(market.state.value.quotes[draft.instrumentId])
    }
    val cash = if (user != null) account?.availableCash else null
    val sellable = if (user != null) {
        account?.positions?.firstOrNull { it.instrumentId == draft.instrumentId }?.availableQuantity
    } else null
    val colors = HarborTheme.colors
    val focus = LocalFocusManager.current
    var section by rememberSaveable { mutableStateOf(0) }

    LaunchedEffect(draft.instrumentId, catalog) {
        if (draft.instrumentId.isEmpty()) catalog.firstOrNull()?.let {
            desk.selectInitialInstrument(it.id, market.state.value.quotes[it.id]?.price)
        }
    }

    Column(Modifier.fillMaxSize().background(colors.surface).imePadding()) {
        Column(Modifier.background(colors.raised)) {
            Row(Modifier.fillMaxWidth().height(47.dp).padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    TradeText(stringResource(R.string.trade_desk), 18, Modifier.semantics { heading() },
                        weight = FontWeight.Bold, maxLines = 1)
                    TradeText(if (user == null) "游客态 · 下单时触发登录" else "可用 HKD ${cash ?: "—"}",
                        11, color = colors.inkMuted, maxLines = 1)
                }
                TradeAction("看K线 ›", { selected?.let(host.navigator::openDetail) }, enabled = selected != null)
            }
            HorizontalDivider(color = colors.divider)
        }
        InstrumentPicker(catalog, selected, draft.instrumentId, quote) {
            desk.selectInstrument(it.id, market.state.value.quotes[it.id]?.price)
        }

        key(user?.sessionId) {
            val scope = rememberCoroutineScope()
            val context = LocalContext.current
            val listState = rememberLazyListState()
            val orders by trade.orders.collectAsStateWithLifecycle()
            val trades by trade.trades.collectAsStateWithLifecycle()
            val pending by trade.pendingIntents.collectAsStateWithLifecycle()
            val tradeError by trade.tradeError.collectAsStateWithLifecycle()
            val sessionError by session.sessionError.collectAsStateWithLifecycle()
            var loggingIn by remember { mutableStateOf(false) }
            var demoError by remember { mutableStateOf<String?>(null) }
            var recovering by remember { mutableStateOf<String?>(null) }
            var canceling by remember { mutableStateOf<String?>(null) }
            var recoveryResult by remember { mutableStateOf<Pair<String, String>?>(null) }
            var cancelResult by remember { mutableStateOf<String?>(null) }
            val instruments = remember(catalog) { catalog.associateBy { it.id } }
            val activeOrders = remember(orders) { orders?.items.orEmpty().filter { it.status.isActive } }
            val todaysTrades = remember(orders, trades) {
                val fills = trades?.items.orEmpty()
                // The mock exposes the simulated trading date in market timestamps.
                val sessionDay = orders?.items?.maxByOrNull { it.createdAt }?.marketExpiresAt
                    ?: fills.maxOfOrNull { it.marketExecutedAt }
                val date = sessionDay?.let(::sessionDate)
                fills.filter { sessionDate(it.marketExecutedAt) == date }
            }
            val buySell = stringResource(draft.side.labelRes())

            LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = 18.dp)) {
                item {
                    Column(Modifier.background(colors.raised)) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(Modifier.weight(1.22f)) {
                                TradeInputs(draft, quote, cash, sellable, desk)
                                TradeAction(
                                    if (state.previewing) "正在核对…" else "$buySell ${selected?.name.orEmpty()}".trim(),
                                    onClick = {
                                        focus.clearFocus()
                                        if (user == null) {
                                            host.navigator.openAuth {
                                                desk.requestPreview(trade, session.sessionState)
                                            }
                                        } else {
                                            desk.requestPreview(trade, session.sessionState)
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    background = draft.side.tint(),
                                    color = colors.onAccent,
                                    height = 38.dp,
                                    radius = 10.dp,
                                    size = 13,
                                    enabled = user == null || (draft.canPreview && selected != null &&
                                        !state.previewing && state.confirmation == null && state.receipt == null),
                                )
                                val hint = state.error ?: "确认已过期，请重新核对".takeIf { state.confirmationExpired }
                                hint?.let {
                                    TradeText(it, 11, Modifier.padding(top = 4.dp), color = colors.warn, maxLines = 1)
                                }
                            }
                            Column(Modifier.weight(1f)) { TradeDepth(quote, desk::changePrice) }
                        }
                        HorizontalDivider(color = colors.divider)
                    }
                }

                if (user != null) {
                    items(pending, key = { it.clientOrderId }) { intent ->
                        RecoveryCard(intent, instruments[intent.instrumentId]?.name ?: intent.instrumentId, recovering) {
                            if (recovering == null) {
                                recovering = intent.clientOrderId
                                scope.launch {
                                    try {
                                        val result = trade.recoverPendingOrder(intent.clientOrderId)
                                        recoveryResult = intent.clientOrderId.takeLast(8) to context.recoveryMessage(result)
                                    } finally {
                                        recovering = null
                                    }
                                }
                            }
                        }
                    }
                    recoveryResult?.let { (suffix, result) ->
                        item { TradeText("$suffix · $result", 12, Modifier.padding(12.dp), color = colors.accent) }
                    }
                }

                item {
                    Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 4.dp)) {
                        TradeSegments(listOf("进行中 (${if (user == null) 0 else activeOrders.size})", "持仓", "今日成交"),
                            section) { section = it }
                    }
                }
                if (user == null) {
                    item {
                        TradeCard(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                            TradeText("登录后查看进行中委托、持仓与成交明细", 13,
                                Modifier.align(Alignment.CenterHorizontally), color = colors.inkSecondary)
                            TradeAction(
                                if (loggingIn) "正在登录…" else "体验演示账户",
                                onClick = {
                                    if (!loggingIn) {
                                        loggingIn = true
                                        demoError = null
                                        scope.launch {
                                            try {
                                                session.loginDemo()
                                                demoError = session.sessionError.value
                                            } finally {
                                                loggingIn = false
                                            }
                                        }
                                    }
                                },
                                modifier = Modifier.align(Alignment.CenterHorizontally).width(160.dp),
                                background = colors.accent, color = colors.onAccent, height = 34.dp, radius = 10.dp,
                                enabled = !loggingIn,
                            )
                            demoError?.let { TradeText(it, 12, color = colors.warn) }
                        }
                    }
                } else when (section) {
                    0 -> {
                        tradeError?.let { item { TradeListMessage(it) } }
                        if (activeOrders.isEmpty() && tradeError == null) item {
                            TradeListMessage(if (orders == null) "正在同步委托" else "暂无进行中委托")
                        }
                        items(activeOrders, key = { it.id }) { order ->
                            WorkingOrderCard(order, instruments[order.instrumentId], canceling,
                                open = { host.navigator.openOrderDetail(order.id) },
                                cancel = {
                                    if (canceling == null) {
                                        canceling = order.id
                                        scope.launch {
                                            try {
                                                cancelResult = context.cancelMessage(trade.cancelOrder(order.id))
                                            } finally {
                                                canceling = null
                                            }
                                        }
                                    }
                                })
                        }
                        cancelResult?.let { item { TradeText(it, 12, Modifier.padding(12.dp), color = colors.accent) } }
                    }
                    1 -> {
                        val positions = account?.positions.orEmpty().filter { it.quantity > 0 }
                        if (positions.isEmpty()) item {
                            TradeListMessage(if (account == null) sessionError ?: "正在同步持仓"
                                else "当前空仓，可前往自选或交易台买入港股")
                        }
                        items(positions, key = { it.instrumentId }) { position ->
                            val instrument = instruments[position.instrumentId]
                            val valuationPrice = MoneyMath.parseCentsOrNull(position.marketValue)
                                ?.let { MoneyMath.formatCents(it / position.quantity) }
                            DeskPositionCard(position, instrument, valuationPrice,
                                open = { instrument?.let(host.navigator::openDetail) },
                                sell = {
                                    val sellPrice = market.state.value.quotes[position.instrumentId]?.price ?: valuationPrice
                                    desk.applyPrefill(position.instrumentId, OrderSide.SELL, sellPrice)
                                    scope.launch { listState.scrollToItem(0) }
                                })
                        }
                    }
                    else -> {
                        tradeError?.let { item { TradeListMessage(it) } }
                        if (todaysTrades.isEmpty() && tradeError == null) item {
                            TradeListMessage(if (trades == null) "正在同步成交" else "暂无成交记录")
                        }
                        items(todaysTrades, key = { it.id }) { fill ->
                            DeskFillCard(fill, instruments[fill.instrumentId]?.name ?: fill.instrumentId) {
                                host.navigator.openOrderDetail(fill.orderId)
                            }
                        }
                    }
                }
            }
        }
    }
}

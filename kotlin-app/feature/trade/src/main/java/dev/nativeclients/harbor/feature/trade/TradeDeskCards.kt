package dev.nativeclients.harbor.feature.trade

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import dev.nativeclients.harbor.core.design.HarborTheme
import dev.nativeclients.harbor.core.design.labelRes
import dev.nativeclients.harbor.core.design.marketTradeTime
import dev.nativeclients.harbor.core.design.signed
import dev.nativeclients.harbor.core.model.Instrument
import dev.nativeclients.harbor.core.model.MoneyMath
import dev.nativeclients.harbor.core.model.Order
import dev.nativeclients.harbor.core.model.OrderSide
import dev.nativeclients.harbor.core.model.PendingOrderIntent
import dev.nativeclients.harbor.core.model.Position
import dev.nativeclients.harbor.core.model.TradeRecord
import java.math.BigDecimal
import java.math.RoundingMode

private val cardMargins = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)

@Composable
internal fun TradeListMessage(message: String) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 28.dp), contentAlignment = Alignment.Center) {
        TradeText(message, 12, color = HarborTheme.colors.inkMuted)
    }
}

@Composable
internal fun RecoveryCard(intent: PendingOrderIntent, name: String, recovering: String?, recover: () -> Unit) {
    val colors = HarborTheme.colors
    val side = if (intent.side == OrderSide.SELL.name) OrderSide.SELL else OrderSide.BUY
    TradeCard(cardMargins, stripe = colors.warn) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            TradeText("提交结果确认中", 12, color = colors.warn, weight = FontWeight.ExtraBold)
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                TradeText(intent.clientOrderId, 10, color = colors.inkMuted)
            }
        }
        TradeText("$name ${stringResource(side.labelRes())} ${intent.quantity} 股 @ ${intent.limitPrice} · 网络超时",
            12, color = colors.inkSecondary)
        TradeAction(
            if (recovering == intent.clientOrderId) "正在查单…" else "查询委托状态",
            recover, Modifier.fillMaxWidth(), background = colors.accent, color = colors.onAccent,
            height = 34.dp, radius = 10.dp, enabled = recovering == null,
        )
    }
}

@Composable
internal fun WorkingOrderCard(order: Order, instrument: Instrument?, canceling: String?, open: () -> Unit, cancel: () -> Unit) {
    val colors = HarborTheme.colors
    TradeCard(cardMargins, stripe = colors.accent, onClick = open) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically) {
            TradeText(stringResource(order.side.labelRes()), 14, color = order.side.tint(), weight = FontWeight.Bold)
            TradeText(instrument?.name ?: order.instrumentId, 14, Modifier.weight(1f),
                weight = FontWeight.Bold, maxLines = 1)
            instrument?.let { TradeText(it.symbol, 11, color = colors.inkMuted) }
            TradeText(stringResource(order.status.labelRes()), 10,
                Modifier.background(colors.accentSoft, RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 2.dp), color = colors.accent, weight = FontWeight.Bold)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TradeText("限价 ${order.limitPrice}", 11, color = colors.inkSecondary)
            TradeText("已成 ${order.filledQuantity} / ${order.quantity} 股", 11, color = colors.inkSecondary)
            TradeText(marketTradeTime(order.marketCreatedAt).substringAfter(' '), 11, color = colors.inkSecondary)
        }
        TradeProgress(order.filledQuantity.toFloat() / order.quantity.coerceAtLeast(1))
        TradeAction(if (canceling == order.id) "正在撤单…" else "撤销剩余委托", cancel,
            Modifier.align(Alignment.End), background = colors.riseSoft, color = colors.rise, enabled = canceling == null)
    }
}

@Composable
internal fun DeskPositionCard(position: Position, instrument: Instrument?, valuationPrice: String?, open: () -> Unit, sell: () -> Unit) {
    val colors = HarborTheme.colors
    val pnl = MoneyMath.parseCentsOrNull(position.unrealizedPnL) ?: 0L
    val cost = MoneyMath.parseCentsOrNull(position.cost) ?: 0L
    val percent = if (cost > 0L) BigDecimal.valueOf(pnl).movePointRight(2)
        .divide(BigDecimal.valueOf(cost), 2, RoundingMode.HALF_UP).toPlainString() else "0.00"
    val pnlColor = if (pnl >= 0) colors.rise else colors.fall
    TradeCard(cardMargins) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                TradeText(instrument?.let { "${it.name}  ${it.symbol}" } ?: position.instrumentId, 14, weight = FontWeight.Bold)
                TradeText("持仓 ${position.quantity} · 可卖 ${position.availableQuantity} · 成本 ${position.averageCost}",
                    11, color = colors.inkMuted)
            }
            Column(horizontalAlignment = Alignment.End) {
                TradeText(signed(position.unrealizedPnL), 14, color = pnlColor, weight = FontWeight.ExtraBold)
                TradeText("${signed(percent)}%", 11, color = pnlColor, weight = FontWeight.SemiBold)
            }
        }
        HorizontalDivider(color = colors.divider)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            TradeText("现价 ${valuationPrice ?: "—"} · 市值 HKD ${position.marketValue}", 11,
                Modifier.weight(1f), color = colors.inkMuted)
            TradeAction("行情", open, enabled = instrument != null)
            TradeAction("直接卖出", sell, background = colors.fallSoft, color = colors.fall,
                enabled = position.availableQuantity >= TRADE_LOT)
        }
    }
}

@Composable
internal fun DeskFillCard(fill: TradeRecord, name: String, open: () -> Unit) {
    val colors = HarborTheme.colors
    TradeCard(cardMargins, onClick = open) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TradeText(if (fill.side == OrderSide.BUY) "买" else "卖", 13,
                        color = fill.side.tint(), weight = FontWeight.Bold)
                    TradeText(name, 13, weight = FontWeight.Bold, maxLines = 1)
                }
                TradeText("${marketTradeTime(fill.marketExecutedAt)} · 佣金 HKD ${fill.fee}", 11, color = colors.inkMuted)
            }
            Column(horizontalAlignment = Alignment.End) {
                TradeText("${fill.price} × ${fill.quantity}", 13, weight = FontWeight.Bold)
                TradeText("HKD ${fill.notional}", 11, color = colors.inkMuted)
            }
        }
    }
}

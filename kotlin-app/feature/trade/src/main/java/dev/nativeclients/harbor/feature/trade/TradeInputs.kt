package dev.nativeclients.harbor.feature.trade

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.nativeclients.harbor.core.design.HarborCard
import dev.nativeclients.harbor.core.design.HarborTheme
import dev.nativeclients.harbor.core.design.HarborValue
import dev.nativeclients.harbor.core.design.labelRes
import dev.nativeclients.harbor.core.design.signed
import dev.nativeclients.harbor.core.model.Instrument
import dev.nativeclients.harbor.core.model.MoneyMath
import dev.nativeclients.harbor.core.model.OrderSide
import dev.nativeclients.harbor.core.model.Quote

@Composable
internal fun InstrumentPicker(
    instruments: List<Instrument>,
    current: Instrument?,
    instrumentId: String,
    quote: Quote?,
    select: (Instrument) -> Unit,
    openDetail: (Instrument) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    HarborCard {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                TextButton(enabled = instruments.isNotEmpty(), onClick = { expanded = true }) {
                    Text(current?.let { "${it.name} · ${it.symbol} ▾" } ?: instrumentId.ifBlank { "选择标的" })
                }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    instruments.forEach { instrument ->
                        DropdownMenuItem(
                            text = { Text("${instrument.name} · ${instrument.symbol}") },
                            onClick = {
                                expanded = false
                                select(instrument)
                            },
                        )
                    }
                }
            }
            TextButton(enabled = current != null, onClick = { current?.let(openDetail) }) { Text("个股详情") }
        }
        val colors = HarborTheme.colors
        val quoteColor = when (quote?.direction) {
            1 -> colors.rise
            -1 -> colors.fall
            else -> colors.inkSecondary
        }
        Text(
            quote?.let { "HKD ${it.price}   ${signed(it.changePercent)}%" } ?: "暂无报价",
            color = quoteColor,
            style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
        )
    }
}

@Composable
internal fun TradeInputs(draft: TradeDraft, quote: Quote?, cash: String?, sellable: Long?, desk: TradeDeskViewModel) {
    val colors = HarborTheme.colors
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OrderSide.entries.forEach { option ->
            val tint = if (option == OrderSide.BUY) colors.rise else colors.accent
            FilterChip(
                modifier = Modifier.weight(1f),
                selected = draft.side == option,
                onClick = { desk.changeSide(option) },
                label = { Text(stringResource(option.labelRes())) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = tint.copy(alpha = 0.15f),
                    selectedLabelColor = tint,
                ),
            )
        }
    }
    PriceInput(draft, quote, desk::changePrice)
    QuantityInput(draft, maximumQuantity(draft, cash, sellable), desk::changeQuantity)
    TradeEstimate(draft, cash, sellable)
}

private const val PRICE_STEP = 10L

@Composable
private fun PriceInput(draft: TradeDraft, quote: Quote?, changePrice: (String) -> Unit) {
    val cents = draft.priceCents
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        StepButton("−", "降低限价", cents != null && cents > PRICE_RANGE.first) {
            cents?.let { changePrice(MoneyMath.formatCents((it - PRICE_STEP).coerceAtLeast(PRICE_RANGE.first))) }
        }
        OutlinedTextField(
            value = draft.limitPrice,
            onValueChange = { if (it.length <= 8 && it.all { c -> c in '0'..'9' || c == '.' }) changePrice(it) },
            modifier = Modifier.weight(1f),
            label = { Text("限价（HKD）") },
            singleLine = true,
            isError = draft.limitPrice.isNotEmpty() && cents == null,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        )
        StepButton("+", "提高限价", cents == null || cents < PRICE_RANGE.last) {
            changePrice(MoneyMath.formatCents(cents?.let { (it + PRICE_STEP).coerceAtMost(PRICE_RANGE.last) }
                ?: PRICE_RANGE.first))
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        listOf("买一" to quote?.bid, "现价" to quote?.price, "卖一" to quote?.ask).forEach { (label, price) ->
            val valid = price?.let(MoneyMath::parseCentsOrNull)?.takeIf { it in PRICE_RANGE }
            TextButton(enabled = valid != null, onClick = { valid?.let { changePrice(MoneyMath.formatCents(it)) } }) {
                Text(label)
            }
        }
    }
}

private fun maximumQuantity(draft: TradeDraft, cash: String?, sellable: Long?): Long = when (draft.side) {
    OrderSide.BUY -> MoneyMath.maxBuyQuantity(
        cash?.let(MoneyMath::parseCentsOrNull) ?: 0L, draft.priceCents ?: 0L, TRADE_LOT.toInt(),
    ).toLong()
    OrderSide.SELL -> (sellable ?: 0L) / TRADE_LOT * TRADE_LOT
}

@Composable
private fun QuantityInput(draft: TradeDraft, maxQuantity: Long, changeQuantity: (Long) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        StepButton("−", "减少数量", draft.quantity > TRADE_LOT) {
            changeQuantity(((draft.quantity - 1) / TRADE_LOT * TRADE_LOT).coerceIn(TRADE_LOT, MAX_QUANTITY))
        }
        OutlinedTextField(
            value = draft.quantity.takeIf { it > 0L }?.toString().orEmpty(),
            onValueChange = { text ->
                if (text.isEmpty()) changeQuantity(0L)
                else if (text.length <= 6 && text.all { it in '0'..'9' }) text.toLongOrNull()?.let(changeQuantity)
            },
            modifier = Modifier.weight(1f),
            label = { Text("数量（100 股 / 手）") },
            isError = draft.quantity != 0L && (draft.quantity % TRADE_LOT != 0L || draft.quantity > MAX_QUANTITY),
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
        StepButton("+", "增加数量", draft.quantity < MAX_QUANTITY) {
            changeQuantity((draft.quantity / TRADE_LOT + 1L) * TRADE_LOT)
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        listOf("1/4" to 4, "1/2" to 2, "全仓" to 1).forEach { (label, divisor) ->
            val quantity = (maxQuantity / divisor / TRADE_LOT * TRADE_LOT).coerceAtMost(MAX_QUANTITY)
            TextButton(enabled = quantity > 0, onClick = { changeQuantity(quantity) }) { Text(label) }
        }
    }
}

@Composable
private fun StepButton(text: String, description: String, enabled: Boolean, action: () -> Unit) {
    TextButton(
        onClick = action, enabled = enabled, modifier = Modifier.semantics { contentDescription = description },
    ) { Text(text) }
}

@Composable
private fun TradeEstimate(draft: TradeDraft, cash: String?, sellable: Long?) {
    val cents = draft.priceCents?.takeIf { draft.canPreview }
    val notional = cents?.let { MoneyMath.notionalCents(it, draft.quantity) }
    val fee = notional?.let(MoneyMath::commissionCents)
    val total = cents?.let { MoneyMath.estimatedTotalCents(draft.side, it, draft.quantity) }
    HarborValue("预估成交额", formatAmount(notional))
    HarborValue("预估佣金", formatAmount(fee))
    HarborValue(if (draft.side == OrderSide.BUY) "预估总支出" else "预估净收入", formatAmount(total))
    HarborValue("可用资金", cash?.let { "HKD $it" } ?: "—")
    HarborValue("可卖持仓", sellable?.let { "$it 股" } ?: if (cash == null) "—" else "0 股")
}

private fun formatAmount(cents: Long?) = cents?.let { "HKD ${MoneyMath.formatCents(it)}" } ?: "—"

@Composable
internal fun DepthCard(quote: Quote?, selectPrice: (String) -> Unit) {
    val colors = HarborTheme.colors
    val last = quote?.price?.let(MoneyMath::parseCentsOrNull)?.takeIf { it in PRICE_RANGE }
    val bid = quote?.bid?.let(MoneyMath::parseCentsOrNull)?.takeIf { it in PRICE_RANGE } ?: last
    val ask = quote?.ask?.let(MoneyMath::parseCentsOrNull)?.takeIf { it in PRICE_RANGE } ?: last
    HarborCard {
        Text("五档模拟盘口", style = MaterialTheme.typography.titleMedium)
        if (bid == null && ask == null) Text("暂无盘口")
        else repeat(5) { level ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val buy = bid?.minus(level * PRICE_STEP)?.takeIf { it in PRICE_RANGE }
                val sell = ask?.plus(level * PRICE_STEP)?.takeIf { it in PRICE_RANGE }
                TextButton(enabled = buy != null, modifier = Modifier.weight(1f),
                    onClick = { buy?.let { selectPrice(MoneyMath.formatCents(it)) } }) {
                    Text("买${level + 1}  ${buy?.let(MoneyMath::formatCents) ?: "—"}",
                        color = if (buy == null) colors.inkMuted else colors.rise,
                        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"))
                }
                TextButton(enabled = sell != null, modifier = Modifier.weight(1f),
                    onClick = { sell?.let { selectPrice(MoneyMath.formatCents(it)) } }) {
                    Text("卖${level + 1}  ${sell?.let(MoneyMath::formatCents) ?: "—"}",
                        color = if (sell == null) colors.inkMuted else colors.fall,
                        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"))
                }
            }
        }
    }
}

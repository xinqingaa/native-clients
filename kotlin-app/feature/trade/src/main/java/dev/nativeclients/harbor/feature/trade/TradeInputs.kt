package dev.nativeclients.harbor.feature.trade

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.nativeclients.harbor.core.design.HarborTheme
import dev.nativeclients.harbor.core.design.labelRes
import dev.nativeclients.harbor.core.design.signed
import dev.nativeclients.harbor.core.model.Instrument
import dev.nativeclients.harbor.core.model.MoneyMath
import dev.nativeclients.harbor.core.model.OrderSide
import dev.nativeclients.harbor.core.model.Quote

private const val PRICE_STEP = 20L

@Composable
internal fun Quote?.tint() = when (this?.direction) {
    1 -> HarborTheme.colors.rise
    -1 -> HarborTheme.colors.fall
    else -> HarborTheme.colors.inkSecondary
}

@Composable
internal fun InstrumentPicker(
    instruments: List<Instrument>,
    current: Instrument?,
    instrumentId: String,
    quote: Quote?,
    select: (Instrument) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val colors = HarborTheme.colors
    Column(Modifier.fillMaxWidth().background(colors.raised)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                Column(Modifier.clickable(enabled = instruments.isNotEmpty(), role = Role.Button) { expanded = true }) {
                    TradeText(current?.let { "${it.name} ▾" } ?: "选择标的 ▾", 15, weight = FontWeight.ExtraBold)
                    TradeText("${instrumentId.ifBlank { "—" }} · 每手${current?.lotSize ?: TRADE_LOT}股",
                        11, color = colors.inkMuted)
                }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false },
                    containerColor = colors.raised) {
                    instruments.forEach { instrument ->
                        DropdownMenuItem(
                            text = { TradeText("${instrument.name} · ${instrument.symbol}", 13) },
                            onClick = {
                                expanded = false
                                select(instrument)
                            },
                        )
                    }
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                TradeText(quote?.price ?: "—", 17, color = quote.tint(), weight = FontWeight.ExtraBold)
                TradeText(quote?.let { "${signed(it.changePercent)}%" } ?: "—", 11, color = quote.tint())
            }
        }
        HorizontalDivider(color = colors.divider)
    }
}

@Composable
internal fun TradeInputs(draft: TradeDraft, quote: Quote?, cash: String?, sellable: Long?, desk: TradeDeskViewModel) {
    val colors = HarborTheme.colors
    Row(Modifier.fillMaxWidth().selectableGroup().padding(bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OrderSide.entries.forEach { option ->
            val active = draft.side == option
            Box(
                Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(8.dp))
                    .background(if (active) option.tint() else colors.sunken)
                    .selectable(active, role = Role.Tab, onClick = { desk.changeSide(option) }),
                contentAlignment = Alignment.Center,
            ) {
                TradeText(stringResource(option.labelRes()), 13,
                    color = if (active) colors.onAccent else colors.inkSecondary, weight = FontWeight.Bold)
            }
        }
    }

    val cents = draft.priceCents
    val last = quote?.price.validPrice()
    val counter = (if (draft.side == OrderSide.BUY) quote?.ask else quote?.bid).validPrice() ?: last
    InputLabel("限价 (HKD)") {
        TradeText("填入对手价", 11, Modifier.clickable(enabled = counter != null, role = Role.Button) {
            counter?.let { desk.changePrice(MoneyMath.formatCents(it)) }
        }, color = colors.accent, weight = FontWeight.SemiBold)
    }
    Stepper(
        label = "限价 (HKD)", value = draft.limitPrice, keyboardType = KeyboardType.Decimal,
        onValueChange = { value ->
            if (value.length <= 8 && value.count { it == '.' } <= 1 && value.all { it in '0'..'9' || it == '.' }) {
                desk.changePrice(value)
            }
        },
        decrease = cents?.takeIf { it > PRICE_RANGE.first }?.let { price ->
            { desk.changePrice(MoneyMath.formatCents((price - PRICE_STEP).coerceAtLeast(PRICE_RANGE.first))) }
        },
        increase = if (cents == PRICE_RANGE.last) null else {
            { desk.changePrice(MoneyMath.formatCents(
                (cents?.plus(PRICE_STEP) ?: last ?: PRICE_RANGE.first).coerceAtMost(PRICE_RANGE.last),
            )) }
        },
    )

    val maximum = when (draft.side) {
        OrderSide.BUY -> MoneyMath.maxBuyQuantity(cash?.let(MoneyMath::parseCentsOrNull) ?: 0L, cents ?: 0L).toLong()
        OrderSide.SELL -> (sellable ?: 0L) / TRADE_LOT * TRADE_LOT
    }
    InputLabel("数量 (股)") {
        TradeText(if (draft.side == OrderSide.BUY) "可买 $maximum" else "可卖 $maximum", 11, color = colors.inkMuted)
    }
    Stepper(
        label = "数量 (股)", value = draft.quantity.takeIf { it > 0L }?.toString().orEmpty(),
        keyboardType = KeyboardType.Number,
        onValueChange = { value ->
            if (value.isEmpty()) desk.changeQuantity(0)
            else if (value.length <= 6 && value.all { it in '0'..'9' }) value.toLongOrNull()?.let(desk::changeQuantity)
        },
        decrease = if (draft.quantity <= TRADE_LOT) null else {
            { desk.changeQuantity(((draft.quantity - 1) / TRADE_LOT * TRADE_LOT).coerceIn(TRADE_LOT, MAX_QUANTITY)) }
        },
        increase = if (draft.quantity >= MAX_QUANTITY) null else {
            { desk.changeQuantity((draft.quantity / TRADE_LOT + 1L) * TRADE_LOT) }
        },
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf("1/4", "1/2", "3/4", "全仓").forEachIndexed { index, label ->
            val quantity = (maximum / TRADE_LOT * (index + 1) / 4 * TRADE_LOT).coerceAtMost(MAX_QUANTITY)
            TradeAction(label, { desk.changeQuantity(quantity) }, Modifier.weight(1f),
                height = 23.dp, radius = 6.dp, size = 10, horizontalPadding = 2.dp, enabled = quantity > 0)
        }
    }
    val price = cents?.takeIf { draft.canPreview }
    val notional = price?.let { MoneyMath.notionalCents(it, draft.quantity) }
    val fee = notional?.let(MoneyMath::commissionCents)
    val total = price?.let { MoneyMath.estimatedTotalCents(draft.side, it, draft.quantity) }
    Column(Modifier.padding(top = 8.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        EstimateLine("预估佣金", fee)
        EstimateLine(if (draft.side == OrderSide.BUY) "预估支出" else "预估收入", total, bold = true)
    }
}

@Composable
private fun InputLabel(label: String, right: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        TradeText(label, 11, color = HarborTheme.colors.inkMuted)
        right()
    }
}

@Composable
private fun Stepper(
    label: String,
    value: String,
    keyboardType: KeyboardType,
    onValueChange: (String) -> Unit,
    decrease: (() -> Unit)?,
    increase: (() -> Unit)?,
) {
    val colors = HarborTheme.colors
    Row(
        Modifier.fillMaxWidth().padding(bottom = 8.dp).height(38.dp)
            .clip(RoundedCornerShape(9.dp)).background(colors.sunken),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StepButton("−", "减少$label", decrease)
        BasicTextField(
            value, onValueChange,
            modifier = Modifier.weight(1f).semantics { contentDescription = label },
            textStyle = TextStyle(color = colors.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                fontFeatureSettings = "tnum", textAlign = TextAlign.Center),
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
            cursorBrush = SolidColor(colors.accent),
        )
        StepButton("+", "增加$label", increase)
    }
}

@Composable
private fun StepButton(label: String, description: String, action: (() -> Unit)?) {
    val colors = HarborTheme.colors
    Box(
        Modifier.width(36.dp).fillMaxHeight().semantics { contentDescription = description }
            .clickable(enabled = action != null, role = Role.Button) { action?.invoke() },
        contentAlignment = Alignment.Center,
    ) {
        TradeText(label, 16, color = if (action == null) colors.inkMuted else colors.inkSecondary,
            weight = FontWeight.Bold)
    }
}

@Composable
private fun EstimateLine(label: String, cents: Long?, bold: Boolean = false) {
    val colors = HarborTheme.colors
    val weight = if (bold) FontWeight.Bold else FontWeight.Normal
    val color = if (bold) colors.ink else colors.inkSecondary
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        TradeText(label, 11, color = color, weight = weight)
        TradeText(cents?.let { "HKD ${MoneyMath.formatCents(it)}" } ?: "—", 11, color = color, weight = weight)
    }
}

private fun String?.validPrice() = this?.let(MoneyMath::parseCentsOrNull)?.takeIf { it in PRICE_RANGE }

private data class DepthLevel(val label: String, val price: Long?, val quantity: Int, val ask: Boolean)

@Composable
internal fun TradeDepth(quote: Quote?, selectPrice: (String) -> Unit) {
    val colors = HarborTheme.colors
    val last = quote?.price.validPrice()
    val ask = quote?.ask.validPrice() ?: last?.plus(PRICE_STEP)
    val bid = quote?.bid.validPrice() ?: last?.minus(PRICE_STEP)
    val seed = ((last ?: 0) + 50) / 100
    val asks = (5 downTo 1).map { level ->
        DepthLevel("卖$level", ask?.plus((level - 1) * PRICE_STEP)?.coerceIn(PRICE_RANGE),
            (2 + ((level * 7 + seed) % 18).toInt()) * TRADE_LOT.toInt(), true)
    }
    val bids = (1..5).map { level ->
        DepthLevel("买$level", bid?.minus((level - 1) * PRICE_STEP)?.coerceIn(PRICE_RANGE),
            (3 + ((level * 11 + seed) % 19).toInt()) * TRADE_LOT.toInt(), false)
    }
    val max = (asks + bids).maxOf { it.quantity }
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp).padding(bottom = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween) {
        listOf("盘口", "价格", "股数").forEach { TradeText(it, 10, color = colors.inkMuted) }
    }
    asks.forEach { DepthRow(it, max, selectPrice) }
    Box(
        Modifier.fillMaxWidth().padding(vertical = 3.dp).drawBehind {
            val stroke = 1.dp.toPx()
            val dash = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx()))
            listOf(stroke / 2, size.height - stroke / 2).forEach { y ->
                drawLine(colors.divider, Offset(0f, y), Offset(size.width, y), strokeWidth = stroke, pathEffect = dash)
            }
        }.padding(vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        TradeText(quote?.price ?: "—", 13, color = quote.tint(), weight = FontWeight.ExtraBold)
    }
    bids.forEach { DepthRow(it, max, selectPrice) }
}

@Composable
private fun DepthRow(level: DepthLevel, max: Int, selectPrice: (String) -> Unit) {
    val colors = HarborTheme.colors
    val price = level.price?.let(MoneyMath::formatCents)
    val tint = if (level.ask) colors.fall else colors.rise
    Box(Modifier.fillMaxWidth().padding(bottom = 2.dp).height(22.dp).clip(RoundedCornerShape(5.dp))
        .clickable(enabled = price != null, role = Role.Button) { price?.let(selectPrice) }) {
        if (price != null) {
            Box(Modifier.align(if (level.ask) Alignment.CenterStart else Alignment.CenterEnd)
                .fillMaxWidth(level.quantity.toFloat() / max).fillMaxHeight()
                .background(if (level.ask) colors.fallSoft else colors.riseSoft))
        }
        Row(Modifier.fillMaxWidth().align(Alignment.Center).padding(horizontal = 5.dp),
            horizontalArrangement = Arrangement.SpaceBetween) {
            TradeText(level.label, 10, color = colors.inkMuted)
            TradeText(price ?: "—", 10, color = tint, weight = FontWeight.Bold)
            TradeText(if (price == null) "—" else level.quantity.toString(), 10)
        }
    }
}

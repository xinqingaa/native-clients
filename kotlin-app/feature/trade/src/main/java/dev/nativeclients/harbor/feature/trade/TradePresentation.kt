package dev.nativeclients.harbor.feature.trade

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.nativeclients.harbor.core.design.HarborTheme
import dev.nativeclients.harbor.core.model.OrderSide

@Composable
internal fun TradeText(
    text: String,
    size: Int,
    modifier: Modifier = Modifier,
    color: Color = HarborTheme.colors.ink,
    weight: FontWeight = FontWeight.Normal,
    maxLines: Int = Int.MAX_VALUE,
) {
    Text(text, modifier, color = color, maxLines = maxLines, overflow = TextOverflow.Ellipsis,
        style = TextStyle(fontSize = size.sp, fontWeight = weight, fontFeatureSettings = "tnum"))
}

@Composable
internal fun OrderSide.tint(): Color =
    if (this == OrderSide.BUY) HarborTheme.colors.rise else HarborTheme.colors.fall

@Composable
internal fun TradeAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    background: Color = HarborTheme.colors.sunken,
    color: Color = HarborTheme.colors.inkSecondary,
    height: Dp = 28.dp,
    radius: Dp = 50.dp,
    size: Int = 12,
    horizontalPadding: Dp = 8.dp,
    enabled: Boolean = true,
) {
    Box(
        modifier.height(height).alpha(if (enabled) 1f else 0.45f)
            .clip(RoundedCornerShape(radius)).background(background)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = horizontalPadding),
        contentAlignment = Alignment.Center,
    ) {
        TradeText(label, size, color = color, weight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
internal fun TradeSegments(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val colors = HarborTheme.colors
    Row(
        Modifier.fillMaxWidth().selectableGroup().background(colors.sunken, RoundedCornerShape(9.dp)).padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        labels.forEachIndexed { index, label ->
            val active = index == selected
            Box(
                Modifier.weight(1f).height(28.dp).clip(RoundedCornerShape(7.dp))
                    .background(if (active) colors.raised else colors.sunken)
                    .selectable(active, role = Role.Tab, onClick = { onSelect(index) }),
                contentAlignment = Alignment.Center,
            ) {
                TradeText(label, 12, color = if (active) colors.ink else colors.inkSecondary,
                    weight = FontWeight.SemiBold, maxLines = 1)
            }
        }
    }
}

@Composable
internal fun TradeCard(
    modifier: Modifier = Modifier,
    stripe: Color? = null,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    Surface(
        modifier.fillMaxWidth(),
        shape = shape,
        color = HarborTheme.colors.raised,
        shadowElevation = 1.dp,
    ) {
        Box(if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick)) {
            if (stripe != null) {
                Box(Modifier.matchParentSize()) {
                    Box(Modifier.width(3.dp).fillMaxHeight().background(stripe))
                }
            }
            Column(Modifier.fillMaxWidth().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
        }
    }
}

@Composable
internal fun TradeProgress(fraction: Float, color: Color = HarborTheme.colors.accent, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50.dp))
        .background(HarborTheme.colors.sunken)) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().background(color))
    }
}

package dev.nativeclients.harbor.feature.account

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.nativeclients.harbor.core.design.HarborTheme
import dev.nativeclients.harbor.core.design.R as DesignR

@Composable
internal fun AccountText(
    value: String,
    size: Int,
    modifier: Modifier = Modifier,
    color: Color = HarborTheme.colors.ink,
    weight: FontWeight = FontWeight.Normal,
) {
    Text(value, modifier, color = color,
        style = TextStyle(fontSize = size.sp, fontWeight = weight, fontFeatureSettings = "tnum"))
}

@Composable
internal fun AccountHeader(title: String, back: () -> Unit) {
    val colors = HarborTheme.colors
    Column(Modifier.fillMaxWidth().background(colors.raised)) {
        Row(
            Modifier.fillMaxWidth().height(47.dp).padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = back),
                contentAlignment = Alignment.Center) {
                Icon(painterResource(DesignR.drawable.ic_back), contentDescription = stringResource(DesignR.string.back),
                    tint = colors.ink, modifier = Modifier.size(20.dp))
            }
            AccountText(title, 15, Modifier.semantics { heading() }, weight = FontWeight.Bold)
        }
        HorizontalDivider(color = colors.divider)
    }
}

@Composable
internal fun AccountCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
        color = HarborTheme.colors.raised, shadowElevation = 1.dp) {
        Column(Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
internal fun AccountAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    background: Color = HarborTheme.colors.sunken,
    color: Color = HarborTheme.colors.inkSecondary,
    enabled: Boolean = true,
    full: Boolean = false,
) {
    Box(
        modifier.height(if (full) 40.dp else 28.dp).alpha(if (enabled) 1f else 0.45f)
            .clip(RoundedCornerShape(if (full) 10.dp else 50.dp)).background(background)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        AccountText(label, if (full) 13 else 11, color = color, weight = FontWeight.Bold)
    }
}

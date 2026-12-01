package dev.nativeclients.harbor.feature.account

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.fragment.app.Fragment
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.nativeclients.harbor.core.design.HarborHost
import dev.nativeclients.harbor.core.design.HarborTheme
import dev.nativeclients.harbor.core.design.composeContent
import dev.nativeclients.harbor.core.model.PriceColorScheme
import dev.nativeclients.harbor.core.model.SessionState
import dev.nativeclients.harbor.core.model.ThemeMode
import kotlinx.coroutines.launch

class SettingsFragment : Fragment() {
    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val host = requireActivity() as HarborHost
        return composeContent(host.dependencies.preferences) {
            SettingsScreen(host) { requireActivity().onBackPressedDispatcher.onBackPressed() }
        }
    }
}

@Composable
private fun SettingsScreen(host: HarborHost, back: () -> Unit) {
    val preferences = host.dependencies.preferences
    val session = host.dependencies.session
    val mode by preferences.themeMode.collectAsStateWithLifecycle()
    val scheme by preferences.priceColorScheme.collectAsStateWithLifecycle()
    val identity by session.sessionState.collectAsStateWithLifecycle()
    val colors = HarborTheme.colors
    val scope = rememberCoroutineScope()
    var loggingOut by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().background(colors.surface)) {
        AccountHeader(stringResource(R.string.settings), back)
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AccountCard {
                SettingOptions(
                    title = stringResource(R.string.appearance),
                    values = listOf(
                        ThemeMode.SYSTEM to R.string.theme_system,
                        ThemeMode.LIGHT to R.string.theme_light,
                        ThemeMode.DARK to R.string.theme_dark,
                    ),
                    current = mode,
                    choose = { scope.launch { preferences.setThemeMode(it) } },
                )
                HorizontalDivider(color = colors.divider)
                SettingOptions(
                    title = stringResource(R.string.price_colors),
                    values = listOf(
                        PriceColorScheme.CN_RED_UP to R.string.price_colors_cn,
                        PriceColorScheme.US_GREEN_UP to R.string.price_colors_us,
                    ),
                    current = scheme,
                    choose = { scope.launch { preferences.setPriceColorScheme(it) } },
                )
            }
            AccountCard {
                AccountText(stringResource(R.string.simulation_rules), 13, weight = FontWeight.Bold)
                AccountText(stringResource(R.string.simulation_rules_description), 12, color = colors.inkSecondary)
            }
            val entry = host.devToolsEntry
            if (entry.isAvailable) entry.label?.let { label ->
                AccountCard {
                    Row(
                        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = host.navigator::openDevTools),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AccountText(stringResource(label), 13, Modifier.weight(1f), weight = FontWeight.Bold)
                        Box(Modifier.size(18.dp).background(colors.warnSoft, CircleShape), contentAlignment = Alignment.Center) {
                            Box(Modifier.size(6.dp).background(colors.warn, CircleShape))
                        }
                        AccountText("›", 15, color = colors.inkMuted)
                    }
                }
            }
            if (identity is SessionState.Authenticated) {
                AccountAction(
                    label = stringResource(R.string.logout),
                    onClick = {
                        if (!loggingOut) {
                            loggingOut = true
                            scope.launch {
                                try {
                                    session.logout()
                                } finally {
                                    loggingOut = false
                                }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    background = colors.riseSoft, color = colors.rise, enabled = !loggingOut, full = true,
                )
            }
        }
    }
}

@Composable
private fun <T> SettingOptions(title: String, values: List<Pair<T, Int>>, current: T, choose: (T) -> Unit) {
    val colors = HarborTheme.colors
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AccountText(title, 13, Modifier.weight(0.7f), weight = FontWeight.Bold)
        Row(
            Modifier.weight(2f).selectableGroup().background(colors.sunken, RoundedCornerShape(9.dp)).padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            values.forEach { (value, label) ->
                val selected = value == current
                Box(
                    Modifier.weight(1f).heightIn(min = 28.dp).clip(RoundedCornerShape(7.dp))
                        .background(if (selected) colors.raised else colors.sunken)
                        .selectable(selected, role = Role.RadioButton, onClick = { choose(value) }),
                    contentAlignment = Alignment.Center,
                ) {
                    AccountText(stringResource(label), 12, color = if (selected) colors.ink else colors.inkSecondary,
                        weight = FontWeight.SemiBold)
                }
            }
        }
    }
}

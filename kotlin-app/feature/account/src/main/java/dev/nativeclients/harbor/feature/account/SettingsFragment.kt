package dev.nativeclients.harbor.feature.account

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.fragment.app.Fragment
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.nativeclients.harbor.core.design.HarborCard
import dev.nativeclients.harbor.core.design.HarborHeading
import dev.nativeclients.harbor.core.design.HarborHost
import dev.nativeclients.harbor.core.design.HarborTheme
import dev.nativeclients.harbor.core.design.composeContent
import dev.nativeclients.harbor.core.model.PriceColorScheme
import dev.nativeclients.harbor.core.model.SessionState
import dev.nativeclients.harbor.core.model.ThemeMode
import kotlinx.coroutines.launch
import dev.nativeclients.harbor.core.design.R as DesignR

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
    val scope = rememberCoroutineScope()
    var showRules by remember { mutableStateOf(false) }
    var loggingOut by remember { mutableStateOf(false) }

    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = back) { Text(stringResource(DesignR.string.back)) }
                HarborHeading(stringResource(R.string.settings))
            }
            SettingOptions(
                title = stringResource(R.string.appearance),
                values = mapOf(
                    ThemeMode.SYSTEM to R.string.theme_system,
                    ThemeMode.LIGHT to R.string.theme_light,
                    ThemeMode.DARK to R.string.theme_dark,
                ),
                current = mode,
                choose = { scope.launch { preferences.setThemeMode(it) } },
            )
            SettingOptions(
                title = stringResource(R.string.price_colors),
                values = mapOf(
                    PriceColorScheme.CN_RED_UP to R.string.price_colors_cn,
                    PriceColorScheme.US_GREEN_UP to R.string.price_colors_us,
                ),
                current = scheme,
                choose = { scope.launch { preferences.setPriceColorScheme(it) } },
            )
            HarborCard {
                TextButton(onClick = { showRules = true }) { Text(stringResource(R.string.simulation_rules)) }
                if (identity is SessionState.Authenticated) {
                    TextButton(
                        enabled = !loggingOut,
                        onClick = {
                            if (loggingOut) return@TextButton
                            loggingOut = true
                            scope.launch {
                                try {
                                    session.logout()
                                } finally {
                                    loggingOut = false
                                }
                            }
                        },
                    ) { Text(stringResource(R.string.logout), color = HarborTheme.colors.ink) }
                }
            }
            val entry = host.devToolsEntry
            if (entry.isAvailable) entry.label?.let { label ->
                TextButton(onClick = host.navigator::openDevTools) { Text(stringResource(label)) }
            }
        }
    }

    if (showRules) AlertDialog(
        onDismissRequest = { showRules = false },
        title = { Text(stringResource(R.string.simulation_rules)) },
        text = { Text(stringResource(R.string.simulation_rules_description)) },
        confirmButton = {
            TextButton(onClick = { showRules = false }) { Text(stringResource(DesignR.string.understood)) }
        },
    )
}

@Composable
private fun <T> SettingOptions(title: String, values: Map<T, Int>, current: T, choose: (T) -> Unit) {
    HarborCard {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Column(Modifier.selectableGroup()) {
            values.forEach { (value, label) ->
                val selected = value == current
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .selectable(selected = selected, role = Role.RadioButton, onClick = { choose(value) })
                        .padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = selected, onClick = null)
                    Text(stringResource(label))
                }
            }
        }
    }
}

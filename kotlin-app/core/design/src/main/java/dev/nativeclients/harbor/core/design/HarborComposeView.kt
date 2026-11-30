package dev.nativeclients.harbor.core.design

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.Fragment
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.nativeclients.harbor.core.model.PreferencesStore

fun Fragment.composeContent(
    preferences: PreferencesStore,
    context: Context = requireContext(),
    content: @Composable () -> Unit,
): ComposeView = ComposeView(context).apply {
    id = R.id.harbor_compose_content
    setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
    setContent {
        val priceColorScheme by preferences.priceColorScheme.collectAsStateWithLifecycle()
        HarborTheme(priceColorScheme, content)
    }
}

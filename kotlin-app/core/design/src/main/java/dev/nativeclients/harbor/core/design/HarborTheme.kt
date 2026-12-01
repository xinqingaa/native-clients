package dev.nativeclients.harbor.core.design

import android.content.res.Configuration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.colorResource
import dev.nativeclients.harbor.core.model.PriceColorScheme

data class HarborColors(
    val surface: Color,
    val sunken: Color,
    val raised: Color,
    val divider: Color,
    val ink: Color,
    val inkSecondary: Color,
    val inkMuted: Color,
    val accent: Color,
    val accentSoft: Color,
    val onAccent: Color,
    val rise: Color,
    val fall: Color,
    val riseSoft: Color,
    val fallSoft: Color,
    val warn: Color,
    val warnSoft: Color,
    val chartGrid: Color,
    val dockSelected: Color,
)

val LocalHarborColors = staticCompositionLocalOf<HarborColors> { error("HarborTheme is required") }

object HarborTheme {
    val colors: HarborColors
        @Composable get() = LocalHarborColors.current
}

@Composable
fun HarborTheme(priceColorScheme: PriceColorScheme, content: @Composable () -> Unit) {
    val redUp = priceColorScheme == PriceColorScheme.CN_RED_UP
    val colors = HarborColors(
        surface = colorResource(R.color.surface),
        sunken = colorResource(R.color.sunken),
        raised = colorResource(R.color.raised),
        divider = colorResource(R.color.divider),
        ink = colorResource(R.color.ink),
        inkSecondary = colorResource(R.color.ink_secondary),
        inkMuted = colorResource(R.color.ink_muted),
        accent = colorResource(R.color.accent),
        accentSoft = colorResource(R.color.accent_soft),
        onAccent = colorResource(R.color.on_accent),
        rise = colorResource(if (redUp) R.color.rise else R.color.fall),
        fall = colorResource(if (redUp) R.color.fall else R.color.rise),
        riseSoft = colorResource(if (redUp) R.color.rise_soft else R.color.fall_soft),
        fallSoft = colorResource(if (redUp) R.color.fall_soft else R.color.rise_soft),
        warn = colorResource(R.color.warn),
        warnSoft = colorResource(R.color.warn_soft),
        chartGrid = colorResource(R.color.chart_grid),
        dockSelected = colorResource(R.color.dock_selected),
    )
    val dark = LocalConfiguration.current.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
        Configuration.UI_MODE_NIGHT_YES
    val base = if (dark) darkColorScheme() else lightColorScheme()
    val scheme = base.copy(
        primary = colors.accent,
        onPrimary = colors.onAccent,
        primaryContainer = colors.dockSelected,
        onPrimaryContainer = colors.ink,
        secondary = colors.accent,
        onSecondary = colors.onAccent,
        secondaryContainer = colors.sunken,
        onSecondaryContainer = colors.ink,
        background = colors.surface,
        onBackground = colors.ink,
        surface = colors.surface,
        onSurface = colors.ink,
        surfaceVariant = colors.sunken,
        onSurfaceVariant = colors.inkSecondary,
        surfaceTint = colors.accent,
        surfaceContainer = colors.raised,
        surfaceContainerHigh = colors.raised,
        surfaceContainerHighest = colors.sunken,
        outline = colors.inkMuted,
        outlineVariant = colors.divider,
        error = colorResource(R.color.rise),
    )
    CompositionLocalProvider(LocalHarborColors provides colors) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

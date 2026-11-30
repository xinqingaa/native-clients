package dev.nativeclients.harbor.core.storage

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.SharedPreferencesMigration
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.nativeclients.harbor.core.model.PreferencesStore
import dev.nativeclients.harbor.core.model.PriceColorScheme
import dev.nativeclients.harbor.core.model.ThemeMode
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

private val Context.harborPreferences by preferencesDataStore(
    name = "harbor_preferences",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
    produceMigrations = { context ->
        listOf(SharedPreferencesMigration(context, "harbor_preferences", setOf("debug_hud_enabled")))
    },
)

class AppPreferences(context: Context) : PreferencesStore {
    private val dataStore by lazy { context.applicationContext.harborPreferences }
    private val access = Mutex()
    private val hud = MutableStateFlow(false)
    private val theme = MutableStateFlow(ThemeMode.SYSTEM)
    private val colors = MutableStateFlow(PriceColorScheme.CN_RED_UP)

    override val debugHudEnabled = hud.asStateFlow()
    override val themeMode = theme.asStateFlow()
    override val priceColorScheme = colors.asStateFlow()

    suspend fun load() {
        access.withLock {
            val snapshot = try {
                dataStore.data.first()
            } catch (_: IOException) {
                emptyPreferences()
            }
            publish(snapshot)
        }
    }

    override suspend fun setDebugHudEnabled(enabled: Boolean) = write(DEBUG_HUD_ENABLED, enabled)
    override suspend fun setThemeMode(mode: ThemeMode) = write(THEME_MODE, mode.name)
    override suspend fun setPriceColorScheme(scheme: PriceColorScheme) = write(PRICE_COLOR_SCHEME, scheme.name)

    private suspend fun <T> write(key: Preferences.Key<T>, value: T) {
        access.withLock {
            withContext(NonCancellable) { publish(dataStore.edit { it[key] = value }) }
        }
    }

    private fun publish(snapshot: Preferences) {
        hud.value = snapshot[DEBUG_HUD_ENABLED] ?: false
        theme.value = ThemeMode.entries.firstOrNull { it.name == snapshot[THEME_MODE] } ?: ThemeMode.SYSTEM
        colors.value = PriceColorScheme.entries.firstOrNull { it.name == snapshot[PRICE_COLOR_SCHEME] }
            ?: PriceColorScheme.CN_RED_UP
    }

    private companion object {
        val DEBUG_HUD_ENABLED = booleanPreferencesKey("debug_hud_enabled")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val PRICE_COLOR_SCHEME = stringPreferencesKey("price_color_scheme")
    }
}

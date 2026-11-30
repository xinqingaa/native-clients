package dev.nativeclients.harbor.core.storage

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class AppPreferences(context: Context) {
    private val preferences by lazy {
        context.applicationContext.getSharedPreferences("harbor_preferences", Context.MODE_PRIVATE)
    }
    private val access = Mutex()
    private val mutableDebugHudEnabled = MutableStateFlow(false)
    val debugHudEnabled = mutableDebugHudEnabled.asStateFlow()

    suspend fun load() = withContext(Dispatchers.IO) {
        access.withLock {
            mutableDebugHudEnabled.value = preferences.getBoolean(DEBUG_HUD_ENABLED, false)
        }
    }

    suspend fun setDebugHudEnabled(enabled: Boolean) = withContext(Dispatchers.IO) {
        access.withLock {
            preferences.edit().putBoolean(DEBUG_HUD_ENABLED, enabled).apply()
            mutableDebugHudEnabled.value = enabled
        }
    }

    private companion object {
        // Reserved keys for appearance preferences: theme_mode and price_color_scheme.
        const val DEBUG_HUD_ENABLED = "debug_hud_enabled"
    }
}

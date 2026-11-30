package dev.nativeclients.harbor.core.model

import kotlinx.coroutines.flow.StateFlow

interface SessionStore {
    val sessionState: StateFlow<SessionState>
    val userWatchlist: StateFlow<WatchlistSnapshot?>
    val account: StateFlow<AccountSnapshot?>
    val privateStale: StateFlow<Boolean>
    val sessionError: StateFlow<String?>

    suspend fun login(email: String, password: String)
    suspend fun register(email: String, password: String, name: String)
    suspend fun loginDemo()
    suspend fun logout()
    suspend fun updateWatchlist(instrumentIds: List<String>, expectedVersion: Int? = null): WatchlistUpdateResult
    suspend fun setWatchlistMembership(instrumentId: String, included: Boolean): WatchlistUpdateResult
    suspend fun refreshPrivateSnapshots()
}

enum class ThemeMode { SYSTEM, LIGHT, DARK }

enum class PriceColorScheme { CN_RED_UP, US_GREEN_UP }

interface PreferencesStore {
    val debugHudEnabled: StateFlow<Boolean>
    val themeMode: StateFlow<ThemeMode>
    val priceColorScheme: StateFlow<PriceColorScheme>

    suspend fun setDebugHudEnabled(enabled: Boolean)
    suspend fun setThemeMode(mode: ThemeMode)
    suspend fun setPriceColorScheme(scheme: PriceColorScheme)
}

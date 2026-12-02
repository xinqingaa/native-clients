package dev.nativeclients.harbor.core.model

data class UserProfile(val id: String, val email: String, val name: String)

data class AuthSession(
    val userId: String,
    val accessToken: String,
    val refreshToken: String,
    val expiresAt: Long,
    val refreshExpiresAt: Long,
    val user: UserProfile,
) {
    override fun toString() = "AuthSession(userId=$userId, expiresAt=$expiresAt, refreshExpiresAt=$refreshExpiresAt)"
}

sealed interface SessionState {
    data object Guest : SessionState
    data class Authenticated(val sessionId: Long, val user: UserProfile) : SessionState
}

data class WatchlistSnapshot(val instrumentIds: List<String>, val version: Int)

sealed interface WatchlistUpdateResult {
    data object Saved : WatchlistUpdateResult
    data class Conflict(val message: String, val latest: WatchlistSnapshot?) : WatchlistUpdateResult
    data class Failed(val message: String) : WatchlistUpdateResult
    data object SessionEnded : WatchlistUpdateResult
}

data class Position(
    val instrumentId: String,
    val quantity: Long,
    val availableQuantity: Long,
    val averageCost: String,
    val cost: String,
    val marketValue: String,
    val unrealizedPnL: String,
    val dailyPnL: String,
)

data class AccountSnapshot(
    val currency: String,
    val cash: String,
    val availableCash: String,
    val frozenCash: String,
    val marketValue: String,
    val totalAssets: String,
    val unrealizedPnL: String,
    val dailyPnL: String,
    val positions: List<Position>,
    val version: Int,
    val valuationVersion: Long,
    val serverTime: Long,
)

data class PendingOrderIntent(
    val clientOrderId: String,
    val previewId: String,
    val userId: String,
    val instrumentId: String,
    val side: String,
    val limitPrice: String,
    val quantity: Long,
    val createdAt: Long,
    val expiresAt: Long = 0L,
    val lastCheckedAt: Long = 0L,
)

class ApiException(val code: String, override val message: String, val httpStatus: Int) : Exception(message)

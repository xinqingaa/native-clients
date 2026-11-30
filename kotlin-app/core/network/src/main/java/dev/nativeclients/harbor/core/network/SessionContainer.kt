package dev.nativeclients.harbor.core.network

import dev.nativeclients.harbor.core.model.AuthSession
import dev.nativeclients.harbor.core.model.UserProfile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.sync.Mutex

class SessionContainer internal constructor(
    val sessionId: Long,
    credentials: AuthSession,
) {
    val user: UserProfile = credentials.user
    val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    internal var credentials = credentials
    internal val initialized = CompletableDeferred<Unit>()
    internal val refreshMutex = Mutex()
    internal val watchlistWrites = Mutex()

    fun close() {
        sessionScope.cancel()
    }
}

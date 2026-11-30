package dev.nativeclients.harbor.core.network

import dev.nativeclients.harbor.core.model.AuthSession
import dev.nativeclients.harbor.core.model.UserProfile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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
    internal val pendingOrdersLoad = Mutex()
    internal var pendingOrdersLoaded = false
    private val orderTransactions = mutableMapOf<String, OrderTransaction>()

    internal suspend fun <T> withOrderTransaction(clientOrderId: String, action: suspend () -> T): T {
        val transaction = synchronized(orderTransactions) {
            orderTransactions.getOrPut(clientOrderId, ::OrderTransaction).also { it.users++ }
        }
        try {
            return transaction.lock.withLock { action() }
        } finally {
            synchronized<Unit>(orderTransactions) {
                if (--transaction.users == 0) orderTransactions.remove(clientOrderId)
            }
        }
    }

    fun close() {
        sessionScope.cancel()
    }

    private class OrderTransaction {
        val lock = Mutex()
        var users = 0
    }
}

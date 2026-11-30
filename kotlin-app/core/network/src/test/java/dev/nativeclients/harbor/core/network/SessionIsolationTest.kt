package dev.nativeclients.harbor.core.network

import dev.nativeclients.harbor.core.model.AccountSnapshot
import dev.nativeclients.harbor.core.model.ApiException
import dev.nativeclients.harbor.core.model.AuthSession
import dev.nativeclients.harbor.core.model.CredentialStore
import dev.nativeclients.harbor.core.model.LocalCacheStore
import dev.nativeclients.harbor.core.model.PendingOrderIntent
import dev.nativeclients.harbor.core.model.Quote
import dev.nativeclients.harbor.core.model.SessionState
import dev.nativeclients.harbor.core.model.UserProfile
import dev.nativeclients.harbor.core.model.WatchlistSeed
import dev.nativeclients.harbor.core.model.WatchlistSnapshot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class SessionIsolationTest {
    @Test
    fun delayedResponsesCannotWriteAcrossAnAccountSwitch() = runBlocking {
        val aWatchlist = WatchlistSnapshot(listOf("A"), 10)
        val aAccount = account("100", 10)
        val bWatchlist = WatchlistSnapshot(listOf("B"), 1)
        val bAccount = account("200", 1)
        val watchlistStarted = CompletableDeferred<Unit>()
        val accountStarted = CompletableDeferred<Unit>()
        val releaseA = CompletableDeferred<Unit>()
        val managerCache = MemoryCache()
        val manager = SessionManager(
            authSource(),
            privateSource(
                watchlist = { token ->
                    if (token == "A-access") withContext(NonCancellable) {
                        watchlistStarted.complete(Unit)
                        releaseA.await()
                        aWatchlist
                    } else bWatchlist
                },
                account = { token ->
                    if (token == "A-access") withContext(NonCancellable) {
                        accountStarted.complete(Unit)
                        releaseA.await()
                        aAccount
                    } else bAccount
                },
            ),
            MemoryCredentials(),
            managerCache,
        )

        try {
            withTimeout(5_000) {
                manager.login("A", "")
                val oldSession = checkNotNull(manager.activeSession.value)
                val oldJob = checkNotNull(oldSession.sessionScope.coroutineContext[Job])
                watchlistStarted.await()
                accountStarted.await()

                manager.login("B", "")
                val current = manager.sessionState.value as SessionState.Authenticated
                assertEquals("B", current.user.id)
                assertTrue(current.sessionId > oldSession.sessionId)
                assertTrue(oldJob.isCancelled)

                releaseA.complete(Unit)
                oldJob.join()
                // A WebSocket callback can also arrive from outside the cancelled request.
                manager.acceptWatchlist(oldSession.sessionId, aWatchlist)
                manager.acceptAccount(oldSession.sessionId, aAccount)

                assertEquals(bWatchlist, manager.userWatchlist.first { it != null })
                assertEquals(bAccount, manager.account.first { it != null })
                assertEquals(mapOf("B" to bWatchlist), managerCache.watchlists)
                assertEquals(mapOf("B" to bAccount), managerCache.accounts)
                assertNull(manager.sessionError.value)
            }
        } finally {
            releaseA.complete(Unit)
            manager.logout()
        }
    }

    @Test
    fun concurrentUnauthorizedRequestsShareOneCredentialRefresh() = runBlocking {
        val expired = session("A")
        val renewed = expired.copy(accessToken = "rotated-access", refreshToken = "rotated-refresh")
        val refreshCalls = AtomicInteger()
        val originalRequests = AtomicInteger()
        val bothRequestsStarted = CompletableDeferred<Unit>()
        val refreshStarted = CompletableDeferred<Unit>()
        val releaseRefresh = CompletableDeferred<Unit>()
        val cache = MemoryCache()
        val credentials = MemoryCredentials()
        suspend fun unauthorizedUnlessRenewed(token: String) {
            if (token == expired.accessToken) {
                if (originalRequests.incrementAndGet() == 2) bothRequestsStarted.complete(Unit)
                bothRequestsStarted.await()
                throw ApiException("SESSION_EXPIRED", "Expired session", 401)
            }
            assertEquals(renewed.accessToken, token)
        }
        val watchlist = WatchlistSnapshot(listOf("A"), 1)
        val account = account("100", 1)
        val manager = SessionManager(
            authSource {
                assertEquals(expired.refreshToken, it)
                refreshCalls.incrementAndGet()
                refreshStarted.complete(Unit)
                releaseRefresh.await()
                renewed
            },
            privateSource(
                watchlist = {
                    unauthorizedUnlessRenewed(it)
                    watchlist
                },
                account = {
                    unauthorizedUnlessRenewed(it)
                    account
                },
            ),
            credentials,
            cache,
        )

        try {
            withTimeout(5_000) {
                manager.login("A", "")
                refreshStarted.await()
                assertEquals(2, originalRequests.get())
                assertEquals(1, refreshCalls.get())
                releaseRefresh.complete(Unit)

                assertEquals(watchlist, manager.userWatchlist.first { it != null })
                assertEquals(account, manager.account.first { it != null })
                assertEquals(1, refreshCalls.get())
                assertEquals(renewed, credentials.load())
            }
        } finally {
            releaseRefresh.complete(Unit)
            manager.logout()
        }
    }

    private fun authSource(refreshSession: suspend (String) -> AuthSession = { error("Unexpected refresh") }) =
        object : AuthDataSource {
            override suspend fun login(email: String, password: String) = session(email)
            override suspend fun register(email: String, password: String, name: String) = error("Unexpected registration")
            override suspend fun refresh(refreshToken: String) = refreshSession(refreshToken)
            override suspend fun logout(accessToken: String) = Unit
            override suspend fun me(accessToken: String) = error("Unexpected profile request")
        }

    private fun privateSource(
        watchlist: suspend (String) -> WatchlistSnapshot,
        account: suspend (String) -> AccountSnapshot,
    ) = object : PrivateDataSource {
        override suspend fun loadWatchlist(accessToken: String) = watchlist(accessToken)
        override suspend fun loadAccount(accessToken: String) = account(accessToken)
        override suspend fun updateWatchlist(accessToken: String, instrumentIds: List<String>, version: Int) =
            error("Unexpected watchlist update")
    }

    private fun session(id: String) = AuthSession(
        id, "$id-access", "$id-refresh", Long.MAX_VALUE, Long.MAX_VALUE, UserProfile(id, "$id@example.test", id),
    )

    private fun account(cash: String, version: Int) = AccountSnapshot(
        "HKD", cash, cash, "0", "0", cash, "0", "0", emptyList(), version, 0L, 1L,
    )

    private class MemoryCredentials : CredentialStore {
        private var session: AuthSession? = null
        override suspend fun load() = session
        override suspend fun save(session: AuthSession) { this.session = session }
        override suspend fun clear() { session = null }
    }

    private class MemoryCache : LocalCacheStore {
        val watchlists = ConcurrentHashMap<String, WatchlistSnapshot>()
        val accounts = ConcurrentHashMap<String, AccountSnapshot>()

        override suspend fun loadWatchlist(userId: String) = watchlists[userId]
        override suspend fun saveWatchlist(userId: String, watchlist: WatchlistSnapshot) {
            watchlists[userId] = watchlist
        }
        override suspend fun loadAccount(userId: String) = accounts[userId]
        override suspend fun saveAccount(userId: String, account: AccountSnapshot) {
            accounts[userId] = account
        }

        override suspend fun loadMarketSeed(): WatchlistSeed? = null
        override suspend fun saveMarketSeed(seed: WatchlistSeed) = Unit
        override suspend fun saveQuote(quote: Quote) = Unit
        override suspend fun loadPendingOrders(userId: String): List<PendingOrderIntent> = emptyList()
        override suspend fun savePendingOrder(order: PendingOrderIntent) = Unit
        override suspend fun removePendingOrder(userId: String, clientOrderId: String) = Unit
    }
}

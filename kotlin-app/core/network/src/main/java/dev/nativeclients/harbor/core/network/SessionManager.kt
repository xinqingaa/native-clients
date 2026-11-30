package dev.nativeclients.harbor.core.network

import dev.nativeclients.harbor.core.model.AccountSnapshot
import dev.nativeclients.harbor.core.model.ApiException
import dev.nativeclients.harbor.core.model.AuthSession
import dev.nativeclients.harbor.core.model.CredentialStore
import dev.nativeclients.harbor.core.model.LocalCacheStore
import dev.nativeclients.harbor.core.model.SessionState
import dev.nativeclients.harbor.core.model.SessionStore
import dev.nativeclients.harbor.core.model.WatchlistSnapshot
import dev.nativeclients.harbor.core.model.WatchlistUpdateResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class SessionManager(
    private val auth: AuthDataSource?,
    private val privateApi: PrivateDataSource?,
    private val credentials: CredentialStore,
    private val cache: LocalCacheStore,
    private val onDiagnostic: (String, Throwable?) -> Unit = { _, _ -> },
) : SessionStore {
    // Transitions and private writes share this lock. Network calls stay outside it.
    private val sessionLock = Mutex()
    private var currentSessionId = 0L
    private var authAttempt = 0L
    private val active = MutableStateFlow<SessionContainer?>(null)
    internal val activeSession = active.asStateFlow()
    internal val tradeState = TradeSessionState()

    private val state = MutableStateFlow<SessionState>(SessionState.Guest)
    override val sessionState = state.asStateFlow()
    private val watchlist = MutableStateFlow<WatchlistSnapshot?>(null)
    override val userWatchlist = watchlist.asStateFlow()
    private val accountSnapshot = MutableStateFlow<AccountSnapshot?>(null)
    override val account = accountSnapshot.asStateFlow()
    private val stale = MutableStateFlow(false)
    override val privateStale = stale.asStateFlow()
    private val error = MutableStateFlow<String?>(null)
    override val sessionError = error.asStateFlow()

    suspend fun restore() = sessionLock.withLock {
        if (authAttempt != 0L || active.value != null || auth == null) return@withLock
        val saved = credentials.load() ?: return@withLock
        replaceSession(saved)
    }

    override suspend fun login(email: String, password: String) = signIn { login(email, password) }

    override suspend fun register(email: String, password: String, name: String) =
        signIn { register(email, password, name) }

    // Shared mock fixture for the public demo account.
    override suspend fun loginDemo() = login("demo@harbor.app", "Harbor2026!")

    override suspend fun logout() {
        val previous = sessionLock.withLock {
            authAttempt++
            endSession()
        }
        if (previous != null) {
            try {
                auth?.logout(previous.accessToken)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                onDiagnostic("Remote logout failed", failure)
            }
        }
    }

    override suspend fun refreshPrivateSnapshots() {
        inSession { session ->
            commit(session.sessionId) { error.value = null }
            fetchSnapshots(session)
        }
    }

    override suspend fun updateWatchlist(
        instrumentIds: List<String>,
        expectedVersion: Int?,
    ): WatchlistUpdateResult {
        val requestedIds = instrumentIds.toList()
        return writeWatchlist(expectedVersion) { requestedIds }
    }

    override suspend fun setWatchlistMembership(instrumentId: String, included: Boolean): WatchlistUpdateResult =
        writeWatchlist { ids ->
            when {
                !included -> ids - instrumentId
                instrumentId in ids -> ids
                else -> ids + instrumentId
            }
        }

    private suspend fun writeWatchlist(
        expectedVersion: Int? = null,
        edit: (List<String>) -> List<String>,
    ): WatchlistUpdateResult =
        inSession { session ->
            session.watchlistWrites.withLock {
                val api = privateApi ?: return@withLock WatchlistUpdateResult.Failed("未配置自选服务")
                try {
                    val known = watchlist.value ?: fetchWatchlist(session, api).let { watchlist.value ?: it }
                    val requestedIds = edit(known.instrumentIds)
                    if (expectedVersion == null && requestedIds == known.instrumentIds) {
                        return@withLock WatchlistUpdateResult.Saved
                    }
                    val updated = withAccessToken(session) {
                        api.updateWatchlist(it, requestedIds, expectedVersion ?: known.version)
                    }
                    acceptWatchlist(session.sessionId, updated)
                    WatchlistUpdateResult.Saved
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    if (failure is ApiException && failure.httpStatus == 409 && failure.code == "VERSION_CONFLICT") {
                        val latest = try {
                            fetchWatchlist(session, api).let { watchlist.value ?: it }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (reloadFailure: Exception) {
                            onDiagnostic("Watchlist conflict reload failed", reloadFailure)
                            null
                        }
                        WatchlistUpdateResult.Conflict(failure.message, latest)
                    } else {
                        WatchlistUpdateResult.Failed(failure.userMessage("保存自选失败，请重试"))
                    }
                }
            }
        } ?: WatchlistUpdateResult.SessionEnded

    internal suspend fun accessToken(session: SessionContainer): String {
        session.initialized.await()
        return currentCredentials(session).accessToken
    }

    internal suspend fun refreshStreamToken(session: SessionContainer, rejectedToken: String) {
        refreshToken(session, rejectedToken)
    }

    internal suspend fun acceptWatchlist(sessionId: Long, snapshot: WatchlistSnapshot) = commit(sessionId) { session ->
        val previous = watchlist.value
        if (previous == snapshot || previous != null && snapshot.version < previous.version) return@commit
        cacheAccess("Write watchlist cache") { cache.saveWatchlist(session.user.id, snapshot) }
        watchlist.value = snapshot
    }

    internal suspend fun acceptAccount(sessionId: Long, snapshot: AccountSnapshot) = commit(sessionId) { session ->
        val previous = accountSnapshot.value
        if (previous != null && (
                snapshot.version < previous.version ||
                    snapshot.version == previous.version && snapshot.serverTime < previous.serverTime ||
                    snapshot == previous
                )
        ) return@commit
        cacheAccess("Write account cache") { cache.saveAccount(session.user.id, snapshot) }
        accountSnapshot.value = snapshot
    }

    internal suspend fun markPrivateStale(sessionId: Long, value: Boolean) = commit(sessionId) {
        stale.value = value
    }

    private suspend fun signIn(request: suspend AuthDataSource.() -> AuthSession) {
        val attempt = sessionLock.withLock {
            error.value = null
            ++authAttempt
        }
        try {
            val api = auth ?: error("未配置登录服务")
            val session = api.request()
            check(session.userId == session.user.id) { "会话用户不一致" }
            sessionLock.withLock {
                if (authAttempt != attempt) return@withLock
                currentCoroutineContext().ensureActive()
                withContext(NonCancellable) {
                    credentials.save(session)
                    replaceSession(session)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            sessionLock.withLock {
                if (authAttempt == attempt) error.value = failure.userMessage("登录失败，请重试")
            }
        }
    }

    private fun replaceSession(credentials: AuthSession?) {
        val id = ++currentSessionId
        active.value?.close()
        watchlist.value = null
        accountSnapshot.value = null
        tradeState.clear()
        stale.value = credentials != null
        error.value = null
        val session = credentials?.let { SessionContainer(id, it) }
        active.value = session
        state.value = session?.let { SessionState.Authenticated(it.sessionId, it.user) } ?: SessionState.Guest
        session?.sessionScope?.launch { initialize(session) }
    }

    private suspend fun endSession(): AuthSession? = withContext(NonCancellable) {
        val previous = active.value?.credentials
        replaceSession(null)
        clearCredentials()
        previous
    }

    private suspend fun clearCredentials() {
        try {
            credentials.clear()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            onDiagnostic("Clear credential store failed", failure)
        }
    }

    private suspend fun initialize(session: SessionContainer) = coroutineScope {
        val userId = session.user.id
        val cachedWatchlist = async { cacheAccess("Read watchlist cache") { cache.loadWatchlist(userId) } }
        val cachedAccount = async { cacheAccess("Read account cache") { cache.loadAccount(userId) } }
        val initialWatchlist = cachedWatchlist.await()
        val initialAccount = cachedAccount.await()
        commit(session.sessionId) {
            watchlist.value = initialWatchlist
            accountSnapshot.value = initialAccount
            session.initialized.complete(Unit)
        }
        fetchSnapshots(session)
    }

    private suspend fun fetchSnapshots(session: SessionContainer) = coroutineScope {
        val api = privateApi ?: return@coroutineScope
        launch {
            reportPrivateFailure(session) { fetchWatchlist(session, api) }
        }
        launch { reportPrivateFailure(session) { refreshAccount(session) } }
    }

    internal suspend fun refreshAccount(session: SessionContainer) {
        val api = privateApi ?: return
        val snapshot = withAccessToken(session, api::loadAccount)
        acceptAccount(session.sessionId, snapshot)
    }

    private suspend fun fetchWatchlist(session: SessionContainer, api: PrivateDataSource): WatchlistSnapshot {
        val snapshot = withAccessToken(session, api::loadWatchlist)
        acceptWatchlist(session.sessionId, snapshot)
        return snapshot
    }

    internal suspend fun <T> inSession(action: suspend (SessionContainer) -> T): T? {
        val session = active.value ?: return null
        val task = session.sessionScope.async {
            session.initialized.await()
            action(session)
        }
        return try {
            task.await().takeIf { active.value === session }
        } catch (_: CancellationException) {
            currentCoroutineContext().ensureActive()
            null
        } finally {
            task.cancel()
        }
    }

    private suspend fun reportPrivateFailure(session: SessionContainer, action: suspend () -> Unit) {
        try {
            action()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            commit(session.sessionId) { error.value = failure.userMessage("私有数据请求失败，请重试") }
        }
    }

    internal suspend fun <T> withAccessToken(session: SessionContainer, call: suspend (String) -> T): T {
        val token = currentCredentials(session).accessToken
        return try {
            call(token)
        } catch (failure: ApiException) {
            if (failure.httpStatus != 401) throw failure
            call(refreshToken(session, token))
        }
    }

    private suspend fun refreshToken(session: SessionContainer, rejectedToken: String): String =
        // A dropped socket must not cancel a refresh already rotating the session's tokens.
        session.sessionScope.async {
            session.refreshMutex.withLock {
                val previous = currentCredentials(session)
                if (previous.accessToken != rejectedToken) return@withLock previous.accessToken
                try {
                    val renewed = checkNotNull(auth).refresh(previous.refreshToken)
                    check(renewed.userId == session.user.id && renewed.user.id == session.user.id)
                    sessionLock.withLock {
                        requireCurrent(session.sessionId)
                        withContext(NonCancellable) {
                            credentials.save(renewed)
                            session.credentials = renewed
                        }
                    }
                    renewed.accessToken
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    sessionLock.withLock {
                        requireCurrent(session.sessionId)
                        withContext(NonCancellable) {
                            endSession()
                            error.value = "登录已过期，请重新登录"
                        }
                    }
                    throw CancellationException("Session refresh failed")
                }
            }
        }.await()

    private suspend fun currentCredentials(session: SessionContainer): AuthSession = sessionLock.withLock {
        requireCurrent(session.sessionId)
        session.credentials
    }

    private fun requireCurrent(sessionId: Long) {
        if (currentSessionId != sessionId) throw CancellationException("Session replaced")
    }

    internal suspend fun <T> commit(sessionId: Long, write: suspend (SessionContainer) -> T): T? =
        sessionLock.withLock {
            val session = active.value ?: return@withLock null
            if (sessionId != currentSessionId) return@withLock null
            write(session)
        }

    private suspend fun <T> cacheAccess(operation: String, access: suspend () -> T): T? =
        try {
            access()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            onDiagnostic(operation, failure)
            null
        }

    private fun Exception.userMessage(fallback: String) = if (this is ApiException) message else fallback
}

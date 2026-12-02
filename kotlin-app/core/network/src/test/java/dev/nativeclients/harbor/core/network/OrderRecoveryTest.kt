package dev.nativeclients.harbor.core.network

import dev.nativeclients.harbor.core.model.AccountSnapshot
import dev.nativeclients.harbor.core.model.ApiException
import dev.nativeclients.harbor.core.model.AuthSession
import dev.nativeclients.harbor.core.model.CredentialStore
import dev.nativeclients.harbor.core.model.LocalCacheStore
import dev.nativeclients.harbor.core.model.Order
import dev.nativeclients.harbor.core.model.OrderPreview
import dev.nativeclients.harbor.core.model.OrderSide
import dev.nativeclients.harbor.core.model.OrderStatus
import dev.nativeclients.harbor.core.model.OrderSubmitOutcome
import dev.nativeclients.harbor.core.model.OrdersSnapshot
import dev.nativeclients.harbor.core.model.PendingOrderIntent
import dev.nativeclients.harbor.core.model.PendingRecoveryOutcome
import dev.nativeclients.harbor.core.model.Quote
import dev.nativeclients.harbor.core.model.TradesSnapshot
import dev.nativeclients.harbor.core.model.UserProfile
import dev.nativeclients.harbor.core.model.WatchlistSeed
import dev.nativeclients.harbor.core.model.WatchlistSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap

class OrderRecoveryTest {
    private val user = UserProfile("user-1", "user@example.test", "User")
    private val otherUser = UserProfile("user-2", "other@example.test", "Other")
    private val clientOrderId = "client-0001"
    private val order = Order(
        id = "order-1", clientOrderId = clientOrderId, instrumentId = "HK.00700", side = OrderSide.BUY,
        limitPrice = "430.00", quantity = 200, filledQuantity = 0, averageFillPrice = null, fee = "0.00",
        status = OrderStatus.OPEN, createdAt = 1, updatedAt = 1, expiresAt = 100, timeInForce = "DAY",
        marketCreatedAt = 10, marketUpdatedAt = 10, marketExpiresAt = 200,
    )
    private val preview = OrderPreview(
        previewId = "preview-1", instrumentId = order.instrumentId, side = order.side,
        limitPrice = order.limitPrice, quantity = order.quantity, notional = "86000.00",
        estimatedFee = "25.80", estimatedTotal = "86025.80", expiresAt = 20, serverTime = 5, timeInForce = "DAY",
        quote = Quote(
            instrumentId = order.instrumentId, price = "430.00", change = "0.00", changePercent = "0.00",
            asOf = 5, open = "430.00", previousClose = "430.00", high = "430.00", low = "430.00",
            volume = 1_000, turnover = "430000.00", bid = "429.99", ask = "430.01",
        ),
    )
    private val cache = MemoryCache()
    private val credentials = MemoryCredentials()
    private val auth = object : AuthDataSource {
        override suspend fun login(email: String, password: String): AuthSession {
            val profile = if (email == user.email) user else otherUser
            return AuthSession(profile.id, "${profile.id}-access", "refresh", Long.MAX_VALUE, Long.MAX_VALUE, profile)
        }

        override suspend fun register(email: String, password: String, name: String) = error("Unexpected register")
        override suspend fun refresh(refreshToken: String) = error("Unexpected refresh")
        override suspend fun logout(accessToken: String) = Unit
        override suspend fun me(accessToken: String) = user
    }

    @Test
    fun recoversCommittedOrderAfterDroppedReceiptAndProcessRestart() = runBlocking {
        withTimeout(5_000) {
            val server = TestTradeApi()
            server.submit = { previewId, clientId ->
                val pending = cache.loadPendingOrders(user.id).single()
                assertEquals(previewId to clientId, pending.previewId to pending.clientOrderId)
                assertEquals(preview.expiresAt, pending.expiresAt)
                assertEquals(0L, pending.lastCheckedAt)
                assertNull(server.ledger.putIfAbsent(clientId, order))
                throw ApiException("FAULT_DROPPED_RESPONSE", "回执丢失", 504)
            }

            val savedIntent = withProcess(server) { sessions, trade ->
                sessions.login(user.email, "")
                val outcome = trade.submitOrder(preview, clientOrderId)
                assertTrue(outcome is OrderSubmitOutcome.Uncertain)
                val intent = (outcome as OrderSubmitOutcome.Uncertain).intent
                val sessionId = checkNotNull(sessions.activeSession.value).sessionId
                trade.acceptOrders(sessionId, OrdersSnapshot(listOf(order), 2))
                assertEquals(listOf(intent), trade.pendingIntents.value)
                assertEquals(listOf(intent), cache.loadPendingOrders(user.id))
                intent
            }

            withProcess(server) { sessions, trade ->
                sessions.restore()
                assertEquals(listOf(savedIntent), trade.pendingIntents.first { it.isNotEmpty() })
                assertEquals(PendingRecoveryOutcome.Recovered(order), trade.recoverPendingOrder(clientOrderId))
                assertTrue(trade.pendingIntents.value.isEmpty())
                assertTrue(cache.loadPendingOrders(user.id).isEmpty())
                assertEquals(listOf(order), trade.orders.value?.items)
                assertEquals(listOf(order), server.ledger.values.toList())
                assertEquals(listOf(preview.previewId to clientOrderId), server.submissions)
                assertEquals(listOf(clientOrderId), server.lookups)
            }
        }
    }

    @Test
    fun clearsPendingWhenLookupMissesAndSamePairIsExpired() = runBlocking {
        withTimeout(5_000) {
            val server = TestTradeApi()
            server.submit = { _, _ ->
                if (server.submissions.size == 1) throw ApiException("HTTP_ERROR", "超时", 504)
                assertEquals(listOf(clientOrderId), server.lookups)
                throw ApiException("PREVIEW_EXPIRED", "确认已过期", 409)
            }

            withProcess(server) { sessions, trade ->
                sessions.login(user.email, "")
                assertTrue(trade.submitOrder(preview, clientOrderId) is OrderSubmitOutcome.Uncertain)
                assertEquals(
                    PendingRecoveryOutcome.ExpiredUnaccepted("确认已过期"),
                    trade.recoverPendingOrder(clientOrderId),
                )
                assertEquals(List(2) { preview.previewId to clientOrderId }, server.submissions)
                assertTrue(trade.pendingIntents.value.isEmpty())
                assertTrue(cache.loadPendingOrders(user.id).isEmpty())
                assertTrue(server.ledger.isEmpty())
            }
        }
    }

    @Test
    fun recordsLookupTimeWhenRecoveryRemainsUncertain() = runBlocking {
        withTimeout(5_000) {
            val server = TestTradeApi()
            server.submit = { _, _ -> throw ApiException("HTTP_ERROR", "超时", 504) }
            withProcess(server) { sessions, trade ->
                sessions.login(user.email, "")
                val outcome = trade.submitOrder(preview, clientOrderId) as OrderSubmitOutcome.Uncertain
                val beforeLookup = System.currentTimeMillis()

                assertEquals(PendingRecoveryOutcome.StillUncertain("超时"), trade.recoverPendingOrder(clientOrderId))

                val saved = cache.loadPendingOrders(user.id).single()
                assertTrue(saved.lastCheckedAt >= beforeLookup)
                assertEquals(outcome.intent.copy(lastCheckedAt = saved.lastCheckedAt), saved)
                assertEquals(listOf(saved), trade.pendingIntents.value)
                assertEquals(listOf(clientOrderId), server.lookups)
            }
        }
    }

    @Test
    fun cancellationKeepsPartialFillAndOldSessionFramesAreIgnored() = runBlocking {
        withTimeout(5_000) {
            val partial = order.copy(
                filledQuantity = 100, averageFillPrice = "429.99", fee = "12.90",
                status = OrderStatus.PARTIALLY_FILLED, updatedAt = 2,
            )
            val canceled = partial.copy(status = OrderStatus.CANCELED, updatedAt = 3)
            val server = TestTradeApi()
            server.ledger[clientOrderId] = partial
            server.cancel = { orderId ->
                assertEquals(order.id, orderId)
                server.ledger[clientOrderId] = canceled
                canceled
            }

            withProcess(server) { sessions, trade ->
                sessions.login(user.email, "")
                val oldSessionId = checkNotNull(sessions.activeSession.value).sessionId
                trade.orders.first { it?.items == listOf(partial) }
                assertEquals(canceled, trade.cancelOrder(order.id).getOrThrow())

                // A full frame captured before the cancel response can still arrive afterwards.
                trade.acceptOrders(oldSessionId, OrdersSnapshot(listOf(partial), 2))
                assertEquals(canceled, trade.orders.value?.items?.single())
                assertEquals(100L, trade.orders.value?.items?.single()?.filledQuantity)

                sessions.login(otherUser.email, "")
                trade.acceptOrders(oldSessionId, OrdersSnapshot(listOf(canceled), 3))
                assertEquals(emptyList<Order>(), trade.orders.first { it != null }?.items)

                sessions.logout()
                assertNull(trade.orders.value)
                assertNull(trade.trades.value)
                assertTrue(trade.pendingIntents.value.isEmpty())
                assertNull(trade.tradeError.value)
            }
        }
    }

    private suspend fun <T> withProcess(server: TestTradeApi, action: suspend (SessionManager, TradeManager) -> T): T {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val sessions = SessionManager(auth, null, credentials, cache)
        val trade = TradeManager(server, sessions, cache, scope)
        try {
            return action(sessions, trade)
        } finally {
            scope.cancel()
            sessions.activeSession.value?.close()
        }
    }

    private inner class TestTradeApi : TradeDataSource {
        val ledger = ConcurrentHashMap<String, Order>()
        val submissions = mutableListOf<Pair<String, String>>()
        val lookups = mutableListOf<String>()
        var submit: suspend (String, String) -> Order = { _, _ -> error("Unexpected submit") }
        var cancel: (String) -> Order = { error("Unexpected cancel") }

        override suspend fun previewOrder(
            accessToken: String, instrumentId: String, side: OrderSide, limitPrice: String, quantity: Long,
        ): OrderPreview = error("Unexpected preview")

        override suspend fun submitOrder(accessToken: String, previewId: String, clientOrderId: String): Order {
            submissions += previewId to clientOrderId
            return submit(previewId, clientOrderId)
        }

        override suspend fun loadOrders(accessToken: String): OrdersSnapshot {
            val items = if (accessToken == "${user.id}-access") ledger.values.toList() else emptyList()
            val version = when (items.singleOrNull()?.status) {
                null -> 1
                OrderStatus.CANCELED -> 3
                else -> 2
            }
            return OrdersSnapshot(items, version)
        }

        override suspend fun findOrderByClientId(accessToken: String, clientOrderId: String): Order {
            lookups += clientOrderId
            return ledger[clientOrderId] ?: throw ApiException("ORDER_NOT_FOUND", "未找到委托", 404)
        }

        override suspend fun cancelOrder(accessToken: String, orderId: String) = cancel(orderId)
        override suspend fun loadTrades(accessToken: String) = TradesSnapshot(emptyList(), 2)
    }

    internal class MemoryCredentials : CredentialStore {
        @Volatile private var session: AuthSession? = null
        override suspend fun load() = session
        override suspend fun save(session: AuthSession) { this.session = session }
        override suspend fun clear() { session = null }
    }

    internal class MemoryCache : LocalCacheStore {
        private val pending = ConcurrentHashMap<Pair<String, String>, PendingOrderIntent>()

        override suspend fun loadMarketSeed(): WatchlistSeed? = null
        override suspend fun saveMarketSeed(seed: WatchlistSeed) = Unit
        override suspend fun saveQuote(quote: Quote) = Unit
        override suspend fun loadWatchlist(userId: String): WatchlistSnapshot? = null
        override suspend fun saveWatchlist(userId: String, watchlist: WatchlistSnapshot) = Unit
        override suspend fun loadAccount(userId: String): AccountSnapshot? = null
        override suspend fun saveAccount(userId: String, account: AccountSnapshot) = Unit
        override suspend fun loadPendingOrders(userId: String) = pending.values.filter { it.userId == userId }
        override suspend fun savePendingOrder(order: PendingOrderIntent) {
            pending.compute(order.userId to order.clientOrderId) { _, existing ->
                if (existing != null) {
                    assertTrue(order.lastCheckedAt > 0L)
                    assertEquals(existing.copy(lastCheckedAt = order.lastCheckedAt), order)
                }
                order
            }
        }
        override suspend fun removePendingOrder(userId: String, clientOrderId: String) {
            pending.remove(userId to clientOrderId)
        }
    }
}

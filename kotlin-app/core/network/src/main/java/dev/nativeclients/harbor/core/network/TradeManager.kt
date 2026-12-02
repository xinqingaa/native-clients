package dev.nativeclients.harbor.core.network

import dev.nativeclients.harbor.core.model.ApiException
import dev.nativeclients.harbor.core.model.LocalCacheStore
import dev.nativeclients.harbor.core.model.Order
import dev.nativeclients.harbor.core.model.OrderPreview
import dev.nativeclients.harbor.core.model.OrderSide
import dev.nativeclients.harbor.core.model.OrderSubmitOutcome
import dev.nativeclients.harbor.core.model.OrdersSnapshot
import dev.nativeclients.harbor.core.model.PendingOrderIntent
import dev.nativeclients.harbor.core.model.PendingRecoveryOutcome
import dev.nativeclients.harbor.core.model.TradeStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class TradeManager(
    private val api: TradeDataSource?,
    private val sessions: SessionManager,
    private val cache: LocalCacheStore,
    scope: CoroutineScope,
    private val onDiagnostic: (String, Throwable?) -> Unit = { _, _ -> },
) : TradeStore {
    private val state = sessions.tradeState
    override val orders = state.orders.asStateFlow()
    override val trades = state.trades.asStateFlow()
    override val pendingIntents = state.pending.asStateFlow()
    override val tradeError = state.error.asStateFlow()

    init {
        scope.launch {
            sessions.activeSession.collect { session ->
                session?.sessionScope?.launch {
                    session.initialized.await()
                    launch {
                        attempt { loadPending(session) }.onFailure {
                            reportError(session, it, "读取待确认委托失败")
                        }
                    }
                    refreshOrdersAndTrades(session)
                }
            }
        }
    }

    override suspend fun previewOrder(
        instrumentId: String,
        side: OrderSide,
        limitPrice: String,
        quantity: Long,
    ): Result<OrderPreview> = sessions.inSession { session ->
        attempt {
            val service = requireApi()
            sessions.withAccessToken(session) { service.previewOrder(it, instrumentId, side, limitPrice, quantity) }
        }.onFailure { reportError(session, it, "核对委托失败") }
    } ?: sessionEnded()

    override suspend fun submitOrder(preview: OrderPreview, clientOrderId: String): OrderSubmitOutcome =
        sessions.inSession { session ->
            session.withOrderTransaction(clientOrderId) { submitOrder(session, preview, clientOrderId) }
        } ?: OrderSubmitOutcome.SessionEnded

    override suspend fun recoverPendingOrder(clientOrderId: String): PendingRecoveryOutcome =
        sessions.inSession { session ->
            session.withOrderTransaction(clientOrderId) { recoverPendingOrder(session, clientOrderId) }
        } ?: PendingRecoveryOutcome.SessionEnded

    override suspend fun recoverAllPendingOrders() {
        sessions.inSession { session ->
            val pending = attempt { loadPending(session) }.getOrElse {
                reportError(session, it, "读取待确认委托失败")
                return@inSession
            }
            for (intent in pending) {
                session.withOrderTransaction(intent.clientOrderId) {
                    recoverPendingOrder(session, intent.clientOrderId)
                }
            }
        }
    }

    override suspend fun cancelOrder(orderId: String): Result<Order> = sessions.inSession { session ->
        attempt {
            val service = requireApi()
            sessions.withAccessToken(session) { service.cancelOrder(it, orderId) }
        }.onSuccess { order ->
            sessions.commit(session.sessionId) { state.acceptOrder(order) }
            refreshAfterOrderChange(session)
        }.onFailure { reportError(session, it, "撤单失败，请刷新委托状态") }
    } ?: sessionEnded()

    override suspend fun refreshOrdersAndTrades() {
        sessions.inSession { refreshOrdersAndTrades(it) }
    }

    internal suspend fun acceptOrders(sessionId: Long, snapshot: OrdersSnapshot) {
        sessions.commit<Unit>(sessionId) { session ->
            if (state.acceptOrders(snapshot, emptyMap())) {
                session.sessionScope.launch { refreshTrades(session) }
            }
        }
    }

    private suspend fun submitOrder(
        session: SessionContainer,
        preview: OrderPreview,
        clientOrderId: String,
    ): OrderSubmitOutcome {
        val service = api ?: return OrderSubmitOutcome.Rejected("TRADE_UNAVAILABLE", "未配置交易服务")
        val existing = attempt { loadPending(session) }.getOrElse {
            val message = reportError(session, it, "读取待确认委托失败，未发送下单请求")
            return OrderSubmitOutcome.Rejected("LOCAL_STORAGE_ERROR", message)
        }.firstOrNull { it.clientOrderId == clientOrderId }
        if (existing != null && existing.previewId != preview.previewId) {
            val message = reportError(session, null, "该订单标识已有待确认委托，请先查单")
            return OrderSubmitOutcome.Rejected("IDEMPOTENCY_CONFLICT", message)
        }

        val intent = existing ?: PendingOrderIntent(
            clientOrderId = clientOrderId,
            previewId = preview.previewId,
            userId = session.user.id,
            instrumentId = preview.instrumentId,
            side = preview.side.name,
            limitPrice = preview.limitPrice,
            quantity = preview.quantity,
            createdAt = System.currentTimeMillis(),
            expiresAt = preview.expiresAt,
        )
        if (existing == null) {
            attempt { savePending(session, intent) }.onFailure {
                val message = reportError(session, it, "保存待确认委托失败，未发送下单请求")
                return OrderSubmitOutcome.Rejected("LOCAL_STORAGE_ERROR", message)
            }
        } else {
            val order = attempt { findOrder(service, session, clientOrderId) }.getOrElse {
                return uncertain(session, intent, it)
            }
            if (order != null) {
                settleIntent(session, intent, order)
                return OrderSubmitOutcome.Submitted(order)
            }
        }

        val order = attempt { postOrder(service, session, intent) }.getOrElse { failure ->
            if (failure is ApiException && failure.code != "HTTP_ERROR" &&
                (failure.httpStatus == 400 || failure.httpStatus == 409)
            ) {
                // Order has no previewId. A conflicting key can resolve to a different confirmed order.
                val knownOrder = if (failure.code == "PREVIEW_USED" || failure.code == "IDEMPOTENCY_CONFLICT") {
                    attempt { findOrder(service, session, clientOrderId) }
                        .onFailure { onDiagnostic("Reconcile conflicting order", it) }
                        .getOrNull()
                } else null
                settleIntent(session, intent, knownOrder, failure.message)
                return OrderSubmitOutcome.Rejected(failure.code, failure.message)
            }
            return uncertain(session, intent, failure)
        }
        settleIntent(session, intent, order)
        return OrderSubmitOutcome.Submitted(order)
    }

    private suspend fun recoverPendingOrder(session: SessionContainer, clientOrderId: String): PendingRecoveryOutcome {
        val service = api ?: return PendingRecoveryOutcome.StillUncertain("未配置交易服务")
        val intent = attempt { loadPending(session) }.getOrElse {
            return stillUncertain(session, it)
        }.firstOrNull { it.clientOrderId == clientOrderId }
            ?: return PendingRecoveryOutcome.StillUncertain("未找到本地待确认委托")

        val checkedAt = System.currentTimeMillis()
        val existing = attempt { findOrder(service, session, clientOrderId) }.getOrElse {
            return stillUncertainAfterLookup(session, intent, checkedAt, it)
        }
        if (existing != null) {
            settleIntent(session, intent, existing)
            return PendingRecoveryOutcome.Recovered(existing)
        }

        val order = attempt { postOrder(service, session, intent) }.getOrElse { failure ->
            // The server checks for an existing order before it checks preview expiry.
            if (failure is ApiException && failure.httpStatus == 409 && failure.code == "PREVIEW_EXPIRED") {
                settleIntent(session, intent, message = failure.message)
                return PendingRecoveryOutcome.ExpiredUnaccepted(failure.message)
            }
            return stillUncertainAfterLookup(session, intent, checkedAt, failure)
        }
        settleIntent(session, intent, order)
        return PendingRecoveryOutcome.Retried(order)
    }

    private suspend fun findOrder(
        service: TradeDataSource,
        session: SessionContainer,
        clientOrderId: String,
    ): Order? = try {
        sessions.withAccessToken(session) { service.findOrderByClientId(it, clientOrderId) }
    } catch (failure: ApiException) {
        if (failure.httpStatus == 404 && failure.code == "ORDER_NOT_FOUND") null else throw failure
    }

    private suspend fun postOrder(service: TradeDataSource, session: SessionContainer, intent: PendingOrderIntent): Order =
        sessions.withAccessToken(session) { service.submitOrder(it, intent.previewId, intent.clientOrderId) }

    private suspend fun loadPending(session: SessionContainer): List<PendingOrderIntent> =
        session.pendingOrdersLoad.withLock {
            if (!session.pendingOrdersLoaded) {
                val loaded = cache.loadPendingOrders(session.user.id)
                sessions.commit(session.sessionId) {
                    state.pending.value = loaded
                    session.pendingOrdersLoaded = true
                } ?: throw CancellationException("Session replaced")
            }
            sessions.commit(session.sessionId) { state.pending.value }
                ?: throw CancellationException("Session replaced")
        }

    private suspend fun savePending(session: SessionContainer, intent: PendingOrderIntent) {
        sessions.commit(session.sessionId) {
            withContext(NonCancellable) {
                cache.savePendingOrder(intent)
                val pending = state.pending.value
                val index = pending.indexOfFirst { it.clientOrderId == intent.clientOrderId }
                if (index == -1) {
                    state.pending.value = pending + intent
                    state.error.value = null
                } else {
                    state.pending.value = pending.toMutableList().apply { this[index] = intent }
                }
            }
        } ?: throw CancellationException("Session replaced")
    }

    private suspend fun settleIntent(
        session: SessionContainer,
        intent: PendingOrderIntent,
        order: Order? = null,
        message: String? = null,
    ) {
        attempt {
            sessions.commit(session.sessionId) {
                if (order != null) state.acceptOrder(order)
                state.error.value = message
                withContext(NonCancellable) {
                    cache.removePendingOrder(intent.userId, intent.clientOrderId)
                    state.pending.value = state.pending.value.filterNot { it.clientOrderId == intent.clientOrderId }
                }
            }
        }.onFailure { reportError(session, it, "清理待确认委托失败，请稍后重试查单") }
        if (order != null) refreshAfterOrderChange(session)
    }

    private fun refreshAfterOrderChange(session: SessionContainer) {
        session.sessionScope.launch {
            launch {
                attempt { sessions.refreshAccount(session) }
                    .onFailure { reportError(session, it, "刷新账户失败") }
            }
            refreshOrdersAndTrades(session)
        }
    }

    private suspend fun refreshOrdersAndTrades(session: SessionContainer): Unit = coroutineScope {
        val service = api ?: return@coroutineScope
        launch {
            attempt<Unit> {
                val changes = sessions.commit(session.sessionId) { state.orderChanges.toMap() }
                    ?: return@attempt
                val snapshot = sessions.withAccessToken(session, service::loadOrders)
                sessions.commit(session.sessionId) { state.acceptOrders(snapshot, changes) }
            }.onFailure { reportError(session, it, "刷新委托失败") }
        }
        launch { refreshTrades(session) }
    }

    private suspend fun refreshTrades(session: SessionContainer) {
        val service = api ?: return
        attempt {
            val snapshot = sessions.withAccessToken(session, service::loadTrades)
            sessions.commit<Unit>(session.sessionId) {
                val version = state.trades.value?.version
                if (version == null || snapshot.version >= version) state.trades.value = snapshot
            }
        }.onFailure { reportError(session, it, "刷新成交失败") }
    }

    private suspend fun uncertain(session: SessionContainer, intent: PendingOrderIntent, failure: Throwable) =
        OrderSubmitOutcome.Uncertain(intent, reportError(session, failure, "下单结果待确认，请查单"))

    private suspend fun stillUncertain(session: SessionContainer, failure: Throwable) =
        PendingRecoveryOutcome.StillUncertain(reportError(session, failure, "委托仍待确认，请稍后查单"))

    private suspend fun stillUncertainAfterLookup(
        session: SessionContainer,
        intent: PendingOrderIntent,
        checkedAt: Long,
        failure: Throwable,
    ): PendingRecoveryOutcome {
        attempt { savePending(session, intent.copy(lastCheckedAt = checkedAt)) }
            .onFailure { onDiagnostic("Save pending order lookup time", it) }
        return stillUncertain(session, failure)
    }

    private suspend fun reportError(session: SessionContainer, failure: Throwable?, fallback: String): String {
        val message = (failure as? ApiException)?.message ?: fallback
        sessions.commit(session.sessionId) { state.error.value = message }
        if (failure != null) onDiagnostic(fallback, failure)
        return message
    }

    private fun requireApi() = api ?: error("未配置交易服务")

    private fun <T> sessionEnded(): Result<T> = Result.failure(IllegalStateException("当前会话已结束"))

    private suspend fun <T> attempt(action: suspend () -> T): Result<T> = try {
        Result.success(action())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        Result.failure(failure)
    }
}

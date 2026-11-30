package dev.nativeclients.harbor.core.model

import kotlinx.coroutines.flow.StateFlow

interface TradeStore {
    val orders: StateFlow<OrdersSnapshot?>
    val trades: StateFlow<TradesSnapshot?>
    val pendingIntents: StateFlow<List<PendingOrderIntent>>
    val tradeError: StateFlow<String?>

    suspend fun previewOrder(
        instrumentId: String,
        side: OrderSide,
        limitPrice: String,
        quantity: Long,
    ): Result<OrderPreview>

    suspend fun submitOrder(preview: OrderPreview, clientOrderId: String): OrderSubmitOutcome
    suspend fun recoverPendingOrder(clientOrderId: String): PendingRecoveryOutcome
    suspend fun recoverAllPendingOrders()
    suspend fun cancelOrder(orderId: String): Result<Order>
    suspend fun refreshOrdersAndTrades()
}

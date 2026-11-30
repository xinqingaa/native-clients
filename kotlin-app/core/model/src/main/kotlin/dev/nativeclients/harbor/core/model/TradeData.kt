package dev.nativeclients.harbor.core.model

enum class OrderSide { BUY, SELL }

enum class OrderStatus { OPEN, PARTIALLY_FILLED, FILLED, CANCELED, EXPIRED }

data class OrderPreview(
    val previewId: String,
    val instrumentId: String,
    val side: OrderSide,
    val limitPrice: String,
    val quantity: Long,
    val notional: String,
    val estimatedFee: String,
    val estimatedTotal: String,
    val expiresAt: Long,
    val serverTime: Long,
    val timeInForce: String,
    val quote: Quote,
)

data class Order(
    val id: String,
    val clientOrderId: String,
    val instrumentId: String,
    val side: OrderSide,
    val limitPrice: String,
    val quantity: Long,
    val filledQuantity: Long,
    val averageFillPrice: String?,
    val fee: String,
    val status: OrderStatus,
    val createdAt: Long,
    val updatedAt: Long,
    val expiresAt: Long,
    val timeInForce: String,
    val marketCreatedAt: Long,
    val marketUpdatedAt: Long,
    val marketExpiresAt: Long,
)

data class OrdersSnapshot(val items: List<Order>, val version: Int)

data class TradeRecord(
    val id: String,
    val orderId: String,
    val instrumentId: String,
    val side: OrderSide,
    val quantity: Long,
    val price: String,
    val notional: String,
    val fee: String,
    val executedAt: Long,
    val marketExecutedAt: Long,
)

data class TradesSnapshot(val items: List<TradeRecord>, val version: Int)

sealed interface OrderSubmitOutcome {
    data class Submitted(val order: Order) : OrderSubmitOutcome
    data class Uncertain(val intent: PendingOrderIntent, val reason: String) : OrderSubmitOutcome
    data class Rejected(val code: String, val message: String) : OrderSubmitOutcome
    data object SessionEnded : OrderSubmitOutcome
}

sealed interface PendingRecoveryOutcome {
    data class Recovered(val order: Order) : PendingRecoveryOutcome
    data class Retried(val order: Order) : PendingRecoveryOutcome
    data class ExpiredUnaccepted(val message: String) : PendingRecoveryOutcome
    data class StillUncertain(val message: String) : PendingRecoveryOutcome
    data object SessionEnded : PendingRecoveryOutcome
}

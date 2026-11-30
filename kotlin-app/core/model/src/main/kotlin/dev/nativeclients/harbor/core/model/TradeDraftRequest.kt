package dev.nativeclients.harbor.core.model

data class TradeDraftRequest(
    val instrumentId: String,
    val side: OrderSide = OrderSide.BUY,
    val limitPrice: String? = null,
)

val OrderStatus.isActive: Boolean
    get() = this == OrderStatus.OPEN || this == OrderStatus.PARTIALLY_FILLED

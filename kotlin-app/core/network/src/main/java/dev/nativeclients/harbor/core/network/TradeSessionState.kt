package dev.nativeclients.harbor.core.network

import dev.nativeclients.harbor.core.model.Order
import dev.nativeclients.harbor.core.model.OrderStatus
import dev.nativeclients.harbor.core.model.OrdersSnapshot
import dev.nativeclients.harbor.core.model.PendingOrderIntent
import dev.nativeclients.harbor.core.model.TradesSnapshot
import kotlinx.coroutines.flow.MutableStateFlow

// Written under SessionManager's session lock, including the synchronous clear on account switch.
internal class TradeSessionState {
    val orders = MutableStateFlow<OrdersSnapshot?>(null)
    val trades = MutableStateFlow<TradesSnapshot?>(null)
    val pending = MutableStateFlow<List<PendingOrderIntent>>(emptyList())
    val error = MutableStateFlow<String?>(null)

    // Single-order responses carry no snapshot version. Keep newer responses until a full read catches up.
    val orderChanges = mutableMapOf<String, Order>()

    fun clear() {
        orders.value = null
        trades.value = null
        pending.value = emptyList()
        error.value = null
        orderChanges.clear()
    }

    fun acceptOrder(order: Order) {
        val current = orders.value
        val items = current?.items.orEmpty()
        val previous = items.firstOrNull { it.id == order.id }
        if (previous != null && !order.isNewerThan(previous)) return
        orderChanges[order.id] = order
        val updated = if (previous == null) {
            (listOf(order) + items).sortedByDescending(Order::createdAt)
        } else {
            items.map { if (it.id == order.id) order else it }
        }
        orders.value = OrdersSnapshot(updated, current?.version ?: 0)
    }

    fun acceptOrders(snapshot: OrdersSnapshot, changesBeforeRead: Map<String, Order>): Boolean {
        val previous = orders.value
        if (previous != null && snapshot.version < previous.version) return false

        val byId = snapshot.items.associateBy(Order::id)
        orderChanges.entries.removeAll { (id, change) ->
            val confirmed = byId[id]
            if (confirmed != null) !change.isNewerThan(confirmed)
            else changesBeforeRead[id] === change
        }
        val extra = orderChanges.values.filter { it.id !in byId }
        val merged = (extra + snapshot.items.map { orderChanges[it.id] ?: it })
            .sortedByDescending(Order::createdAt)
        val previousById = previous?.items.orEmpty().associateBy(Order::id)
        orders.value = snapshot.copy(items = merged)
        return merged.any { it.filledQuantity > (previousById[it.id]?.filledQuantity ?: 0L) }
    }

    private fun Order.isNewerThan(previous: Order): Boolean =
        when {
            filledQuantity != previous.filledQuantity -> filledQuantity > previous.filledQuantity
            status.isTerminal != previous.status.isTerminal -> status.isTerminal
            else -> updatedAt > previous.updatedAt
        }

    private val OrderStatus.isTerminal: Boolean
        get() = this == OrderStatus.FILLED || this == OrderStatus.CANCELED || this == OrderStatus.EXPIRED
}

package dev.nativeclients.harbor.core.network

import dev.nativeclients.harbor.core.model.Order
import dev.nativeclients.harbor.core.model.OrderPreview
import dev.nativeclients.harbor.core.model.OrderSide
import dev.nativeclients.harbor.core.model.OrderStatus
import dev.nativeclients.harbor.core.model.OrdersSnapshot
import dev.nativeclients.harbor.core.model.TradeRecord
import dev.nativeclients.harbor.core.model.TradesSnapshot
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

interface TradeDataSource {
    suspend fun previewOrder(
        accessToken: String,
        instrumentId: String,
        side: OrderSide,
        limitPrice: String,
        quantity: Long,
    ): OrderPreview

    suspend fun submitOrder(accessToken: String, previewId: String, clientOrderId: String): Order
    suspend fun loadOrders(accessToken: String): OrdersSnapshot
    suspend fun findOrderByClientId(accessToken: String, clientOrderId: String): Order
    suspend fun cancelOrder(accessToken: String, orderId: String): Order
    suspend fun loadTrades(accessToken: String): TradesSnapshot
}

class TradeApi(origin: HttpUrl, private val client: () -> OkHttpClient) : TradeDataSource {
    private val url = origin.newBuilder().addPathSegments("api/v1").build()

    override suspend fun previewOrder(
        accessToken: String,
        instrumentId: String,
        side: OrderSide,
        limitPrice: String,
        quantity: Long,
    ): OrderPreview {
        val body = JSONObject()
            .put("instrumentId", instrumentId)
            .put("side", side.name)
            .put("limitPrice", limitPrice)
            .put("quantity", quantity)
        return client().readData(request(accessToken, "orders", "previews").post(body.asBody()).build())
            .toOrderPreview()
    }

    override suspend fun submitOrder(accessToken: String, previewId: String, clientOrderId: String): Order {
        val body = JSONObject().put("previewId", previewId).put("clientOrderId", clientOrderId)
        return client().readData(request(accessToken, "orders").post(body.asBody()).build()).toOrder()
    }

    override suspend fun loadOrders(accessToken: String): OrdersSnapshot =
        client().readData(request(accessToken, "orders").build()).toOrdersSnapshot()

    override suspend fun findOrderByClientId(accessToken: String, clientOrderId: String): Order =
        client().readData(request(accessToken, "orders", "by-client-id", clientOrderId).build()).toOrder()

    override suspend fun cancelOrder(accessToken: String, orderId: String): Order =
        client().readData(request(accessToken, "orders", orderId, "cancel").post(JSONObject().asBody()).build())
            .toOrder()

    override suspend fun loadTrades(accessToken: String): TradesSnapshot =
        client().readData(request(accessToken, "trades").build()).let { data ->
            TradesSnapshot(data.objects("items").map(JSONObject::toTradeRecord), data.getInt("version"))
        }

    private fun request(token: String, vararg segments: String): Request.Builder {
        val path = url.newBuilder()
        segments.forEach { path.addPathSegment(it) }
        return Request.Builder().url(path.build()).bearer(token)
    }
}

internal fun JSONObject.toOrdersSnapshot() =
    OrdersSnapshot(objects("items").map(JSONObject::toOrder), getInt("version"))

private fun JSONObject.toOrderPreview() = OrderPreview(
    previewId = getString("previewId"),
    instrumentId = getString("instrumentId"),
    side = OrderSide.valueOf(getString("side")),
    limitPrice = getString("limitPrice"),
    quantity = getLong("quantity"),
    notional = getString("notional"),
    estimatedFee = getString("estimatedFee"),
    estimatedTotal = getString("estimatedTotal"),
    expiresAt = getLong("expiresAt"),
    serverTime = getLong("serverTime"),
    timeInForce = getString("timeInForce"),
    quote = getJSONObject("quote").toQuote(),
)

private fun JSONObject.toOrder() = Order(
    id = getString("id"),
    clientOrderId = getString("clientOrderId"),
    instrumentId = getString("instrumentId"),
    side = OrderSide.valueOf(getString("side")),
    limitPrice = getString("limitPrice"),
    quantity = getLong("quantity"),
    filledQuantity = getLong("filledQuantity"),
    averageFillPrice = if (isNull("averageFillPrice")) null else getString("averageFillPrice"),
    fee = getString("fee"),
    status = OrderStatus.valueOf(getString("status")),
    createdAt = getLong("createdAt"),
    updatedAt = getLong("updatedAt"),
    expiresAt = getLong("expiresAt"),
    timeInForce = getString("timeInForce"),
    marketCreatedAt = getLong("marketCreatedAt"),
    marketUpdatedAt = getLong("marketUpdatedAt"),
    marketExpiresAt = getLong("marketExpiresAt"),
)

private fun JSONObject.toTradeRecord() = TradeRecord(
    id = getString("id"),
    orderId = getString("orderId"),
    instrumentId = getString("instrumentId"),
    side = OrderSide.valueOf(getString("side")),
    quantity = getLong("quantity"),
    price = getString("price"),
    notional = getString("notional"),
    fee = getString("fee"),
    executedAt = getLong("executedAt"),
    marketExecutedAt = getLong("marketExecutedAt"),
)

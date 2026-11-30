package dev.nativeclients.harbor.feature.trade

import androidx.lifecycle.SavedStateHandle
import dev.nativeclients.harbor.core.model.OrderPreview
import dev.nativeclients.harbor.core.model.OrderSide
import dev.nativeclients.harbor.core.model.Quote

internal class TradeDeskSavedState(private val handle: SavedStateHandle) {
    var expired: Boolean
        get() = handle["confirmationExpired"] ?: false
        set(value) { handle["confirmationExpired"] = value }

    fun readDraft() = TradeDraft(
        instrumentId = handle["instrumentId"] ?: "",
        side = handle.get<String>("side")?.let(OrderSide::valueOf) ?: OrderSide.BUY,
        limitPrice = handle["limitPrice"] ?: "",
        quantity = handle["quantity"] ?: TRADE_LOT,
    )

    fun writeDraft(draft: TradeDraft) {
        handle["instrumentId"] = draft.instrumentId
        handle["side"] = draft.side.name
        handle["limitPrice"] = draft.limitPrice
        handle["quantity"] = draft.quantity
    }

    fun readConfirmation(): ActiveConfirmation? {
        val id = handle.get<String>("previewId") ?: return null
        return ActiveConfirmation(
            preview = OrderPreview(
                previewId = id,
                instrumentId = required("previewInstrumentId"),
                side = OrderSide.valueOf(required("previewSide")),
                limitPrice = required("previewLimitPrice"),
                quantity = required("previewQuantity"),
                notional = required("notional"),
                estimatedFee = required("estimatedFee"),
                estimatedTotal = required("estimatedTotal"),
                expiresAt = required("expiresAt"),
                serverTime = required("serverTime"),
                timeInForce = required("timeInForce"),
                quote = Quote(
                    instrumentId = required("quoteInstrumentId"),
                    price = required("quotePrice"),
                    change = required("quoteChange"),
                    changePercent = required("quoteChangePercent"),
                    asOf = required("quoteAsOf"),
                    open = required("quoteOpen"),
                    previousClose = required("quotePreviousClose"),
                    high = required("quoteHigh"),
                    low = required("quoteLow"),
                    volume = required("quoteVolume"),
                    turnover = required("quoteTurnover"),
                    bid = required("quoteBid"),
                    ask = required("quoteAsk"),
                ),
            ),
            clientOrderId = required("clientOrderId"),
            previewReceivedAtMs = required("previewReceivedAtMs"),
            userId = required("previewUserId"),
        )
    }

    private fun <T : Any> required(key: String): T = checkNotNull(handle[key]) { "Missing saved field: $key" }

    fun writeConfirmation(confirmation: ActiveConfirmation) {
        val preview = confirmation.preview
        val quote = preview.quote
        val fields = mapOf(
            "previewInstrumentId" to preview.instrumentId,
            "previewSide" to preview.side.name,
            "previewLimitPrice" to preview.limitPrice,
            "previewQuantity" to preview.quantity,
            "notional" to preview.notional,
            "estimatedFee" to preview.estimatedFee,
            "estimatedTotal" to preview.estimatedTotal,
            "expiresAt" to preview.expiresAt,
            "serverTime" to preview.serverTime,
            "timeInForce" to preview.timeInForce,
            "quoteInstrumentId" to quote.instrumentId,
            "quotePrice" to quote.price,
            "quoteChange" to quote.change,
            "quoteChangePercent" to quote.changePercent,
            "quoteAsOf" to quote.asOf,
            "quoteOpen" to quote.open,
            "quotePreviousClose" to quote.previousClose,
            "quoteHigh" to quote.high,
            "quoteLow" to quote.low,
            "quoteVolume" to quote.volume,
            "quoteTurnover" to quote.turnover,
            "quoteBid" to quote.bid,
            "quoteAsk" to quote.ask,
            "clientOrderId" to confirmation.clientOrderId,
            "previewReceivedAtMs" to confirmation.previewReceivedAtMs,
            "previewUserId" to confirmation.userId,
        )
        fields.forEach { (key, value) -> handle[key] = value }
        handle["previewFieldKeys"] = ArrayList(fields.keys)
        handle["previewId"] = preview.previewId
    }

    fun clearConfirmation() {
        handle.remove<String>("previewId")
        handle.remove<ArrayList<String>>("previewFieldKeys")?.forEach { handle.remove<Any>(it) }
    }
}

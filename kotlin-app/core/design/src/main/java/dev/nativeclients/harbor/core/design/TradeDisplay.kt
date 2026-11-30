package dev.nativeclients.harbor.core.design

import android.content.Context
import dev.nativeclients.harbor.core.model.ApiException
import dev.nativeclients.harbor.core.model.Order
import dev.nativeclients.harbor.core.model.OrderSide
import dev.nativeclients.harbor.core.model.OrderStatus
import dev.nativeclients.harbor.core.model.PendingRecoveryOutcome
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

fun OrderSide.labelRes(): Int = when (this) {
    OrderSide.BUY -> R.string.trade_buy
    OrderSide.SELL -> R.string.trade_sell
}

fun OrderStatus.labelRes(): Int = when (this) {
    OrderStatus.OPEN -> R.string.order_open
    OrderStatus.PARTIALLY_FILLED -> R.string.order_partial
    OrderStatus.FILLED -> R.string.order_filled
    OrderStatus.CANCELED -> R.string.order_canceled
    OrderStatus.EXPIRED -> R.string.order_expired
}

fun Context.recoveryMessage(outcome: PendingRecoveryOutcome): String = when (outcome) {
    is PendingRecoveryOutcome.Recovered -> getString(R.string.recovery_found)
    is PendingRecoveryOutcome.Retried -> getString(R.string.recovery_retried)
    is PendingRecoveryOutcome.ExpiredUnaccepted -> getString(R.string.recovery_expired)
    is PendingRecoveryOutcome.StillUncertain -> getString(R.string.recovery_uncertain, outcome.message)
    PendingRecoveryOutcome.SessionEnded -> getString(R.string.trade_session_ended)
}

fun Context.cancelMessage(result: Result<Order>): String = result.fold(
    onSuccess = { getString(it.status.labelRes()) },
    onFailure = { (it as? ApiException)?.message ?: getString(R.string.trade_cancel_failed) },
)

private val tradeClock = DateTimeFormatter.ofPattern("MM/dd HH:mm:ss", Locale.ROOT)
    .withZone(ZoneId.of("Asia/Hong_Kong"))

fun marketTradeTime(epochMillis: Long): String = tradeClock.format(Instant.ofEpochMilli(epochMillis))

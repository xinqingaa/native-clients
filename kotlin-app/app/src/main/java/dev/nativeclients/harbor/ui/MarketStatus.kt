package dev.nativeclients.harbor.ui

import android.content.Context
import androidx.core.view.isVisible
import dev.nativeclients.harbor.R
import dev.nativeclients.harbor.databinding.MarketStatusBinding
import dev.nativeclients.harbor.market.StreamStatus

internal fun MarketStatusBinding.render(status: StreamStatus, live: Boolean, hasQuote: Boolean) {
    val label = when {
        status == StreamStatus.UNCONFIGURED -> R.string.status_unconfigured
        live -> null
        status == StreamStatus.WAITING_FOR_NETWORK -> {
            if (hasQuote) R.string.status_no_network_cached else R.string.status_no_network
        }
        status == StreamStatus.RETRYING -> {
            if (hasQuote) R.string.status_retry_cached else R.string.status_retry_empty
        }
        status == StreamStatus.CONNECTED -> R.string.status_syncing
        hasQuote -> R.string.status_recovering
        else -> R.string.status_initial
    }
    root.isVisible = label != null
    if (label != null) {
        val text = root.context.getText(label)
        if (message.text != text) message.text = text
    }
    retry.isVisible = status == StreamStatus.RETRYING || status == StreamStatus.WAITING_FOR_NETWORK
}

internal fun Context.changeColor(direction: Int): Int = getColor(
    when {
        direction > 0 -> R.color.rise
        direction < 0 -> R.color.fall
        else -> R.color.ink_secondary
    },
)

internal fun signed(value: String): String = if (value.toBigDecimal().signum() > 0) "+$value" else value

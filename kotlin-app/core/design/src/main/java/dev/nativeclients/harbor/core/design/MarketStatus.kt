package dev.nativeclients.harbor.core.design

import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import android.widget.FrameLayout
import androidx.core.view.isVisible
import dev.nativeclients.harbor.core.design.databinding.MarketStatusBinding
import dev.nativeclients.harbor.core.model.PriceColorScheme
import dev.nativeclients.harbor.core.model.StreamStatus

class MarketStatusView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {
    private val binding = MarketStatusBinding.inflate(LayoutInflater.from(context), this, true)

    init {
        isVisible = false
    }

    fun setOnRetryClick(action: () -> Unit) {
        binding.retry.setOnClickListener { action() }
    }

    fun render(status: StreamStatus, live: Boolean, hasQuote: Boolean) = with(binding) {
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
        isVisible = label != null
        if (label != null) {
            val text = root.context.getText(label)
            if (message.text != text) message.text = text
        }
        retry.isVisible = status == StreamStatus.RETRYING || status == StreamStatus.WAITING_FOR_NETWORK
    }
}

fun Context.changeColor(direction: Int, scheme: PriceColorScheme = PriceColorScheme.CN_RED_UP): Int = getColor(
    when {
        direction == 0 -> R.color.ink_secondary
        (direction > 0) == (scheme == PriceColorScheme.CN_RED_UP) -> R.color.rise
        else -> R.color.fall
    },
)

fun Context.changeSoftColor(direction: Int, scheme: PriceColorScheme): Int = getColor(
    when {
        direction == 0 -> R.color.sunken
        (direction > 0) == (scheme == PriceColorScheme.CN_RED_UP) -> R.color.rise_soft
        else -> R.color.fall_soft
    },
)

fun Context.pillBackgroundColor(direction: Int, scheme: PriceColorScheme): Int =
    if (direction == 0) getColor(R.color.ink_muted) else changeColor(direction, scheme)

fun signed(value: String): String = if (value.toBigDecimal().signum() > 0) "+$value" else value

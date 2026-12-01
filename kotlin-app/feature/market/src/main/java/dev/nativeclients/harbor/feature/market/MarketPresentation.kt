package dev.nativeclients.harbor.feature.market

import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import dev.nativeclients.harbor.core.design.changeColor
import dev.nativeclients.harbor.core.design.signed
import dev.nativeclients.harbor.core.model.MarketSummary
import dev.nativeclients.harbor.core.model.PriceColorScheme
import dev.nativeclients.harbor.core.model.StreamStatus
import dev.nativeclients.harbor.feature.market.databinding.TileMarketIndexBinding
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt
import dev.nativeclients.harbor.core.design.R as DesignR

internal fun View.dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

internal class MarketCaption(private val text: TextView) {
    private val dot = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        val size = text.dp(6)
        setBounds(0, 0, size, size)
    }
    private var lastColor = 0

    fun show(label: CharSequence, color: Int) {
        if (lastColor != color) {
            dot.setColor(color)
            text.setCompoundDrawablesRelative(dot, null, null, null)
            lastColor = color
        }
        if (text.text != label) text.text = label
    }

    fun showMarket(status: StreamStatus, live: Boolean, hasQuote: Boolean, open: Boolean?) {
        val context = text.context
        val label = when {
            status == StreamStatus.UNCONFIGURED -> R.string.market_unavailable
            !live && hasQuote -> R.string.market_cached
            !live -> R.string.market_connecting
            open == false -> R.string.market_closed_caption
            open == true -> R.string.market_live
            else -> R.string.market_live_unknown
        }
        val color = when {
            !live -> DesignR.color.warn
            open == false -> DesignR.color.ink_muted
            else -> DesignR.color.fall
        }
        show(context.getText(label), context.getColor(color))
    }
}

internal val StreamStatus.canRetry: Boolean
    get() = this == StreamStatus.RETRYING || this == StreamStatus.WAITING_FOR_NETWORK

internal class IndexTiles(container: LinearLayout, private val mini: Boolean, onClick: (() -> Unit)? = null) {
    private val labels = listOf(R.string.hang_seng, R.string.china_enterprises, R.string.hang_seng_tech)
    private val numbers = NumberFormat.getNumberInstance(Locale.forLanguageTag("en-HK")).apply {
        minimumFractionDigits = 2
        maximumFractionDigits = 2
    }
    private val tiles = labels.mapIndexed { index, name ->
        TileMarketIndexBinding.inflate(LayoutInflater.from(container.context), container, true).apply {
            val gap = if (mini) 6 else 8
            root.updateLayoutParams<LinearLayout.LayoutParams> {
                // Both the index strip and the full cards size themselves to their text.
                height = LinearLayout.LayoutParams.WRAP_CONTENT
                if (index > 0) marginStart = root.dp(gap)
            }
            indexName.setText(name)
            if (mini) {
                root.setBackgroundResource(R.drawable.index_mini)
                indexEdge.isVisible = false
                indexText.setPadding(root.dp(8), root.dp(6), root.dp(8), root.dp(6))
                indexName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                indexValue.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                indexValue.updateLayoutParams<LinearLayout.LayoutParams> { topMargin = root.dp(2) }
                indexChange.updateLayoutParams<LinearLayout.LayoutParams> { topMargin = root.dp(1) }
            } else {
                root.elevation = root.dp(1).toFloat()
                indexValue.typeface = android.graphics.Typeface.create("sans-serif-black", android.graphics.Typeface.NORMAL)
            }
            if (onClick != null) {
                root.foreground = container.context.getDrawable(android.R.drawable.list_selector_background)
                root.isFocusable = true
                root.setOnClickListener { onClick() }
            }
        }
    }

    fun show(summary: MarketSummary?, scheme: PriceColorScheme) {
        tiles.forEachIndexed { index, tile ->
            val context = tile.root.context
            val data = summary?.indices?.firstOrNull { it.name == context.getString(labels[index]) }
            val value = data?.value?.toBigDecimalOrNull()
            val changePercent = data?.changePercent
            val percent = changePercent?.toBigDecimalOrNull()
            val color = context.changeColor(percent?.signum() ?: 0, scheme)
            val dash = context.getText(DesignR.string.dash)
            tile.indexValue.text = value?.let(numbers::format) ?: dash
            tile.indexValue.setTextColor(color)
            tile.indexChange.setTextColor(color)
            tile.indexChange.text = when {
                value == null || percent == null -> dash
                mini -> context.getString(R.string.percent, signed(changePercent))
                else -> {
                    // The summary carries a rounded percent. Reconstruct the approximate point change.
                    val denominator = BigDecimal(100) + percent
                    val delta = if (denominator.signum() == 0) dash else
                        signed((value * percent).divide(denominator, 1, RoundingMode.HALF_UP).toPlainString())
                    context.getString(R.string.index_change, delta, signed(changePercent))
                }
            }
            tile.indexEdge.setBackgroundColor(color)
        }
    }
}

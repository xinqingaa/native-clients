package dev.nativeclients.harbor.feature.market

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.util.TypedValue
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import dev.nativeclients.harbor.core.design.changeColor
import dev.nativeclients.harbor.core.model.Candle
import dev.nativeclients.harbor.core.model.CandleSeries
import dev.nativeclients.harbor.core.model.ChartPeriod
import dev.nativeclients.harbor.core.model.PriceColorScheme
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import dev.nativeclients.harbor.core.design.R as DesignR

class CandleChartView(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    var onReadingChanged: ((selected: Candle?, latest: Candle?, period: ChartPeriod?) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11f, resources.displayMetrics)
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var upColor = context.changeColor(1)
    private var downColor = context.changeColor(-1)
    private val accent = context.getColor(DesignR.color.accent)
    private val ink = context.getColor(DesignR.color.ink_secondary)
    private val grid = context.getColor(DesignR.color.chart_grid)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = this@CandleChartView.textSize }
    private val line = Path()
    private var series: CandleSeries? = null
    private var selectedTime: Long? = null
    private var axisHigh = 0f
    private var axisSpan = 1f
    private var volumeMax = 1L
    private var axisLabels = emptyList<String>()
    private var downX = 0f
    private var downY = 0f
    private var dragging = false
    private var plotRight = 0f
    private var priceTop = 0f
    private var priceBottom = 0f
    private var volumeTop = 0f
    private var graphBottom = 0f

    init {
        isFocusable = true
        isClickable = true
    }

    internal fun setPriceColorScheme(scheme: PriceColorScheme) {
        val nextUp = context.changeColor(1, scheme)
        if (upColor == nextUp) return
        upColor = nextUp
        downColor = context.changeColor(-1, scheme)
        postInvalidateOnAnimation()
    }

    fun submitSeries(next: CandleSeries?) {
        if (series == next) return
        if (series?.selection != next?.selection) selectedTime = null
        series = next

        val candles = next?.candles.orEmpty()
        if (candles.isNotEmpty()) {
            val minPrice = candles.minOf(Candle::low)
            val maxPrice = candles.maxOf(Candle::high)
            val padding = max((maxPrice - minPrice) * 0.07f, 0.01f)
            axisHigh = maxPrice + padding
            axisSpan = maxPrice - minPrice + 2 * padding
            axisLabels = List(4) { String.format(Locale.ROOT, "%.2f", axisHigh - axisSpan * it / 3) }
            volumeMax = max(candles.maxOf(Candle::volume), 1L)
        }
        if (candles.none { it.time == selectedTime }) selectedTime = null
        publishReading()
        postInvalidateOnAnimation()
    }

    fun clearReading() {
        if (selectedTime == null) return
        selectedTime = null
        publishReading()
        postInvalidateOnAnimation()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val axisWidth = max(48 * density, textSize * 4.5f)
        plotRight = max(w * 0.65f, w - axisWidth)
        priceTop = textSize
        graphBottom = h - 4 * density
        priceBottom = h * 0.72f
        volumeTop = priceBottom + 14 * density
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val current = series ?: return
        val candles = current.candles
        if (candles.isEmpty() || plotRight <= 0 || graphBottom <= volumeTop) return

        val step = plotRight / candles.size
        val halfBody = max(density * 0.5f, step * 0.31f)
        drawGrid(canvas)

        val isMinute = current.selection.period == ChartPeriod.MINUTE
        line.rewind()
        var selectedIndex = -1

        for (index in candles.indices) {
            val candle = candles[index]
            val x = (index + 0.5f) * step
            if (candle.time == selectedTime) selectedIndex = index
            paint.color = if (candle.close >= candle.open) upColor else downColor
            paint.strokeWidth = density

            if (isMinute) {
                if (index == 0) line.moveTo(x, priceY(candle.close)) else line.lineTo(x, priceY(candle.close))
            } else {
                canvas.drawLine(x, priceY(candle.high), x, priceY(candle.low), paint)
                val yOpen = priceY(candle.open)
                val yClose = priceY(candle.close)
                val bodyTop = min(yOpen, yClose)
                canvas.drawRect(x - halfBody, bodyTop, x + halfBody, max(yOpen, yClose).coerceAtLeast(bodyTop + density), paint)
            }

            paint.alpha = 118
            val barTop = graphBottom - (graphBottom - volumeTop) * (candle.volume.toFloat() / volumeMax)
            canvas.drawRect(x - halfBody, barTop, x + halfBody, graphBottom, paint)
            paint.alpha = 255
        }
        if (isMinute) {
            paint.color = accent
            paint.strokeWidth = 1.5f * density
            paint.style = Paint.Style.STROKE
            canvas.drawPath(line, paint)
            paint.style = Paint.Style.FILL
        }
        if (selectedIndex >= 0) {
            val candle = candles[selectedIndex]
            val x = (selectedIndex + 0.5f) * step
            val y = priceY(candle.close)
            paint.color = ink
            paint.strokeWidth = density
            canvas.drawLine(x, priceTop, x, graphBottom, paint)
            canvas.drawLine(0f, y, plotRight, y, paint)
            paint.color = accent
            canvas.drawCircle(x, y, 3 * density, paint)
        }
    }

    private fun drawGrid(canvas: Canvas) {
        paint.strokeWidth = density
        axisLabels.forEachIndexed { index, label ->
            val y = priceTop + (priceBottom - priceTop) * index / 3
            paint.color = grid
            canvas.drawLine(0f, y, plotRight, y, paint)
            paint.color = ink
            canvas.drawText(label, plotRight + 5 * density, y + textSize / 3, paint)
        }
    }

    private fun priceY(price: Float): Float =
        priceTop + (axisHigh - price) / axisSpan * (priceBottom - priceTop)

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (series?.candles.isNullOrEmpty()) return super.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                dragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = abs(event.x - downX)
                if (!dragging && dx > touchSlop && dx > abs(event.y - downY)) {
                    dragging = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                if (dragging) selectAt(event.x)
            }
            MotionEvent.ACTION_UP -> {
                selectAt(event.x)
                if (!dragging) performClick()
                parent?.requestDisallowInterceptTouchEvent(false)
                dragging = false
            }
            MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                dragging = false
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        if (selectedTime == null) series?.candles?.lastOrNull()?.let { selectTime(it.time) }
        return true
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val delta = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> -1
            KeyEvent.KEYCODE_DPAD_RIGHT -> 1
            else -> return super.onKeyDown(keyCode, event)
        }
        val candles = series?.candles.orEmpty()
        if (candles.isEmpty()) return super.onKeyDown(keyCode, event)
        val current = candles.indexOfFirst { it.time == selectedTime }.takeIf { it >= 0 } ?: candles.lastIndex
        selectTime(candles[(current + delta).coerceIn(0, candles.lastIndex)].time)
        return true
    }

    private fun selectAt(x: Float) {
        val candles = series?.candles.orEmpty()
        if (plotRight <= 0 || candles.isEmpty()) return
        val index = (x / plotRight * candles.size).toInt().coerceIn(0, candles.lastIndex)
        selectTime(candles[index].time)
    }

    private fun selectTime(time: Long) {
        if (selectedTime == time) return
        selectedTime = time
        publishReading()
        postInvalidateOnAnimation()
    }

    private fun publishReading() {
        val current = series
        val candles = current?.candles.orEmpty()
        onReadingChanged?.invoke(candles.firstOrNull { it.time == selectedTime }, candles.lastOrNull(), current?.selection?.period)
    }
}

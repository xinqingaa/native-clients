package dev.nativeclients.harbor.feature.market

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.util.TypedValue
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import dev.nativeclients.harbor.core.design.changeColor
import dev.nativeclients.harbor.core.model.Candle
import dev.nativeclients.harbor.core.model.CandleSeries
import dev.nativeclients.harbor.core.model.ChartIndicatorData
import dev.nativeclients.harbor.core.model.ChartOverlay
import dev.nativeclients.harbor.core.model.ChartPeriod
import dev.nativeclients.harbor.core.model.ChartSubIndicator
import dev.nativeclients.harbor.core.model.ChartViewport
import dev.nativeclients.harbor.core.model.PriceColorScheme
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import dev.nativeclients.harbor.core.design.R as DesignR

class CandleChartView(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    var onChartStateChanged: ((ChartReadingState) -> Unit)? = null

    var overlay = ChartOverlay.MA
        set(value) {
            if (field == value) return
            field = value
            refreshChart()
        }

    var subIndicator = ChartSubIndicator.VOL
        set(value) {
            if (field == value) return
            field = value
            refreshChart()
        }

    var previousClose: Float? = null
        set(value) {
            if (field == value) return
            field = value
            if (isMinute) refreshChart(publish = false)
        }

    private val density = resources.displayMetrics.density
    private val labelSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11f, resources.displayMetrics)
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var upColor = context.changeColor(1)
    private var downColor = context.changeColor(-1)
    private val accent = context.getColor(DesignR.color.accent)
    private val ink = context.getColor(DesignR.color.ink_secondary)
    private val gridPaint = Paint().apply {
        color = context.getColor(DesignR.color.chart_grid)
        strokeWidth = density
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ink
        textSize = labelSize
    }
    private val barPaint = Paint()
    private val markerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
    private val dashEffect = DashPathEffect(floatArrayOf(4f * density, 3f * density), 0f)
    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ink
        style = Paint.Style.STROKE
        strokeWidth = density
        pathEffect = dashEffect
    }

    private val pricePath = Path()
    private val vwapPath = Path()
    private val overlayPaths = Array(3) { Path() }
    private val subPaths = Array(3) { Path() }
    private val referencePath = Path()
    private val rsiGuides = Path()
    private val crosshairPath = Path()
    private val pricePaint = linePaint(accent, 1.5f)
    private val vwapPaint = linePaint(context.getColor(DesignR.color.chart_indicator_gold))
    private val indicatorPaints = arrayOf(
        linePaint(accent), vwapPaint, linePaint(context.getColor(DesignR.color.chart_indicator_violet)),
    )

    private val priceLabels = Array(4) { "" }
    private val priceLabelY = FloatArray(priceLabels.size)
    private val subTitles = arrayOf(
        context.getString(R.string.chart_vol), context.getString(R.string.chart_macd), context.getString(R.string.chart_rsi),
    )
    private val axisNumber = DecimalFormat("0.00", DecimalFormatSymbols.getInstance(Locale.ROOT))
    private val macdNumber = DecimalFormat("0.000", DecimalFormatSymbols.getInstance(Locale.ROOT))
    private val volumeNumber = DecimalFormat("0.#", DecimalFormatSymbols.getInstance(Locale.ROOT))
    private var subTitle = subTitles[0]
    private val subLabels = Array(2) { "" }
    private var labeledSubIndicator: ChartSubIndicator? = null
    private var priceMin = Float.NaN
    private var priceMax = Float.NaN
    private var subMin = Float.NaN
    private var subMax = Float.NaN

    private val viewport = ChartViewport()
    private var series: CandleSeries? = null
    private var data: ChartIndicatorData? = null
    private var candles = emptyList<Candle>()
    private var isMinute = false
    private var selectedTime: Long? = null
    private var selectedIndex = -1
    private var selectedSlot = -1

    private var plotRight = 0f
    private var labelX = 0f
    private var priceTop = 0f
    private var priceBottom = 0f
    private var separatorY = 0f
    private var subTop = 0f
    private var subBottom = 0f
    private var step = 0f
    private var halfBody = 0f
    private var priceScale = 0f
    private var subScale = 0f
    private var previousCloseY = Float.NaN
    private var subZeroY = 0f

    // 每个槽对应当前视口内的一根 K 线，Canvas 只读取已经计算好的几何值。
    private val highY = FloatArray(ChartViewport.MAX_COUNT)
    private val lowY = FloatArray(ChartViewport.MAX_COUNT)
    private val closeY = FloatArray(ChartViewport.MAX_COUNT)
    private val bodyTop = FloatArray(ChartViewport.MAX_COUNT)
    private val bodyBottom = FloatArray(ChartViewport.MAX_COUNT)
    private val subBarY = FloatArray(ChartViewport.MAX_COUNT)
    private val rising = BooleanArray(ChartViewport.MAX_COUNT)
    private val risingSubBar = BooleanArray(ChartViewport.MAX_COUNT)

    private var touch = Touch.IDLE
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private val hold = Runnable {
        if (touch == Touch.PENDING && isPlotPoint(downX, downY)) {
            claimTouch(Touch.CROSSHAIR)
            selectAt(downX)
        }
    }
    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
            claimTouch(Touch.PINCH)
            exitReading()
            return true
        }

        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val start = viewport.startIndex
            val count = viewport.visibleCount
            viewport.zoom(detector.scaleFactor, detector.focusX / plotRight, candles)
            if (start != viewport.startIndex || count != viewport.visibleCount) refreshChart()
            return true
        }
    }).apply {
        isQuickScaleEnabled = false
        isStylusScaleEnabled = false
    }

    init {
        isFocusable = true
        isClickable = true
    }

    internal fun setPriceColorScheme(scheme: PriceColorScheme) {
        val nextUp = context.changeColor(1, scheme)
        val nextDown = context.changeColor(-1, scheme)
        if (upColor == nextUp && downColor == nextDown) return
        upColor = nextUp
        downColor = nextDown
        postInvalidateOnAnimation()
    }

    internal fun submitSeries(next: CandleSeries?, indicators: ChartIndicatorData?) {
        if (series === next) return
        val selectionChanged = series?.selection != next?.selection
        if (selectionChanged) {
            finishTouch()
            clearSelection()
        }
        series = next
        data = indicators
        candles = next?.candles.orEmpty()
        isMinute = next?.selection?.period == ChartPeriod.MINUTE
        viewport.onSeriesUpdated(candles, selectionChanged)
        selectedIndex = selectedTime?.let { time -> candles.binarySearchBy(time) { it.time } } ?: -1
        refreshChart()
    }

    fun jumpToLatest() {
        finishTouch()
        clearSelection()
        viewport.jumpToLatest(candles)
        refreshChart()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val axisWidth = max(50f * density, labelSize * 5f)
        plotRight = max(w * 0.6f, w - axisWidth)
        labelX = plotRight + 4f * density
        priceTop = labelSize
        priceBottom = h * 0.70f
        separatorY = h * 0.74f
        subTop = separatorY + labelSize + 5f * density
        subBottom = h - 5f * density
        refreshChart(publish = false)
    }

    private fun refreshChart(publish: Boolean = true) {
        if (selectedIndex !in viewport.startIndex until viewport.endIndexExclusive) clearSelection()
        selectedSlot = if (selectedIndex < 0) -1 else selectedIndex - viewport.startIndex
        val indicators = data
        if (indicators != null && viewport.visibleCount > 0 && plotRight > 0f && subBottom > subTop && priceBottom > priceTop) {
            prepareDrawing(indicators)
            prepareCrosshair()
        } else {
            step = 0f
        }
        if (publish) publishReading()
        postInvalidateOnAnimation()
    }

    private fun prepareDrawing(indicators: ChartIndicatorData) {
        val overlay1 = if (isMinute) indicators.vwap else when (overlay) {
            ChartOverlay.MA -> indicators.ma5
            ChartOverlay.BOLL -> indicators.bollUpper
            ChartOverlay.NONE -> null
        }
        val overlay2 = if (isMinute) null else when (overlay) {
            ChartOverlay.MA -> indicators.ma10
            ChartOverlay.BOLL -> indicators.bollMid
            ChartOverlay.NONE -> null
        }
        val overlay3 = if (isMinute) null else when (overlay) {
            ChartOverlay.MA -> indicators.ma20
            ChartOverlay.BOLL -> indicators.bollLower
            ChartOverlay.NONE -> null
        }

        val start = viewport.startIndex
        val end = viewport.endIndexExclusive
        val reference = if (isMinute) previousClose?.takeIf { it.isFinite() } else null
        var low = reference ?: Float.POSITIVE_INFINITY
        var high = reference ?: Float.NEGATIVE_INFINITY
        var subPeak = 0f
        for (index in start until end) {
            val candle = candles[index]
            low = min(low, if (isMinute) candle.close else candle.low)
            high = max(high, if (isMinute) candle.close else candle.high)
            for (line in 0..2) {
                val value = when (line) {
                    0 -> overlay1?.get(index)
                    1 -> overlay2?.get(index)
                    else -> overlay3?.get(index)
                } ?: Float.NaN
                if (value.isFinite()) {
                    low = min(low, value)
                    high = max(high, value)
                }
            }
            when (subIndicator) {
                ChartSubIndicator.VOL -> subPeak = max(subPeak, candle.volume.toFloat())
                ChartSubIndicator.MACD -> {
                    subPeak = maxMagnitude(subPeak, indicators.macdDif[index])
                    subPeak = maxMagnitude(subPeak, indicators.macdDea[index])
                    subPeak = maxMagnitude(subPeak, indicators.macdHist[index])
                }
                ChartSubIndicator.RSI -> Unit
            }
        }

        prepareAxes(low, high, subPeak)
        previousCloseY = if (reference == null) Float.NaN else priceY(reference)
        referencePath.rewind()
        if (reference != null) appendHorizontal(referencePath, previousCloseY)
        prepareBars(indicators)

        if (isMinute) {
            fillPath(vwapPath, overlay1, inPricePlot = true)
        } else {
            fillPath(overlayPaths[0], overlay1, inPricePlot = true)
            fillPath(overlayPaths[1], overlay2, inPricePlot = true)
            fillPath(overlayPaths[2], overlay3, inPricePlot = true)
        }
        when (subIndicator) {
            ChartSubIndicator.VOL -> Unit
            ChartSubIndicator.MACD -> {
                fillPath(subPaths[0], indicators.macdDif, inPricePlot = false)
                fillPath(subPaths[1], indicators.macdDea, inPricePlot = false)
            }
            ChartSubIndicator.RSI -> {
                rsiGuides.rewind()
                appendHorizontal(rsiGuides, subY(30f))
                appendHorizontal(rsiGuides, subY(70f))
                fillPath(subPaths[0], indicators.rsi6, inPricePlot = false)
                fillPath(subPaths[1], indicators.rsi12, inPricePlot = false)
                fillPath(subPaths[2], indicators.rsi24, inPricePlot = false)
            }
        }
    }

    private fun prepareAxes(low: Float, high: Float, subPeak: Float) {
        val padding = max((high - low) * 0.06f, 0.01f)
        val nextPriceMin = low - padding
        val nextPriceMax = high + padding
        if (priceMin != nextPriceMin || priceMax != nextPriceMax) {
            priceMin = nextPriceMin
            priceMax = nextPriceMax
            for (line in priceLabels.indices) {
                val fraction = line.toFloat() / priceLabels.lastIndex
                priceLabels[line] = axisNumber.format((priceMax - (priceMax - priceMin) * fraction).toDouble())
            }
        }
        for (line in priceLabelY.indices) {
            priceLabelY[line] = priceTop + (priceBottom - priceTop) * line / priceLabelY.lastIndex
        }
        priceScale = (priceBottom - priceTop) / (priceMax - priceMin)

        val nextSubMax = when (subIndicator) {
            ChartSubIndicator.VOL -> max(subPeak, 1f)
            ChartSubIndicator.MACD -> if (subPeak > 0f) subPeak else 0.01f
            ChartSubIndicator.RSI -> 100f
        }
        val nextSubMin = if (subIndicator == ChartSubIndicator.MACD) -nextSubMax else 0f
        if (subMin != nextSubMin || subMax != nextSubMax || labeledSubIndicator != subIndicator) {
            subMin = nextSubMin
            subMax = nextSubMax
            labeledSubIndicator = subIndicator
            subTitle = subTitles[subIndicator.ordinal]
            subLabels[0] = formatSubAxis(subMax)
            subLabels[1] = formatSubAxis(subMin)
        }
        subScale = (subBottom - subTop) / (subMax - subMin)
        subZeroY = subY(0f)
    }

    private fun prepareBars(indicators: ChartIndicatorData) {
        step = plotRight / viewport.visibleCount
        halfBody = step * 0.32f
        pricePath.rewind()
        val start = viewport.startIndex
        for (index in start until viewport.endIndexExclusive) {
            val slot = index - start
            val candle = candles[index]
            val close = priceY(candle.close)
            closeY[slot] = close
            rising[slot] = candle.close >= candle.open
            if (isMinute) {
                if (slot == 0) pricePath.moveTo(slotX(slot), close) else pricePath.lineTo(slotX(slot), close)
            } else {
                val open = priceY(candle.open)
                highY[slot] = priceY(candle.high)
                lowY[slot] = priceY(candle.low)
                bodyTop[slot] = min(open, close)
                bodyBottom[slot] = max(max(open, close), bodyTop[slot] + density)
            }

            when (subIndicator) {
                ChartSubIndicator.VOL -> {
                    subBarY[slot] = subY(candle.volume.toFloat())
                    risingSubBar[slot] = rising[slot]
                }
                ChartSubIndicator.MACD -> {
                    val hist = indicators.macdHist[index]
                    subBarY[slot] = if (hist.isFinite()) subY(hist) else Float.NaN
                    risingSubBar[slot] = hist >= 0f
                }
                ChartSubIndicator.RSI -> Unit
            }
        }
    }

    private fun fillPath(path: Path, values: FloatArray?, inPricePlot: Boolean) {
        path.rewind()
        if (values == null) return
        val start = viewport.startIndex
        var connected = false
        for (index in start until viewport.endIndexExclusive) {
            val value = values[index]
            if (value.isFinite()) {
                val x = slotX(index - start)
                val y = if (inPricePlot) priceY(value) else subY(value)
                if (connected) path.lineTo(x, y) else path.moveTo(x, y)
                connected = true
            } else {
                connected = false
            }
        }
    }

    private fun appendHorizontal(path: Path, y: Float) {
        path.moveTo(0f, y)
        path.lineTo(plotRight, y)
    }

    private fun prepareCrosshair() {
        if (selectedSlot < 0) return
        val x = slotX(selectedSlot)
        crosshairPath.rewind()
        crosshairPath.moveTo(x, priceTop)
        crosshairPath.lineTo(x, subBottom)
        appendHorizontal(crosshairPath, closeY[selectedSlot])
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (step <= 0f) return
        drawAxes(canvas)
        if (!previousCloseY.isNaN()) canvas.drawPath(referencePath, guidePaint)
        if (isMinute) {
            canvas.drawPath(pricePath, pricePaint)
            canvas.drawPath(vwapPath, vwapPaint)
            if (viewport.visibleCount == 1) canvas.drawCircle(slotX(0), closeY[0], 2f * density, markerPaint)
        } else {
            drawCandles(canvas)
            if (overlay != ChartOverlay.NONE) {
                canvas.drawPath(overlayPaths[0], indicatorPaints[0])
                canvas.drawPath(overlayPaths[1], indicatorPaints[1])
                canvas.drawPath(overlayPaths[2], indicatorPaints[2])
            }
        }
        drawSubIndicator(canvas)
        if (selectedSlot >= 0) {
            canvas.drawPath(crosshairPath, guidePaint)
            canvas.drawCircle(slotX(selectedSlot), closeY[selectedSlot], 3f * density, markerPaint)
        }
    }

    private fun drawAxes(canvas: Canvas) {
        val labelOffset = labelSize * 0.32f
        for (index in priceLabels.indices) {
            val y = priceLabelY[index]
            canvas.drawLine(0f, y, plotRight, y, gridPaint)
            canvas.drawText(priceLabels[index], labelX, y + labelOffset, labelPaint)
        }
        canvas.drawLine(0f, separatorY, plotRight, separatorY, gridPaint)
        canvas.drawText(subTitle, 0f, separatorY + labelSize + density, labelPaint)
        canvas.drawText(subLabels[0], labelX, subTop + labelOffset, labelPaint)
        canvas.drawText(subLabels[1], labelX, subBottom, labelPaint)
    }

    private fun drawCandles(canvas: Canvas) {
        barPaint.strokeWidth = density
        for (slot in 0 until viewport.visibleCount) {
            val x = slotX(slot)
            barPaint.color = if (rising[slot]) upColor else downColor
            canvas.drawLine(x, highY[slot], x, lowY[slot], barPaint)
            canvas.drawRect(x - halfBody, bodyTop[slot], x + halfBody, bodyBottom[slot], barPaint)
        }
    }

    private fun drawSubIndicator(canvas: Canvas) {
        if (subIndicator == ChartSubIndicator.RSI) {
            canvas.drawPath(rsiGuides, guidePaint)
            canvas.drawPath(subPaths[2], indicatorPaints[2])
        } else {
            canvas.drawLine(0f, subZeroY, plotRight, subZeroY, gridPaint)
            for (slot in 0 until viewport.visibleCount) {
                val y = subBarY[slot]
                if (y.isNaN()) continue
                val x = slotX(slot)
                barPaint.color = if (risingSubBar[slot]) upColor else downColor
                barPaint.alpha = 165
                canvas.drawRect(x - halfBody, min(y, subZeroY), x + halfBody, max(y, subZeroY), barPaint)
            }
        }
        if (subIndicator != ChartSubIndicator.VOL) {
            canvas.drawPath(subPaths[0], indicatorPaints[0])
            canvas.drawPath(subPaths[1], indicatorPaints[1])
        }
    }

    private fun slotX(slot: Int): Float = (slot + 0.5f) * step
    private fun priceY(value: Float): Float = priceTop + (priceMax - value) * priceScale
    private fun subY(value: Float): Float = subTop + (subMax - value) * subScale

    private fun linePaint(lineColor: Int, width: Float = 1.1f) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = lineColor
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeWidth = density * width
    }

    private fun maxMagnitude(peak: Float, value: Float): Float =
        if (value.isFinite()) max(peak, abs(value)) else peak

    private fun formatSubAxis(value: Float): String = when (subIndicator) {
        ChartSubIndicator.VOL -> when {
            value >= 100_000_000f -> context.getString(R.string.units_hundred_million, volumeNumber.format(value / 100_000_000.0))
            value >= 10_000f -> context.getString(R.string.units_ten_thousand, volumeNumber.format(value / 10_000.0))
            else -> volumeNumber.format(value.toDouble())
        }
        ChartSubIndicator.MACD -> macdNumber.format(value.toDouble())
        ChartSubIndicator.RSI -> value.toInt().toString()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (step <= 0f) return super.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
            removeCallbacks(hold)
            if (touch == Touch.PAN) viewport.finishPan()
            touch = Touch.PINCH
        }
        scaleDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                lastX = downX
                touch = Touch.PENDING
                postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> moveTouch(event.x, event.y)
            MotionEvent.ACTION_UP -> {
                if (touch == Touch.PENDING) {
                    if (isPlotPoint(event.x, event.y)) selectAt(event.x) else exitReading()
                    performClick()
                }
                finishTouch()
            }
            MotionEvent.ACTION_CANCEL -> finishTouch()
        }
        return true
    }

    private fun isPlotPoint(x: Float, y: Float): Boolean =
        x >= 0f && x < plotRight && (y in priceTop..priceBottom || y in subTop..subBottom)

    private fun moveTouch(x: Float, y: Float) {
        if (touch == Touch.PENDING) {
            val dx = abs(x - downX)
            val dy = abs(y - downY)
            if (dx > touchSlop && dx > dy) {
                claimTouch(if (selectedIndex >= 0) Touch.CROSSHAIR else Touch.PAN)
                lastX = downX + if (x > downX) touchSlop.toFloat() else -touchSlop.toFloat()
            } else if (dy > touchSlop) {
                removeCallbacks(hold)
                touch = Touch.SCROLL
            }
        }
        when (touch) {
            Touch.PAN -> {
                val start = viewport.startIndex
                val pinned = viewport.pinnedToLatest
                viewport.panByCandles((lastX - x) / step, candles)
                lastX = x
                if (start != viewport.startIndex || pinned != viewport.pinnedToLatest) refreshChart()
            }
            Touch.CROSSHAIR -> selectAt(x)
            else -> Unit
        }
    }

    private fun claimTouch(value: Touch) {
        removeCallbacks(hold)
        touch = value
        parent?.requestDisallowInterceptTouchEvent(true)
    }

    private fun finishTouch() {
        removeCallbacks(hold)
        if (touch == Touch.PAN) viewport.finishPan()
        if (touch != Touch.IDLE) parent?.requestDisallowInterceptTouchEvent(false)
        touch = Touch.IDLE
    }

    override fun onDetachedFromWindow() {
        finishTouch()
        super.onDetachedFromWindow()
    }

    override fun performClick(): Boolean {
        super.performClick()
        // 触摸点击已处理坐标，键盘和无障碍点击用可见末根作为焦点。
        if (touch != Touch.PENDING) {
            if (selectedIndex >= 0) exitReading() else selectIndex(viewport.endIndexExclusive - 1)
        }
        return true
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val delta = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> -1
            KeyEvent.KEYCODE_DPAD_RIGHT -> 1
            else -> return super.onKeyDown(keyCode, event)
        }
        if (candles.isEmpty()) return super.onKeyDown(keyCode, event)
        val current = if (selectedIndex >= 0) selectedIndex else viewport.endIndexExclusive - 1
        val next = (current + delta).coerceIn(0, candles.lastIndex)
        val moved = next < viewport.startIndex || next >= viewport.endIndexExclusive
        if (moved) viewport.panByCandles(delta.toFloat(), candles)
        selectIndex(next, rebuildViewport = moved)
        return true
    }

    private fun selectAt(x: Float) {
        if (step <= 0f) return
        val slot = (x / step).toInt().coerceIn(0, viewport.visibleCount - 1)
        selectIndex(viewport.startIndex + slot)
    }

    private fun selectIndex(index: Int, rebuildViewport: Boolean = false) {
        if (index == selectedIndex || index !in viewport.startIndex until viewport.endIndexExclusive) return
        selectedIndex = index
        selectedSlot = index - viewport.startIndex
        selectedTime = candles[index].time
        if (rebuildViewport) {
            refreshChart()
        } else {
            if (step > 0f) prepareCrosshair()
            publishReading()
            postInvalidateOnAnimation()
        }
    }

    private fun clearSelection() {
        selectedTime = null
        selectedIndex = -1
        selectedSlot = -1
    }

    private fun exitReading() {
        if (selectedIndex < 0) return
        clearSelection()
        publishReading()
        postInvalidateOnAnimation()
    }

    private fun publishReading() {
        val listener = onChartStateChanged ?: return
        val focused = if (selectedIndex >= 0) selectedIndex else candles.lastIndex
        listener(
            ChartReadingState(
                selectedIndex = selectedIndex.takeIf { it >= 0 },
                selectedCandle = candles.getOrNull(selectedIndex),
                latestCandle = candles.lastOrNull(),
                period = series?.selection?.period,
                visibleStartTime = candles.getOrNull(viewport.startIndex)?.time,
                visibleEndTime = candles.getOrNull(viewport.endIndexExclusive - 1)?.time,
                pinnedToLatest = viewport.pinnedToLatest,
                indicators = data?.takeIf { focused >= 0 }?.snapshotAt(focused),
            ),
        )
    }

    private enum class Touch { IDLE, PENDING, PAN, CROSSHAIR, PINCH, SCROLL }
}

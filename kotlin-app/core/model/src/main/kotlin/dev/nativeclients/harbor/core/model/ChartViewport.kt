package dev.nativeclients.harbor.core.model

import kotlin.math.roundToInt

/** 操作以时间升序的序列为准，历史视口记录首根 K 线的时间。 */
class ChartViewport {
    var visibleCount: Int = DEFAULT_COUNT
        private set
    var startIndex: Int = 0
        private set
    var endIndexExclusive: Int = 0
        private set
    var pinnedToLatest: Boolean = true
        private set

    private var anchorFirstTime: Long? = null
    private var requestedCount = DEFAULT_COUNT
    private var zoomCount = DEFAULT_COUNT.toDouble()
    private var panRemainder = 0f

    fun onSeriesUpdated(candles: List<Candle>, selectionChanged: Boolean) {
        if (selectionChanged) {
            requestedCount = DEFAULT_COUNT
            zoomCount = requestedCount.toDouble()
            jumpToLatest(candles)
            return
        }
        val lastStart = updateCount(candles.size)
        val anchor = anchorFirstTime
        val start = if (pinnedToLatest || anchor == null) lastStart else candles.firstIndexAtOrAfter(anchor)
        setRange(start.coerceIn(0, lastStart))
        if (!pinnedToLatest && candles.isNotEmpty()) anchorFirstTime = candles[startIndex].time
    }

    /** 正值向最新时间移动，负值向历史移动。 */
    fun panByCandles(deltaCandles: Float, candles: List<Candle>) {
        if (!deltaCandles.isFinite() || visibleCount == 0) return
        val lastStart = candles.size - visibleCount
        val movement = panRemainder + deltaCandles
        val whole = movement.coerceIn(-startIndex.toFloat(), (lastStart - startIndex).toFloat()).toInt()
        panRemainder = if (movement <= -startIndex || movement >= lastStart - startIndex) 0f else movement - whole
        if (whole != 0 || (!pinnedToLatest && startIndex == lastStart && deltaCandles > 0f)) {
            moveTo(startIndex + whole, lastStart, candles)
        }
    }

    fun finishPan() {
        panRemainder = 0f
    }

    fun zoom(scaleFactor: Float, focusFraction: Float, candles: List<Candle>) {
        if (!scaleFactor.isFinite() || scaleFactor <= 0f || !focusFraction.isFinite() || candles.size <= MIN_COUNT) return
        val maxCount = candles.size.coerceAtMost(MAX_COUNT)
        zoomCount = (zoomCount.coerceAtMost(maxCount.toDouble()) / scaleFactor).coerceIn(MIN_COUNT.toDouble(), maxCount.toDouble())
        val nextCount = zoomCount.roundToInt()
        if (nextCount == visibleCount) return

        val focus = focusFraction.coerceIn(0f, 1f)
        val focusIndex = startIndex + (focus * visibleCount).toInt().coerceAtMost(visibleCount - 1)
        val focusOffset = (focus * nextCount).toInt().coerceAtMost(nextCount - 1)
        requestedCount = nextCount
        val lastStart = updateCount(candles.size)
        panRemainder = 0f
        moveTo((focusIndex - focusOffset).coerceIn(0, lastStart), lastStart, candles)
    }

    fun jumpToLatest(candles: List<Candle>) {
        val lastStart = updateCount(candles.size)
        panRemainder = 0f
        zoomCount = requestedCount.toDouble()
        moveTo(lastStart, lastStart, candles)
    }

    private fun updateCount(size: Int): Int {
        visibleCount = requestedCount.coerceAtMost(size)
        return size - visibleCount
    }

    private fun setRange(start: Int) {
        startIndex = start
        endIndexExclusive = start + visibleCount
    }

    private fun moveTo(start: Int, lastStart: Int, candles: List<Candle>) {
        setRange(start)
        pinnedToLatest = start == lastStart
        anchorFirstTime = if (pinnedToLatest) null else candles[start].time
    }

    private fun List<Candle>.firstIndexAtOrAfter(time: Long): Int {
        val index = binarySearchBy(time) { it.time }
        return if (index >= 0) index else -index - 1
    }

    companion object {
        const val MIN_COUNT = 16
        const val MAX_COUNT = 120
        private const val DEFAULT_COUNT = 40
    }
}

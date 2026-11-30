package dev.nativeclients.harbor.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChartViewportTest {
    @Test
    fun liveAppendsAndCloseUpdatesKeepTheHistoricalWindowAnchored() {
        val viewport = ChartViewport()
        val candles = candles(100).toMutableList()
        viewport.onSeriesUpdated(candles, selectionChanged = true)
        assertTrue(viewport.pinnedToLatest)
        assertEquals(40, viewport.visibleCount)
        assertEquals(60L, candles[viewport.startIndex].time)
        assertEquals(candles.size, viewport.endIndexExclusive)

        repeat(5) { viewport.panByCandles(-0.25f, candles) }
        assertEquals(59L, candles[viewport.startIndex].time)
        viewport.panByCandles(-24f, candles)
        assertFalse(viewport.pinnedToLatest)
        val firstVisibleTime = candles[viewport.startIndex].time
        val lastVisibleTime = candles[viewport.endIndexExclusive - 1].time
        repeat(200) {
            candles.add(candle(candles.size.toLong()))
            viewport.onSeriesUpdated(candles, selectionChanged = false)
            candles[candles.lastIndex] = candles.last().copy(close = 11f)
            viewport.onSeriesUpdated(candles, selectionChanged = false)
            assertFalse(viewport.pinnedToLatest)
            assertEquals(firstVisibleTime, candles[viewport.startIndex].time)
            assertEquals(lastVisibleTime, candles[viewport.endIndexExclusive - 1].time)
        }
    }

    @Test
    fun rollingSnapshotsPreserveTimeEvenWhenItsIndexChanges() {
        val viewport = ChartViewport()
        val initial = candles(100)
        viewport.onSeriesUpdated(initial, selectionChanged = true)
        viewport.panByCandles(-20f, initial)

        val rolled = candles(110).drop(10)
        viewport.onSeriesUpdated(rolled, selectionChanged = false)
        assertEquals(30, viewport.startIndex)
        assertEquals(40L, rolled[viewport.startIndex].time)
        assertFalse(viewport.pinnedToLatest)

        val trimmed = candles(150).drop(50)
        viewport.onSeriesUpdated(trimmed, selectionChanged = false)
        assertEquals(0, viewport.startIndex)
        assertEquals(50L, trimmed[viewport.startIndex].time)
        assertFalse(viewport.pinnedToLatest)
    }

    @Test
    fun reachingTheRightEdgeResumesFollowingLiveBars() {
        val viewport = ChartViewport()
        val candles = candles(100).toMutableList()
        viewport.onSeriesUpdated(candles, selectionChanged = false)
        viewport.panByCandles(-12f, candles)
        assertFalse(viewport.pinnedToLatest)

        viewport.panByCandles(12f, candles)
        assertTrue(viewport.pinnedToLatest)
        repeat(15) {
            candles.add(candle(candles.size.toLong()))
            viewport.onSeriesUpdated(candles, selectionChanged = false)
            assertEquals(candles.size, viewport.endIndexExclusive)
            assertEquals(candles.size - 40, viewport.startIndex)
        }
    }

    @Test
    fun zoomKeepsTheFocusedBarAndRespectsBothLimits() {
        val viewport = ChartViewport()
        val candles = candles(400)
        val focusFraction = 0.35f
        viewport.onSeriesUpdated(candles, selectionChanged = true)
        viewport.panByCandles(-150f, candles)
        fun focusTime(): Long = candles[viewport.startIndex + (viewport.visibleCount * focusFraction).toInt()].time
        val initialFocusTime = focusTime()

        viewport.zoom(2f, focusFraction, candles)
        assertEquals(20, viewport.visibleCount)
        assertEquals(initialFocusTime, focusTime())
        viewport.zoom(100f, focusFraction, candles)
        assertEquals(16, viewport.visibleCount)
        assertEquals(initialFocusTime, focusTime())
        viewport.zoom(0.01f, focusFraction, candles)
        assertEquals(120, viewport.visibleCount)
        assertEquals(initialFocusTime, focusTime())

        viewport.jumpToLatest(candles)
        assertTrue(viewport.pinnedToLatest)
        assertEquals(candles.size, viewport.endIndexExclusive)
        assertEquals(120, viewport.visibleCount)
    }

    @Test
    fun changingSelectionRestoresTheDefaultWindowAndAdaptsToShortSeries() {
        val viewport = ChartViewport()
        val candles = candles(100)
        viewport.onSeriesUpdated(candles, selectionChanged = true)
        viewport.panByCandles(-20f, candles)
        viewport.zoom(2f, 0.5f, candles)

        val short = candles.take(8)
        viewport.onSeriesUpdated(short, selectionChanged = true)
        viewport.zoom(2f, 0.5f, short)
        assertTrue(viewport.pinnedToLatest)
        assertEquals(8, viewport.visibleCount)
        assertEquals(0, viewport.startIndex)
        assertEquals(8, viewport.endIndexExclusive)
        viewport.onSeriesUpdated(candles, selectionChanged = false)
        assertEquals(40, viewport.visibleCount)
        assertEquals(candles.size, viewport.endIndexExclusive)
    }

    private fun candles(count: Int) = List(count) { candle(it.toLong()) }

    private fun candle(time: Long) = Candle(time, 10f, 11f, 9f, 10f, 1)
}

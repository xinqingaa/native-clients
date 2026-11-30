package dev.nativeclients.harbor.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChartIndicatorsTest {
    @Test
    fun movingAveragesAndBollingerBandsUseCompleteWindows() {
        val closes = FloatArray(25) { 10f }.apply { this[19] = 30f }
        val data = ChartIndicators.compute(candles(closes))

        assertWarmup(data.ma5, 4, 10f)
        assertWarmup(data.ma10, 9, 10f)
        assertWarmup(data.ma20, 19, 11f)
        assertEquals(14f, data.ma5[19], TOLERANCE)
        assertEquals(12f, data.ma10[19], TOLERANCE)
        assertEquals(10f, data.ma5[24], TOLERANCE)
        assertEquals(11f, data.ma20[24], TOLERANCE)

        // 19 个 10 与一个 30 的均值是 11，总体方差是 19。
        assertWarmup(data.bollMid, 19, 11f)
        assertWarmup(data.bollUpper, 19, 19.717798f)
        assertWarmup(data.bollLower, 19, 2.282202f)
        val flat = ChartIndicators.compute(candles(FloatArray(20) { 10f }))
        assertEquals(10f, flat.bollUpper[19], TOLERANCE)
        assertEquals(10f, flat.bollLower[19], TOLERANCE)
    }

    @Test
    fun macdSeedsFromFullWindowsAndReactsToStep() {
        val rising = ChartIndicators.compute(candles(FloatArray(40) { it + 1f }))
        // 等差数列的两条 EMA 分别滞后 5.5 与 12.5，DIF 恒为 7。
        assertWarmup(rising.macdDif, 25, 7f)
        assertWarmup(rising.macdDea, 33, 7f)
        assertWarmup(rising.macdHist, 33, 0f)

        val step = ChartIndicators.compute(candles(FloatArray(42) { if (it < 40) 10f else 20f }))
        assertEquals(0f, step.macdDif[39], TOLERANCE)
        assertEquals(0f, step.macdDea[39], TOLERANCE)
        val firstDif = 10f * (2f / 13f - 2f / 27f)
        val secondDif = 10f * ((25f / 27f) * (25f / 27f) - (11f / 13f) * (11f / 13f))
        val firstSignal = firstDif / 5f
        val secondSignal = (firstSignal * 4f + secondDif) / 5f
        assertEquals(firstDif, step.macdDif[40], TOLERANCE)
        assertEquals(firstSignal, step.macdDea[40], TOLERANCE)
        assertEquals((firstDif - firstSignal) * 2f, step.macdHist[40], TOLERANCE)
        assertEquals(secondDif, step.macdDif[41], TOLERANCE)
        assertEquals(secondSignal, step.macdDea[41], TOLERANCE)
        assertEquals((secondDif - secondSignal) * 2f, step.macdHist[41], TOLERANCE)
    }

    @Test
    fun rsiSeedsWithPriceChangesThenUsesWilderSmoothing() {
        val data = ChartIndicators.compute(candles(FloatArray(27) { it + 10f }.apply {
            this[25] = 30f
            this[26] = 32f
        }))
        assertWarmup(data.rsi6, 6, 100f)
        assertWarmup(data.rsi12, 12, 100f)
        assertWarmup(data.rsi24, 24, 100f)
        assertEquals(500f / 9f, data.rsi6[25], TOLERANCE)
        assertEquals(1100f / 15f, data.rsi12[25], TOLERANCE)
        assertEquals(2300f / 27f, data.rsi24[25], TOLERANCE)
        assertEquals(3700f / 57f, data.rsi6[26], TOLERANCE)

        val flat = ChartIndicators.compute(candles(FloatArray(25) { 10f }))
        assertEquals(50f, flat.rsi24[24], TOLERANCE)
        val falling = ChartIndicators.compute(candles(FloatArray(25) { 40f - it }))
        assertEquals(0f, falling.rsi24[24], TOLERANCE)
    }

    @Test
    fun vwapUsesTypicalPriceAndSkipsZeroVolumeInTheCumulativeTotals() {
        val candles = listOf(
            Candle(0L, 10f, 10f, 10f, 10f, 0),
            Candle(1L, 13f, 19f, 10f, 13f, 2),
            Candle(2L, 16f, 24f, 11f, 16f, 6),
            Candle(3L, 20f, 23f, 13f, 20f, 0),
            Candle(4L, 10f, 13f, 7f, 10f, 2),
        )
        val data = ChartIndicators.compute(candles)
        assertEquals(10f, data.vwap[0], TOLERANCE)
        assertEquals(14f, data.vwap[1], TOLERANCE)
        assertEquals((14f * 2f + 17f * 6f) / 8f, data.vwap[2], TOLERANCE)
        assertEquals(20f, data.vwap[3], TOLERANCE)
        assertEquals(15f, data.vwap[4], TOLERANCE)
        assertEquals(0, ChartIndicators.compute(emptyList()).vwap.size)
    }

    private fun candles(closes: FloatArray) = closes.mapIndexed { index, close ->
        Candle(index.toLong(), close, close, close, close, 1)
    }

    private fun assertWarmup(values: FloatArray, firstValid: Int, expected: Float) {
        for (index in 0 until firstValid) assertTrue("index=$index", values[index].isNaN())
        assertEquals(expected, values[firstValid], TOLERANCE)
    }

    companion object {
        private const val TOLERANCE = 0.0001f
    }
}

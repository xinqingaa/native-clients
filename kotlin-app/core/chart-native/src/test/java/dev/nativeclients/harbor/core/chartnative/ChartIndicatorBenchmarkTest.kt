package dev.nativeclients.harbor.core.chartnative

import dev.nativeclients.harbor.core.model.Candle
import dev.nativeclients.harbor.core.model.ChartIndicatorData
import dev.nativeclients.harbor.core.model.ChartIndicators
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Test

class ChartIndicatorBenchmarkTest {
    @Test
    fun packsCandleFieldsAndUnpacksEveryOutputSeriesInOrder() {
        val candles = listOf(
            Candle(10L, 11f, 15f, 6f, 12f, 7_000_000_000L),
            Candle(20L, 12f, 19f, 8f, 14f, 0L),
        )
        val buffers = ChartBuffers(candles)
        assertArrayEquals(floatArrayOf(15f, 19f), buffers.highs, 0f)
        assertArrayEquals(floatArrayOf(6f, 8f), buffers.lows, 0f)
        assertArrayEquals(floatArrayOf(12f, 14f), buffers.closes, 0f)
        assertArrayEquals(longArrayOf(7_000_000_000L, 0L), buffers.volumes)
        assertEquals(26, buffers.output.size)

        buffers.output.indices.forEach { buffers.output[it] = it.toFloat() }
        buffers.unpack().series().forEachIndexed { index, series ->
            assertArrayEquals(floatArrayOf(2f * index, 2f * index + 1f), series, 0f)
        }
    }

    @Test
    fun benchmarkSamplesAreDeterministicAndIncludeZeroVolumeCandles() {
        val samples = ChartIndicatorBenchmark.createSamples(10_000)
        assertEquals(10_000, samples.size)
        assertEquals(samples, ChartIndicatorBenchmark.createSamples(10_000))
        assertTrue(samples.zipWithNext().all { (previous, next) -> next.time - previous.time == 60_000L })
        assertTrue(samples.all { it.high >= maxOf(it.open, it.close) && it.low <= minOf(it.open, it.close) })
        assertTrue(samples.any { it.volume == 0L } && samples.any { it.volume > 0L })
        assertTrue(samples.any { it.close > samples.first().close })
        assertTrue(samples.zipWithNext().any { (previous, next) -> next.close < previous.close })
    }

    @Test
    fun comparisonChecksNanPositionsAndStrictFiniteToleranceAcrossSeries() {
        val expected = ChartIndicators.compute(ChartIndicatorBenchmark.createSamples(40))
        assertTrue(ChartIndicatorBenchmark.compare(expected, expected).isConsistent)

        val wrongNan = expected.ma5.copyOf().apply { this[0] = 0f }
        val mismatch = ChartIndicatorBenchmark.compare(expected, expected.copy(ma5 = wrongNan))
        assertFalse(mismatch.nanPositionsMatch)
        assertFalse(mismatch.isConsistent)

        val reference = expected.copy(rsi24 = expected.rsi24.copyOf().apply { this[24] = 0f })
        val delta = reference.rsi24.copyOf().apply { this[24] = 1e-4f }
        val threshold = ChartIndicatorBenchmark.compare(reference, reference.copy(rsi24 = delta))
        assertEquals(1e-4f, threshold.maxAbsDiff, 0f)
        assertFalse(threshold.isConsistent)
        delta[24] = 0.00009f
        assertTrue(ChartIndicatorBenchmark.compare(reference, reference.copy(rsi24 = delta)).isConsistent)
        delta[24] = Float.POSITIVE_INFINITY
        assertFalse(ChartIndicatorBenchmark.compare(reference, reference.copy(rsi24 = delta)).isConsistent)
    }

    @Test
    fun unloadedLibraryFallsBackAndReportOnlyContainsMeasuredKotlinTime() {
        assumeFalse(NativeChartIndicators.isLoaded)
        val candles = ChartIndicatorBenchmark.createSamples(64)
        val expected = ChartIndicators.compute(candles)
        val actual = NativeChartIndicators.compute(candles)
        expected.series().zip(actual.series()).forEach { (reference, candidate) ->
            assertArrayEquals(reference, candidate, 0f)
        }
        assertTrue(NativeChartIndicators.compute(emptyList()).series().all { it.isEmpty() })

        val report = ChartIndicatorBenchmark.run(sampleCount = 64, iterations = 2)
        assertTrue(report.kotlinMeanMs >= 0)
        assertFalse(report.isNativeLoaded)
        assertNull(report.jniTotalMeanMs)
        assertNull(report.nativeComputeMeanMs)
        assertNull(report.comparison)
        assertNull(report.maxAbsDiff)
        assertNull(report.speedup)
    }

    @Test
    fun loadedLibraryMatchesWarmupWindowsAndBenchmarkSamples() {
        assumeTrue(NativeChartIndicators.isLoaded)
        for (count in listOf(1, 5, 6, 7, 10, 19, 20, 24, 25, 26, 33, 34)) {
            val candles = ChartIndicatorBenchmark.createSamples(count)
            val expected = ChartIndicators.compute(candles)
            val actual = NativeChartIndicators.compute(candles)
            assertTrue("Candle count: $count", ChartIndicatorBenchmark.compare(expected, actual).isConsistent)
        }
        val candles = List(40) { Candle(it.toLong(), 12f, 12f, 12f, 12f, 7_000_000_000L) }
        val flat = NativeChartIndicators.compute(candles)
        assertTrue(ChartIndicatorBenchmark.compare(ChartIndicators.compute(candles), flat).isConsistent)
        assertEquals(50f, flat.rsi24.last(), 0f)

        val report = ChartIndicatorBenchmark.run()
        assertTrue(report.isNativeLoaded)
        assertTrue(report.comparison?.isConsistent == true)
        assertTrue(requireNotNull(report.maxAbsDiff) < 1e-4f)
        assertTrue(requireNotNull(report.jniTotalMeanMs) >= requireNotNull(report.nativeComputeMeanMs))
        assertTrue(requireNotNull(report.speedup) > 0)
    }

    private fun ChartIndicatorData.series() = listOf(
        vwap, ma5, ma10, ma20, bollMid, bollUpper, bollLower,
        macdDif, macdDea, macdHist, rsi6, rsi12, rsi24,
    )
}

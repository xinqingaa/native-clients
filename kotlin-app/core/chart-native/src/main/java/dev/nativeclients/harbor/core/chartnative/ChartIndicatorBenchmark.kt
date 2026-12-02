package dev.nativeclients.harbor.core.chartnative

import dev.nativeclients.harbor.core.model.Candle
import dev.nativeclients.harbor.core.model.ChartIndicatorData
import dev.nativeclients.harbor.core.model.ChartIndicators
import kotlin.math.abs

data class ChartBenchmarkReport(
    val kotlinMeanMs: Double,
    val jniTotalMeanMs: Double?,
    val nativeComputeMeanMs: Double?,
    val comparison: ChartIndicatorComparison?,
) {
    val isNativeLoaded: Boolean get() = jniTotalMeanMs != null
    val speedup: Double? get() = jniTotalMeanMs?.takeIf { it > 0 }?.let { kotlinMeanMs / it }
    val maxAbsDiff: Float? get() = comparison?.maxAbsDiff
}

data class ChartIndicatorComparison(
    val maxAbsDiff: Float,
    val nanPositionsMatch: Boolean,
    val infinitiesMatch: Boolean,
) {
    val isConsistent: Boolean get() = nanPositionsMatch && infinitiesMatch && maxAbsDiff < 1e-4f
}

object ChartIndicatorBenchmark {
    fun run(sampleCount: Int = 10_000, iterations: Int = 10): ChartBenchmarkReport {
        require(iterations > 0)
        val candles = createSamples(sampleCount)
        val nativeLoaded = NativeChartIndicators.isLoaded

        // 同一批样本先预热两条路径。加载、绑定与数值比较均在计时区间外。
        val warmupKotlin = ChartIndicators.compute(candles)
        if (nativeLoaded) NativeChartIndicators.computeLoaded(candles)

        var kotlinResult = warmupKotlin
        var nativeResult: NativeChartResult? = null
        var kotlinNanos = 0L
        var jniNanos = 0L
        var nativeNanos = 0L
        repeat(iterations) {
            val kotlinStart = System.nanoTime()
            kotlinResult = ChartIndicators.compute(candles)
            kotlinNanos += System.nanoTime() - kotlinStart

            if (nativeLoaded) {
                val jniStart = System.nanoTime()
                val result = NativeChartIndicators.computeLoaded(candles)
                jniNanos += System.nanoTime() - jniStart
                nativeNanos += result.computeNanos
                nativeResult = result
            }
        }

        fun meanMs(nanos: Long) = nanos.toDouble() / iterations / 1_000_000.0
        return ChartBenchmarkReport(
            kotlinMeanMs = meanMs(kotlinNanos),
            jniTotalMeanMs = if (nativeLoaded) meanMs(jniNanos) else null,
            nativeComputeMeanMs = if (nativeLoaded) meanMs(nativeNanos) else null,
            comparison = nativeResult?.let { compare(kotlinResult, it.indicators) },
        )
    }

    internal fun createSamples(sampleCount: Int): List<Candle> {
        require(sampleCount in 1..MAX_NATIVE_CANDLES)
        return List(sampleCount) { index ->
            val center = 80f + (index % 211) * 0.04f + (index % 17 - 8) * 0.17f
            val open = center + (index % 3 - 1) * 0.12f
            val close = center + (index % 5 - 2) * 0.07f
            Candle(
                time = 1_700_000_000_000L + index * 60_000L,
                open = open,
                high = maxOf(open, close) + 0.11f,
                low = minOf(open, close) - 0.13f,
                close = close,
                volume = if (index % 13 == 0) 0L else 500L + index * 71L % 12_000L,
            )
        }
    }

    internal fun compare(expected: ChartIndicatorData, actual: ChartIndicatorData): ChartIndicatorComparison {
        var maxAbsDiff = 0f
        var nanPositionsMatch = true
        var infinitiesMatch = true
        for ((reference, candidate) in expected.series().zip(actual.series())) {
            require(reference.size == candidate.size)
            for (index in reference.indices) {
                val a = reference[index]
                val b = candidate[index]
                when {
                    a.isNaN() || b.isNaN() -> if (a.isNaN() != b.isNaN()) nanPositionsMatch = false
                    a.isInfinite() || b.isInfinite() -> if (a != b) infinitiesMatch = false
                    else -> maxAbsDiff = maxOf(maxAbsDiff, abs(a - b))
                }
            }
        }
        return ChartIndicatorComparison(maxAbsDiff, nanPositionsMatch, infinitiesMatch)
    }

    private fun ChartIndicatorData.series() = listOf(
        vwap, ma5, ma10, ma20, bollMid, bollUpper, bollLower,
        macdDif, macdDea, macdHist, rsi6, rsi12, rsi24,
    )
}

package dev.nativeclients.harbor.core.chartnative

import dev.nativeclients.harbor.core.model.Candle
import dev.nativeclients.harbor.core.model.ChartIndicatorCalculator
import dev.nativeclients.harbor.core.model.ChartIndicatorData
import dev.nativeclients.harbor.core.model.ChartIndicators

internal const val SERIES_COUNT = 13
// 输出缓冲区的字节数在 32 位 ABI 上也须能用有符号偏移表示。
internal const val MAX_NATIVE_CANDLES = Int.MAX_VALUE / (SERIES_COUNT * Float.SIZE_BYTES)

internal object NativeChartBridge {
    val isLoaded = try {
        System.loadLibrary("harbor_chart_native")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    fun compute(buffers: ChartBuffers): Long = with(buffers) {
        check(isLoaded)
        computeNative(highs, lows, closes, volumes, output).also {
            check(it >= 0) { "Could not acquire native chart buffers" }
        }
    }

    // 返回数组获取之后、写回释放之前的 C++ 计算耗时（ns）。
    private external fun computeNative(
        highs: FloatArray,
        lows: FloatArray,
        closes: FloatArray,
        volumes: LongArray,
        output: FloatArray,
    ): Long
}

object NativeChartIndicators : ChartIndicatorCalculator {
    val isLoaded: Boolean get() = NativeChartBridge.isLoaded

    override fun compute(candles: List<Candle>): ChartIndicatorData =
        if (candles.isEmpty() || candles.size > MAX_NATIVE_CANDLES || !isLoaded) {
            ChartIndicators.compute(candles)
        } else {
            computeLoaded(candles).indicators
        }

    internal fun computeLoaded(candles: List<Candle>): NativeChartResult {
        val buffers = ChartBuffers(candles)
        val computeNanos = NativeChartBridge.compute(buffers)
        return NativeChartResult(buffers.unpack(), computeNanos)
    }
}

internal data class NativeChartResult(val indicators: ChartIndicatorData, val computeNanos: Long)

internal class ChartBuffers(candles: List<Candle>) {
    private val size = candles.size.also { require(it in 1..MAX_NATIVE_CANDLES) }
    val highs = FloatArray(size)
    val lows = FloatArray(size)
    val closes = FloatArray(size)
    val volumes = LongArray(size)
    val output = FloatArray(size * SERIES_COUNT)

    init {
        for ((index, candle) in candles.withIndex()) {
            highs[index] = candle.high
            lows[index] = candle.low
            closes[index] = candle.close
            volumes[index] = candle.volume
        }
    }

    fun unpack(): ChartIndicatorData {
        fun series(index: Int) = output.copyOfRange(index * size, (index + 1) * size)
        return ChartIndicatorData(
            vwap = series(0),
            ma5 = series(1),
            ma10 = series(2),
            ma20 = series(3),
            bollMid = series(4),
            bollUpper = series(5),
            bollLower = series(6),
            macdDif = series(7),
            macdDea = series(8),
            macdHist = series(9),
            rsi6 = series(10),
            rsi12 = series(11),
            rsi24 = series(12),
        )
    }
}

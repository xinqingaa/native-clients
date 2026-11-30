package dev.nativeclients.harbor.core.model

import kotlin.math.sqrt

enum class ChartOverlay { MA, BOLL, NONE }

enum class ChartSubIndicator { VOL, MACD, RSI }

data class ChartIndicatorData(
    val vwap: FloatArray,
    val ma5: FloatArray,
    val ma10: FloatArray,
    val ma20: FloatArray,
    val bollMid: FloatArray,
    val bollUpper: FloatArray,
    val bollLower: FloatArray,
    val macdDif: FloatArray,
    val macdDea: FloatArray,
    val macdHist: FloatArray,
    val rsi6: FloatArray,
    val rsi12: FloatArray,
    val rsi24: FloatArray,
)

fun interface ChartIndicatorCalculator {
    fun compute(candles: List<Candle>): ChartIndicatorData
}

object ChartIndicators : ChartIndicatorCalculator {
    override fun compute(candles: List<Candle>): ChartIndicatorData {
        val size = candles.size
        // 顺序提取收盘价，计算环节可以直接索引原始数组。
        val closes = FloatArray(size)
        val vwap = FloatArray(size)
        var cumulativeVolume = 0.0
        var cumulativeValue = 0.0
        for ((index, candle) in candles.withIndex()) {
            val typicalPrice = (candle.high.toDouble() + candle.low + candle.close) / 3.0
            cumulativeVolume += candle.volume
            cumulativeValue += typicalPrice * candle.volume
            vwap[index] = if (candle.volume == 0L) candle.close else (cumulativeValue / cumulativeVolume).toFloat()
            closes[index] = candle.close
        }

        val bollMid = FloatArray(size) { Float.NaN }
        val bollUpper = FloatArray(size) { Float.NaN }
        val bollLower = FloatArray(size) { Float.NaN }
        var sum20 = 0.0
        for (index in closes.indices) {
            sum20 += closes[index]
            if (index >= 20) sum20 -= closes[index - 20]
            if (index < 19) continue
            val mean = sum20 / 20.0
            var squaredDeviation = 0.0
            for (sample in index - 19..index) {
                val difference = closes[sample] - mean
                squaredDeviation += difference * difference
            }
            val width = 2.0 * sqrt(squaredDeviation / 20.0)
            bollMid[index] = mean.toFloat()
            bollUpper[index] = (mean + width).toFloat()
            bollLower[index] = (mean - width).toFloat()
        }

        val dif = FloatArray(size) { Float.NaN }
        val dea = FloatArray(size) { Float.NaN }
        val hist = FloatArray(size) { Float.NaN }
        macd(closes, dif, dea, hist)
        return ChartIndicatorData(
            vwap, sma(closes, 5), sma(closes, 10), bollMid.copyOf(), bollMid, bollUpper, bollLower,
            dif, dea, hist, rsi(closes, 6), rsi(closes, 12), rsi(closes, 24),
        )
    }

    private fun sma(closes: FloatArray, period: Int): FloatArray {
        val result = FloatArray(closes.size) { Float.NaN }
        var sum = 0.0
        for (index in closes.indices) {
            sum += closes[index]
            if (index >= period) sum -= closes[index - period]
            if (index >= period - 1) result[index] = (sum / period).toFloat()
        }
        return result
    }

    private fun macd(closes: FloatArray, dif: FloatArray, dea: FloatArray, hist: FloatArray) {
        var fast = 0.0
        var slow = 0.0
        var signal = 0.0
        for (index in closes.indices) {
            val close = closes[index].toDouble()
            fast = advanceEma(fast, close, index, 12)
            slow = advanceEma(slow, close, index, 26)
            if (index < 25) continue
            val difference = fast - slow
            dif[index] = difference.toFloat()
            signal = advanceEma(signal, difference, index - 25, 9)
            if (index < 33) continue
            dea[index] = signal.toFloat()
            hist[index] = ((difference - signal) * 2.0).toFloat()
        }
    }

    // 以首个完整窗口的 SMA 为种子，之后按 2 / (period + 1) 递推。
    private fun advanceEma(previous: Double, value: Double, index: Int, period: Int): Double = when {
        index < period - 1 -> previous + value
        index == period - 1 -> (previous + value) / period
        else -> previous + (value - previous) * 2.0 / (period + 1)
    }

    private fun rsi(closes: FloatArray, period: Int): FloatArray {
        val result = FloatArray(closes.size) { Float.NaN }
        var gain = 0.0
        var loss = 0.0
        for (index in 1 until closes.size) {
            val change = closes[index].toDouble() - closes[index - 1]
            val up = change.coerceAtLeast(0.0)
            val down = (-change).coerceAtLeast(0.0)
            if (index <= period) {
                gain += up
                loss += down
                if (index < period) continue
                gain /= period
                loss /= period
            } else {
                gain += (up - gain) / period
                loss += (down - loss) / period
            }
            val movement = gain + loss
            result[index] = if (movement == 0.0) 50f else (100.0 * (gain / movement)).toFloat()
        }
        return result
    }
}

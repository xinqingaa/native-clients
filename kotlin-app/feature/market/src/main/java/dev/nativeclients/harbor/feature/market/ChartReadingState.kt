package dev.nativeclients.harbor.feature.market

import dev.nativeclients.harbor.core.model.Candle
import dev.nativeclients.harbor.core.model.ChartIndicatorData
import dev.nativeclients.harbor.core.model.ChartPeriod

data class ChartReadingState(
    val selectedIndex: Int?,
    val selectedCandle: Candle?,
    val latestCandle: Candle?,
    val period: ChartPeriod?,
    val visibleStartTime: Long?,
    val visibleMiddleTime: Long?,
    val visibleEndTime: Long?,
    val pinnedToLatest: Boolean,
    val indicators: ChartIndicatorSnapshot?,
)

data class ChartIndicatorSnapshot(
    val vwap: Float,
    val ma5: Float,
    val ma10: Float,
    val ma20: Float,
    val bollUpper: Float,
    val bollMid: Float,
    val bollLower: Float,
    val macdDif: Float,
    val macdDea: Float,
    val macdHist: Float,
    val rsi6: Float,
    val rsi12: Float,
    val rsi24: Float,
)

internal fun ChartIndicatorData.snapshotAt(index: Int) = ChartIndicatorSnapshot(
    vwap[index], ma5[index], ma10[index], ma20[index], bollUpper[index], bollMid[index], bollLower[index],
    macdDif[index], macdDea[index], macdHist[index], rsi6[index], rsi12[index], rsi24[index],
)

package dev.nativeclients.harbor.core.model

data class Instrument(
    val id: String,
    val symbol: String,
    val name: String,
    val englishName: String,
    val sector: String,
    val lotSize: Int,
)

data class Quote(
    val instrumentId: String,
    val price: String,
    val change: String,
    val changePercent: String,
    val asOf: Long,
    val open: String,
    val previousClose: String,
    val high: String,
    val low: String,
    val volume: Long,
    val turnover: String,
    val bid: String,
    val ask: String,
) {
    val direction: Int = change.toBigDecimal().signum()
    val percent = changePercent.toBigDecimal()
}

enum class ChartPeriod(val wireValue: String) {
    MINUTE("1m"),
    DAY("1d"),
    WEEK("1w"),
    MONTH("1mo"),
}

data class ChartSelection(val instrumentId: String, val period: ChartPeriod) {
    val topic: String get() = "candles:$instrumentId:${period.wireValue}"
}

data class Candle(
    val time: Long,
    val open: Float,
    val high: Float,
    val low: Float,
    val close: Float,
    val volume: Long,
)

data class CandleSeries(val selection: ChartSelection, val candles: List<Candle>)

data class MarketIndex(val name: String, val value: String, val changePercent: String)

data class MarketSummary(val open: Boolean, val indices: List<MarketIndex>)

data class WatchlistSeed(
    val catalog: List<Instrument>,
    val watchlist: List<Instrument>,
    val quotes: Map<String, Quote>,
)

data class Funds(val net: String, val categories: List<FundCategory>)
data class FundCategory(val name: String, val net: String)

enum class StreamStatus { CONNECTING, CONNECTED, RETRYING, WAITING_FOR_NETWORK, PAUSED, UNCONFIGURED }

data class StreamTelemetry(
    val incomingEventsPerSec: Int = 0,
    val publishedBatchesPerSec: Int = 0,
    val coalescedFrames: Long = 0L,
    val coalescingEnabled: Boolean = true,
)

data class MarketState(
    val catalog: List<Instrument> = emptyList(),
    val watchlist: List<Instrument> = emptyList(),
    val watchlistLoaded: Boolean = false,
    val quotes: Map<String, Quote> = emptyMap(),
    val sparklines: Map<String, List<Float>> = emptyMap(),
    val summary: MarketSummary? = null,
    val summaryFailed: Boolean = false,
    val indexTrend: List<Float> = emptyList(),
    val selection: ChartSelection? = null,
    val chart: CandleSeries? = null,
    val chartFailed: Boolean = false,
    val status: StreamStatus = StreamStatus.CONNECTING,
    val liveTopics: Set<String> = emptySet(),
    val epoch: String? = null,
    val networkGeneration: Long = 0L,
) {
    fun withChartSeed(series: CandleSeries): MarketState {
        if (selection != series.selection || chart != null) return this
        return copy(chart = series, chartFailed = false)
    }
}

data class NetworkRoute(val id: Long) {
    companion object {
        val Loopback = NetworkRoute(0L)
    }
}

const val MARKET_TOPIC = "market"
const val ORDERS_TOPIC = "orders"

fun quoteTopic(instrumentId: String): String = "quote:$instrumentId"

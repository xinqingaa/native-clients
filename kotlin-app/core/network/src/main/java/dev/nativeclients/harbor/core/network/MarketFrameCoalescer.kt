package dev.nativeclients.harbor.core.network

import dev.nativeclients.harbor.core.model.CandleSeries
import dev.nativeclients.harbor.core.model.ChartSelection
import dev.nativeclients.harbor.core.model.MARKET_TOPIC
import dev.nativeclients.harbor.core.model.MarketSummary
import dev.nativeclients.harbor.core.model.Quote
import dev.nativeclients.harbor.core.model.quoteTopic

internal class MarketFrameCoalescer {
    private var quotes = mutableMapOf<String, Quote>()
    private var summary: MarketSummary? = null
    private var chart: CandleSeries? = null

    @get:Synchronized
    var incomingFrames = 0L
        private set

    @get:Synchronized
    var coalescedFrames = 0L
        private set

    data class Batch(val quotes: Map<String, Quote>, val summary: MarketSummary?, val chart: CandleSeries?)

    @Synchronized
    fun record(frame: MarketFrame.Public, selection: ChartSelection?, buffer: Boolean): Boolean {
        incomingFrames++
        if (!buffer || (frame is MarketFrame.Chart && frame.value.selection != selection)) return false
        val replaced = when (frame) {
            is MarketFrame.Price -> quotes.put(frame.value.instrumentId, frame.value) != null
            is MarketFrame.Summary -> (summary != null).also { summary = frame.value }
            is MarketFrame.Chart -> (chart != null).also { chart = frame.value }
        }
        if (replaced) coalescedFrames++
        return true
    }

    @Synchronized
    fun discardSnapshotTopic(frame: MarketFrame.Public) {
        when (frame) {
            is MarketFrame.Price -> quotes.remove(frame.value.instrumentId)
            is MarketFrame.Summary -> summary = null
            is MarketFrame.Chart -> if (chart?.selection == frame.value.selection) chart = null
        }
    }

    @Synchronized
    fun discardTopics(topics: Set<String>) {
        quotes.keys.removeAll { quoteTopic(it) in topics }
        if (MARKET_TOPIC in topics) summary = null
        val chartTopic = chart?.selection?.topic
        if (chartTopic != null && chartTopic in topics) chart = null
    }

    @Synchronized
    fun discardChart() {
        chart = null
    }

    @Synchronized
    fun clear() {
        quotes.clear()
        summary = null
        chart = null
    }

    @Synchronized
    fun drain(): Batch? {
        if (quotes.isEmpty() && summary == null && chart == null) return null
        val batch = Batch(quotes, summary, chart)
        quotes = mutableMapOf()
        summary = null
        chart = null
        return batch
    }
}

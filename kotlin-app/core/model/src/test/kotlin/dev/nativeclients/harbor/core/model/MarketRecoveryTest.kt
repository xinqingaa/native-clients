package dev.nativeclients.harbor.core.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class MarketRecoveryTest {
    @Test
    fun sequenceGapRequiresNewConnectionWithIndependentBaseline() {
        val topic = "quote:HK.00700"
        val old = TopicSequences()
        old.replace(setOf(topic))
        assertFalse(old.accept(topic, snapshot = false, sequence = 7))
        assertTrue(old.accept(topic, snapshot = true, sequence = 8))
        assertTrue(old.accept(topic, snapshot = false, sequence = 9))
        assertFalse(old.accept(topic, snapshot = false, sequence = 9))
        assertThrows(IOException::class.java) { old.accept(topic, snapshot = false, sequence = 11) }

        val new = TopicSequences()
        new.replace(setOf(topic))
        assertTrue(new.hasPending)
        assertTrue(new.accept(topic, snapshot = true, sequence = 1))
        assertFalse(new.hasPending)
        assertTrue(new.accept(topic, snapshot = false, sequence = 2))
    }

    @Test
    fun rapidResubscribeIgnoresPreviousSnapshotAndEvents() {
        val topic = "candles:HK.00700:1d"
        val tracker = TopicSequences()
        tracker.replace(setOf(topic))
        tracker.replace(emptySet())
        tracker.replace(setOf(topic))

        assertFalse(tracker.accept(topic, snapshot = true, sequence = 1))
        assertFalse(tracker.accept(topic, snapshot = false, sequence = 2))
        assertTrue(tracker.hasPending)
        assertTrue(tracker.accept(topic, snapshot = true, sequence = 3))
        assertFalse(tracker.hasPending)
    }

    @Test
    fun chartSeedCannotReplaceAnotherPeriodOrAnAcceptedStreamSnapshot() {
        val daily = ChartSelection("HK.00700", ChartPeriod.DAY)
        val weekly = daily.copy(period = ChartPeriod.WEEK)
        val dailySeed = CandleSeries(daily, emptyList())
        val weeklySeed = CandleSeries(weekly, emptyList())
        val state = MarketState(selection = weekly)
        assertSame(state, state.withChartSeed(dailySeed))
        assertSame(weeklySeed, state.withChartSeed(weeklySeed).chart)

        val streaming = state.copy(chart = CandleSeries(weekly, listOf(Candle(1L, 1f, 2f, 1f, 2f, 50))))
        assertSame(streaming, streaming.withChartSeed(weeklySeed))
    }
}

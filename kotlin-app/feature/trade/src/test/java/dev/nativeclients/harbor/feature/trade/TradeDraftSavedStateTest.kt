package dev.nativeclients.harbor.feature.trade

import androidx.lifecycle.SavedStateHandle
import dev.nativeclients.harbor.core.model.OrderPreview
import dev.nativeclients.harbor.core.model.OrderSide
import dev.nativeclients.harbor.core.model.Quote
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TradeDraftSavedStateTest {
    private val draft = TradeDraft("HK.00700", OrderSide.SELL, "430.10", 300L)
    private val preview = OrderPreview(
        previewId = "preview-123",
        instrumentId = draft.instrumentId,
        side = draft.side,
        limitPrice = draft.limitPrice,
        quantity = draft.quantity,
        notional = "129030.00",
        estimatedFee = "38.71",
        estimatedTotal = "128991.29",
        expiresAt = 1_015_000L,
        serverTime = 1_000_000L,
        timeInForce = "DAY",
        quote = Quote(
            instrumentId = draft.instrumentId,
            price = "430.00",
            change = "1.20",
            changePercent = "0.28",
            asOf = 999_800L,
            open = "428.80",
            previousClose = "428.80",
            high = "431.50",
            low = "428.50",
            volume = 400_000L,
            turnover = "172000000.00",
            bid = "429.90",
            ask = "430.10",
        ),
    )
    private val clientOrderId = "client-order-123"
    // Deliberately use different wall and server clocks to verify the server duration is preserved.
    private val receivedAt = 10_000_000L

    @Test
    fun restoresDraftAndSameClientOrderIdWhilePreviewIsValid() {
        val savedState = SavedStateHandle()
        seed(savedState)

        val restored = TradeDeskViewModel(savedState) { receivedAt + 2_500L }
        val state = restored.state.value
        val confirmation = checkNotNull(state.confirmation)

        assertEquals(draft, state.draft)
        assertEquals(preview, confirmation.preview)
        assertEquals(clientOrderId, confirmation.clientOrderId)
        assertEquals("user-1", confirmation.userId)
        assertEquals(receivedAt, confirmation.previewReceivedAtMs)
        assertEquals(12_500L, restored.remainingMs(confirmation))
        assertFalse(state.confirmationExpired)
    }

    @Test
    fun expiredPreviewReturnsToDraftWithoutResumingSubmission() {
        val savedState = SavedStateHandle()
        seed(savedState)

        val restored = TradeDeskViewModel(savedState) { receivedAt + 15_001L }
        val state = restored.state.value

        assertEquals(draft, state.draft)
        assertTrue(state.confirmationExpired)
        assertNull(state.confirmation)
        assertNull(savedState.get<String>("clientOrderId"))
        assertFalse(state.previewing)
        assertFalse(state.submitting)
        assertNull(state.receipt)
    }

    @Test
    fun changingLimitPriceClearsPreviewAndClientOrderId() {
        val savedState = SavedStateHandle()
        val first = seed(savedState)
        assertNotNull(first.state.value.confirmation)

        first.changePrice("430.20")

        assertNull(first.state.value.confirmation)
        assertNull(savedState.get<String>("clientOrderId"))
        val restored = TradeDeskViewModel(savedState) { receivedAt }
        assertEquals(draft.copy(limitPrice = "430.20"), restored.state.value.draft)
        assertNull(restored.state.value.confirmation)
        assertFalse(restored.state.value.confirmationExpired)
    }

    private fun seed(savedState: SavedStateHandle): TradeDeskViewModel =
        TradeDeskViewModel(savedState) { receivedAt }.apply {
            applyPrefill(draft.instrumentId, draft.side, null)
            changePrice(draft.limitPrice)
            changeQuantity(draft.quantity)
            savePreview(preview, clientOrderId, "user-1")
        }
}

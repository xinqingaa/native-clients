package dev.nativeclients.harbor.feature.trade

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.nativeclients.harbor.core.model.ApiException
import dev.nativeclients.harbor.core.model.MoneyMath
import dev.nativeclients.harbor.core.model.OrderPreview
import dev.nativeclients.harbor.core.model.OrderSide
import dev.nativeclients.harbor.core.model.OrderSubmitOutcome
import dev.nativeclients.harbor.core.model.PendingRecoveryOutcome
import dev.nativeclients.harbor.core.model.SessionState
import dev.nativeclients.harbor.core.model.TradeStore
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal const val TRADE_LOT = 100L
internal const val MAX_QUANTITY = 100_000L
internal val PRICE_RANGE = 100L..1_000_000L
internal const val CONFIRMATION_MS = 15_000L

internal data class TradeDraft(
    val instrumentId: String = "",
    val side: OrderSide = OrderSide.BUY,
    val limitPrice: String = "",
    val quantity: Long = TRADE_LOT,
) {
    val priceCents get() = MoneyMath.parseCentsOrNull(limitPrice)?.takeIf { it in PRICE_RANGE }
    val canPreview get() = instrumentId.isNotEmpty() && priceCents != null &&
        quantity in TRADE_LOT..MAX_QUANTITY && quantity % TRADE_LOT == 0L
}

internal data class ActiveConfirmation(
    val preview: OrderPreview,
    val clientOrderId: String,
    val previewReceivedAtMs: Long,
    val userId: String,
) {
    fun remainingMs(nowMs: Long): Long {
        val duration = (preview.expiresAt - preview.serverTime).coerceIn(0L, CONFIRMATION_MS)
        return (duration - (nowMs - previewReceivedAtMs)).coerceIn(0L, duration)
    }
}

internal data class TradeDeskState(
    val draft: TradeDraft,
    val confirmation: ActiveConfirmation?,
    val confirmationExpired: Boolean,
    val previewing: Boolean = false,
    val submitting: Boolean = false,
    val error: String? = null,
    val receipt: OrderSubmitOutcome? = null,
    val recovering: Boolean = false,
    val recovery: PendingRecoveryOutcome? = null,
)

internal class TradeDeskViewModel internal constructor(
    private val savedStateHandle: SavedStateHandle,
    private val nowMs: () -> Long,
) : ViewModel() {
    constructor(savedStateHandle: SavedStateHandle) : this(savedStateHandle, System::currentTimeMillis)

    private val saved = TradeDeskSavedState(savedStateHandle)
    private val mutableState = MutableStateFlow(restore())
    val state: StateFlow<TradeDeskState> = mutableState.asStateFlow()

    private var draftRevision = 0L
    private var observedSession: SessionState.Authenticated? = null

    private fun restore(): TradeDeskState {
        val draft = saved.readDraft()
        val confirmation = saved.readConfirmation()
        val expired = confirmation != null && confirmation.remainingMs(nowMs()) == 0L
        if (expired) {
            saved.clearConfirmation()
            saved.expired = true
        }
        return TradeDeskState(draft, confirmation.takeUnless { expired }, saved.expired)
    }

    fun applyPrefill(instrumentId: String, side: OrderSide, limitPrice: String?) {
        updateDraft(TradeDraft(instrumentId, side, limitPrice.orEmpty()))
    }

    fun selectInitialInstrument(id: String, price: String?) {
        val draft = state.value.draft
        if (draft.instrumentId.isEmpty()) {
            updateDraft(draft.copy(instrumentId = id, limitPrice = draft.limitPrice.ifBlank { price.orEmpty() }))
        }
    }

    fun selectInstrument(id: String, price: String?) =
        updateDraft(state.value.draft.copy(instrumentId = id, limitPrice = price.orEmpty()))

    fun changeSide(side: OrderSide) = updateDraft(state.value.draft.copy(side = side))

    fun changePrice(value: String) = updateDraft(state.value.draft.copy(limitPrice = value))

    fun changeQuantity(value: Long) = updateDraft(state.value.draft.copy(quantity = value))

    private fun updateDraft(draft: TradeDraft) {
        val current = state.value
        if (current.draft == draft || current.submitting || current.recovering) return
        draftRevision++
        saved.writeDraft(draft)
        saved.clearConfirmation()
        saved.expired = false
        mutableState.value = TradeDeskState(draft, null, false)
    }

    fun observeSession(session: SessionState) {
        val previous = observedSession
        val next = session as? SessionState.Authenticated
        observedSession = next
        val current = state.value
        // A cold start initially publishes Guest while the stored credentials are loading.
        val wrongOwner = next != null && current.confirmation?.let { it.userId != next.user.id } == true
        if ((previous != null && previous != next) || wrongOwner) {
            draftRevision++
            saved.clearConfirmation()
            saved.expired = false
            mutableState.value = TradeDeskState(current.draft, null, false)
        }
    }

    fun requestPreview(trade: TradeStore, session: StateFlow<SessionState>) {
        val identity = session.value as? SessionState.Authenticated ?: return
        val current = state.value
        val draft = current.draft
        val cents = draft.priceCents ?: return
        if (!draft.canPreview || current.previewing || current.confirmation != null || current.receipt != null) return
        val price = MoneyMath.formatCents(cents)
        if (trade.pendingIntents.value.any {
                it.instrumentId == draft.instrumentId && it.side == draft.side.name &&
                    MoneyMath.parseCentsOrNull(it.limitPrice) == cents && it.quantity == draft.quantity
            }) {
            mutableState.value = current.copy(error = "此委托仍待确认，请先查单恢复")
            return
        }
        val revision = draftRevision
        saved.expired = false
        mutableState.value = current.copy(previewing = true, confirmationExpired = false, error = null)
        viewModelScope.launch {
            val result = trade.previewOrder(draft.instrumentId, draft.side, price, draft.quantity)
            if (draftRevision != revision || session.value != identity) return@launch
            result.fold(
                onSuccess = { preview -> savePreview(preview, UUID.randomUUID().toString(), identity.user.id) },
                onFailure = { failure ->
                    mutableState.value = state.value.copy(
                        previewing = false,
                        error = (failure as? ApiException)?.message ?: "预览失败，请重试",
                    )
                },
            )
        }
    }

    internal fun savePreview(preview: OrderPreview, clientOrderId: String, userId: String) {
        val confirmation = ActiveConfirmation(preview, clientOrderId, nowMs(), userId)
        saved.writeConfirmation(confirmation)
        saved.expired = false
        mutableState.value = state.value.copy(
            confirmation = confirmation,
            confirmationExpired = false,
            previewing = false,
            error = null,
            receipt = null,
        )
    }

    fun remainingMs(confirmation: ActiveConfirmation): Long = confirmation.remainingMs(nowMs())

    fun submit(trade: TradeStore, session: StateFlow<SessionState>) {
        val current = state.value
        val confirmation = current.confirmation ?: return
        val identity = session.value as? SessionState.Authenticated ?: return
        if (current.submitting || current.recovering || identity.user.id != confirmation.userId || remainingMs(confirmation) == 0L) return
        val revision = draftRevision
        mutableState.value = current.copy(submitting = true)
        viewModelScope.launch {
            val outcome = trade.submitOrder(confirmation.preview, confirmation.clientOrderId)
            if (draftRevision != revision || session.value != identity) return@launch
            saved.clearConfirmation()
            mutableState.value = state.value.copy(confirmation = null, submitting = false, receipt = outcome)
        }
    }

    fun recoverConfirmation(clientOrderId: String, trade: TradeStore, session: StateFlow<SessionState>) {
        val current = state.value
        val identity = session.value as? SessionState.Authenticated ?: return
        val intent = (current.receipt as? OrderSubmitOutcome.Uncertain)?.intent
        val ownsReceipt = intent != null && intent.clientOrderId == clientOrderId && intent.userId == identity.user.id
        val ownsConfirmation = current.confirmation?.let {
            it.clientOrderId == clientOrderId && it.userId == identity.user.id
        } == true
        if (current.submitting || current.recovering || (!ownsReceipt && !ownsConfirmation)) return
        val revision = draftRevision
        mutableState.value = current.copy(recovering = true)
        viewModelScope.launch {
            val result = trade.recoverPendingOrder(clientOrderId)
            if (draftRevision != revision || session.value != identity) return@launch
            mutableState.value = state.value.copy(recovering = false, recovery = result)
        }
    }

    fun closeConfirmation() {
        val current = state.value
        if (current.submitting || current.recovering) return
        val expired = current.confirmation?.let { remainingMs(it) == 0L } ?: current.confirmationExpired
        saved.clearConfirmation()
        saved.expired = expired
        mutableState.value = current.copy(
            confirmation = null,
            receipt = null,
            recovery = null,
            confirmationExpired = expired,
        )
    }
}

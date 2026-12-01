package dev.nativeclients.harbor.feature.trade

import android.app.Dialog
import android.content.DialogInterface
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.nativeclients.harbor.core.design.HarborHost
import dev.nativeclients.harbor.core.design.HarborTheme
import dev.nativeclients.harbor.core.design.composeContent
import dev.nativeclients.harbor.core.design.labelRes
import dev.nativeclients.harbor.core.design.recoveryMessage
import dev.nativeclients.harbor.core.model.Order
import dev.nativeclients.harbor.core.model.OrderPreview
import dev.nativeclients.harbor.core.model.OrderSide
import dev.nativeclients.harbor.core.model.OrderSubmitOutcome
import dev.nativeclients.harbor.core.model.PendingRecoveryOutcome
import dev.nativeclients.harbor.core.model.SessionState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import dev.nativeclients.harbor.core.design.R as DesignR

class TradeConfirmSheetFragment : DialogFragment() {
    private val desk by viewModels<TradeDeskViewModel>({ requireParentFragment() })

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog =
        super.onCreateDialog(savedInstanceState).apply { requestWindowFeature(Window.FEATURE_NO_TITLE) }

    override fun onStart() {
        super.onStart()
        dialog?.window?.apply {
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.62f)
        }
    }

    override fun onCancel(dialog: DialogInterface) {
        desk.closeConfirmation()
        super.onCancel(dialog)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val host = requireActivity() as HarborHost
        val dependencies = host.dependencies
        val trade = dependencies.trade
        val session = dependencies.session.sessionState
        return composeContent(dependencies.preferences, inflater.context) {
            val state by desk.state.collectAsStateWithLifecycle()
            val identity by session.collectAsStateWithLifecycle()
            val catalog by remember(dependencies.market) {
                dependencies.market.state.map { it.catalog }.distinctUntilChanged()
            }.collectAsStateWithLifecycle(dependencies.market.state.value.catalog)
            val orders by trade.orders.collectAsStateWithLifecycle()
            val pending by trade.pendingIntents.collectAsStateWithLifecycle()
            val confirmation = state.confirmation
            val receipt = state.receipt
            val user = identity as? SessionState.Authenticated
            val busy = state.submitting || state.recovering
            LaunchedEffect(confirmation, receipt, busy) {
                isCancelable = !busy
                if (confirmation == null && receipt == null) dismissAllowingStateLoss()
            }

            val uncertain = (receipt as? OrderSubmitOutcome.Uncertain)?.intent
            val clientOrderId = uncertain?.clientOrderId ?: confirmation?.clientOrderId
            val submittedOrder = (receipt as? OrderSubmitOutcome.Submitted)?.order
                ?: clientOrderId?.let { id -> orders?.items?.firstOrNull { it.clientOrderId == id } }
            val hasPendingIntent = uncertain != null || pending.any { it.clientOrderId == clientOrderId }
            val preview = confirmation?.preview
            val instrument = preview?.let { terms ->
                catalog.firstOrNull { it.id == terms.instrumentId }?.let { "${it.name} (${it.symbol})" }
                    ?: terms.instrumentId
            }

            when {
                confirmation != null && user?.user?.id != confirmation.userId -> TradeSheet("正在恢复交易会话…") {
                    SheetActions("返回修改", ::close)
                }
                state.submitting -> TradeSheet("正在提交委托…") {
                    if (preview != null && instrument != null) PreviewSummary(preview, instrument)
                }
                clientOrderId != null && (state.recovering || state.recovery != null ||
                    (submittedOrder == null && hasPendingIntent)) -> PendingReceipt(
                        clientOrderId = clientOrderId,
                        outcome = state.recovery,
                        busy = state.recovering,
                        close = ::close,
                        recover = {
                            desk.recoverConfirmation(clientOrderId, trade, session)
                            if (desk.state.value.recovering) isCancelable = false
                        },
                        openOrder = {
                            close()
                            host.navigator.openOrderDetail(it.id)
                        },
                    )
                submittedOrder != null -> {
                    val latest = orders?.items?.firstOrNull { it.id == submittedOrder.id } ?: submittedOrder
                    SubmittedReceipt(latest, ::close) {
                        close()
                        host.navigator.openOrderDetail(latest.id)
                    }
                }
                receipt is OrderSubmitOutcome.Rejected -> TradeSheet("委托未受理") {
                    TradeText(receipt.message, 13, color = HarborTheme.colors.warn)
                    SheetActions("返回修改", ::close)
                }
                receipt == OrderSubmitOutcome.SessionEnded -> TradeSheet("交易会话已结束") {
                    TradeText(stringResource(DesignR.string.trade_session_ended), 13)
                    SheetActions("返回修改", ::close)
                }
                confirmation != null && instrument != null -> ConfirmationSheet(confirmation, instrument, desk, ::close) {
                    desk.submit(trade, session)
                    if (desk.state.value.submitting) isCancelable = false
                }
            }
        }
    }

    private fun close() {
        val current = desk.state.value
        if (current.submitting || current.recovering) return
        desk.closeConfirmation()
        dismiss()
    }
}

@Composable
private fun TradeSheet(
    title: String,
    content: @Composable () -> Unit,
) {
    val colors = HarborTheme.colors
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = colors.raised,
        contentColor = colors.ink,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
    ) {
        Column(Modifier.heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.86f).dp).navigationBarsPadding()) {
            TradeText(
                title, 16,
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 10.dp)
                    .semantics { heading() },
                weight = FontWeight.Bold,
            )
            HorizontalDivider(color = colors.divider)
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                content()
            }
        }
    }
}

@Composable
private fun ConfirmationSheet(
    confirmation: ActiveConfirmation,
    instrument: String,
    desk: TradeDeskViewModel,
    close: () -> Unit,
    submit: () -> Unit,
) {
    var remaining by remember(confirmation) { mutableLongStateOf(desk.remainingMs(confirmation)) }
    LaunchedEffect(confirmation) {
        while (true) {
            remaining = desk.remainingMs(confirmation)
            if (remaining == 0L) break
            delay(remaining.coerceAtMost(100L))
        }
    }
    val colors = HarborTheme.colors
    val expired = remaining == 0L
    TradeSheet("委托二次确认") {
        PreviewSummary(confirmation.preview, instrument)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            TradeText(
                if (expired) "确认已过期，请重新核对" else "剩余 ${(remaining + 999) / 1000} 秒",
                12, color = if (expired) colors.warn else colors.inkSecondary, maxLines = 1,
            )
            TradeProgress(remaining.toFloat() / CONFIRMATION_MS, color = colors.warn)
        }
        SheetActions("返回修改", close, "确认提交", submit, confirmation.preview.side.tint(), enabled = !expired)
    }
}

@Composable
private fun PreviewSummary(preview: OrderPreview, instrument: String) {
    val colors = HarborTheme.colors
    Column(
        Modifier.fillMaxWidth().background(colors.sunken, RoundedCornerShape(12.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SheetValue("标的", instrument)
        SheetValue("方向", "限价${stringResource(preview.side.labelRes())}", preview.side.tint())
        SheetValue("限价", "HKD ${preview.limitPrice}")
        SheetValue("股数", "${preview.quantity} 股")
        SheetValue("预估成交额", "HKD ${preview.notional}")
        SheetValue("预估佣金", "HKD ${preview.estimatedFee}")
        HorizontalDivider(color = colors.divider)
        SheetValue(if (preview.side == OrderSide.BUY) "预估总支出" else "预估净收入", "HKD ${preview.estimatedTotal}")
        SheetValue("有效类型", if (preview.timeInForce == "DAY") "当日有效" else preview.timeInForce)
    }
}

@Composable
private fun SheetValue(label: String, value: String, tint: ComposeColor = HarborTheme.colors.ink) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        TradeText(label, 13, color = HarborTheme.colors.inkMuted)
        TradeText(value, 13, color = tint, weight = FontWeight.Bold)
    }
}

@Composable
private fun SheetActions(
    left: String,
    leftAction: () -> Unit,
    right: String? = null,
    rightAction: () -> Unit = {},
    tint: ComposeColor = HarborTheme.colors.accent,
    enabled: Boolean = true,
    busy: Boolean = false,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TradeAction(left, leftAction, Modifier.weight(1f), height = 38.dp, radius = 10.dp, size = 13, enabled = !busy)
        if (right != null) {
            TradeAction(right, rightAction, Modifier.weight(1.6f), background = tint, color = HarborTheme.colors.onAccent,
                height = 38.dp, radius = 10.dp, size = 13, enabled = enabled && !busy)
        }
    }
}

@Composable
private fun SubmittedReceipt(order: Order, close: () -> Unit, openOrder: () -> Unit) {
    TradeSheet("委托已受理") {
        SheetValue("状态", stringResource(order.status.labelRes()))
        SheetValue("成交进度", stringResource(DesignR.string.order_progress, order.filledQuantity, order.quantity))
        SheetActions("完成", close, stringResource(DesignR.string.trade_view_order), openOrder)
    }
}

@Composable
private fun PendingReceipt(
    clientOrderId: String,
    outcome: PendingRecoveryOutcome?,
    busy: Boolean,
    close: () -> Unit,
    recover: () -> Unit,
    openOrder: (Order) -> Unit,
) {
    val context = LocalContext.current
    val order = when (outcome) {
        is PendingRecoveryOutcome.Recovered -> outcome.order
        is PendingRecoveryOutcome.Retried -> outcome.order
        else -> null
    }
    TradeSheet(if (outcome == null) "提交结果确认中" else context.recoveryMessage(outcome)) {
        val canRetry = outcome == null || outcome is PendingRecoveryOutcome.StillUncertain
        if (canRetry) {
            TradeText(stringResource(DesignR.string.trade_pending_hint), 13)
            TradeText(clientOrderId, 11, color = HarborTheme.colors.inkMuted)
        }
        order?.let { SheetValue("状态", stringResource(it.status.labelRes())) }
        when {
            order != null -> SheetActions("完成", close, stringResource(DesignR.string.trade_view_order), { openOrder(order) })
            canRetry -> SheetActions("稍后处理", close, if (busy) "正在查单…" else "立即查单", recover, busy = busy)
            else -> SheetActions("完成", close)
        }
    }
}

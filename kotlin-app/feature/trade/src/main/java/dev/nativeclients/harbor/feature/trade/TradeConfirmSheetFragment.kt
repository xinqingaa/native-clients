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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.nativeclients.harbor.core.design.HarborHeading
import dev.nativeclients.harbor.core.design.HarborHost
import dev.nativeclients.harbor.core.design.HarborTheme
import dev.nativeclients.harbor.core.design.HarborValue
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

            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = HarborTheme.colors.raised,
                contentColor = HarborTheme.colors.ink,
                shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
            ) {
                Column(
                    Modifier.navigationBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val uncertain = (receipt as? OrderSubmitOutcome.Uncertain)?.intent
                    val clientOrderId = uncertain?.clientOrderId ?: confirmation?.clientOrderId
                    val submittedOrder = (receipt as? OrderSubmitOutcome.Submitted)?.order
                        ?: clientOrderId?.let { key -> orders?.items?.firstOrNull { it.clientOrderId == key } }
                    val hasPendingIntent = uncertain != null || pending.any { it.clientOrderId == clientOrderId }
                    when {
                        confirmation != null && user?.user?.id != confirmation.userId -> {
                            Text("正在恢复交易会话…")
                            TextButton(onClick = ::close) { Text("返回草稿") }
                        }
                        state.submitting -> {
                            HarborHeading("正在提交委托…")
                            confirmation?.preview?.let { preview ->
                                val name = catalog.firstOrNull { it.id == preview.instrumentId }?.name
                                PreviewSummary(preview, name ?: preview.instrumentId)
                            }
                        }
                        clientOrderId != null && (state.recovering || state.recovery != null ||
                            (submittedOrder == null && hasPendingIntent)) -> {
                            PendingReceipt(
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
                        }
                        submittedOrder != null -> {
                            val latest = orders?.items?.firstOrNull { it.id == submittedOrder.id } ?: submittedOrder
                            SubmittedReceipt(latest, ::close) {
                                close()
                                host.navigator.openOrderDetail(latest.id)
                            }
                        }
                        receipt is OrderSubmitOutcome.Rejected -> {
                            HarborHeading("委托未受理")
                            Text(receipt.message, color = MaterialTheme.colorScheme.error)
                            TextButton(onClick = ::close) { Text("返回修改") }
                        }
                        receipt == OrderSubmitOutcome.SessionEnded -> {
                            Text(stringResource(DesignR.string.trade_session_ended))
                            TextButton(onClick = ::close) { Text("返回草稿") }
                        }
                        confirmation != null -> {
                            HarborHeading("核对委托")
                            val preview = confirmation.preview
                            PreviewSummary(preview, catalog.firstOrNull { it.id == preview.instrumentId }?.name
                                ?: preview.instrumentId)
                            ConfirmationControls(confirmation, desk, ::close) {
                                desk.submit(trade, session)
                                if (desk.state.value.submitting) isCancelable = false
                            }
                        }
                    }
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
private fun PreviewSummary(preview: OrderPreview, instrument: String) {
    HarborValue("标的", instrument)
    HarborValue("方向", stringResource(preview.side.labelRes()))
    HarborValue("限价", "HKD ${preview.limitPrice}")
    HarborValue("数量", "${preview.quantity} 股")
    HarborValue("预估成交额", "HKD ${preview.notional}")
    HarborValue("预估佣金", "HKD ${preview.estimatedFee}")
    HarborValue(if (preview.side == OrderSide.BUY) "预估总支出" else "预估净收入", "HKD ${preview.estimatedTotal}")
    HarborValue("有效类型", if (preview.timeInForce == "DAY") "当日有效" else preview.timeInForce)
}

@Composable
private fun ConfirmationControls(
    confirmation: ActiveConfirmation,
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
    val expired = remaining == 0L
    Text(
        if (expired) "确认已过期，请重新核对" else "剩余 ${(remaining + 999) / 1000} 秒",
        color = if (expired) MaterialTheme.colorScheme.error else HarborTheme.colors.inkSecondary,
    )
    LinearProgressIndicator(progress = { remaining.toFloat() / CONFIRMATION_MS }, modifier = Modifier.fillMaxWidth())
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        TextButton(onClick = close) { Text("返回草稿") }
        Button(onClick = submit, enabled = !expired) { Text("确认下单") }
    }
}

@Composable
private fun SubmittedReceipt(order: Order, close: () -> Unit, openOrder: () -> Unit) {
    HarborHeading("委托已受理")
    HarborValue("状态", stringResource(order.status.labelRes()))
    HarborValue("成交进度", stringResource(DesignR.string.order_progress, order.filledQuantity, order.quantity))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        TextButton(onClick = close) { Text("完成") }
        Button(onClick = openOrder) { Text(stringResource(DesignR.string.trade_view_order)) }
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
    HarborHeading(if (outcome == null) "待确认委托" else context.recoveryMessage(outcome))
    if (outcome == null || outcome is PendingRecoveryOutcome.StillUncertain) {
        Text(stringResource(DesignR.string.trade_pending_hint))
        Text("委托号末段 ${clientOrderId.takeLast(8)}", color = HarborTheme.colors.inkSecondary)
    }
    order?.let { HarborValue("状态", stringResource(it.status.labelRes())) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        val canRetry = outcome == null || outcome is PendingRecoveryOutcome.StillUncertain
        TextButton(onClick = close, enabled = !busy) { Text(if (canRetry) "稍后处理" else "完成") }
        if (order != null) {
            Button(onClick = { openOrder(order) }) { Text(stringResource(DesignR.string.trade_view_order)) }
        } else if (canRetry) {
            Button(enabled = !busy, onClick = recover) { Text(if (busy) "正在查单…" else "立即查单") }
        }
    }
}

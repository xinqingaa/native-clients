package dev.nativeclients.harbor.feature.trade

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.getValue
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dev.nativeclients.harbor.core.design.HarborHost
import dev.nativeclients.harbor.core.design.composeContent
import dev.nativeclients.harbor.core.model.SessionState
import dev.nativeclients.harbor.core.model.TradeDraftRequest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

class TradeDeskFragment : Fragment() {
    internal val desk by viewModels<TradeDeskViewModel>()

    fun applyPrefill(request: TradeDraftRequest) {
        // Navigation from the account shortcut carries no instrument or draft changes.
        if (request.instrumentId.isEmpty()) return
        val market = (requireActivity() as HarborHost).dependencies.market
        val price = request.limitPrice ?: market.state.value.quotes[request.instrumentId]?.price
        desk.applyPrefill(request.instrumentId, request.side, price)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val session = (requireActivity() as HarborHost).dependencies.session
        lifecycleScope.launch { session.sessionState.collect(desk::observeSession) }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val host = requireActivity() as HarborHost
        val dependencies = host.dependencies
        return composeContent(dependencies.preferences) {
            val identity by dependencies.session.sessionState.collectAsStateWithLifecycle()
            val state by desk.state.collectAsStateWithLifecycle()
            val user = identity as? SessionState.Authenticated
            TradeDeskScreen(host, desk, state, user)
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val session = (requireActivity() as HarborHost).dependencies.session
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                combine(desk.state, session.sessionState) { state, identity ->
                    val user = (identity as? SessionState.Authenticated)?.user
                    state.confirmation?.takeIf { it.userId == user?.id }?.clientOrderId
                }.distinctUntilChanged().collect { clientOrderId ->
                    if (clientOrderId == null) return@collect
                    val manager = childFragmentManager
                    if (!manager.isStateSaved && manager.findFragmentByTag(CONFIRM) == null) {
                        TradeConfirmSheetFragment().show(manager, CONFIRM)
                    }
                }
            }
        }
    }

    private companion object {
        const val CONFIRM = "tradeConfirm"
    }
}

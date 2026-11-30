package dev.nativeclients.harbor.feature.account

import android.os.Bundle
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dev.nativeclients.harbor.core.design.HarborHost
import dev.nativeclients.harbor.core.design.changeColor
import dev.nativeclients.harbor.core.design.signed
import dev.nativeclients.harbor.core.model.AccountSnapshot
import dev.nativeclients.harbor.core.model.Instrument
import dev.nativeclients.harbor.core.model.PriceColorScheme
import dev.nativeclients.harbor.core.model.SessionState
import dev.nativeclients.harbor.feature.account.databinding.FragmentAccountBinding
import dev.nativeclients.harbor.feature.account.databinding.RowPositionBinding
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class AccountFragment : Fragment(R.layout.fragment_account) {
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val binding = FragmentAccountBinding.bind(view)
        val host = requireActivity() as HarborHost
        val dependencies = host.dependencies
        val session = dependencies.session
        val owner = viewLifecycleOwner
        ViewCompat.setAccessibilityHeading(binding.heading, true)
        binding.settings.setOnClickListener { host.navigator.openSettings() }
        binding.login.setOnClickListener { host.navigator.openAuth() }
        binding.demo.setOnClickListener {
            binding.demo.isEnabled = false
            binding.login.isEnabled = false
            binding.guestError.isVisible = false
            owner.lifecycleScope.launch {
                try {
                    session.loginDemo()
                    binding.guestError.text = session.sessionError.value
                    binding.guestError.isVisible = session.sessionError.value != null
                } finally {
                    binding.demo.isEnabled = true
                    binding.login.isEnabled = true
                }
            }
        }
        binding.refresh.setOnClickListener {
            binding.refresh.isEnabled = false
            owner.lifecycleScope.launch {
                try {
                    session.refreshPrivateSnapshots()
                } finally {
                    binding.refresh.isEnabled = true
                }
            }
        }
        val privateAccount = combine(
            session.sessionState, session.account, session.privateStale, session.sessionError,
            ::AccountState,
        )
        owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(
                    privateAccount,
                    dependencies.market.state.map { it.catalog }.distinctUntilChanged(),
                    dependencies.preferences.priceColorScheme,
                ) { state, catalog, scheme -> Triple(state, catalog, scheme) }.collect { (state, catalog, scheme) ->
                    val user = (state.session as? SessionState.Authenticated)?.user
                    binding.guest.isVisible = user == null
                    binding.member.isVisible = user != null
                    if (user == null) {
                        binding.positionList.removeAllViews()
                        binding.profile.text = null
                        return@collect
                    }

                    binding.guestError.isVisible = false
                    binding.profile.text = listOf(user.name, user.email)
                        .filter(String::isNotBlank).distinct().joinToString("\n")
                    val snapshot = state.snapshot
                    binding.accountStatus.text = when {
                        state.stale && snapshot != null -> getText(R.string.account_cached)
                        state.error != null -> state.error
                        snapshot == null -> getText(R.string.account_loading)
                        else -> null
                    }
                    binding.accountStatus.isVisible = !binding.accountStatus.text.isNullOrEmpty()
                    binding.assets.isVisible = snapshot != null
                    binding.noPositions.isVisible = snapshot?.positions?.isEmpty() == true
                    if (snapshot != null) binding.renderAssets(snapshot, scheme)
                    binding.renderPositions(snapshot, catalog, scheme, host.navigator::openDetail)
                }
            }
        }
    }

    private fun FragmentAccountBinding.renderAssets(snapshot: AccountSnapshot, scheme: PriceColorScheme) {
        total.text = getString(R.string.money_with_currency, snapshot.totalAssets, snapshot.currency)
        daily.text = getString(R.string.daily_pnl, signed(snapshot.dailyPnL))
        daily.setTextColor(requireContext().changeColor(snapshot.dailyPnL.toBigDecimal().signum(), scheme))
        unrealized.text = getString(R.string.unrealized_pnl, signed(snapshot.unrealizedPnL))
        unrealized.setTextColor(requireContext().changeColor(snapshot.unrealizedPnL.toBigDecimal().signum(), scheme))
        assetBreakdown.text = getString(
            R.string.asset_breakdown, snapshot.cash, snapshot.availableCash, snapshot.frozenCash, snapshot.marketValue,
        )
    }

    private fun FragmentAccountBinding.renderPositions(
        snapshot: AccountSnapshot?,
        catalog: List<Instrument>,
        scheme: PriceColorScheme,
        open: (Instrument) -> Unit,
    ) {
        val positions = snapshot?.positions.orEmpty()
        val instruments = catalog.associateBy(Instrument::id)
        positions.forEachIndexed { index, position ->
            val row = positionList.getChildAt(index)?.let(RowPositionBinding::bind)
                ?: RowPositionBinding.inflate(layoutInflater, positionList, true)
            val instrument = instruments[position.instrumentId]
            row.instrument.text = instrument?.let { getString(R.string.position_instrument, it.name, it.symbol) }
                ?: position.instrumentId
            row.quantity.text = getString(
                R.string.position_quantity, position.quantity, position.availableQuantity, position.averageCost,
            )
            row.pnl.text = getString(R.string.position_pnl, signed(position.unrealizedPnL))
            row.pnl.setTextColor(requireContext().changeColor(position.unrealizedPnL.toBigDecimal().signum(), scheme))
            row.root.setOnClickListener(if (instrument == null) null else View.OnClickListener { open(instrument) })
            row.root.isClickable = instrument != null
        }
        if (positionList.childCount > positions.size) {
            positionList.removeViews(positions.size, positionList.childCount - positions.size)
        }
    }

    private data class AccountState(
        val session: SessionState,
        val snapshot: AccountSnapshot?,
        val stale: Boolean,
        val error: String?,
    )
}

package dev.nativeclients.harbor.ui

import android.content.res.ColorStateList
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.fragment.app.commitNow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dev.nativeclients.harbor.HarborApplication
import dev.nativeclients.harbor.R
import dev.nativeclients.harbor.core.design.HarborHost
import dev.nativeclients.harbor.core.design.afterNextDraw
import dev.nativeclients.harbor.core.model.HarborNavigator
import dev.nativeclients.harbor.core.model.Instrument
import dev.nativeclients.harbor.core.model.OrderSide
import dev.nativeclients.harbor.core.model.SessionState
import dev.nativeclients.harbor.core.model.ThemeMode
import dev.nativeclients.harbor.core.model.TradeDraftRequest
import dev.nativeclients.harbor.core.model.isActive
import dev.nativeclients.harbor.databinding.ActivityMainBinding
import dev.nativeclients.harbor.feature.account.AccountFragment
import dev.nativeclients.harbor.feature.account.AuthFragment
import dev.nativeclients.harbor.feature.account.OrderDetailFragment
import dev.nativeclients.harbor.feature.account.SettingsFragment
import dev.nativeclients.harbor.feature.community.CommunityFragment
import dev.nativeclients.harbor.feature.market.DetailFragment
import dev.nativeclients.harbor.feature.market.ManageWatchlistFragment
import dev.nativeclients.harbor.feature.market.MarketFragment
import dev.nativeclients.harbor.feature.market.SearchFragment
import dev.nativeclients.harbor.feature.market.WatchlistFragment
import dev.nativeclients.harbor.feature.trade.TradeDeskFragment
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import dev.nativeclients.harbor.core.design.R as DesignR

internal enum class HarborTab {
    WATCH, MARKET, TRADE, COMMUNITY, ACCOUNT;

    fun createPage(): Fragment = when (this) {
        WATCH -> WatchlistFragment()
        MARKET -> MarketFragment()
        COMMUNITY -> CommunityFragment()
        TRADE -> TradeDeskFragment()
        ACCOUNT -> AccountFragment()
    }
}

class MainActivity : AppCompatActivity(), HarborHost, HarborNavigator {
    private val container get() = (application as HarborApplication).container
    override val dependencies get() = container
    private val navigation by lazy { ViewModelProvider(this)[HarborNavigation::class.java] }
    override val navigator: HarborNavigator get() = navigation
    override val devToolsEntry get() = container.devToolsEntry
    private lateinit var binding: ActivityMainBinding
    private var tab = HarborTab.WATCH

    override fun onCreate(savedInstanceState: Bundle?) {
        container.startupTracker.markActivityCreate()
        super.onCreate(savedInstanceState)
        navigation.activity = this
        val navigationScrim = getColor(DesignR.color.surface)
        enableEdgeToEdge(navigationBarStyle = SystemBarStyle.auto(navigationScrim, navigationScrim))
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.updatePadding(left = safe.left, top = safe.top, right = safe.right, bottom = safe.bottom)
            insets
        }
        binding.watchTab.setOnClickListener { selectTab(HarborTab.WATCH) }
        binding.marketTab.setOnClickListener { selectTab(HarborTab.MARKET) }
        binding.communityTab.setOnClickListener { selectTab(HarborTab.COMMUNITY) }
        binding.tradeTab.setOnClickListener { selectTab(HarborTab.TRADE) }
        binding.accountTab.setOnClickListener { selectTab(HarborTab.ACCOUNT) }

        tab = savedInstanceState?.getString(SELECTED_TAB)?.let(HarborTab::valueOf) ?: HarborTab.WATCH
        if (currentHost() == null) attachTab(tab)
        renderRoute()
        supportFragmentManager.setFragmentResultListener(AuthFragment.RESULT, this) { _, result ->
            val action = navigation.pendingAuthAction
            navigation.pendingAuthAction = null
            if (result.getBoolean(AuthFragment.AUTHENTICATED)) action?.invoke()
        }
        lifecycleScope.launch {
            dependencies.preferences.themeMode.collect { mode ->
                AppCompatDelegate.setDefaultNightMode(
                    when (mode) {
                        ThemeMode.SYSTEM -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                        ThemeMode.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
                        ThemeMode.DARK -> AppCompatDelegate.MODE_NIGHT_YES
                    },
                )
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(dependencies.trade.orders, dependencies.trade.pendingIntents) { orders, pending ->
                    orders?.items.orEmpty().count { it.status.isActive } + pending.size
                }.collect { count ->
                    binding.tradeBadge.isVisible = count > 0
                    binding.tradeBadge.text = count.toString()
                    binding.tradeTab.contentDescription = if (count > 0) {
                        getString(DesignR.string.trade_tab_count, count)
                    } else getText(DesignR.string.trade)
                }
            }
        }
        binding.root.afterNextDraw {
            if (!isDestroyed) container.startupGraph.onFirstFrame()
        }
        if (devToolsEntry.isAvailable) devToolsEntry.installHud(binding.hud, this)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(SELECTED_TAB, tab.name)
        super.onSaveInstanceState(outState)
    }

    override fun onStart() {
        super.onStart()
        container.startupGraph.setForeground(true)
    }

    override fun onStop() {
        container.startupGraph.setForeground(false)
        super.onStop()
    }

    override fun onDestroy() {
        if (navigation.activity === this) navigation.activity = null
        super.onDestroy()
    }

    override fun openAuth(onAuthenticated: (() -> Unit)?) {
        val manager = supportFragmentManager
        if (manager.isStateSaved || manager.findFragmentByTag(AUTH) != null) return
        if (dependencies.session.sessionState.value is SessionState.Authenticated) {
            onAuthenticated?.invoke()
            return
        }
        navigation.pendingAuthAction = onAuthenticated
        AuthFragment().showNow(manager, AUTH)
    }

    override fun openManageWatchlist() {
        if (dependencies.session.sessionState.value is SessionState.Authenticated) {
            currentHost()?.push(ManageWatchlistFragment())
        }
    }

    override fun openTrade(instrumentId: String, side: OrderSide, limitPrice: String?) {
        if (supportFragmentManager.isStateSaved) return
        if (tab != HarborTab.TRADE) attachTab(HarborTab.TRADE)
        val host = currentHost()
        host?.backToRoot()
        (host?.currentPage as? TradeDeskFragment)?.applyPrefill(TradeDraftRequest(instrumentId, side, limitPrice))
        renderRoute()
    }

    override fun openOrderDetail(orderId: String) {
        currentHost()?.push(OrderDetailFragment.forOrder(orderId))
    }

    override fun openDetail(instrument: Instrument) {
        currentHost()?.push(DetailFragment.forInstrument(instrument))
    }

    override fun openSearch(browse: Boolean) {
        currentHost()?.push(SearchFragment.create(browse))
    }

    override fun openSettings() {
        currentHost()?.push(SettingsFragment())
    }

    override fun openDevTools() {
        if (!devToolsEntry.isAvailable || supportFragmentManager.isStateSaved) return
        val host = currentHost() ?: return
        val page = devToolsEntry.createDevToolsFragment() ?: return
        if (host.currentPage?.javaClass != page.javaClass) host.push(page)
    }

    override fun showMarketTab() = showTabRoot(HarborTab.MARKET)
    override fun showCommunityTab() = showTabRoot(HarborTab.COMMUNITY)

    override fun onWatchlistDrawn() {
        if (container.startupTracker.markTtfd()) reportFullyDrawn()
    }

    override fun showNotice(@StringRes title: Int, @StringRes message: Int) {
        if (supportFragmentManager.isStateSaved) return
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton(DesignR.string.understood, null)
            .show()
    }

    private fun selectTab(next: HarborTab) {
        if (supportFragmentManager.isStateSaved) return
        if (tab == next) {
            currentHost()?.backToRoot()
        } else {
            attachTab(next)
        }
        renderRoute()
    }

    private fun showTabRoot(next: HarborTab) {
        if (supportFragmentManager.isStateSaved) return
        if (tab != next) attachTab(next)
        currentHost()?.backToRoot()
        renderRoute()
    }

    private fun attachTab(next: HarborTab) {
        val previous = currentHost()
        tab = next
        val existing = currentHost()
        val target = existing ?: TabHostFragment.create(next)
        supportFragmentManager.commitNow {
            setReorderingAllowed(true)
            previous?.let {
                hide(it)
                setMaxLifecycle(it, Lifecycle.State.CREATED)
            }
            if (existing == null) add(R.id.content, target, next.name)
            else show(target)
            setMaxLifecycle(target, Lifecycle.State.RESUMED)
            setPrimaryNavigationFragment(target)
        }
    }

    private fun currentHost(): TabHostFragment? =
        supportFragmentManager.findFragmentByTag(tab.name) as? TabHostFragment

    internal fun routeChanged(host: TabHostFragment) {
        if (host === currentHost()) renderRoute()
    }

    override fun onCommunityAppearanceChanged() = renderRoute()

    private fun renderRoute() {
        val page = currentHost()?.currentPage
        container.market.selectChart((page as? DetailFragment)?.selection)
        binding.dock.isVisible = page !is DetailFragment && page !is SearchFragment && page !is ManageWatchlistFragment
        val roadshow = (page as? CommunityFragment)?.isRoadshowSelected == true
        binding.root.setBackgroundColor(getColor(if (roadshow) DesignR.color.roadshow_stage else DesignR.color.surface))
        if (roadshow) binding.dock.setBackgroundColor(getColor(DesignR.color.roadshow_dock))
        else binding.dock.setBackgroundResource(DesignR.drawable.footer_surface)
        val light = resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK ==
            android.content.res.Configuration.UI_MODE_NIGHT_NO
        androidx.core.view.WindowCompat.getInsetsController(window, binding.root).apply {
            isAppearanceLightStatusBars = light && !roadshow
            isAppearanceLightNavigationBars = light && !roadshow
        }
        val tabs = listOf(
            binding.watchTab to binding.watchLabel,
            binding.marketTab to binding.marketLabel,
            binding.tradeTab to binding.tradeLabel,
            binding.communityTab to binding.communityLabel,
            binding.accountTab to binding.accountLabel,
        )
        tabs.forEachIndexed { index, (button, label) ->
            val active = index == tab.ordinal
            button.isSelected = active
            val color = if (roadshow) {
                if (active) DesignR.color.roadshow_white else DesignR.color.roadshow_dock_idle
            } else if (active) DesignR.color.accent else DesignR.color.ink_muted
            val tint = ColorStateList.valueOf(getColor(color))
            label.compoundDrawableTintList = tint
            label.setTextColor(tint)
        }
    }

    private companion object {
        const val SELECTED_TAB = "selectedTab"
        const val AUTH = "auth"
    }
}

// Pending callbacks can keep this navigator across Activity recreation.
internal class HarborNavigation : ViewModel(), HarborNavigator {
    var activity: MainActivity? = null
    var pendingAuthAction: (() -> Unit)? = null

    override fun openTrade(instrumentId: String, side: OrderSide, limitPrice: String?) {
        activity?.openTrade(instrumentId, side, limitPrice)
    }

    override fun openOrderDetail(orderId: String) { activity?.openOrderDetail(orderId) }
    override fun openDetail(instrument: Instrument) { activity?.openDetail(instrument) }
    override fun openSearch(browse: Boolean) { activity?.openSearch(browse) }
    override fun openAuth(onAuthenticated: (() -> Unit)?) { activity?.openAuth(onAuthenticated) }
    override fun openManageWatchlist() { activity?.openManageWatchlist() }
    override fun openSettings() { activity?.openSettings() }
    override fun openDevTools() { activity?.openDevTools() }
    override fun showNotice(title: Int, message: Int) { activity?.showNotice(title, message) }
}

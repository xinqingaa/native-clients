package dev.nativeclients.harbor.ui

import android.content.res.ColorStateList
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.fragment.app.commit
import androidx.fragment.app.commitNow
import androidx.lifecycle.Lifecycle
import dev.nativeclients.harbor.HarborApplication
import dev.nativeclients.harbor.R
import dev.nativeclients.harbor.core.design.HarborHost
import dev.nativeclients.harbor.core.design.afterNextDraw
import dev.nativeclients.harbor.core.model.HarborNavigator
import dev.nativeclients.harbor.core.model.Instrument
import dev.nativeclients.harbor.databinding.ActivityMainBinding
import dev.nativeclients.harbor.feature.account.AccountFragment
import dev.nativeclients.harbor.feature.account.SettingsFragment
import dev.nativeclients.harbor.feature.community.CommunityFragment
import dev.nativeclients.harbor.feature.market.DetailFragment
import dev.nativeclients.harbor.feature.market.MarketFragment
import dev.nativeclients.harbor.feature.market.SearchFragment
import dev.nativeclients.harbor.feature.market.WatchlistFragment
import dev.nativeclients.harbor.feature.trade.TradeDeskFragment
import dev.nativeclients.harbor.core.design.R as DesignR

internal enum class HarborTab {
    WATCH, MARKET, COMMUNITY, TRADE, ACCOUNT;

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
    override val navigator: HarborNavigator get() = this
    override val devToolsEntry get() = container.devToolsEntry
    private lateinit var binding: ActivityMainBinding
    private var tab = HarborTab.WATCH

    override fun onCreate(savedInstanceState: Bundle?) {
        container.startupTracker.markActivityCreate()
        super.onCreate(savedInstanceState)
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
        devToolsEntry.createDevToolsFragment()?.let { currentHost()?.push(it) }
    }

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

    private fun renderRoute() {
        val page = currentHost()?.currentPage
        container.market.selectChart((page as? DetailFragment)?.selection)
        binding.dock.isVisible = page !is SearchFragment
        val tabs = listOf(binding.watchTab, binding.marketTab, binding.communityTab, binding.tradeTab, binding.accountTab)
        tabs.forEachIndexed { index, button ->
            val active = index == tab.ordinal
            button.isSelected = active
            button.setBackgroundResource(if (active) DesignR.drawable.dock_selected else android.R.color.transparent)
            val tint = ColorStateList.valueOf(getColor(if (active) DesignR.color.accent else DesignR.color.ink_secondary))
            button.compoundDrawableTintList = tint
            button.setTextColor(tint)
        }
        binding.watchTab.setCompoundDrawablesRelativeWithIntrinsicBounds(
            0,
            if (tab == HarborTab.WATCH) DesignR.drawable.ic_star_filled else DesignR.drawable.ic_star,
            0,
            0,
        )
    }

    private companion object {
        const val SELECTED_TAB = "selectedTab"
    }
}

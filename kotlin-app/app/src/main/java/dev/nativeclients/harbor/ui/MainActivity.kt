package dev.nativeclients.harbor.ui

import android.content.res.ColorStateList
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.fragment.app.commit
import androidx.fragment.app.commitNow
import androidx.lifecycle.Lifecycle
import dev.nativeclients.harbor.R
import dev.nativeclients.harbor.databinding.ActivityMainBinding
import dev.nativeclients.harbor.market.Instrument
import dev.nativeclients.harbor.market.MarketViewModel

internal enum class HarborTab {
    WATCH, MARKET, ACCOUNT;

    fun createPage(): Fragment = when (this) {
        WATCH -> WatchlistFragment()
        MARKET -> MarketFragment()
        ACCOUNT -> AccountFragment()
    }
}

class MainActivity : AppCompatActivity() {
    private val market: MarketViewModel by viewModels()
    private lateinit var binding: ActivityMainBinding
    private var tab = HarborTab.WATCH
    private var dockBesideTrade = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val navigationScrim = getColor(R.color.surface)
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
        binding.accountTab.setOnClickListener { selectTab(HarborTab.ACCOUNT) }
        binding.trade.setOnClickListener { showGuestGate(R.string.trade, R.string.trade_gate) }

        tab = savedInstanceState?.getString(SELECTED_TAB)?.let(HarborTab::valueOf) ?: HarborTab.WATCH
        if (currentHost() == null) attachTab(tab)
        renderRoute()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(SELECTED_TAB, tab.name)
        super.onSaveInstanceState(outState)
    }

    override fun onStart() {
        super.onStart()
        market.setForeground(true)
    }

    override fun onStop() {
        market.setForeground(false)
        super.onStop()
    }

    internal fun openDetail(instrument: Instrument) {
        currentHost()?.push(DetailFragment.forInstrument(instrument))
    }

    internal fun openSearch(browse: Boolean = false) {
        currentHost()?.push(SearchFragment.create(browse))
    }

    internal fun showGuestGate(@StringRes title: Int, @StringRes message: Int) {
        if (supportFragmentManager.isStateSaved) return
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton(R.string.understood, null)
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
        val detail = page as? DetailFragment
        market.selectChart(detail?.selection)
        binding.dock.isVisible = page !is SearchFragment
        binding.trade.isVisible = detail != null
        val besideTrade = detail != null
        if (dockBesideTrade != besideTrade) {
            dockBesideTrade = besideTrade
            binding.tabs.updateLayoutParams<FrameLayout.LayoutParams> {
                gravity = if (besideTrade) Gravity.START else Gravity.CENTER_HORIZONTAL
                marginStart = if (besideTrade) resources.getDimensionPixelSize(R.dimen.screen_gutter) else 0
            }
        }
        val tabs = listOf(binding.watchTab, binding.marketTab, binding.accountTab)
        tabs.forEachIndexed { index, button ->
            val active = index == tab.ordinal
            button.isSelected = active
            button.setBackgroundResource(if (active) R.drawable.dock_selected else android.R.color.transparent)
            button.imageTintList = ColorStateList.valueOf(getColor(if (active) R.color.accent else R.color.ink_secondary))
        }
        binding.watchTab.setImageResource(if (tab == HarborTab.WATCH) R.drawable.ic_star_filled else R.drawable.ic_star)
    }

    private companion object {
        const val SELECTED_TAB = "selectedTab"
    }
}

class TabHostFragment : Fragment(R.layout.fragment_tab_host) {
    internal val currentPage: Fragment?
        get() = childFragmentManager.findFragmentById(R.id.tab_content)
    private val backStackChanged = androidx.fragment.app.FragmentManager.OnBackStackChangedListener {
        (activity as? MainActivity)?.routeChanged(this)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        childFragmentManager.addOnBackStackChangedListener(backStackChanged)
        if (currentPage == null) {
            val tab = HarborTab.valueOf(requireNotNull(requireArguments().getString(TAB)))
            childFragmentManager.commitNow {
                setReorderingAllowed(true)
                replace(R.id.tab_content, tab.createPage())
            }
        }
    }

    override fun onDestroyView() {
        childFragmentManager.removeOnBackStackChangedListener(backStackChanged)
        super.onDestroyView()
    }

    internal fun push(page: Fragment) {
        val manager = childFragmentManager
        if (manager.isStateSaved) return
        manager.commit {
            setReorderingAllowed(true)
            replace(R.id.tab_content, page)
            addToBackStack(null)
        }
        manager.executePendingTransactions()
    }

    internal fun backToRoot() {
        val manager = childFragmentManager
        if (!manager.isStateSaved && manager.backStackEntryCount > 0) {
            manager.popBackStackImmediate(null, androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE)
        }
    }

    companion object {
        private const val TAB = "tab"

        internal fun create(tab: HarborTab) = TabHostFragment().apply {
            arguments = Bundle().apply { putString(TAB, tab.name) }
        }
    }
}

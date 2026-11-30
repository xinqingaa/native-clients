package dev.nativeclients.harbor.ui

import android.os.Bundle
import android.view.View
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.fragment.app.commit
import androidx.fragment.app.commitNow
import dev.nativeclients.harbor.R

class TabHostFragment : Fragment(R.layout.fragment_tab_host) {
    internal val currentPage: Fragment?
        get() = childFragmentManager.findFragmentById(R.id.tab_content)
    private val backStackChanged = FragmentManager.OnBackStackChangedListener {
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
            manager.popBackStackImmediate(null, FragmentManager.POP_BACK_STACK_INCLUSIVE)
        }
    }

    companion object {
        private const val TAB = "tab"

        internal fun create(tab: HarborTab) = TabHostFragment().apply {
            arguments = Bundle().apply { putString(TAB, tab.name) }
        }
    }
}

package dev.nativeclients.harbor.core.design

import android.view.ViewGroup
import androidx.annotation.StringRes
import androidx.fragment.app.Fragment
import androidx.lifecycle.LifecycleOwner
import dev.nativeclients.harbor.core.model.AppDependencies
import dev.nativeclients.harbor.core.model.DevToolsBridge
import dev.nativeclients.harbor.core.model.HarborNavigator

interface HarborHost {
    val navigator: HarborNavigator
    val dependencies: AppDependencies
    val devToolsEntry: DevToolsEntry
    fun showMarketTab()
    fun showCommunityTab()
    fun onWatchlistDrawn()
    fun onCommunityAppearanceChanged() = Unit
}

interface DevToolsEntry : DevToolsBridge {
    @get:StringRes
    val label: Int? get() = null

    fun createDevToolsFragment(): Fragment?
    fun installHud(container: ViewGroup, owner: LifecycleOwner) {}
}

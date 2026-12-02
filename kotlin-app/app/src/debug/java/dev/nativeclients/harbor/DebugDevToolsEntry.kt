package dev.nativeclients.harbor

import android.view.ViewGroup
import androidx.lifecycle.LifecycleOwner
import dev.nativeclients.harbor.core.design.DevToolsEntry
import dev.nativeclients.harbor.core.network.FaultsApi
import dev.nativeclients.harbor.feature.community.CommunityLab
import dev.nativeclients.harbor.feature.devtools.DevToolsDependencies
import dev.nativeclients.harbor.feature.devtools.DevToolsFragment
import dev.nativeclients.harbor.feature.devtools.LabSwitch
import dev.nativeclients.harbor.feature.devtools.MainThreadStallWatchdog
import dev.nativeclients.harbor.feature.devtools.installDebugHud
import dev.nativeclients.harbor.feature.devtools.installStrictMode
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import dev.nativeclients.harbor.feature.devtools.R as DevToolsR

internal fun createDevToolsEntry(
    container: AppContainer,
    origin: () -> HttpUrl?,
    client: () -> OkHttpClient,
): DevToolsEntry = DebugDevToolsEntry(container, origin, client)

internal class DebugDevToolsEntry(
    private val container: AppContainer,
    origin: () -> HttpUrl?,
    client: () -> OkHttpClient,
) : DevToolsEntry, DevToolsDependencies {
    init {
        installStrictMode()
    }

    override val mainThreadStalls = MainThreadStallWatchdog().apply { start() }.snapshot
    override var nativeChartEnabled: Boolean
        get() = container.nativeChartEnabled
        set(value) { container.nativeChartEnabled = value }
    override val baseUrl by lazy { origin()?.toString() }
    override val faultsApi by lazy { origin()?.let { FaultsApi(it, client) } }
    override val startupMetrics get() = container.startupTracker.metrics
    override val preferences get() = container.preferences
    override val market get() = container.market
    override val session get() = container.session

    override val communityMedia = listOf(
        LabSwitch("原图原尺寸解码", { CommunityLab.imageBaseline }, { CommunityLab.imageBaseline = it }),
        LabSwitch("图片内存与磁盘缓存", { CommunityLab.cache }, { CommunityLab.cache = it }),
        LabSwitch("共享图片回收池", { CommunityLab.sharedPool }, { CommunityLab.sharedPool = it }),
        LabSwitch("相邻视频预缓冲", { CommunityLab.preload }, { CommunityLab.preload = it }),
        LabSwitch("使用 TextureView", { CommunityLab.texture }, { CommunityLab.texture = it }),
        LabSwitch("图片尺寸与首帧标记", { CommunityLab.hud }, { CommunityLab.hud = it }),
    )
    override val isAvailable = true
    override val label = DevToolsR.string.developer_options

    override fun createDevToolsFragment() = DevToolsFragment()

    override fun installHud(container: ViewGroup, owner: LifecycleOwner) {
        installDebugHud(container, owner, this)
    }
}

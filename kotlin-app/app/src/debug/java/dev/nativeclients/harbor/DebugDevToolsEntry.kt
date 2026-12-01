package dev.nativeclients.harbor

import android.view.ViewGroup
import androidx.lifecycle.LifecycleOwner
import dev.nativeclients.harbor.core.design.DevToolsEntry
import dev.nativeclients.harbor.core.model.MarketStore
import dev.nativeclients.harbor.core.model.SessionStore
import dev.nativeclients.harbor.core.model.StartupMetrics
import dev.nativeclients.harbor.core.network.FaultsApi
import dev.nativeclients.harbor.core.storage.AppPreferences
import dev.nativeclients.harbor.feature.community.CommunityLab
import dev.nativeclients.harbor.feature.devtools.DevToolsDependencies
import dev.nativeclients.harbor.feature.devtools.LabSwitch
import dev.nativeclients.harbor.feature.devtools.DevToolsFragment
import dev.nativeclients.harbor.feature.devtools.installDebugHud
import kotlinx.coroutines.flow.StateFlow
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import dev.nativeclients.harbor.feature.devtools.R as DevToolsR

internal fun createDevToolsEntry(
    origin: HttpUrl?,
    client: () -> OkHttpClient,
    metrics: StateFlow<StartupMetrics>,
    preferences: AppPreferences,
    market: MarketStore,
    session: SessionStore,
): DevToolsEntry = DebugDevToolsEntry(
    origin?.toString(), origin?.let { FaultsApi(it, client) }, metrics, preferences, market, session,
)

internal class DebugDevToolsEntry(
    override val baseUrl: String?,
    override val faultsApi: FaultsApi?,
    override val startupMetrics: StateFlow<StartupMetrics>,
    override val preferences: AppPreferences,
    override val market: MarketStore,
    override val session: SessionStore,
) : DevToolsEntry, DevToolsDependencies {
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

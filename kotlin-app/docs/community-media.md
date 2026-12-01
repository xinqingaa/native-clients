# 社区图文与路演工程手册

## 从页面读到服务

1. [CommunityFragment](../feature/community/src/main/java/dev/nativeclients/harbor/feature/community/CommunityFragment.kt) 安装双 Tab、过滤器与弹层。进入页面时驱动列表加载，离屏时把播放器交还页面资源管理。
2. [CommunityViewModel](../feature/community/src/main/java/dev/nativeclients/harbor/feature/community/CommunityViewModel.kt) 接收 `CommunityAction`，输出不可变状态与登录、跳转、复制等一次性 `CommunityEffect`。切换筛选取消旧读请求，分页失败保留现有条目。发帖与评论保留当前草稿的请求 ID，重试同一内容沿用该 ID。
3. [CommunityRepository](../core/network/src/main/java/dev/nativeclients/harbor/core/network/CommunityRepository.kt) 复用可取消的 `readData` 和现有会话刷新。带个人互动状态的请求由 `SessionContainer` 执行，ViewModel 写回再核对会话。跨模块行情跳转由 App 路由完成。 [共享协议](../../shared/services/docs/api.md#社区动态流与本地媒体)
4. 图文回收从 [CommunityPostAdapter](../feature/community/src/main/java/dev/nativeclients/harbor/feature/community/CommunityPostAdapter.kt) 的 `GalleryAdapter` 开始看。路演从 [RoadshowView](../feature/community/src/main/java/dev/nativeclients/harbor/feature/community/RoadshowView.kt) 的页吸附读到 [RoadshowPlayback](../feature/community/src/main/java/dev/nativeclients/harbor/feature/community/RoadshowPlayback.kt) 的单页租用、邻页预取和离屏释放。

## Review 与修改落点

| 改动或症状 | 检查位置 |
| --- | --- |
| 分类、分页、切号串态 | 从 `SelectFilter` 分支、`loadPosts` / `loadVideos` 和 `syncSession` 看游标、加载 Job 与会话检查。关注筛选会在关注关系变化后重读。 |
| 图文尺寸、开预览、划走串图 | `galleryColumns` 决定 1／2／3 列，`ImageTile.onMeasure` 决定比例。正常列表读缩略图，`showPreview` 单独读原图。看 `TileHolder.clear` 是否解除上一条请求，及 `RecycledViewPool` 是否仅复用 ViewHolder。 |
| 视频切页、画面黑、后台仍播放 | 看 `activateCurrent` 只在当前页吸附完成时挂播放器。切页 `detach` 解绑 Surface 并归还实例。切 Tab、压入详情或退后台走 `setVisible(false)`，释放实例和预加载管理器。 |
| 邻页预加载与卡顿 | `neighborPreloadMs` 只选前后各一页，目标 1.5 秒，并配置 4 MiB 预加载缓冲目标。当前页优先。进度、缓冲与首帧来自 Media3 事件、当前位置与缓冲位置。 |
| 原型素材与故障 | 素材改 [生成脚本](../../shared/services/scripts/generate-media.py) 或 [服务种子](../../shared/services/src/community.js)。媒体范围和限速查 [media.js](../../shared/services/src/media.js)。Android 动效与色板的入口见 `fragment_community.xml`、`row_community_post.xml`、`row_roadshow_video.xml`。 |

Coil 的内存缓存保存已解码图片，磁盘缓存保存压缩媒体，两者与 RecyclerView 复用的 ViewHolder 各有生命周期。Flutter 的 `cacheWidth` 提供了类似的解码尺寸直觉，Android 还需处理同一个 `ImageView` 被绑定到另一条数据和离屏取消。

`ViewPager2` 与竖向 `PageView` 的手势职责相近。Media3 的 Surface 绑定、解码器、网络缓冲和页状态各有宿主。ViewPager2 保留邻页 View，路演代码只给吸附页租用播放器。 `SavedStateHandle` 保存媒体 ID、播放位置和暂停意图。翻页在当前路演视图内复用实例，离开视图后重新分配。

## 真机复现

- 首次生成素材后，使用 [一键启动](../README.md#一键启动)。已运行旧版 mock 时重启该服务，确保 `/api/v1/community/posts` 返回数据。宿主机可对 MP4 发带 `Range: bytes=0-63` 的请求检查 206。
- 到「账户 → 设置 → 开发者选项 → 社区与路演」，可以注入图文/视频列表 500、媒体 503 或 MP4 固定 150 KB/s 限速。测试图片 503 时关闭缓存，避免已有缓存掩盖故障。错误出现后在开发者选项关闭故障开关，回到原页重试。常规故障卡的「一键复位」恢复服务端默认值。
- S13 用同机、同素材、同操作路径和相同缓存条件，独立切换原尺寸解码、缓存、共享池。用 Memory Profiler 记 Bitmap、GC，配合 `FrameMetricsTracker` 记录慢帧或固定 swipe 脚本用 `adb shell dumpsys gfxinfo dev.nativeclients.harbor.debug`。图片尺寸角标和 `HarborCommunityImages` 日志说明实际解码尺寸和 Coil 数据来源。
- S14 固定设备、素材、网络限速、缓存条件和等待时间。先把同一视频首进和邻页切换分开采样，再对照「相邻视频预缓冲」关闭与开启和两种 Surface。通过 `adb logcat -s HarborRoadshow` 查看 `preloadReady`、`firstFrame` 和 `released players`。同一 `player` 标识跨页代表实例复用。离开路演后观察进程内无新的首帧记录，并用设备媒体资源与内存记录检查释放。
- Release 依赖树应含 Coil 和 Media3。APK 的代码、资源与清单检查 Debug 按钮、`CommunityLab`、`FaultsApi`、故障 DTO、诊断标签、TextureView 对照资源、mock 地址和回环配置。

## 2026-12-01 验证记录

使用同一台 Android 17 / API 37 真机、通过无线 ADB 转发访问隔离 mock。功能验收覆盖图文筛选、2／4／9 图格、预览、标的跳转和返回、评论登录续接、列表 500 恢复，及路演真实首帧、暂停、竖滑、行情跳转、退后台释放、MP4 503 后重试。路演多页输出相同播放器标识，进入个股或退后台后输出 `released players=1`。

S13 同一条九图帖的浅色 JPEG 实际 HTTP 响应，原图合计 1,037,344 B，缩略图 165,353 B。该数据只计媒体载荷。真机 Bitmap 堆峰值、GC 次数与回收池帧耗时仍需独立采样。

S14 使用前两条 H.264 MP4，mock 对每个传输限速 150,000 B/s，从激活第二条到 Media3 首帧记录 TTFF。

| Surface | 邻页预缓冲 | 从进入第一条到切页 | 第二条首帧原始样本 |
| --- | --- | --- | --- |
| SurfaceView | 关闭 | 6 秒 | 439、438 ms |
| SurfaceView | 开启 | 6 秒 | 453、445 ms |
| TextureView | 开启 | 6 秒 | 445、428 ms |
| SurfaceView | 关闭 | 13 秒 | 435 ms |
| SurfaceView | 开启 | 13 秒 | 449 ms |

6 秒的开启组在切页前尚未收到第二条的预缓冲完成事件。13 秒的开启组在第二条首帧前约 2.09 秒收到 `preloadReady id=v2`。这些样本规模不足以评估 P95，当前观察也未显示稳定的首帧收益。首进第一条还受已保存位置影响，独立核算时需固定起点。两种 Surface 都实际出图。

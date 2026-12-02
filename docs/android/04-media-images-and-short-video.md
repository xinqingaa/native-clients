# 04｜多媒体性能治理：大图内存与短视频秒开架构

图片与短视频是客户端最吃硬件资源的两个领域，也是高级 Android 工程师最常面对的性能深水区。与普通文本列表不同，多媒体页面一旦架构失衡，触发的不是轻微卡顿，而是**直接 OOM 闪退、滑动严重掉帧、视频黑屏无声，或者每切一条视频都弹一次「正在缓冲…」的割裂体验**。

本文从 **多图长列表 Bitmap 内存治理** 与 **竖屏短视频秒开两层架构** 两条主线，拆解 Android 底层硬件约束与工业界成熟解法。

> **前置基础回查**：理解“为什么大图会击穿进程堆内存”与“列表复用如何联动渲染管线”，可对照 [00-2 Android 平台底座](00-2-android-platform-fundamentals.md#4-art-运行时与内存基础) 与 [03 渲染管线与高频列表](03-rendering-lists-and-compose-interop.md#21-高频更新场景下的-recyclerview-治理)。

![Android 多媒体性能治理双引擎通用分层总览](assets/04-overview-media-architecture.svg)

---

## 1. 多图长列表：Bitmap 内存峰值与滚动流畅度治理

### 1.1 为什么 200KB 的图片文件会吃掉 33MB 内存？

新手最容易陷入的误区是把**网络压缩体积**当成**内存占用**。一张 4K（`3840 × 2160`）的 JPEG 在网络上传输时可能只有 200KB，但 Android 解码到内存中供渲染使用时，必须展开为未压缩像素阵列——按默认 `ARGB_8888`（每像素 4 字节）计算，单张 Bitmap 占用的像素内存高达：

$$3840 \times 2160 \times 4\text{ Bytes} \approx 33.18\text{ MB}$$

如果一个九宫格动态流列表直接把原图 URL 丢给 `ImageView` 且不做尺寸下采样，屏幕上滚过两条九宫格动态，像素内存就能瞬间冲破几百 MB，引发频繁 GC 掉帧，在中低端机上直接 OOM。

现代图片库（Coil / Glide）避免这一灾难的底层动作非常清晰：
1. **先读头信息再解码**：先以 `inJustDecodeBounds = true` 只解析文件头拿到原图宽高（不分配任何像素内存），再对照目标 `ImageView` 的真实像素尺寸计算 2 的幂次缩放比 `inSampleSize`（例如缩放 4 倍，像素内存直降为原来的 `1/16`）；
2. **复用内存与硬件位图**：在 Android 8.0+ 上，Bitmap 像素数据已从 Java 堆迁至 Native 内存（仍计入应用总内存上限），图片库还会优先使用不可变的 **Hardware Bitmap**（直接驻留 GPU 显存，省去主存到显存的拷贝）或 `BitmapPool`（`inBitmap` 复用旧像素块），大幅压低内存抖动与 GC 停顿。

![4K 原图直出与按目标尺寸下采样解码内存对比](assets/04-image-bitmap-pipeline.svg)

### 1.2 工业界多图长列表的四道防线

1. **服务端缩略图分档 + 客户端目标尺寸下采样**：列表流永远优先请求适配网格尺寸的缩略图（如 `640 × 360`），同时让图片库（Coil / Glide）按目标 `ImageView` 的真实像素宽高解码下采样，将单张格内图内存压在 `1 MB` 以内；只有用户点击进入全屏图集预览（横向 `ViewPager2` 左右连贯滑图）时，才按页独立加载高清原图，关闭预览立即释放原图请求。
2. **离屏即取消（Cancel on Detach / Recycle）**：用户快速甩滑列表时，屏幕上闪过的卡片可能在 100ms 内就滑出视口。必须在 `onViewDetachedFromWindow` 和 `onViewRecycled` 中立刻 `dispose()` 未完成的加载任务并清空 `ImageView` 引用，避免已离屏卡片在后台排满解码线程和网络队列、抢占当前真正停留在屏幕上的卡片带宽。
3. **嵌套列表共享 `RecycledViewPool`**：多图动态流通常是“外层纵向 `RecyclerView` + 每条卡片内嵌网格 `RecyclerView`”。如果不共享 `RecycledViewPool`，每滑出一条新卡片都要重新 `inflate` 多达 9 个子图容器，主线程测量布局耗时暴涨。所有卡片内层网格共用同一个调大容量的 `RecycledViewPool`，即可让快速滚动几乎零新视图创建。
4. **三级缓存有界预算**：合理约束内存缓存（如应用可用堆的 15%–25%）与磁盘 LRU 缓存上限，确保回滑已浏览卡片直接命中内存或磁盘，不产生重复网络流量与重复解码开销。

---

## 2. 竖屏短视频流：为什么必须坚持「大缓存队列 + 小播放器池」？

静态图片解决的是“单帧像素内存如何不超标”，而一旦业务从图文动态延伸到**竖屏全屏短视频流**，客户端面对的就不再只是一块内存，而是 **网络字节流 → 解封装（Extractor）→ 硬件视频解码器（`MediaCodec`）→ 渲染图层（`Surface`）+ 音频焦点** 整条实时流水线。

做竖屏短视频流（类似抖音 / 快手 / 路演流）时，最常见的两个误区正好走向两个极端：
- **极端 A（无磁盘缓存 + 仅单页加载）**：滑走就彻底释放，往回滑重新拉网络；切到下一条立刻显示「正在缓冲…」，体感极其卡顿。
- **极端 B（想把 5 个已缓冲的播放器实例直接存进 Map 常驻）**：这在 **Android 底层硬件上是绝对红线**！

### 2.1 Android 硬件铁律：`MediaCodec` 并发实例上限

绝大多数 Android 手机的视频硬解能力由 SoC 内部的 VPU（视频处理单元）提供，系统通过 `MediaCodec` 暴露给所有应用共享。**中低端机乃至不少旗舰机的硬件解码器并发实例上限往往只有 3–4 个**，且每个活跃 `ExoPlayer` 实例还会绑定高额显存/解码缓冲区。如果在内存 `Map` 中同时保活 5 个 `prepared` 的播放器：
- 轻则内存暴涨、发热降频；
- 重则直接抛出 `MediaCodec.CodecException: ERROR_INSUFFICIENT_RESOURCE`，导致画面黑屏播不出！

### 2.2 行业主流解：把「数据缓存」与「解码器实例」彻底拆成两层

解决“既要 5+ 条视频上下滑秒开，又绝不触碰硬解上限”的唯一正解，是**两层分离架构**：

![短视频秒开两层分离架构：大窗口字节预取队列与小播放器池](assets/04-short-video-two-layer.svg)

#### 第一层：大窗口字节预取队列 + 磁盘 LRU 缓存（可管 5–20+ 条，0 硬解占用）
- **为什么不需要服务端下发“短 URL + 完整 URL”硬切？** 两个独立 MP4 切源容易触发解码器重置、闪黑帧和前几秒重复下载。行业最成熟的替代方案是 **单 URL + MP4 `faststart`（`moov` 索引前置文件头）+ HTTP Range 首段字节预下载**。原因在于播放器的解封装器（`MediaExtractor`）必须先读到 MP4 的元数据盒 `moov`（记录每帧时间轴与字节偏移）才能开始解码；若 `moov` 落在文件末尾，播放器被迫先发一次 `Range` 请求跳到文件尾再跳回文件头，平白多出一次 RTT；把 `moov` 前置到文件头后，预下载前 512KB 就同时包含了完整索引和前几秒关键帧（IDR 帧），切页瞬间即可直接喂给 `MediaCodec` 出图。
- **进程级单例 `SimpleCache`（如 50MB 磁盘 LRU）**：所有播放与预取共享同一套 `CacheDataSource.Factory` 和统一缓存键。已看过的 `index - 1`、`index - 2` 天然留在磁盘里，回滑 0 RTT 本地秒开，退出页面重进也能直接复用。
- **滑动窗口串行预取队列（`Map<videoId, Job>`）**：当前视频稳定出首帧后（避免抢当前播放带宽），后台队列按 **`index + 1 → index + 2 → index + 3`** 优先级依次用 `CacheWriter` 预取每条视频的前 **512KB**（含 `moov` 与前 2–4 秒关键帧）。已缓存达标直接跳过；用户滑离窗口时，立刻取消过期任务并同步中断底层 `CacheWriter` 与 HTTP `Call`。
- **提前分页拉取**：列表滑到倒数第 3 条就提前请求下一页元数据，确保预取队列永远有下一批 URL 可拉，消除分页边界停顿。

#### 第二层：极小播放器复用池（≤ 2 实例）+ 预解析 + 350ms 缓冲防抖
- **严格守住 `≤ 2` 个 `ExoPlayer` 复用池**：切页时将离开页面的播放器 `pause() → detach Surface → stop() → clearMediaItems()` 归还池中复用，彻底避免反复创建销毁，也绝不突破硬解并发上限。
- **本地盘就绪后再触发 `DefaultPreloadManager`**：等 `index + 1` 的首段 512KB 落盘后，再让预加载管理器直接从本地 `SimpleCache` 预解析它的 `MediaSource`，切页时直接接管已解析媒体源，通常 **30–80ms** 就能吐出首帧。
- **350ms 缓冲提示防抖**：切到新视频时，先展示与视频第 0 帧一致的封面图，**前 350ms 内不弹出「正在缓冲…」遮罩**。因为本地缓存命中几十毫秒就出帧了，用户肉眼看到的只有“封面瞬间动起来”的丝滑体验；只有真正弱网或限速导致卡顿超过 350ms 时，才展示缓冲提示。

### 2.3 `SurfaceView` vs `TextureView` 与离屏生命周期

| 对比维度 | `SurfaceView`（默认推荐） | `TextureView` |
| --- | --- | --- |
| **渲染路径** | 独立硬件图层，由 `SurfaceFlinger` 硬件叠加直出，**零额外纹理拷贝、功耗最低** | 作为普通 View 参与应用 UI 纹理合成，多一次 GPU 拷贝，功耗略高 |
| **动画与圆角裁剪** | 无法做自由旋转/透明度/复杂圆角变形，早期系统在滚动时偶发黑边 | 完美支持任意透明、圆角、缩放与视图层级叠加 |
| **选型结论** | 全屏竖屏短视频流优先 `SurfaceView`；仅在需要复杂动画/圆角小窗播放时切换 `TextureView` | — |

无论哪种渲染载体，都必须严格绑定页面可见性：`onPause()` / 切走 Tab 时立即释放音频焦点并归还播放器实例，防止“退后台还在偷偷播声音”或“切换 Tab 后后台解码器持续耗电”。

---

## 3. 架构师自检追问

1. 为什么在短视频列表里，把 5 条视频的前 512KB 存进本地磁盘缓存安全且高效，而把 5 个 `prepared` 的 `ExoPlayer` 放进内存 `Map` 却会在真机上造成严重事故？
2. 为什么 MP4 文件必须经过 `-movflags +faststart` 处理，才能支撑“单 URL 预取前 512KB + HTTP Range 无缝续传”？如果 `moov` 原子在文件尾部，预取前 512KB 会发生什么？
3. 在快速甩滑短视频列表时，如果后台 `CacheWriter` 正在慢速网络下阻塞读取 `index + 1`，用户瞬间连滑了 5 条，仅仅取消 Kotlin 协程为什么可能无法立刻释放底层网络读阻塞？应该怎么处理？
4. 在多图九宫格动态流中，为什么“给每个卡片里的网格 `RecyclerView` 共享同一个 `RecycledViewPool` + 在 `onViewDetachedFromWindow` 取消 Coil 请求”能同时改善掉帧和内存峰值？

---

### 本仓库工程参考锚点

- 多图长列表、共享池与全屏 `ViewPager2` 图集预览：[CommunityPostAdapter.kt](../../kotlin-app/feature/community/src/main/java/dev/nativeclients/harbor/feature/community/CommunityPostAdapter.kt) · [CommunityFragment.kt](../../kotlin-app/feature/community/src/main/java/dev/nativeclients/harbor/feature/community/CommunityFragment.kt)
- 单例 `SimpleCache` 与可中断 `CacheWriter` 封装：[RoadshowCache.kt](../../kotlin-app/feature/community/src/main/java/dev/nativeclients/harbor/feature/community/RoadshowCache.kt)
- 滑动窗口字节预取队列、小播放器池与 350ms 缓冲防抖：[RoadshowPrefetchQueue.kt](../../kotlin-app/feature/community/src/main/java/dev/nativeclients/harbor/feature/community/RoadshowPrefetchQueue.kt) · [RoadshowPlayback.kt](../../kotlin-app/feature/community/src/main/java/dev/nativeclients/harbor/feature/community/RoadshowPlayback.kt) · [RoadshowView.kt](../../kotlin-app/feature/community/src/main/java/dev/nativeclients/harbor/feature/community/RoadshowView.kt)
- 对应自动化单测：`CommunityViewModelTest`（位于 `kotlin-app/feature/community/src/test/`）

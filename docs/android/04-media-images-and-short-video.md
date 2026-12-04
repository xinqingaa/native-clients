# 04｜多媒体性能治理：大图内存与短视频秒开架构

图片与短视频是客户端最吃内存、带宽与底层硬件资源的两个领域，也是高级 Android 工程师最常面对的性能深水区。与普通文本列表不同，多媒体页面一旦架构失衡，用户感知到的不是轻微卡顿，而是**直接 OOM 闪退、滑动严重掉帧、切换视频黑屏无声，或者每划一条都转圈「正在缓冲…」的割裂体验**。

本文的**全局核心矛盾**在于：**极致的图文滚动流畅度与短视频“零缓冲秒开”体验，与有限移动设备内存（单张 4K 原图展开 33MB）、SoC 硬件 `MediaCodec` 并发上限以及移动带宽/流量预算之间的冲突**。评审多媒体架构时，必须同时紧盯五个定量维度：

1. **多图长列表 Native / Graphics 内存峰值与 GC 次数**；
2. **短视频首帧耗时 TTFF（P50 / P95）**（严格以“提交播放意图到 `onRenderedFirstFrame`”为准，不含假首帧封面）；
3. **首帧后二次卡顿率（Rebuffer Ratio）**；
4. **预取有效命中率 vs 预取浪费字节比**（划走未播放字节占比）；
5. **系统活跃 `MediaCodec` 解码器并发实例数**（防止越界泄漏黑屏）。

![Android 多媒体性能治理双引擎通用分层总览](assets/04-overview-media-architecture.svg)

---

## 1. 多图长列表：Bitmap 内存账与四道防线

### 1.1 为什么 200KB 的图片文件会吃掉 33MB 内存？

新手最容易陷入的误区是把**网络压缩体积**等同于**内存占用**。一张网络传输只有 200KB 的 4K（`3840 × 2160`）JPEG，在 Android 解码供渲染使用时必须彻底展开为未压缩像素矩阵——按默认 `ARGB_8888`（每像素 4 字节）计算，单张 Bitmap 占用的像素内存高达：

$$3840 \times 2160 \times 4\text{ Bytes} \approx 33.18\text{ MB}$$

如果九宫格动态流直接把原图 URL 喂给 `ImageView` 且不做目标尺寸下采样，屏幕上滚过两条九宫格动态，像素内存就会瞬间冲破几百 MB！理解这笔内存账还得看清 **Android 演进史**：在 Android 8.0（API 26）之前，Bitmap 像素直接分配在应用 Java 堆里，几张大图就能把 256MB 堆上限瞬间撑爆；自 Android 8.0 起，Bitmap 像素数据已迁入 **Native 内存**（Java 堆里只留几十字节包装壳，但像素依然严格计入应用总内存上限与 LMKD 查杀水位，这也是为什么有时看着 Java 堆才几十 MB，App 却突然被系统强杀）。

现代图片库（Coil / Glide）压低内存峰值的底层动作非常清晰：
1. **先读边界再解码**：先以 `inJustDecodeBounds = true` 只解析文件头宽高（0 像素分配），再对照目标 `ImageView` 真实像素尺寸算出 2 的幂次缩放比 `inSampleSize`（缩放 4 倍，像素内存直降为 `1/16`）；
2. **复用内存池与硬件位图**：通过 `BitmapPool`（`inBitmap` 将新图直接解码进同规格或更大尺寸的可复用旧像素槽位，免去反复向系统申请/释放大块内存带来的内存抖动），并在硬件加速窗口下优先使用不可变的 **Hardware Bitmap** 直接交付 GPU 纹理渲染。

![4K 原图直出与按目标尺寸下采样解码内存对比](assets/04-image-bitmap-pipeline.svg)

### 1.2 沿着最终消费路径选择像素格式

同一张封面可能服务三个消费场景：列表展示、离线合成带二维码的分享卡片、取背景主色。如果缓存只按 URL 认键，列表首次解码选用的格式就会成为后续所有入口隐含的前提，导致最诡异的线上崩溃——“直接进分享一切正常，先滑列表再进分享必崩溃”：

| 解码格式 | 适合消费路径 | 内存与性能代价 | 致命陷阱 |
| --- | --- | --- | --- |
| **`HARDWARE`（API 26+）** | 硬件加速窗口 `ImageView` 直接渲染 | 像素直驻图形缓冲，减少拷贝 | **不可变且 CPU 无法直接读像素**——一旦送进软件 `Canvas(outputBitmap)` 截图或调 `getPixels()` 模糊立刻抛异常！ |
| **`ARGB_8888`（软件）** | 常规 UI、截图合成、高斯模糊与取色 | 每像素 4 字节，全通道可读可写 | 占内存大，需要随目标尺寸严格下采样 |
| **`RGB_565`** | 经视觉验收的完全不透明小图 | 每像素 2 字节（省一半内存） | 无 Alpha 透明通道，夜景渐变易断层、透明徽标边缘会发黑发绿 |

原因正在于：分享组件构建了一个可写的软件 `Bitmap` 和 `Canvas(output)`，调用 `cardView.draw(canvas)` 把卡片画进位图；哪怕当前窗口开启了硬件加速，这次离屏合成是软件绘制，碰到列表缓存里传过来的任何一张 `HARDWARE` 位图都会当场报错。因此：**用于软件截图、CPU 模糊或取色的请求，必须显式关闭硬件位图（如 Coil `allowHardware(false)`）且把软件可读性纳入缓存键**，生成目标尺寸软件副本并在分享面板关闭时立刻释放（若拿真实屏幕视频层合成，因 `SurfaceView` 在独立图层，遍历 View 树根本抓不到视频画面）。

### 1.3 工业界多图长列表四道防线与防串图调度

1. **服务端缩略图分档 + 客户端目标尺寸下采样**：列表流优先拉适配网格尺寸的缩略图（如 `640 × 360`），同时按控件真实像素解码把单格图片内存锁死在 `1 MB` 以内；只有点击进入全屏图集预览时，才按页独立加载高清原图，退页即刻取消释放。
2. **滑动调度与请求代数防串图**：快速甩滑（Fling）时，卡片可能在 100ms 内滑出屏幕。必须区分**“高速甩滑时延后新网络/重变换任务”**与**“离屏取消既有任务”**——对于已在内存命中的缩略图直接展示避免列表狂闪白板；高速 settling 期间暂停昂贵的网络下载与圆角变换，待停稳（Idle）后按**此刻可见项（先中心后边缘）**重建队列（同时给可见项留出下载槽位）。绑定记录必须绑定媒体 ID 与请求代数，防止老解码回包把新复用格子刷错：

```kotlin
fun bindImage(url: String) {
    val requestGen = ++bindGeneration
    activeDisposable?.dispose() // 换绑或离屏立即中止旧任务
    activeDisposable = imageLoader.enqueue(url, targetView) { bitmap ->
        if (requestGen == bindGeneration) targetView.setImageBitmap(bitmap) // 代次不符静默丢弃
    }
}
```

*(注：若因动画或短暂滑出触发 `onViewDetachedFromWindow` 并取消请求，当 `RecyclerView` 直接将该 Holder `reattach` 回来而未重新触发 `onBindViewHolder` 时，必须能在 `onViewAttachedToWindow` 补发仍未完成的可见项请求。)*
3. **嵌套网格共享 `RecycledViewPool`**：多图信息流通常是“纵向外层 `RecyclerView` + 每条卡片内嵌九宫格 `RecyclerView`”。所有内层网格共用同一个调大容量的 `RecycledViewPool`，可让快速滚动近乎零 `inflate` 新视图创建（同时需留意共享池不会自动取消异步图片加载，且会延长持有视野外条目内存）。
4. **三级缓存有界预算**：严格约束内存 LRU（如可用堆 15%–25%）与磁盘 LRU 上限，确保回滑零重复解码与零流量浪费。

### 1.4 全屏 `ViewPager2` 图集交互与超长图边界

从九宫格点进全屏 `ViewPager2` 图集时，常见的两大工程暗坑是**手势边界打架**与**几十兆像素长图 OOM**：
- **按变换后的图像边界决定翻页权**：初始 1 倍比例下，单指横滑交由 `ViewPager2` 翻页；第二指落下锁定当前页并围绕两指焦点（将屏幕焦点通过矩阵反算到图像坐标）缩放。放大后单指横拖时，必须根据**当前矩阵变换后图像实际内容边界**判断是否还能继续平移——还有空间则子控件拦截消费，推到边缘继续往外滑越过 `touchSlop` 再放行给父容器翻页（窄长图即便放大后也可能只有纵向平移空间，不能只凭 `scale > 1` 禁止左右翻页）。切换页、旋转或缩放中退后台回来，按媒体 ID 与相对内容中心点重算矩阵，绝不能让复用页沿用上一张图的绝对偏移。
- **超长图与超高分辨率大图禁止整图解码**：几十兆像素的长图（如全景图、高清研报长图）即使缩小到屏幕宽度，整图解码依然可能撑爆内存或超过 GPU 最大纹理尺寸（常见 `4096×4096` 或 `8192×8192`）导致根本渲染不出来。标准解法是采用 **`BitmapRegionDecoder` 区域分块解码**：只把当前视口可见矩形区域的瓦片按采样率实时解出来绘制，滑出屏幕即回收。

---

## 2. 竖屏短视频秒开架构：硬解并发铁律与两层分离

当业务从图文跨入竖屏全屏短视频流时，客户端面对的就不再只是一块静态像素内存，而是 **网络字节流 → 解封装（Extractor）→ 硬件视频解码器（`MediaCodec`）→ 渲染图层（`Surface`）+ 音频焦点（AudioFocus）** 整条实时流水线。

### 2.1 Android 硬件铁律：`MediaCodec` 并发实例上限

Android 手机的视频硬解算力来自 SoC 内部的 VPU（视频处理单元），系统通过 `MediaCodec` 将有限的硬件解码器实例分配给所有活跃 App。可用并发总数因芯片型号、分辨率（1080p vs 4K）以及后台其他应用占用而动态波动，且每个 `prepared` 的 `ExoPlayer` 实例都绑定了高额解码缓冲区与图形缓冲。

### 2.2 三种短视频架构方案深度对比矩阵

| 架构方案 | 切页首帧体感（TTFF） | 内存与硬解资源账 | 工程落地风险与结论 |
| --- | --- | --- | --- |
| **方案 A：单实例切页现拉** | 极慢，滑到下一条必看「正在缓冲…」，回滑还要重复下载 | 极其省资源，仅占 1 个实例 | **体验不及格**：无法满足现代信息流秒开预期 |
| **方案 B：多 `ExoPlayer` 实例常驻 `Map`**（如预准备 5 条） | 理论上很快 | 内存与耗电飙升，持续占用多个高额解码缓冲区 | **硬件绝对红线**：极易在真机触发 `MediaCodec.CodecException: ERROR_INSUFFICIENT_RESOURCE` 导致全屏黑屏无画！ |
| **方案 C（行业标准解）：「大窗口字节预取队列 + 小播放器复用池（≤ 2）」两层分离** | **本地命中数十毫秒秒开出画**，回滑 0 RTT | 预取层 0 硬解占用（只占磁盘缓存）；活跃解码器死守 ≤ 2 个 | **兼顾秒开与硬件安全**：把“数据缓存”与“解码器实例”彻底解耦 |

![短视频秒开两层分离架构：大窗口字节预取队列与小播放器池](assets/04-short-video-two-layer.svg)

### 2.3 第一层与第二层如何咬合运转

1. **为什么不用“短预览 URL + 完整 URL”硬切，而是「单 URL + MP4 `faststart` + 首段字节预取」？** 双独立 MP4 硬切容易引发解码器重置、黑帧闪烁以及前几秒流量双倍下载。正确解法是在服务端转码阶段为 MP4 加上 `-movflags +faststart`，把记录每帧时间轴与字节偏移的元数据盒 **`moov` 从文件尾前置到媒体数据盒 `mdat` 之前**（若 `moov` 落在文件尾，播放器被迫先发一次 Range 请求跳到文件尾读索引再跳回开头，平白多耗一次 RTT）。前置后，预取首段字节（如 512KB，高码率素材须冷缓存抓包核实真实首帧覆盖区间）即可同时囊括完整索引与前数秒关键帧（IDR），切页瞬间直接喂给硬件解码。
2. **第一层：进程单例 `SimpleCache`（如 50MB 磁盘 LRU）+ 滑动窗口串行预取队列**：所有播放与预取共用同一个 `CacheDataSource.Factory` 与统一缓存键——注意**如果 CDN URL 带有会定期刷新的临时签名或鉴权参数，缓存键必须剥离动态签名、用稳定媒体 ID 构造**，否则每次刷新列表同一条视频都会被当成全新文件重下（私有鉴权媒体则须隔离账号作用域）。当前页稳定出首帧后（绝不抢当前播放带宽），后台按 `index + 1 → index + 2 → index + 3` 顺序通过 `CacheWriter` 拉取首段字节；列表滑离窗口时不仅取消协程 `Job`，**还必须同步中断底层阻塞读的 `CacheWriter` 与 HTTP `Call`** 瞬间释放网络槽位。Range 续传遇到服务端返回 `200`（忽略 Range）而非 `206` 时须从零重消费，绝不能把文件头拼进旧缓存中段。滑到倒数第 3 条提前分页拉下一批元数据，消除边界停顿。
3. **第二层：极小可退役播放器池（≤ 2 实例）+ `DefaultPreloadManager` + 350ms 防抖**：切页时将离屏播放器执行 `pause() → detach Surface → stop() → clearMediaItems()` 归还复用池。等 `index + 1` 首段字节落盘后再交给 `DefaultPreloadManager` 直接从本地磁盘预解析 `MediaSource`。切到新视频时先贴合第 0 帧封面，**前 350ms 内不弹出「正在缓冲…」**——本地命中几十毫秒即无感出画，只有真正弱网超出 350ms 才弹缓冲提示。

### 2.4 渲染载体选型与三条运行期稳定原则

- **`SurfaceView` vs `TextureView`**：全屏竖屏短视频流默认首选 **`SurfaceView`**（独立硬件图层直出给 `SurfaceFlinger`，零额外纹理拷贝、功耗最低）；仅当业务需要圆角裁剪、旋转缩放动画或小窗浮层叠放时才切用 `TextureView`（参与普通 UI 合成，多一次 GPU 拷贝且略耗电）。在 `onPause()` 或切走 Tab 时必须立即释放音频焦点并归还播放器实例，防止退后台偷播声音或耗电。
- **缓冲水位水线的三角博弈**：Media3 `DefaultLoadControl` 在 `minBufferMs` 与 `maxBufferMs` 间留出缓冲区间防频繁启停，并通过 `bufferForPlaybackMs`（首次起播水位）与 `bufferForPlaybackAfterRebufferMs`（卡顿恢复水位）控制出画节奏——压低前者能加速出画却容易播两秒就冻结，抬高后者能减弱网反复播停却延长等待，抬高最大水位又会让用户划走只看 1 秒时白白多耗几十秒流量。必须结合真实停留时长分布与网络环境联合调优（磁盘 LRU 空间大并不能替代播放器运行期的内存样本池）。
- **四状态分离管住 AudioFocus**：将「用户期望播放」「当前页在前台」「系统允许出声（AudioFocus）」「播放器就绪」拆开记录，避免手动暂停后因来电挂断瞬间自动误播，或自管焦点与播放器自动焦点同时抢调 `play/pause` 导致双音轨混响；回调须校验租约代数，确保切换页面后旧焦点回调不会唤醒错的实例。
- **网络可重试，损坏解码器必须不可逆退役**：网络遇到 503/EOF 可按限额退避重试；但一旦收到不可恢复的 `MediaCodec` 硬件错误，绝不能把坏实例放回复用池污染下一页（典型症状就是“换任意视频全黑，退回首页重进又好了”）。池状态机必须有不可逆的 **`Retire（退役）` 出口**：

```kotlin
fun onFatalCodecError(lease: PlayerLease) {
    lease.invalidate()
    pool.remove(lease.player)      // 从可借复用池永久摘除，防止污染后续页面
    lease.player.setVideoSurface(null)
    lease.player.release()         // 彻底销毁损坏的硬件解码器实例
}
```

---

## 3. 排障思维与关键证据链

### 3.1 区分滚动内存泄漏、容量缓存与 Native 像素峰

在 Memory Profiler 中按「首次进入 → 甩滑多屏 → 进出高清预览 → 退出等待释放」四个时点采样。切记 Android 8+ 普通 Bitmap 像素在 **Native Heap**，Java 堆里的对象只占几十字节 shallow size，必须同时盯 Native Allocations 分配调用栈与 Graphics 分类（注意图形驱动共享缓冲未必全能归到单个 Java 对象，不能仅凭 Native 曲线高就武断判定泄漏）。重复完全相同的往返滑动：若首次爬升后稳在缓存上限且下采样后峰值同比骤降，属于正常容量；若每进出一轮就多残留一套旧视图，顺着 Java 引用链追 Fragment/请求泄漏；若只在点击分享瞬间飙升，立刻核查硬件位图读回与软件合成副本同时存活。

### 3.2 用 `dumpsys media.codec` 与 TTFF 口径定位黑屏和预取真收益

遇到“连划几页后视频全黑只剩声音”时，在未进视频、连续切页、退出后分别抓取：

```sh
adb shell dumpsys media.codec
```

对照活动解码器实例数与对应进程（部分 ROM 字段有限时，需结合应用日志的租约借还、Surface 创建/销毁与 decoder 生命周期相互印证）：**若活动实例数只增不减**，说明归还路径漏释放或坏实例卡死；**若实例数稳定但在快速来回切页时黑屏**，重点检查上一页旧 `SurfaceView` 的 `surfaceDestroyed` 回调是否因为异步错位误清掉了新租约刚刚绑上的 `Surface`。

评价优化效果时，严格使用单调时钟统计「用户选定提交播放 → 同媒体同租约 `onRenderedFirstFrame`」的 **TTFF（P50/P95）**（切忌把 `READY`、封面或首字节抵达算成首帧），中途划走单列取消、失败单列计数，并联合统计**「预取有效命中率」**与**「预取但未消费字节比」**——如果调大预取窗口后命中率没涨、浪费字节却翻倍，说明用户快速翻页或反向回滑比例极高，应当缩小预取窗口或等滑动停稳后再启动预取。

---

## 4. 架构师压力复盘卡

**1. 为什么在短视频流里，把后面 5 条甚至 10 条视频的前 512KB 预取进本地磁盘安全高效，但把 5 个提前 `prepared` 好的 `ExoPlayer` 实例放进内存 `Map` 常驻却会在真机酿成大面积黑屏事故？**

<details>
<summary>展开口述要点</summary>

- **底层资源本质完全不同**：磁盘字节预取占用的是容量可控的本地磁盘空间与顺序网络带宽，**零硬件解码器占用**；而每一个 `prepared` 的 `ExoPlayer` 都可能向 SoC 申请稀缺的 **`MediaCodec` 硬件解码实例**、高额样本解码缓冲以及图形渲染缓冲。
- **硬解并发红线**：设备 VPU 并发槽位通常极其有限（且被系统和其他后台进程共享），多实例常驻轻则内存与功耗飙升，重则触发 `ERROR_INSUFFICIENT_RESOURCE` 导致视频全黑播不出。正确架构永远是**大窗口字节缓存层 + 极小（≤ 2）可退役播放器复用池**的两层分离。

</details>

**2. 在快速甩滑短视频列表时，后台 `CacheWriter` 正在慢速网络下阻塞读取 `index + 1`，用户瞬间连滑了 5 条。为什么仅在协程里调用 `job.cancel()` 往往无法立刻把网络带宽让给新的当前页？应该怎么设计中断闭环？**

<details>
<summary>展开口述要点</summary>

- **协作式取消对阻塞 I/O 失效**：底层数据源的同步阻塞 `read()` 不会频繁检查 Kotlin 协程取消标记，如果只取消 `Job`，老预取任务可能一直死占着 HTTP 连接池名额和 `SimpleCache` 写锁直到 socket 超时。
- **彻底释放三步闭环**：滑动窗口切换时，先作废旧预取任务的代数，再**显式触发底层 `CacheWriter` 取消标识并关闭/中断对应的 OkHttp `Call` 与 `DataSource`**；确认释放缓存写锁与连接槽位后，按最新当前页优先级先保当前播放起播，稳定后再重排 `index + 1` 预取。

</details>

**3. 某图文动态流在快速滑动时列表卡顿掉帧，且用户点击某个动态进分享图生成面板时偶发崩溃，但从消息推送直接进该动态的分享页却完全正常。这两类问题分别怎么定位并根治？**

<details>
<summary>展开口述要点</summary>

- **滑动卡顿与内存峰值**：排查三件事——是否未按目标尺寸下采样导致 4K 图吃掉 33MB/张 Native 内存诱发频繁 GC；是否在 `onViewDetachedFromWindow` / 换绑时及时取消了已离屏图片任务；以及外层列表内嵌九宫格 `RecyclerView` 是否共享了同一个 `RecycledViewPool` 避免反复 `inflate`。
- **仅“列表进分享”崩溃根因**：列表渲染默认启用了 **`HARDWARE` Bitmap**，图片缓存按 URL 命中直接把这张硬件位图复用到分享面板；而分享面板构造了软件 `Canvas` 去 `view.draw(canvas)` 生成保存图，读取不可跨 CPU 访问的硬件位图瞬间抛异常（直接从推送进分享没走列表缓存所以正常）。根治法是对用于软件合成、模糊或取色的请求显式设 `allowHardware(false)` 并在缓存键中隔离软件可读格式。

</details>

---

### 本仓库工程参考锚点

- **多图长列表、共享 `RecycledViewPool` 与全屏 `ViewPager2` 图集**：[CommunityPostAdapter.kt](../../kotlin-app/feature/community/src/main/java/dev/nativeclients/harbor/feature/community/CommunityPostAdapter.kt) · [CommunityFragment.kt](../../kotlin-app/feature/community/src/main/java/dev/nativeclients/harbor/feature/community/CommunityFragment.kt)
- **进程级单例 `SimpleCache` 与可中断 `CacheWriter` 预取封装**：[RoadshowCache.kt](../../kotlin-app/feature/community/src/main/java/dev/nativeclients/harbor/feature/community/RoadshowCache.kt)
- **滑动窗口字节预取队列、小播放器复用池与 350ms 防抖**：[RoadshowPrefetchQueue.kt](../../kotlin-app/feature/community/src/main/java/dev/nativeclients/harbor/feature/community/RoadshowPrefetchQueue.kt) · [RoadshowPlayback.kt](../../kotlin-app/feature/community/src/main/java/dev/nativeclients/harbor/feature/community/RoadshowPlayback.kt) · [RoadshowView.kt](../../kotlin-app/feature/community/src/main/java/dev/nativeclients/harbor/feature/community/RoadshowView.kt)
- **对应自动化单测**：`CommunityViewModelTest`（位于 `kotlin-app/feature/community/src/test/`）

### 前置与延伸阅读

- 前置基础：[00-1 Android 系统底座、运行机制与构建交付链](00-1-android-fundamentals.md) · [00-3 Android 应用层开发骨架：组件、UI 体系、Jetpack 与现代架构](00-3-android-app-skeleton-and-architecture.md)
- 关联专题：[01 实时网络、长连接保活与弱网恢复](01-realtime-network-and-ws.md) · [03 渲染管线、高频列表、自定义绘制与 Compose 互操作](03-rendering-lists-and-compose-interop.md)

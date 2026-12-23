# Android 知识正文

[仓库首页](../../README.md) · [全仓知识索引](../README.md) · [篇目与进度](#篇目与进度) · [回查建议](#回查建议) · [海港原型](../../prototype/harbor/README.md) · [工程入口](../../kotlin-app/README.md)

本目录从系统、Kotlin 与应用骨架进入 Android 开发，再按网络、并发、渲染、媒体、存储、交付和原生计算回查。先读平台机制，再结合海港具体场景核对工程取舍。

- **定位**：属于**外层通用原理与架构方法论文档**，正文去业务耦合，以纯 Android 原生主线写透因果；海港产品与工程架构上游归属 [Android 产品上游（product/）](product/README.md)，具体怎么读代码、做 Review、改功能和手把手复现调试统一归属 [Kotlin App 工程文档](../../kotlin-app/README.md#工程内文档读码review修改与调试)。
- **写作与配图规范**：全系列遵循工作区规范 [tech-article-and-svg](../../.agents/skills/tech-article-and-svg/SKILL.md)。当前 **3 篇基础底座 + 7 篇架构专题全部正文已定稿**，全套 **29 张矢量 SVG 配图**（2 张顶层全景图 + 27 张单篇总览/专项机制图）已全部按升级版制图规范制作/重绘并通过 `xmllint` 与高清 PNG 视觉核验。
- **能力域映射**：九大能力域总大纲保留在 [原生客户端能力域](../native.md)，便于横向回查。

---

## 全局鸟瞰全景图

![Android 开发全栈生态与架构分层全景图](assets/00-panorama-android-ecosystem.svg)

![高级 Android 客户端七大核心场景与联动全景图](assets/00-panorama-seven-scenarios.svg)

---

## 篇目与进度

### 一、平台、语言与应用层基础底座（3 篇 · 完整知识闭环）

| 篇 | 核心体系与底层机制 | 解决什么认知断层 | 配图状态 |
| --- | --- | --- | --- |
| [00-1 Android 系统底座、运行机制与构建交付链](00-1-android-fundamentals.md) | 系统五层与多进程沙箱、`Zygote` / `system_server` 冷启动、Binder 一次拷贝与 1MB 红线、`Looper`/`Handler`/`SyncBarrier`/`IdleHandler`、ART 混合编译与 GC、**JDK / SDK / Gradle / AGP / D8-R8 / CMake / NDK / ABI / JNI 工具链全景** | 解决“代码如何编译打包、并在 Linux/ART 进程里运转”的底层机制 | 2 张（已重绘并验图） |
| [00-2 Kotlin 语言体系、协程并发与响应式 Flow](00-2-kotlin-language-and-coroutines.md) | 编译产物 / `@Metadata` / KSP 零反射与 Java 互操作、装箱与不可变建模（`data`/`sealed`/`value class`）、`inline`/`reified` 与 `by lazy`、`suspend` CPS 状态机 / `Dispatcher` / 结构化并发、`Flow`/`StateFlow`/`SharedFlow` 与多线程共享内存现实 | 解决“用什么语言特性与并发原语在多线程上安全写异步” | 2 张（已重绘并验图） |
| [00-3 Android 应用层开发骨架：组件、UI 体系、Jetpack 与现代架构](00-3-android-app-skeleton-and-architecture.md) | `Context` 能力边界与四大组件（`Activity` 交错时序与 `Fragment` 双生命周期）、View（`MeasureSpec`/U 型事件分发/`RecyclerView`）vs Compose（三阶段/状态提升/`Snapshot` 局部重组）、`Lifecycle`/`ViewModel`/`SavedStateHandle` 与 UDF、显式容器 vs Hilt、多模块依赖隔离与沙箱/后台约束 | 补齐最关键的“应用层中层骨架”，打通从底座到 `01`–`07` 的全部跳跃 | 3 张（已制图并验图） |

### 二、高级客户端架构场景专题（7 篇 · 架构选型、成本模型与口述闭环）

| 篇 | 核心场景、成本模型与选型重心 | 覆盖能力域 | 配图状态 |
| --- | --- | --- | --- |
| [01 实时网络、长连接保活与弱网恢复](01-realtime-network-and-ws.md) | 短轮询/SSE/WS 通道选型、401 Single-Flight 与 `SessionScope` 代次屏障、TCP 半开心跳与 Android 多网卡 `Network` 句柄绑定、`epoch + sequence` 缺口熔断与双轨背压合批、`EventListener` 分段排障 | `04` `05` `08` | 4 张（已重绘并验图） |
| [02 并发调度、冷启动、组件生命周期与进程重建](02-concurrency-lifecycle-and-process-death.md) | 四层显式作用域与切号串行提交屏障、TTID/TTFD 与 `ContentProvider` 抢跑识别、首屏最小关键路径 DAG 剪枝、旋转 vs Process Death 四层恢复及栈顶直达过期退避、Perfetto / `am kill` / LeakCanary 定位 | `01` `02` `04` | 3 张（已重绘并验图） |
| [03 渲染管线、高频列表、自定义绘制与 Compose 互操作](03-rendering-lists-and-compose-interop.md) | 16.6ms 渲染管线与双/三重缓冲输入延迟取舍、`FrameMetrics` 分桶、`RecyclerView` 缓存与整数位掩码 Payload、零分配 Canvas 与多指 `pointerId` 仲裁、Compose 状态下推/Strong Skipping 与混合栈五条硬边界 | `03` `08` | 3 张（已重绘并验图） |
| [04 多媒体性能治理：大图内存与短视频秒开架构](04-media-images-and-short-video.md) | 4K Bitmap 内存账、按消费路径选 `HARDWARE` vs 软件 `ARGB_8888`、多图四道防线、硬解 `MediaCodec` 上限与「大窗口字节预取 + ≤2 可退役播放器池」两层架构、MP4 `faststart` + `SimpleCache` + `SurfaceView`/`TextureView`、`dumpsys media.codec` 排查 | `03` `05` `08` | 3 张（已重绘并验图） |
| [05 本地持久化、Schema 迁移与金融级幂等恢复](05-storage-migration-and-consistency.md) | 四类载体选型与 SSOT 边界、`DataStore` 损坏区分、Room WAL 检查点膨胀与多账号隔离、Keystore 失效降级保待查意图、`exportSchema` 无损迁移四步闭环、Write-Ahead Intent 跨越 5 个进程死亡缝隙先查单恢复 | `05` `09` | 3 张（已重绘并验图） |
| [06 稳定性治理与构建 R8 交付闭环](06-stability-and-r8-delivery.md) | ANR `traces.txt` 失真原因与三步读栈、`StrictMode` 存量三阶段收敛与 150ms 看门狗、`:feature:devtools` `debugImplementation` 物理隔离、R8 Full Mode 实测瘦身（`12.02 MB → 2.82 MB`，`-76.5%`）、`seeds`/`usage` 反查与 `Retrace` 还原 | `07` `08` `09` | 2 张（已重绘并验图） |
| [07 跨语言 JNI 与端侧高性能计算权衡](07-cross-language-jni-and-native-compute.md) | ART Kotlin vs C++ 缓存/NEON 真实差距、AoS vs SoA 先决战、四种 JNI 内存通道选型、四段耗时拆解找拐点、R8 不裁剪 `.so` 的 `+535.5 KB` 体积盲区与 AAB 对策、Dart/Flutter 视角校准、五条边界防线（RAII / 三类引用 / `JavaVM` / `consumer-rules` / Kotlin 降级）与 `ndk-stack` | `06` `07` `08` `09` | 2 张（已制图并验图） |

---

## 回查建议

- **首次系统阅读**：强烈建议按 `00-1` → `00-2` → `00-3` 完成基础闭环，再按 `01` → `07` 通读高级架构场景。
- **按问题速查**：进程/Binder/Looper/工具链查 `00-1`；语言/协程/Flow 查 `00-2`；组件/UI基础/Jetpack/模块查 `00-3`；弱网/WS 查 `01`；启动/切号/杀进程查 `02`；掉帧/手势/Compose 查 `03`；图片 OOM/短视频查 `04`；存储/迁移/防重查 `05`；ANR/R8/Retrace 查 `06`；JNI 算力权衡/`.so`/Native 崩溃查 `07`。
- **结合源码下钻**：第 `01`–`07` 篇末尾的「本仓库工程参考锚点」直接链接到 `kotlin-app/` 真实实现与单元测试，方便随时对照核验。

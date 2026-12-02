# Android 知识正文

本目录沉淀面向**高级客户端开发 / 客户端架构师**的 Android 通用原理与工程场景体系，采用**「先筑底、再攻坚」的两层结构**：以 2 篇体系化的基础底座文档（`00-1` Android 平台与工具链、`00-2` Kotlin 语言与协程）打牢根基，再由 6 篇深度场景专题（`01`–`06`，每篇均含机制推演、线上排障实战与带折叠参考思路的自检追问）覆盖客户端核心硬仗。

- **定位**：属于**外层通用原理文档**，围绕行业共性工程问题展开（底层协议与机制 → 权衡取舍 → 边界攻防与排障实战），正文去业务耦合；具体怎么读代码、做 Review、改功能和调试排障统一放在 [Kotlin App 工程文档](../../kotlin-app/README.md#工程内文档读码review修改与调试)。
- **写作与配图规范**：全系列遵循仓库工作区 Skill [tech-article-and-svg](../../.agents/skills/tech-article-and-svg/SKILL.md)——全套共 **24 张去业务化矢量 SVG 配图**，均经 `xmllint` 与无头浏览器渲染视觉核验。
- **能力域映射**：九大能力域总大纲仍保留在 [客户端知识索引](../README.md#九篇核心正文大纲)，便于横向回查与后续 iOS 阶段对照。

---

## 篇目与进度

### 一、平台与语言基础底座（2 篇 · 共 5 张矢量 SVG，建议先通读筑底）

| 篇 | 核心体系与底层机制 | 配图 | 状态 |
| --- | --- | --- | --- |
| [00-1 Android 平台底座、四大组件、构建工具链与现代生态](00-1-android-fundamentals.md) | 系统分层 / `Zygote` / `system_server` / Binder 一次拷贝与 1MB 限制、四大组件全景与 Fragment 双生命周期、`Looper`/`Handler`/`SyncBarrier`、**JDK / SDK / Gradle / AGP / NDK / CMake / ABI / JNI 工具链全景**、Jetpack 与现代生态、ART 与 GC 泄漏 | 3 张 SVG | 已完成 |
| [00-2 Kotlin 语言完整体系与协程并发模型](00-2-kotlin-language-and-coroutines.md) | 编译产物与 `@Metadata` / Java 互操作边界、类型系统与空安全 / `data` / `sealed` / `value class`、函数式抽象与 `inline`/`reified`/属性委托、`suspend` CPS 状态机 / `Dispatcher` / `Job` vs `SupervisorJob` / `Mutex`/`Channel`/`select`、`Flow`/`StateFlow`/`SharedFlow` 与背压 | 2 张 SVG | 已完成 |

### 二、核心工程场景专题（6 篇 · 共 19 张矢量 SVG，含排障实战与参考思路）

| 篇 | 核心场景与底层问题 | 覆盖能力域 | 配图 | 状态 |
| --- | --- | --- | --- | --- |
| [01 实时网络、长连接保活与弱网恢复](01-realtime-network-and-ws.md) | OkHttp 连接池/拦截器链路、401 Single-Flight 并发刷新与极端边界、WebSocket 握手/半开假死/多网卡切网、`epoch`/`sequence` 缺口自愈、双轨背压合批与 `EventListener` 排障 | `04` `05` `08` | 4 张 SVG | 已完成 |
| [02 并发调度、冷启动、组件生命周期与进程重建](02-concurrency-lifecycle-and-process-death.md) | 四层显式作用域与切号防串写、冷启动隐蔽成本与 DAG 编排、`ViewModel` 跨旋转与 `SavedStateHandle` 跨进程重建、深层页面恢复与 `Perfetto`/`am kill`/LeakCanary 排障 | `01` `02` `04` | 3 张 SVG | 已完成 |
| [03 渲染管线、高频列表、自定义绘制与 Compose 互操作](03-rendering-lists-and-compose-interop.md) | VSync / 三重缓冲 / `RenderThread` / `FrameMetrics`、`RecyclerView` 四级缓存 / `GapWorker` / Payload 局部刷新、零分配 Canvas 与多指 `pointerId` 手势仲裁、Compose `SlotTable` 与混合栈治理 | `03` `08` | 3 张 SVG | 已完成 |
| [04 多媒体性能治理：大图内存与短视频秒开架构](04-media-images-and-short-video.md) | Bitmap 下采样 / 色彩格式 / Hardware Bitmap 边界、多图列表取消与共享池、`MediaCodec` 硬件并发上限、`SimpleCache` + 512KB 预取 + 小播放器池、`DefaultLoadControl` / `AudioFocus` 与 `dumpsys media.codec` 排查 | `03` `05` `08` | 3 张 SVG | 已完成 |
| [05 本地持久化、Schema 迁移与金融级幂等恢复](05-storage-migration-and-consistency.md) | DataStore 损坏自愈、Room WAL / Checkpoint / 多账号隔离、Keystore 厂商异常兜底、非破坏性 `Migration` 与改表重构、写前落盘 + 504 丢回执先查单状态机 | `05` `09` | 3 张 SVG | 已完成 |
| [06 稳定性治理、构建 R8 与 JNI 边界](06-stability-build-r8-and-jni.md) | `StrictMode` 分阶段落地、150ms 心跳看门狗与 `traces.txt` 判读、R8 全模式与 `mapping`/`seeds`/`usage` 三件套、C++ JNI 静态/动态注册 / RAII / 局部引用 / 异常检查、`.so` 不裁剪盲区与 `ndk-stack` 还原 | `06` `07` `08` `09` | 3 张 SVG | 已完成 |

---

## 回查建议

- **首次系统阅读**：强烈建议按 `00-1` → `00-2` → `01` → `02` → `03` → `04` → `05` → `06` 顺序通读，先建立平台协议、工具链与协程心智模型，再攻克真实场景。
- **按问题排查**：工具链/四大组件/Binder 看 `00-1`，语言/协程/Flow 看 `00-2`，网络/WS 看 `01`，启动/切号/杀进程看 `02`，掉帧/手势/Compose 看 `03`，图片 OOM/短视频看 `04`，存储/迁移/防重看 `05`，ANR/R8/包体/JNI 看 `06`。
- **结合源码下钻**：第 `01`–`06` 篇末尾的「本仓库工程参考锚点」均直接链接到 `kotlin-app/` 中的真实实现与对应单元测试，方便按需下钻核对。

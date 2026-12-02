# Android 知识正文

本目录沉淀面向**高级客户端开发 / 客户端架构师**的 Android 通用原理与工程场景专题，采用**「两层结构」**：以 6 篇通用场景深潜为主干（覆盖网络、并发与生命周期、渲染与混合栈、富媒体、持久化一致性、稳定性与构建/JNI 边界），辅以 2 篇按需后续补充的基础速查篇与 1 篇已归档语言参考。

- **定位**：属于**外层通用原理文档**，围绕行业共性工程问题展开（机制 → 权衡 → 失效边界），正文去业务耦合；具体怎么读代码、做 Review、改功能和调试排障统一放在 [Kotlin App 工程文档](../../kotlin-app/README.md#工程内文档读码review修改与调试)。
- **写作与配图规范**：全系列遵循仓库工作区 Skill [tech-article-and-svg](../../.agents/skills/tech-article-and-svg/SKILL.md)——每篇配套 1 张通用架构总览 SVG + 2–3 张「一图一事」专项机制 SVG，所有配图均经 XML 校验与无头渲染视觉自检。
- **能力域映射**：九大能力域总大纲仍保留在 [客户端知识索引](../README.md#九篇核心正文大纲)，便于横向回查与后续 iOS 阶段对照。

---

## 篇目与进度

### 一、核心工程场景专题（6 篇已全部成文 · 共 19 张矢量 SVG）

| 篇 | 核心场景与底层问题 | 覆盖能力域 | 配图 | 状态 |
| --- | --- | --- | --- | --- |
| [01 实时网络、会话单飞与弱网恢复](01-realtime-network-and-ws.md) | OkHttp 连接与拦截器链路、401 Single-Flight 并发刷新、WebSocket 假死探测与跨网切换、`epoch`/`sequence` 缺口自愈与高频合批背压 | `04` `05` `08` | 4 张 SVG | 已完成 |
| [02 并发模型、生命周期与进程重建](02-concurrency-lifecycle-and-process-death.md) | 协程结构化并发与调度器边界、三级作用域树（App/Session/UI）与切号防串写、冷启动 DAG 治理、`SavedStateHandle` 进程被杀恢复 | `01` `02` `04` | 3 张 SVG | 已完成 |
| [03 渲染管线、列表流畅度与混合技术栈](03-rendering-lists-and-compose-interop.md) | `Choreographer` VSync 到 `RenderThread` 渲染管线、`RecyclerView` 局部刷新与 Canvas 零分配绘制、嵌套手势冲突、View 与 Jetpack Compose 混合治理 | `03` `08` | 3 张 SVG | 已完成 |
| [04 富媒体管线：图片内存与短视频体验](04-media-images-and-short-video.md) | 下采样与 Bitmap 内存预算、Coil 三级缓存与列表回收、`ViewPager2` + `Media3` 播放器池复用、边播边存预缓冲与 Surface 切换取舍 | `03` `05` `08` | 3 张 SVG | 已完成 |
| [05 持久化存储、无损迁移与数据一致性](05-storage-migration-and-consistency.md) | Room / DataStore / Keystore 存储分层与多账号隔离、Schema 导出与非破坏性 `Migration` 演进、防重幂等提交与断连丢回执查单恢复 | `05` `09` | 3 张 SVG | 已完成 |
| [06 稳定性治理、构建 R8 与 JNI 边界](06-stability-build-r8-and-jni.md) | `StrictMode` 与主线程心跳看门狗（将 5s ANR 左移至 150ms）、Gradle 多模块与 R8 全模式裁剪及 `Retrace` 还原、C++ JNI 内存安全与 `.so` 不可裁剪盲区 | `06` `07` `08` `09` | 3 张 SVG | 已完成 |

### 二、基础机制速查（2 篇已成文 · 共 4 张矢量 SVG，建议优先通读筑底）

| 篇 | 核心基础与底层机制 | 配图 | 状态 |
| --- | --- | --- | --- |
| [00-1 Kotlin 核心机制与协程底层模型](00-1-kotlin-and-coroutines-essentials.md) | 空安全/密封类/扩展/`inline` 编译形态、`suspend` CPS 状态机、`Dispatcher` 线程池、`Job` vs `SupervisorJob` 协作取消、`Flow`/`StateFlow`/`SharedFlow` | 2 张 SVG | 已完成 |
| [00-2 Android 平台底座、四大组件与主线程机制](00-2-android-platform-fundamentals.md) | Zygote / `system_server` / Binder 1MB 上限、四大组件定位与 Fragment 双生命周期、`Looper`/`Handler`/`MessageQueue` 同步屏障、ART 与 GC 泄漏 | 2 张 SVG | 已完成 |

### 三、已归档参考

| 篇 | 说明 | 状态 |
| --- | --- | --- |
| [01-1 Kotlin 语言与编译模型](01-1-kotlin-language.md) | Kotlin 语言特性、字节码形态与 Java/反射/R8 互操作边界的早期详细参考 | 已归档，按需回查 |

---

## 回查建议

- **按问题排查**：网络/WS 断流看 `01`，切号串数据或后台杀进程丢失看 `02`，掉帧/手势打架/Compose 泄漏看 `03`，图片 OOM 或短视频起播慢看 `04`，数据库升级崩溃或重复提交看 `05`，主线程卡顿/包体膨胀/混淆还原/JNI 取舍看 `06`。
- **结合源码下钻**：每篇末尾的「本仓库工程参考锚点」均直接链接到 `kotlin-app/` 中的真实实现与对应单元测试，建议先通读正文建立通用机制认知，再按需跳转源码核对细节。

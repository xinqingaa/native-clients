# 代码阅读与 Review 指南

本文件回答两个核心问题：**不用逐行通读所有代码，怎么快速看懂整个工程？AI 改完代码后，怎么高效做架构级 Code Review？**

> **状态提示**：**Phase 1（10 核心模块骨架 + 显式 `AppContainer` + `StartupGraph` + `debugImplementation` 隔离的 `:feature:devtools` + S1 首屏隔离）已落地并通过构建与单测**。下方地图直接对应当前真实源码路径，后续 Phase 2–6 新增类会同步补齐。

---

## 1. 怎么读这个工程（从外到内 4 步，不逐行死磕）

每次接手阅读或审阅一个功能时，按固定顺序只看 **4 个关键节点**，5 分钟内即可建立全局视角：

1. **先看入口与装配**：确认对象是谁建的、生命周期归哪一层。
   - 看 `:app` 中的 `HarborApplication.kt`、`AppContainer.kt`（全局显式容器）、`StartupGraph.kt`（启动编排）与 `src/debug` vs `src/release` 的 `DevToolsEntry` 变体隔离。
2. **再看契约与状态结构体（最值钱的一步）**：
   - 看 `:core:model` 中的 `MarketData.kt`（`MarketState`、`Quote`、`StartupMetrics`、`FaultConfig`）与 `AppDependencies.kt`、`TopicSequences.kt`。
   - **判断标准**：只看 `MarketState` 就能推导出自选/市场/详情所有状态（加载、断线、缓存、`/market` 独立失败、图表周期）。
3. **顺着状态变化追“副作用”**：
   - 看 `:core:network` 的 `PublicMarketStore.kt`（自选首屏 `loadWatchlist` 与 `/market` 概览 `loadSummary` 如何在独立协程并发执行、互不阻塞）与 `MarketStream.kt`（心跳与序号缺口重连）。
4. **最后按需扫一眼 UI 绑定层**：
   - 看 `:app` 的 `MainActivity.kt`（5-Tab 与顶部 Debug HUD）和 `:feature:market` 的 `WatchlistFragment.kt` / `MarketFragment.kt` / `DetailFragment.kt` 如何用 `viewLifecycleOwner.repeatOnLifecycle(STARTED)` 收集状态。

---

## 2. 当前真实 10 模块代码地图（Phase 1 已落地）

| 模块 | 当前真实职责 | 读什么文件最快上手 |
| --- | --- | --- |
| `:app` | 进程入口、`AppContainer`、`StartupGraph`/`StartupTracker`、5-Tab `MainActivity`、`debug`/`release` 变体 `DevToolsEntry` | `HarborApplication.kt`、`AppContainer.kt`、`StartupGraph.kt`、`MainActivity.kt` |
| `:core:model` | 纯 Kotlin JVM 领域模型（零 Android 依赖）、`MarketState`、`StartupMetrics`、`FaultConfig`、`TopicSequences` 与跨模块接口 | `MarketData.kt`、`AppDependencies.kt`、`TopicSequences.kt` |
| `:core:design` | 共享颜色/浅深色 Token、样式图标、`MarketStatus`、`HarborHost` 与 `DevToolsEntry` 宿主接口 | `HarborHost.kt`、`MarketStatus.kt`、`res/values/colors.xml` |
| `:core:network` | 拆分后的 `MarketApi`（`loadWatchlistSeed` 与 `loadMarketSummary` 独立）、`FaultsApi`、`MarketStream`、`PublicMarketStore` | `PublicMarketStore.kt`、`MarketApi.kt`、`FaultsApi.kt`、`MarketStream.kt` |
| `:core:storage` | 轻量本机偏好 `AppPreferences`（`debugHudEnabled: StateFlow<Boolean>`，Phase 2 升级 DataStore/Room） | `AppPreferences.kt` |
| `:feature:market` | 自选、市场、搜索、个股详情、自定义 `CandleChartView`、`SparklineView`、`QuoteListAdapter` | `WatchlistFragment.kt`、`MarketFragment.kt`、`DetailFragment.kt`、`CandleChartView.kt` |
| `:feature:community` | Phase 1 占位入口（动态广场/路演视频分段骨架，Phase 5 落地大图与 Media3 视频） | `CommunityFragment.kt` |
| `:feature:trade` | Phase 1 占位入口（Phase 3 落地独立交易台与 Compose 核对弹层） | `TradeDeskFragment.kt` |
| `:feature:account` | 游客态账户页与 `SettingsFragment`（仅 Debug 变体露出「开发者选项」） | `AccountFragment.kt`、`SettingsFragment.kt` |
| `:feature:devtools` | **仅 `debugImplementation` 编译**（Release 变体已在 Gradle 关闭）：启动/WS 指标、HUD 开关、远程 `/api/v1/dev/faults` 一键注入 | `DevToolsFragment.kt` |

---

## 3. PR Review 6 条红线清单（不用逐行看代码，专盯这 6 处）

每次 AI 提交或准备合入代码时，按以下 6 条直接做高杠杆 Review：

1. **依赖方向红线**：检查 `build.gradle.kts` 与 `import`——有没有 `:feature:*` 之间互相引用？有没有 `:core:network` / `:core:storage` 引用了 UI 类？有没有把业务逻辑塞进 Fragment/Composable 里？
2. **作用域与泄漏红线**：
   - 有没有裸用 `GlobalScope` 或无宿主的 `CoroutineScope()`？
   - Fragment 收集 `StateFlow` 是否都用了 `viewLifecycleOwner.repeatOnLifecycle(STARTED)`？
   - Fragment 里的 `ComposeView` 是否设置了 `DisposeOnViewTreeLifecycleDestroyed`？
   - 私有账号请求/订阅是否全部挂在 `SessionContainer` 作用域下，并校验 `sessionId` 防止切号污染？
3. **线程与主线程阻塞红线**：
   - `Application.onCreate` 和首屏路径有没有同步磁盘 I/O、同步建库或等待非首屏接口（如 `/market`）？
   - 自定义 `View.onDraw()` 中有没有 `new` 对象（`Paint`/`Path`/`RectF`/`String.format`）？
4. **状态单一来源与一致性红线**：
   - 有没有用 `Double`/`Float` 计算价格、佣金或持仓市值？（必须整数分 `Long` 或 `BigDecimal`）
   - 下单提交前是否先落盘 `pending_orders`？撤单和成交是否以服务端返回为准？
   - 报价推送有没有冲掉用户正在输入的交易草稿或正在浏览的历史 K 线视口？
5. **配置变化与杀进程红线**：
   - 交易草稿和关键输入是否进了 `SavedStateHandle`？是否测试过旋转屏幕与后台杀进程恢复？
6. **文档与验证同步红线**：
   - 本次改动是否同步更新了 `kotlin-app/docs/` 的入口、修改落点与调试方法？
   - 验证汇报是否诚实区分了单测、构建和真机结果？

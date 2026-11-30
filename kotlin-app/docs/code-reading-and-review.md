# 代码阅读与 Review 指南

本文件回答两个核心问题：**不用逐行通读所有代码，怎么快速看懂整个工程？AI 改完代码后，怎么高效做架构级 Code Review？**

> **状态提示**：**Phase 1–4（金融主线 S1–S8 全部闭环：10 核心模块 + Room/DataStore/Keystore + 切号隔离 S2 + 切网恢复 S5 + 纯整数分交易/504 丢回执恢复 S4 + Compose 混合栈 S8 + 进程重建 S3 + 高频背压合批/Payload/FrameMetrics S6 + 专业 Canvas K 线/指标/手势/零 GC S7）均已落地并通过离线构建、31 项单测与 Release 零残留审计**。下方地图直接对应当前真实源码路径。

---

## 1. 怎么读这个工程（从外到内 4 步，不逐行死磕）

每次接手阅读或审阅一个功能时，按固定顺序只看 **4 个关键节点**，5 分钟内即可建立全局视角：

1. **先看入口与作用域装配**：确认对象是谁建的、生命周期归哪一层。
   - 进程级看 `:app` 的 `HarborApplication.kt`、`AppContainer.kt`、`StartupGraph.kt`；
   - 登录会话级看 `:core:network` 的 `SessionContainer.kt`（含按 `clientOrderId` 的单笔交易互斥锁）与 `SessionManager.kt`（切号销毁、401 单飞刷新、`sessionId` 写回屏障）。
2. **再看契约与状态结构体（最值钱的一步）**：
   - 看 `:core:model` 中的 `MarketData.kt`、`SessionData.kt`、`TradeData.kt`、`MoneyMath.kt`、`TradeStore.kt`、`AppDependencies.kt`。
3. **顺着状态变化追“副作用”**：
   - 公开行情与切网恢复看 `:core:network` 的 `PublicMarketStore.kt` + `MarketStream.kt`（含 WS `orders` 私有主题）；
   - 交易提交前落盘与查单恢复看 `:core:network` 的 `TradeManager.kt` + `TradeSessionState.kt`；
   - 本地落盘看 `:core:storage` 的 `HarborDatabase.kt`（Room 5 表）、`EncryptedCredentialStore.kt`（Keystore AES-GCM）、`AppPreferences.kt`（DataStore）。
4. **最后按需扫一眼 UI 绑定层**：
   - View/XML 页面看 `:app` 的 `MainActivity.kt`（5-Tab、交易角标、`openTrade`/`openOrderDetail`）和 `:feature:market` / `AccountFragment`；
   - Compose 混合页面先看 `:core:design` 的 `HarborTheme.kt` + `HarborComposeView.kt`（统一强制 `DisposeOnViewTreeLifecycleDestroyed` 与唯一 XML 色板），再看 `TradeDeskViewModel.kt`（`SavedStateHandle`）、`TradeConfirmSheetFragment.kt`、`OrderDetailFragment.kt` 与 `SettingsFragment.kt`。

---

## 2. 当前真实 10 模块代码地图（Phase 4 已落地）

| 模块 | 当前真实职责 | 读什么文件最快上手 |
| --- | --- | --- |
| `:app` | 进程入口、`AppContainer`、`StartupGraph`、5-Tab `MainActivity`（交易角标、跨旋转 `PendingAction`、`openTrade`/`openOrderDetail`）、`debug`/`release` 变体 `DevToolsEntry` | `HarborApplication.kt`、`AppContainer.kt`、`StartupGraph.kt`、`MainActivity.kt` |
| `:core:model` | 纯 Kotlin JVM 领域模型（零 Android 依赖）、纯整数分 `MoneyMath`、`ChartIndicators`（`VWAP/MA/BOLL/MACD/RSI`）、`ChartViewport`（S7 视口锁定）、`StreamTelemetry`、`TradeData`/`SessionState` 与路由契约 | `MarketData.kt`、`TradeData.kt`、`MoneyMath.kt`、`ChartIndicators.kt`、`ChartViewport.kt` |
| `:core:design` | 共享 XML 色板 Token（含指标三色日夜配置）、Compose 主题桥接 `HarborTheme`（S8）、强制 `DisposeOnViewTreeLifecycleDestroyed` 的 `HarborComposeView`、`TradeDisplay` 与 `HarborHost` | `HarborTheme.kt`、`HarborComposeView.kt`、`HarborHost.kt`、`res/values/colors.xml` |
| `:core:network` | `AuthApi`/`PrivateApi`/`TradeApi`、`SessionContainer`/`SessionManager`（S2）、`TradeManager`（S4 幂等恢复）、`PublicMarketStore` + `MarketFrameCoalescer`（S1/S5/S6 合批背压）+ `MarketStream`、debug `FaultsApi` | `SessionManager.kt`、`TradeManager.kt`、`PublicMarketStore.kt`、`MarketFrameCoalescer.kt`、`MarketStream.kt` |
| `:core:storage` | Room `HarborDatabase`（5 表，含 `pending_orders`，schema `1.json`）、`RoomLocalCacheStore`、Keystore `EncryptedCredentialStore`、DataStore `AppPreferences` | `HarborDatabase.kt`、`EncryptedCredentialStore.kt`、`AppPreferences.kt` |
| `:feature:market` | 游客/登录态自选与持仓标记、整数位掩码 Payload `QuoteListAdapter` + 零分配 `SparklineView`（S6）、`ManageWatchlistFragment`、详情 + `DetailTradePanel` + 零分配多手势 `CandleChartView` / `ChartScrollView`（S7） | `QuoteListAdapter.kt`、`SparklineView.kt`、`DetailFragment.kt`、`CandleChartView.kt`、`ChartScrollView.kt` |
| `:feature:community` | Phase 1 占位入口（动态广场/路演视频分段骨架，Phase 5 落地大图与 Media3 视频） | `CommunityFragment.kt` |
| `:feature:trade` | **Compose 交易台与 15s 核对弹窗**：`TradeDeskViewModel`（`SavedStateHandle` S3）、五档填价、整数分估算、待确认查单恢复区（S4 UI）、撤单与成交 | `TradeDeskViewModel.kt`、`TradeDeskSavedState.kt`、`TradeDeskFragment.kt`、`TradeConfirmSheetFragment.kt` |
| `:feature:account` | `AuthFragment`（登录/注册/演示登录）、`AccountFragment`（持仓/委托/成交三段联动）、**Compose `OrderDetailFragment`**（状态时间线）、**Compose `SettingsFragment`**（S8 主题/涨跌色/退出/Debug 入口） | `AuthFragment.kt`、`AccountFragment.kt`、`OrderDetailFragment.kt`、`SettingsFragment.kt` |
| `:feature:devtools` | **仅 `debugImplementation` 编译**（Release 变体已关闭）：启动/WS/Session/NET 指标、`FrameMetricsTracker` 慢帧/P95 观测与 S6 合批 A/B 开关、HUD 与远程 `/api/v1/dev/faults` 注入 | `DevToolsFragment.kt`、`DebugStatus.kt`、`FrameMetricsTracker.kt` |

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

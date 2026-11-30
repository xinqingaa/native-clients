# 代码阅读与 Review 指南

本文件回答两个核心问题：**不用逐行通读所有代码，怎么快速看懂整个工程？AI 改完代码后，怎么高效做架构级 Code Review？**

> **状态提示**：本工程正从**早期单模块初版架子**向 [架构方案](../../docs/architecture.md) 确立的 **10 核心模块架构**演进。下方同时列出“当前实际源码入口”与“目标 10 模块映射”，每完成一个开发阶段同步更新。

---

## 1. 怎么读这个工程（从外到内 4 步，不逐行死磕）

每次接手阅读或审阅一个功能时，按固定顺序只看 **4 个关键节点**，5 分钟内即可建立全局视角：

1. **先看入口与装配**：确认对象是谁建的、生命周期归哪一层。
   - 目标架构：看 `:app` 中的 `HarborApplication.kt`（启动 DAG）、`AppContainer.kt`（全局单例）、`SessionContainer.kt`（登录态生命周期）。
   - 当前初版代码：看 `app/src/main/java/dev/nativeclients/harbor/ui/MainActivity.kt` 与 `market/MarketViewModel.kt`。
2. **再看契约与状态结构体（最值钱的一步）**：
   - 看页面的 `UiState`、`Action`、`Effect` 数据类（目标在对应 `:feature:*` 的 `*Contract.kt` / `*ViewModel.kt`），以及 `:core:model` 中的领域模型。
   - **判断标准**：只看 `UiState` 就能推导出这个页面所有可能展示的状态（加载、缓存陈旧、正常、错误、空态），不需要翻 XML 布局或 UI 绘制细节。
3. **顺着状态变化追“副作用”**：
   - 看 `ViewModel` 收到 `Action` 后调了哪个 Repository，Repository 又调了 `:core:network`（HTTP/WS）还是 `:core:storage`（Room/DataStore）。
   - 重点盯死：**这个请求是在哪个 `CoroutineScope` 里发的？取消或切账号时会不会自动死掉？**
4. **最后按需扫一眼 UI 绑定层**：
   - View 页面看 `Fragment` 里怎么 `collect` 状态、怎么把点击事件转成 `Action`；Compose 页面看最外层 `*Route` 如何把 `StateFlow` 转为纯参数传给无状态 `*Screen`。

---

## 2. 模块与当前代码地图

### 2.1 当前真实源码入口（单模块重构前）

当前 `kotlin-app/app/src/main/java/dev/nativeclients/harbor/` 仅包含游客态公开行情初版架子：

| 目录/文件 | 当前职责 | 对照目标架构的已知债务（待重构） |
| --- | --- | --- |
| `ui/MainActivity.kt` | 应用壳、3 个一级 Tab 容器与导航切换 | 当前直接持有 Activity 级 `MarketViewModel`；未来迁至 `AppContainer` + 独立路由协调 |
| `market/MarketViewModel.kt` | 持有行情/详情 StateFlow、网络监听与 WS 订阅 | 职责过重且耦合了市场概览与自选首屏；未来按作用域拆出 `PublicWsCoordinator` 与独立 Feature ViewModel |
| `market/MarketApi.kt` | HTTP 拉取证券资料、报价、市场概览、K 线、资金 | 当前自选与市场概览汇合发布，违反 S1 首屏隔离；未来迁入 `:core:network` 并拆 Retrofit 接口 |
| `market/MarketStream.kt` + `TopicSequences.kt` | OkHttp WS 心跳、单 topic 序号校验与断线重连 | 可复用核心状态机思路，未来升级为单连接多路复用 + 认证态切换 + 背压节流 |
| `ui/WatchlistFragment.kt` + `QuoteListAdapter.kt` | 自选列表、DiffUtil Payload 局部刷新 | 未来迁入 `:feature:market` |
| `ui/DetailFragment.kt` + `CandleChartView.kt` | 个股详情与自定义 Canvas K 线图 | 未来迁入 `:feature:market`，补充手势拦截、零分配绘制与指标计算接口 |
| `ui/MarketFragment.kt` / `SearchFragment.kt` / `AccountFragment.kt` | 市场、搜索、游客态账户页 | 未来分别迁入 `:feature:market` 与 `:feature:account` |

### 2.2 目标 10 核心模块地图（Phase 1 骨架确立）

| 模块 | 一句话职责 | 读什么文件最快上手 |
| --- | --- | --- |
| `:app` | 启动 DAG、`AppContainer`/`SessionContainer`、单 Activity 与 5-Tab 导航宿主 | `HarborApplication.kt`、`AppContainer.kt`、`SessionContainer.kt` |
| `:core:model` | 纯 Kotlin 领域模型、金额封装、错误与状态枚举、跨模块路由契约 | `Instrument.kt`、`Quote.kt`、`Order.kt`、`Money.kt` |
| `:core:network` | OkHttp/Retrofit 接口、单连接 WS 状态机、认证与故障观测拦截器 | `HarborApi.kt`、`MarketStreamClient.kt`、`AuthInterceptor.kt` |
| `:core:storage` | Room 数据库/DAO/迁移、DataStore 偏好、Keystore 凭据存储 | `HarborDatabase.kt`、`PendingOrderDao.kt`、`CredentialStore.kt` |
| `:core:design` | XML 颜色/样式 Token、Compose 主题桥接、通用小控件 | `res/values/colors.xml`、`HarborTheme.kt` |
| `:feature:market` | 自选、市场、搜索、个股详情、专业自定义 K 线 View | `WatchlistViewModel.kt`、`DetailViewModel.kt`、`CandleChartView.kt` |
| `:feature:community` | 图文多图动态流（Coil/Glide + `RecycledViewPool`）与路演短视频流（`ViewPager2 + Media3`） | `FeedViewModel.kt`、`RoadshowPlayerPool.kt` |
| `:feature:trade` | 独立交易台、Compose 核对弹层、幂等提交与撤单协调 | `TradeDeskFragment.kt`、`TradeViewModel.kt`、`OrderRecoveryCoordinator.kt` |
| `:feature:account` | 登录注册、切号、持仓、订单时间线（Compose）、设置（Compose） | `AuthViewModel.kt`、`AccountViewModel.kt`、`SettingsFragment.kt` |
| `:feature:devtools` | **仅 `debugImplementation` 接入**：开发者选项、悬浮 HUD 与 mock 故障联动 | `DevToolsFragment.kt`、`PerfHudOverlay.kt` |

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

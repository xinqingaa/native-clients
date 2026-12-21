# 功能修改落点与调试排障手册

本手册解决两个日常实操问题：**想改一个需求或规则时应该动哪里？线上或本地出了 Bug 应该怎么定位、打断点与复现？**

> **演进提示**：模块入口见[代码阅读与 Review 指南](code-reading-and-review.md#2-当前真实-11-模块代码地图)。S13/S14 的修改落点、断点与真机复现见[社区图文与路演工程手册](community-media.md)。

---

## 1. 功能修改落点速查（改什么 → 动哪几层）

| 你想改什么 | 改动顺序与落点 | 必查联动点 |
| --- | --- | --- |
| **接口新增或变更字段** | 1. [api.md](../../shared/services/docs/api.md) 与 `shared/services/src/`<br>2. `:core:model` 对应数据类<br>3. `:core:network` DTO 与映射<br>4. 若需缓存：`:core:storage` Entity + Room `Migration`<br>5. 对应 `:feature:*` 的 `UiState` 与 UI 绑定 | 检查 DTO 显式映射、默认值与向前/向后兼容；跑 mock 测试与 `:core:model` 单测 |
| **调整业务规则**（如手数、佣金、15s 核对） | 1. [product.md](../../docs/android/product/product.md)<br>2. `shared/services/src/domain.js`（账本权威）<br>3. 客户端仅同步校验提示与展示格式（`:core:model` / `:feature:trade`） | 客户端不自行裁决成交与账本，金额计算严禁用 `Double` |
| **新增/修改一个 View 页面或列表行** | 1. 对应 `:feature:*` 的 `UiState` / `Action` / `ViewModel`<br>2. XML 布局与 `Fragment` / `Adapter`（用 `DiffUtil` Payload）<br>3. 如需新路由：`:core:model` 路由契约 + `:app` 导航宿主 | 检查 `viewLifecycleOwner.repeatOnLifecycle(STARTED)`、浅色/深色与涨跌色 Token |
| **新增/修改一个 Compose 页面或弹层** | 1. 宿主 `Fragment` / `DialogFragment` 统一调用 `:core:design` 的 `composeContent(...)`（自动配置 `DisposeOnViewTreeLifecycleDestroyed` 与 `HarborTheme`）<br>2. 对应 `ViewModel` 用 `SavedStateHandle` 保存草稿并暴露 `StateFlow<UiState>`<br>3. 无状态 `@Composable` 界面（使用 `HarborTheme.colors`，严禁硬编码色板） | 仅 `:core:design`、`:feature:trade`、`:feature:account` 启用 Compose；不引入 Navigation Compose；不把跨页业务态塞进 `remember` |
| **调整冷启动顺序或新增初始化项** | 1. `:app` 的 `StartupGraph` / `HarborApplication` / `AppContainer`<br>2. 明确归类为同步 / 异步并发 / 懒加载 | 对照修改前后 TTID/TTFD 打点，严禁在主线程引入磁盘/网络阻塞 |
| **修改行情频率处理或 K 线绘制/手势** | 1. 合批背压与统计：`:core:network` 的 `MarketFrameCoalescer` / `PublicMarketStore`<br>2. 指标与视口状态机：`:core:model` 的 `ChartIndicators` / `ChartViewport`（JNI 对照在 `:core:chart-native`）<br>3. 绘制与手势拦截：`:feature:market` 的 `CandleChartView` / `ChartScrollView` | 检查 `onDraw` 零临时对象分配、`pinnedToLatest == false` 时不被新 tick 拉回、手势不与父 `ChartScrollView` 冲突 |
| **升级 Room 表结构（S12）** | 1. 更新 `:core:storage` Entity 字段与 `HarborDatabase` 版本号<br>2. 编写非破坏性 `MIGRATION_X_Y` 并在 `HarborDatabase` 注册<br>3. 编译导出新 `N.json` schema 并补齐 `HarborDatabaseMigrationTest` | 严禁开启 `fallbackToDestructiveMigration()`；验证旧版本表记录 0 丢失 |
| **调整混淆规则或 Native JNI 边界（S10/S11）** | 1. 应用级规则在 `app/proguard-rules.pro`；JNI 模块自保护在 `core/chart-native/consumer-rules.pro`<br>2. Native 算子在 `core/chart-native/src/main/cpp/chart_indicators.cpp` | 禁止宽泛整包 `-keep`；修改后复跑 `:app:assembleRelease` 拆包审计与 `Retrace` 栈还原 |

---

## 2. 调试与排障工具箱

### 2.1 一键运行、日志与断点

基础启动、重启、停进程、按当前 App PID 过滤日志，以及 Android Studio / 终端 `jdb` 断点调试命令，统一维护在 [Android 工程入口](../README.md#一键启动)：

- 重新构建并安装：`./kotlin-app/run-debug.sh`
- 仅重启观察冷启动：`./kotlin-app/run-debug.sh --restart`
- 只看本 App 日志：`./kotlin-app/run-debug.sh --logs`
- 启动阶段即挂起等调试器：`./kotlin-app/run-debug.sh --restart --wait-for-debugger`

### 2.2 按症状选断点与排查路径

| 出现什么现象 | 第一时间查哪里 | 推荐断点 / 检查点 |
| --- | --- | --- |
| **首屏白屏慢、断线提示不消或接口连不上** | 1. 宿主机执行 `curl http://127.0.0.1:4317/api/v1/health`<br>2. 检查 `adb reverse --list` 是否有 `tcp:4317`<br>3. 查看 Logcat 网络与启动日志 | 断点打在冷启动入口（`MainActivity.onCreate` / `StartupGraph`）与首屏仓库请求处，确认是否被非首页接口拖住 |
| **报价不更新、切网后卡死或显示旧数据** | 查看 WebSocket 状态机日志（连接、`hello`、`ping/pong`、`epoch`、`sequence` 缺口与 `snapshot`） | 断点打在 `MarketStream` 的心跳超时回调、`ConnectivityMonitor` 网络变更回调与 `TopicSequences` 校验处 |
| **切换账号后闪现旧账号数据** | 检查 `SessionContainer` 重建日志与请求的 `sessionId` 标记 | 断点打在 `SessionManager.switchSession()` 与仓库写回边界，验证旧 `sessionId` 响应是否被丢弃 |
| **旋转屏幕或后台杀进程后页面状态/交易草稿丢失** | 用 `adb shell am kill dev.nativeclients.harbor.debug`（App 退后台后执行）复现进程被杀 | 断点打在 `TradeDeskViewModel.restore()` / `TradeDeskSavedState` 读取 `SavedStateHandle` 处，以及 `TradeManager` 初始化扫描 Room `pending_orders` 处 |
| **下单超时后担心重复下单或状态不同步** | 开启 mock 丢回执故障开关（`dropNextOrderCommitResponse: true`）复现，检查 `clientOrderId` 与 `GET /orders/by-client-id/{id}` 响应 | 断点打在 `TradeManager.submitOrder()` 提交前 `savePending` 落盘处与 `TradeManager.recoverPendingOrder()` 的 `findOrder` / 重试分支 |
| **列表闪烁、滑动掉帧或 K 线拖动卡顿** | 1. 在「开发者选项」开启 20Hz 高频并切换「行情合批背压」做 A/B 对照<br>2. 观察顶部 HUD 与 `FrameMetricsTracker` 的 `IN/s · PUB/s · JANK% · P95`<br>3. 打开 Android Studio Profiler（CPU + Memory Allocation）检查 `onDraw` 分配 | 检查 `QuoteListAdapter` 整数位掩码 Payload 分支、`PublicMarketStore` 合批窗口、`ChartScrollView.onInterceptTouchEvent` 与 `CandleChartView.onDraw` 零临时分配 |
| **Release 包崩溃、包体膨胀或解析失败** | 用 Android Studio **Build → Analyze APK** 检查 DEX / `resources.arsc` / `.so` 组成；用 SDK `r8.jar` 的 `Retrace` + `mapping.txt` 还原混淆堆栈 | 检查 DTO 字段映射、`proguard-rules.pro` / `consumer-rules.pro` 与实际打入的 ABI `.so` |
| **主线程偶发卡顿、磁盘违规或验证 JNI 加速比（S9/S10）** | 1. Debug 包默认挂载 `StrictMode` 与 50ms 心跳看门狗，Logcat 过滤 `HarborStall` / `StrictMode`<br>2. 在「开发者选项」触发主线程 I/O 或 600ms 阻塞按钮验证捕获，点击「10,000 点指标基准」对比 Kotlin 与 JNI 耗时 | 确认所有看门狗与 `StrictMode` 均在 `:feature:devtools` 内且 Release 0 残留 |

### 2.3 配合共享 Mock 与开发者选项复现高阶故障（已可用）

`/api/v1/dev/faults` 与 Debug 版 **「账户 → 设置 → 开发者选项」** 均已落地，支持两种方式触发与复现：

- **手机上直接操作（推荐，真机切网不插线也能用）**：进入 **账户 → 设置 → 开发者选项**，打开「顶部调试 HUD」，点击「/market 慢响应 5s」或「/market 返回 500」后重启 App，直接观察自选首页秒开而市场页独立等待/报错（S1）；或点击「20Hz 高频」「心跳静默」「序号缺口」「一键复位」。
- **终端 `curl` 触发**：
  1. 注入 `/market` 5 秒慢响应：`curl -X PUT http://127.0.0.1:4317/api/v1/dev/faults -H 'Content-Type: application/json' -d '{"routeRules":[{"path":"/api/v1/market","delayMs":5000}]}'`
  2. 注入 20Hz 高频推流：`curl -X PUT http://127.0.0.1:4317/api/v1/dev/faults -H 'Content-Type: application/json' -d '{"quoteTickIntervalMs":50}'`
  3. 一键复位全部故障：`curl -X DELETE http://127.0.0.1:4317/api/v1/dev/faults`

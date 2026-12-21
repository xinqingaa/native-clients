# 海港 Android App

本目录承载海港港股模拟交易 Android 工程（Kotlin，View/XML 为主、Jetpack Compose 为辅），是当前仓库唯一活跃的原生客户端实现。

> **当前真实状态（Phase 1–6 全闭环 · 11 个一等模块 · S1–S14 全部落地）**
>
> 已按 [架构方案](../docs/android/product/architecture.md) 完成 **11 个一等模块**与完整港股行情、交易、富媒体社区及底层工程治理闭环（**S1–S14**）：
> - **持久化与演进（S12）**：Room `2.8.0`（KSP `2.3.6`，`exportSchema = true` 已生成 `1.json` 与 `2.json`，含公开行情与按 `userId` 隔离的自选/账户/待确认订单表及非破坏性 `MIGRATION_1_2`）、DataStore `1.1.7`（主题/涨跌色/Debug HUD）、Android Keystore `AES/GCM/NoPadding` 加密凭据。
> - **会话、弱网与交易一致性（S1 / S2 / S3 / S4 / S5 / S8）**：显式 `AppContainer` + `SessionContainer` / `SessionManager`（切号取消、401 单飞刷新、`sessionId` 写回屏障）、`ConnectivityManager` 网络句柄切换与 WS 私有主题（`watchlist`/`account`/`orders`）；纯整数分 `MoneyMath`；`TradeManager` 提交前落盘 `pending_orders`、504 丢回执按 `by-client-id` 查单恢复（S4）；`TradeDeskViewModel` 借 `SavedStateHandle` 恢复草稿与有效确认单的同一 `clientOrderId`（S3）。
> - **高频渲染背压与专业 Canvas K 线（S6 / S7）**：`MarketFrameCoalescer` 160ms 最新值合批（快照与私有帧直通）、整数位掩码 DiffUtil Payload 局部刷新、零临时列表分配 `SparklineView`、Debug 专属 `FrameMetricsTracker` 120 帧慢帧/P95 观测与合批 A/B 开关（S6）；纯 Kotlin 原始 `FloatArray` 指标引擎 `ChartIndicators`（`VWAP`/`MA5·10·20`/`BOLL(20,2)`/`MACD(12,26,9)`/`RSI(6,12,24)`）、`ChartViewport` 历史视口时间锚定、`ChartScrollView` 无冲突横滑/双指缩放/十字线交互与严格零分配 `CandleChartView.onDraw`（S7）。
> - **View/XML + Jetpack Compose 混合落地（S8）**：仅在 `:core:design`、`:feature:trade`、`:feature:account` 启用 Compose（`compose-bom:2025.05.00`），保持单一 Fragment 导航栈、统一 `DisposeOnViewTreeLifecycleDestroyed` 与唯一 XML 色板；`:feature:devtools` 严格 `debugImplementation` 隔离（Release 零残留）。
> - **社区图文与路演（Phase 5，S13–S14）**：动态广场接入服务端分页、互动和真实多图（含全屏 `ViewPager2` 缩放画廊），路演使用竖向 `ViewPager2`、Media3、`SimpleCache` 50MB LRU + 5 视频邻页预缓冲与页面播放器池。运行前执行 `npm --prefix shared/services run media:generate`。验证与调试入口见[社区图文与路演工程手册](docs/community-media.md)。
> - **稳定性、构建 R8 与 Native JNI 边界（Phase 6，S9–S12）**：Debug 专属 `StrictMode` + 主线程 50ms 心跳看门狗（`>=150ms` 抓取顶部 12 帧调用栈，S9）；新增 `:core:chart-native` C++17 JNI 批处理模块与 Kotlin 对照基准（S10）；开启 Gradle 并行/缓存、R8 全模式裁剪与资源瘦身，并完成 `mapping.txt` 实测 `Retrace` 还原（S11）。

## 工程内文档（读码、Review、修改与调试）

阅读或 Review 本工程时，无需逐行通读全部源码，优先查阅以下实操手册：

| 文档 | 解决什么问题 |
| --- | --- |
| [Flutter 视角读 Android 生态](docs/ecosystem-for-flutter-devs.md) | 本工程核心库与 Android 机制的白话翻译及与 Dart/Flutter 的真实差异 |
| [代码阅读与 Review 指南](docs/code-reading-and-review.md) | 当前 11 模块源码地图、4 步读码顺序与 PR Review 6 条红线 |
| [功能修改与调试排障手册](docs/modify-and-debug.md) | 改字段/改规则/加页面/改渲染的落点，以及按症状打断点、查日志与复现故障 |
| [DI 选型与 Hilt 对照](docs/di-and-hilt-guide.md) | 显式 `AppContainer`/`SessionContainer` 的原因与 Hilt 机制逐项对照 |
| [Android 环境配置](docs/codex-setup.md) | Android Studio、SDK、JDK 与 Codex 配置 |

外层上游约束见 [产品方案](../docs/android/product/product.md)、[设计语言](../docs/android/product/design.md)、[架构方案](../docs/android/product/architecture.md) 与 [接口契约](../shared/services/docs/api.md)。

## 一键启动

接上 USB 真机并授权调试，或先启动已有模拟器。在 Mac 的系统终端、Ghostty 或 Android Studio 底部的 Terminal 中，在仓库根目录运行脚本。

```bash
./kotlin-app/run-debug.sh
```

脚本选择设备，启动或复用本地 mock，检查接口并设置 ADB 转发，然后构建、安装并打开 Debug 版。连接多台设备时用 `--serial <设备序列号>` 指定目标，序列号可通过 `adb devices -l` 查看。

### 从 Cursor、VS Code 或系统终端控制 App

下面的命令都从仓库根目录运行。改了代码后，再运行一次默认命令重新构建和安装。只想重新走启动流程时，用 `--restart` 打开已安装的 APK。

```bash
./kotlin-app/run-debug.sh --restart
./kotlin-app/run-debug.sh --stop
./kotlin-app/run-debug.sh --logs
```

停止只结束手机上的 App 进程，mock 继续运行。`--logs` 按当前 App 进程过滤 Logcat，按 Ctrl+C 退出日志。重启后进程 ID 会变化，重新运行日志命令即可。

### 从终端打断点

终端安装的是可调试的 Debug 版。可以从 Android Studio 的 **Attach debugger to Android process** 附加到已运行的进程，也可以在终端用 JDK 自带的 `jdb` 附加。Cursor 或 VS Code 的图形断点需要支持 Android/JDWP 的调试扩展。 [Android 官方调试说明](https://developer.android.com/studio/debug#attach-debugger) · [JDK 调试器说明](https://docs.oracle.com/en/java/javase/23/docs/specs/man/jdb.html)

要从启动阶段开始调试，先让 App 等待调试器。`adb forward` 为调试器分配 Mac 本地端口，`adb reverse` 继续负责让手机访问 mock。下面以一台设备为例，多台设备时给脚本和 `adb` 都指定同一个目标。

```bash
./kotlin-app/run-debug.sh --restart --wait-for-debugger
```

等设备显示正在等待调试器后，在同一终端继续。

```bash
app_pid=$(adb shell pidof -s dev.nativeclients.harbor.debug | tr -d '\r')
debug_port=$(adb forward tcp:0 "jdwp:$app_pid")
jdb -attach "127.0.0.1:$debug_port"
adb forward --remove "tcp:$debug_port"
```

`jdb` 附加后，可用 `stop in dev.nativeclients.harbor.ui.MainActivity.onCreate` 设置方法断点，用 `cont` 继续。退出 `jdb` 后执行代码块的最后一行清理转发。`jdb` 若未加入 PATH，可使用已配置 JDK 的 `bin/jdb`。

### 从 Android Studio 调试

用 Android Studio 打开 `kotlin-app/`。在 IDE 底部的 Terminal 中切到该目录，运行下面的命令，再用 `app` 运行配置点 Run 或 Debug。

```bash
./run-debug.sh --prepare
```

`--prepare` 只准备 mock 和转发，可以重复执行。脚本选择的设备要和 Android Studio 里选中的设备一致。脚本启动的 mock 在后台持续运行，日志位于仓库的 `shared/services/.data/harbor-mock.log`。

### 手动排查与构建

如果 App 提示连接失败，先从 Mac 检查 `curl http://127.0.0.1:4317/api/v1/health`，再执行 `adb reverse --list` 确认设备侧有 `tcp:4317 tcp:4317`。需要手动控制服务时，从仓库根目录运行 `npm --prefix shared/services start`，另开终端执行 `adb reverse tcp:4317 tcp:4317`。停止脚本启动的后台 mock 时，用 `lsof -nP -iTCP:4317 -sTCP:LISTEN` 找到监听进程，核对为本项目的 Node 服务后执行 `kill -TERM <PID>`。在终端前台启动的 mock 可以用 Ctrl+C 停止。

Debug 默认连接设备侧 `http://127.0.0.1:4317`，仅对该回环地址放行 HTTP。需要实测真机 Wi-Fi 和蜂窝切换时，可用 `-PharborMockUrl=https://<host>` 构建 Debug 包，服务地址需在两种网络下可达并支持 WebSocket Upgrade。USB 转发用于本地调试。Release 包默认没有 mock 服务地址。

构建要求为 AGP 9.0.1（内置 Kotlin）、Gradle Wrapper 9.1.0、JDK 17–25、Android SDK Platform 36 和 Build-Tools 36.1.0。应用支持 API 26 及以上设备。一键启动还需要 Node.js 22 或更新版本。工具安装和 Gradle JVM 设置见[环境说明](docs/codex-setup.md)。也可在 `kotlin-app/` 手动构建和检查。

```bash
./gradlew --no-daemon :core:model:test :core:storage:testDebugUnitTest :core:network:testDebugUnitTest :core:chart-native:testDebugUnitTest :feature:trade:testDebugUnitTest :feature:community:testDebugUnitTest :app:assembleDebug :app:assembleRelease :app:lintDebug
```

APK 位于 `app/build/outputs/apk/debug/app-debug.apk`（Debug 应用 ID 为 `dev.nativeclients.harbor.debug`）与 `app/build/outputs/apk/release/app-release-unsigned.apk`。若 macOS 终端走系统 HTTP 代理拉取依赖，可在 `./gradlew` 后附加 `-Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=<port> -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=<port>`。

## S1–S8 真机十分钟一趟过验收清单

接上真机后在仓库根目录运行一次 `./kotlin-app/run-debug.sh`，按以下 6 步即可把 Phase 1–4 全部核心场景（S1–S8）一次验完：

1. **S1 冷启动首屏隔离 + S8 主题/涨跌色**：先在「账户 → 设置（Compose 页）」切深浅色与红涨绿跌/绿涨红跌，确认返回自选/市场（View 页）后配色完全一致；再进「开发者选项」打开顶部调试 HUD，点「`/market` 慢响应 5s」并 `./kotlin-app/run-debug.sh --restart`，观察自选首屏秒开而切到市场 Tab 时独立等待；最后点「一键复位」。
2. **S2 登录续接与切号硬隔离**：游客态点进腾讯详情点击「买入」，完成「演示账户」登录后自动带入腾讯买入草稿；在「自选 → 管理」拖拽排序验证生效。
3. **S3 进程重建恢复 + S4 504 丢回执幂等恢复**：
   - 在交易台输入价格与数量点「核对委托」弹出 15 秒倒计时，切后台并执行 `adb shell am kill dev.nativeclients.harbor.debug` 后重新点开 App，确认草稿保留、未过期沿用同一 `clientOrderId` / 已过期回到草稿不重发；
   - 到「开发者选项」点「丢弃下次下单回执（504）」，回交易台下单确认看到「待确认委托」卡片 → 再次杀进程重启 → 点击「立即查单恢复」找回唯一委托，点进委托详情查看状态时间线与撤单。
4. **S6 高频背压 A/B 对照**：在「开发者选项」点「20Hz 高频」并观察顶部 HUD 与面板内 `IN/s · PUB/s · JANK%`，切换「行情合批背压（开启 vs 关闭）」并滚动自选列表，对照开启合批时 `PUB/s` 骤降至 ~6/s 且列表无闪烁。
5. **S7 专业 Canvas K 线交互**：在 20Hz 高频推送下进入腾讯详情，切日 K，切换 `MA / BOLL` 与 `VOL / MACD / RSI`，左滑看历史 K 线并双指缩放，观察**高频推送期间历史视口不被拉回最新**、纵滑外层页面不打架、长按/点选十字线联动指标读数，点「回到最新」恢复跟随；切分时确认 VWAP 线与昨收虚线。
6. **S5 弱网/心跳恢复**：在「开发者选项」点「心跳静默」或停止本地 mock 再启动，观察旧报价保留并标陈旧，恢复后自动重连并同步最新快照；结束后点「一键复位」。

## 当前验证

- **2026-12-01（Phase 6，底层治理 S9–S12 + 6 篇通用架构专题）**：
  - **S11 R8 全模式裁剪与 Retrace**：开启 `isMinifyEnabled = true`、`isShrinkResources = true`、`zh/en` 精简语种资源与 38 行最小化 `proguard-rules.pro` 后，Release APK 由开启前基线 **`12.02 MB`**（3 DEX / `resources.arsc` `1,021.6 KB`）降至 **`2.82 MB`**（**-76.5%**，合并为单 DEX、`resources.arsc` `200.8 KB`）；接入 `:core:chart-native`（`arm64-v8a` + `armeabi-v7a` 双 ABI `.so` 合计 `535.5 KB`）后最终 Release APK 为 **`3.35 MB`**。通过 Android SDK `r8.jar` 实测 `Retrace` 还原 `s8.x3.a(SourceFile:0)` → `TradeManager.access$findOrder(TradeManager.kt:22)`。
  - **S12 Room `v1 → v2` 非破坏性迁移与兼容测试**：`HarborDatabase` 升级至 `version = 2` 并导出 [2.json](core/storage/schemas/dev.nativeclients.harbor.core.storage.HarborDatabase/2.json)，通过真实 `sqlite-jdbc` 执行 `1.json` DDL → 写入 5 张表 → 应用 `MIGRATION_1_2` → 校验表结构与 0 数据丢失；同步验证 4 个核心接口未知字段向前兼容与迁移后待确认订单不重复提交。
  - **S9 稳定性看门狗与 S10 `:core:chart-native` C++ JNI**：新增 Debug 专属 `MainThreadMonitor`（`StrictMode` + 50ms 心跳 `>=150ms` 抓取顶部 12 帧）与 `:core:chart-native` C++17 JNI 模块（RAII 释放数组、10,000 根 K 线 Kotlin vs JNI 对照基准、`consumer-rules.pro`）。
  - **全量构建、单测与产物审计**：离线执行 `./gradlew --no-daemon --offline :core:model:test :core:storage:testDebugUnitTest :core:network:testDebugUnitTest :core:chart-native:testDebugUnitTest :feature:trade:testDebugUnitTest :feature:community:testDebugUnitTest :app:assembleDebug :app:assembleRelease :app:lintDebug` 一次通过（**1m 41s `BUILD SUCCESSFUL`**），**49/49 Android JVM 单测全绿**（`:core:model` 15、`:core:storage` 2、`:core:network` 16、`:core:chart-native` 5、`:feature:trade` 3、`:feature:community` 8）；Release APK 二进制审计确认 `feature/devtools`、`MainThreadStallWatchdog`、`installStrictMode`、`FaultsApi`、`FrameMetricsTracker`、`CommunityLab` 均为 **0 残留**。
  - **真机观测**：无线 ADB 小米真机安装最新 `app-debug.apk`，冷启动 `328ms`，设备既有 `v1` 数据库经 `MIGRATION_1_2` 无缝升级，0 崩溃与 0 启动卡顿（临时签名 Release APK 因不同 `applicationId` 在锁屏态触发系统 `INSTALL_FAILED_USER_RESTRICTED`，待亮屏解锁后由用户手动确认安装）。
  - **知识正文沉淀**：完成 [docs/android/](../docs/android/README.md) 全部 6 篇通用架构与场景专题（共 19 张去业务化矢量 SVG，均经 `xmllint` 与无头浏览器渲染视觉核验）。

- **2026-12-01（Phase 5，社区 S13/S14）**：
  - Node mock 15 项测试通过。生成的 JPEG 与 H.264/AAC MP4 通过真实 HTTP 读取，视频 Range 实测 206。测试覆盖账号状态、游标、重复写入、区间字节和限速复位。
  - Android Studio JBR 25 经代理缓存新增依赖，随后 `--offline` 通过核心、交易与社区 JVM 测试、Debug/Release 装包及 App、社区模块的 Debug Lint。Android 单测共 36 项，其中社区 5 项。Release APK 为 12,598,395 B，上一阶段同机 Debug/Release 离线构建的 Release APK 为 9,795,957 B。依赖树、DEX、资源和合并清单审计未发现开发者组件、故障 DTO／接口、社区指标和对照资源、mock 地址与明文放行。
  - Android 17 / API 37 真机已验证多图筛选、原图预览、标的跳转、游客评论登录续接、列表 500 重试，以及路演首帧、竖滑、暂停、比亚迪行情跳转、离屏释放和 MP4 503 后重试。两种 Surface 均实际出图。采样条件、原始 TTFF 和 S13 待测项见[社区工程手册](docs/community-media.md#2026-12-01-验证记录)。

- **2026-12-01（UI 体验精修 + 开发者选项按原型重做 + Mock 常开市与撮合开关）**：
  - 共享 mock 服务（[domain.js](../shared/services/src/domain.js) · [server.js](../shared/services/src/server.js) · [api.md](../shared/services/docs/api.md)）：`createStockServer` 默认 `autoClose = false` 避免长驻本地调试自动休市，并在 `/api/v1/dev/faults` 新增 `marketClosed`（模拟休市）与 `allowOrderFill`（允许撮合成交）开关；`npm --prefix shared/services test` **13/13 通过**。
  - Android 端完成 6 项真机体验修复：消除 5 处错误/状态提示引发的按钮上下抖动（交易台、登录抽屉、15s 核对抽屉、账户页、开发者选项）；重画八齿设置齿轮 `ic_gear` 并统一底栏 5 个线框图标与 `#1F6FEB` 启动图标；清理多余「模拟」文案并对齐 `HKD 182,680.50` 初始资金；统一「管理自选」「搜索证券」48dp 紧凑顶栏；按 `prototype/index.html` 重做「开发者选项」（三张开关卡片、双向开关同步、内置 5 条「使用说明」弹框、HUD 右侧「调试」快捷入口）。
  - 宿主机离线执行 `./gradlew --no-daemon --offline :core:model:test :core:network:testDebugUnitTest :feature:trade:testDebugUnitTest :app:assembleDebug :app:assembleRelease :app:lintDebug` 一次通过（**1m 3s `BUILD SUCCESSFUL`**），**31/31 Android 单测全绿**；Release APK（`9.34 MB`）二进制审计确认 `feature/devtools`、`DevToolsGuideDialog`、`FrameMetricsTracker`、`FaultsApi` 与 `fragment_dev_tools` 均为 **0 残留**；已安装至无线 ADB 真机并完成冷启动校验（`355ms`，进程存活且 `logcat` 零异常，待解锁后做手工交互抽检）。
- **2026-11-30（Phase 4.5：全量页面 1:1 对齐 `prototype/index.html` 视觉、色板与交互布局）**：
  - 对齐范围：`:core:design` 浅/深色 Token（`#F3F5F8`/`#0D1015`、`#1F6FEB`/`#4C8EFF`、`#D93848`/`#0FA968` 等）与 `HarborTheme`；`:app` 底部 5-Tab 顺序（`自选 / 市场 / 交易 / 社区 / 账户`）+ 独立红点角标 + `#0F172A` 顶部 HUD；`:feature:market` 自选三指数横条/分组胶囊/三态排序/实底涨跌幅药丸 `.pct-pill`、市场涨跌分布/三榜单、个股详情双栏行情头 + 268dp K 线高低极值箭头/右侧现价胶囊/缩放小钮 + 五档深度条盘口 + 固定红买绿卖底栏；`:feature:trade` 游客全貌可见 + 双栏券商交易台（紧凑步进器 + `1/4·1/2·3/4·全仓` + 右侧五档深度盘口）+ 15s 核对抽屉；`:feature:account` 深海蓝渐变资产英雄卡（含金额脱敏）+ 连线委托时间线 + 分段胶囊设置页 + 登录底部抽屉；以及社区双 Tab 顶栏与开发者面板卡片化排版。
  - 宿主机执行 `./gradlew --no-daemon --offline :core:model:test :core:network:testDebugUnitTest :feature:trade:testDebugUnitTest :app:assembleDebug :app:assembleRelease :app:lintDebug` 全部一次通过，**31/31 单元测试全绿**，Release APK 保持 `:feature:devtools` / `FrameMetricsTracker` / `FaultsApi` **0 残留**。
- **2026-11-30（Phase 4：高频背压合批/Payload/FrameMetrics S6 + 专业 Canvas K 线/指标/手势/零 GC S7）**：
  - 使用 Android Studio JBR 25 执行 `./gradlew --no-daemon --offline :core:model:test :core:network:testDebugUnitTest :feature:trade:testDebugUnitTest :app:assembleDebug :app:assembleRelease :app:lintDebug` 全部通过（**51s `BUILD SUCCESSFUL`**，零新增外网依赖）。
  - 单元测试 **31/31 通过（0 失败）**：`:core:model` 15 项（`MarketRecoveryTest` 3 + `MoneyMathTest` 3 + `ChartIndicatorsTest` 4 + `ChartViewportTest` S7 5）、`:core:network` 13 项（`PublicMarketStoreTest` S1 1 + `SessionIsolationTest` S2 2 + `NetworkHandoffRecoveryTest` S5 1 + `OrderRecoveryTest` S4 3 + `BackpressureCoalescingTest` S6 6）、`:feature:trade` 3 项（`TradeDraftSavedStateTest` S3 3）。
  - **APK 二进制产物审计**：`app-debug.apk`（13.07 MB）包含 `fragment_dev_tools.xml`、`:feature:devtools`、`FrameMetricsTracker` 与 `FaultsApi`；`app-release-unsigned.apk`（9.21 MB）中 `:feature:devtools`、`FrameMetricsTracker`、`FaultsApi` 与 `fragment_dev_tools.xml` 均为 **0 残留**。
  - 待真机实测项：按上方「S1–S8 真机十分钟一趟过验收清单」集中实测（含 20Hz 合批开关前后 `FrameMetrics` 慢帧率对照、K 线多手势与 Profiler 内存分配观测）。
- **2026-11-30（Phase 3：交易闭环 + 幂等查单恢复 S4 + Compose 互操作 S8 + 进程重建 S3）**：
  - 使用 Android Studio JBR 25 执行 `./gradlew --no-daemon --max-workers=2 :core:model:test :core:network:testDebugUnitTest :feature:trade:testDebugUnitTest :app:assembleDebug :app:assembleRelease :app:lintDebug`（经本地代理首次拉取 `androidx.compose:compose-bom:2025.05.00` 与 `lifecycle-runtime-compose:2.9.4`）全部通过（**3m 16s `BUILD SUCCESSFUL`**）。
  - 单元测试 **16/16 通过**：`:core:model` 6 项（`MarketRecoveryTest` 3 + `MoneyMathTest` 3）、`:core:network` 7 项（`PublicMarketStoreTest` S1 1 + `SessionIsolationTest` S2 2 + `NetworkHandoffRecoveryTest` S5 1 + `OrderRecoveryTest` S4 504 丢回执重启查单/过期清理/部分成交撤单 3）、`:feature:trade` 3 项（`TradeDraftSavedStateTest` S3 有效预览复用 `clientOrderId`/过期回草稿/改价清预览 3）。
  - **APK 二进制产物审计**：`app-debug.apk`（12.37 MB）含 `fragment_dev_tools.xml` 与 `:feature:devtools`/`FaultsApi`；`app-release-unsigned.apk`（9.17 MB，当前未启用 R8 裁剪，计划在 Phase 6 S11 治理）中 `:feature:devtools`、`fragment_dev_tools.xml` 与 `FaultsApi` 均为 **0 残留**。
  - 待真机实测项：真机 504 丢回执下单→杀进程恢复查单（S4）、交易弹窗旋转与后台杀进程恢复（S3）、Compose 设置页切换深浅色/涨跌色与 View 页一致性（S8）、以及 Phase 2 既有待真机项。
- **2026-11-30（Phase 2：Room/DataStore/Keystore + `SessionContainer` 切号隔离 S2 + 切网恢复 S5 + 登录/自选管理/账户 UI）**：
  - 使用 Android Studio JBR 25 执行 `./gradlew --no-daemon --offline :core:model:test :core:network:testDebugUnitTest :app:assembleDebug :app:assembleRelease :app:lintDebug` 全部通过（**50s `BUILD SUCCESSFUL`**，零新增外网请求）。
  - 单元测试 **7/7 通过**：`:core:model` 3 项（序号缺口、快速重订阅、图表身份防覆盖）+ `:core:network` 4 项（`PublicMarketStoreTest` S1 1 项、`SessionIsolationTest` S2 切号屏障 + 401 单飞刷新 2 项、`NetworkHandoffRecoveryTest` S5 Wi-Fi↔蜂窝句柄切换恢复 1 项）。
  - Room `exportSchema = true` 已生成 [1.json](core/storage/schemas/dev.nativeclients.harbor.core.storage.HarborDatabase/1.json)。
  - **APK 二进制产物审计**：`app-debug.apk`（6.0 MB）包含 `fragment_dev_tools.xml` 与 `:feature:devtools`/`FaultsApi`；`app-release-unsigned.apk`（4.3 MB）中 `:feature:devtools`、`fragment_dev_tools.xml` 与 `FaultsApi` 均为 **0 残留**。
  - 待真机实测项：真机冷启动 S1 打点、登录/注册/切账号、自选拖拽排序与 409 冲突提示、外观深浅色/涨跌色切换、Wi-Fi ↔ 蜂窝实网切换恢复。
- **2026-11-30（Phase 1：10 模块骨架 + S1 首屏隔离 + 开发者选项 + Mock 故障控制）**：
  - 共享 mock 服务执行 `npm --prefix shared/services test` **12/12 通过**（含 `/api/v1/dev/faults` 5 类故障开关与复位集成测试）。
- **2026-11-29（早期单模块初版验证留档）**：USB 真机验证过脚本构建、安装、启动、停止、按进程查看日志与 `jdb` JDWP 断点命中 `MainActivity.onCreate`。

## 源码入口

| 入口 | 职责 |
| --- | --- |
| [HarborApplication](app/src/main/java/dev/nativeclients/harbor/HarborApplication.kt) · [AppContainer](app/src/main/java/dev/nativeclients/harbor/AppContainer.kt) | 进程入口与显式手工根容器，装配 Room、DataStore、Keystore、网络、会话与 Debug 变体入口 |
| [SessionContainer](core/network/src/main/java/dev/nativeclients/harbor/core/network/SessionContainer.kt) · [SessionManager](core/network/src/main/java/dev/nativeclients/harbor/core/network/SessionManager.kt) | 登录会话作用域容器、切号取消与 `sessionId` 写回屏障（S2）、并发 401 单飞刷新 |
| [HarborDatabase](core/storage/src/main/java/dev/nativeclients/harbor/core/storage/HarborDatabase.kt) · [EncryptedCredentialStore](core/storage/src/main/java/dev/nativeclients/harbor/core/storage/EncryptedCredentialStore.kt) · [AppPreferences](core/storage/src/main/java/dev/nativeclients/harbor/core/storage/AppPreferences.kt) | Room 5 张表（`v2` 非破坏性 `MIGRATION_1_2`、`1.json`/`2.json` 导出 schema 与 `userId` 隔离）、Keystore AES-GCM 加密凭据、DataStore 偏好 |
| [NativeChartIndicators](core/chart-native/src/main/java/dev/nativeclients/harbor/core/chartnative/NativeChartIndicators.kt) · [chart_indicators.cpp](core/chart-native/src/main/cpp/chart_indicators.cpp) · [proguard-rules.pro](app/proguard-rules.pro) | S10 C++17 JNI 批处理指标与 RAII 数组释放、Kotlin/JNI 基准对照，以及 S11 最小化 R8 混淆规则 |
| [StartupGraph](app/src/main/java/dev/nativeclients/harbor/StartupGraph.kt) · [StartupTracker](app/src/main/java/dev/nativeclients/harbor/StartupTracker.kt) | 冷启动依赖编排（首帧后并发恢复偏好与加密会话）与启动耗时打点 |
| [PublicMarketStore](core/network/src/main/java/dev/nativeclients/harbor/core/network/PublicMarketStore.kt) · [MarketFrameCoalescer](core/network/src/main/java/dev/nativeclients/harbor/core/network/MarketFrameCoalescer.kt) · [MarketStream](core/network/src/main/java/dev/nativeclients/harbor/core/network/MarketStream.kt) | S1 首屏解耦、S5 切网重建与私有 WS 认证、S6 160ms 高频背压合批与 `StreamTelemetry` |
| [ChartIndicators](core/model/src/main/kotlin/dev/nativeclients/harbor/core/model/ChartIndicators.kt) · [ChartViewport](core/model/src/main/kotlin/dev/nativeclients/harbor/core/model/ChartViewport.kt) · [CandleChartView](feature/market/src/main/java/dev/nativeclients/harbor/feature/market/CandleChartView.kt) · [ChartScrollView](feature/market/src/main/java/dev/nativeclients/harbor/feature/market/ChartScrollView.kt) | S7 纯 Kotlin 原始数组指标引擎（`VWAP/MA/BOLL/MACD/RSI`）、历史视口锁定、无冲突手势与零分配 Canvas 绘制 |
| [QuoteListAdapter](feature/market/src/main/java/dev/nativeclients/harbor/feature/market/QuoteListAdapter.kt) · [SparklineView](feature/market/src/main/java/dev/nativeclients/harbor/feature/market/SparklineView.kt) | 整数位掩码 DiffUtil Payload 局部刷新与零临时列表分配分时小图（S6） |
| [MainActivity](app/src/main/java/dev/nativeclients/harbor/ui/MainActivity.kt) | 5-Tab 底部导航宿主、跨旋转 `PendingAction` 续接、主题同步与 Debug HUD |
| [WatchlistFragment](feature/market/src/main/java/dev/nativeclients/harbor/feature/market/WatchlistFragment.kt) · [ManageWatchlistFragment](feature/market/src/main/java/dev/nativeclients/harbor/feature/market/ManageWatchlistFragment.kt) | 游客/登录态自选与持仓标记、`ItemTouchHelper` 拖拽排序与 409 版本冲突恢复 |
| [TradeApi](core/network/src/main/java/dev/nativeclients/harbor/core/network/TradeApi.kt) · [TradeManager](core/network/src/main/java/dev/nativeclients/harbor/core/network/TradeManager.kt) · [MoneyMath](core/model/src/main/kotlin/dev/nativeclients/harbor/core/model/MoneyMath.kt) | 6 个交易接口、纯整数分金额计算、提交前 `pending_orders` 落盘与 `504` 丢回执查单恢复（S4） |
| [HarborTheme](core/design/src/main/java/dev/nativeclients/harbor/core/design/HarborTheme.kt) · [HarborComposeView](core/design/src/main/java/dev/nativeclients/harbor/core/design/HarborComposeView.kt) | Compose 与 XML 共享唯一色板 Token、动态涨跌色与强制 `DisposeOnViewTreeLifecycleDestroyed` 宿主封装（S8） |
| [TradeDeskFragment](feature/trade/src/main/java/dev/nativeclients/harbor/feature/trade/TradeDeskFragment.kt) · [TradeDeskViewModel](feature/trade/src/main/java/dev/nativeclients/harbor/feature/trade/TradeDeskViewModel.kt) · [TradeConfirmSheetFragment](feature/trade/src/main/java/dev/nativeclients/harbor/feature/trade/TradeConfirmSheetFragment.kt) | Compose 交易台、五档填价、15 秒倒计时确认弹窗、待确认查单恢复区与 `SavedStateHandle` 进程重建恢复（S3） |
| [AuthFragment](feature/account/src/main/java/dev/nativeclients/harbor/feature/account/AuthFragment.kt) · [AccountFragment](feature/account/src/main/java/dev/nativeclients/harbor/feature/account/AccountFragment.kt) · [OrderDetailFragment](feature/account/src/main/java/dev/nativeclients/harbor/feature/account/OrderDetailFragment.kt) · [SettingsFragment](feature/account/src/main/java/dev/nativeclients/harbor/feature/account/SettingsFragment.kt) | 登录/注册/演示登录、持仓/委托/成交联动、Compose 委托状态时间线详情、Compose 设置页与 Debug 入口 |
| [DevToolsFragment](feature/devtools/src/main/java/dev/nativeclients/harbor/feature/devtools/DevToolsFragment.kt) · [MainThreadMonitor](feature/devtools/src/main/java/dev/nativeclients/harbor/feature/devtools/MainThreadMonitor.kt) · [FrameMetricsTracker](feature/devtools/src/main/java/dev/nativeclients/harbor/feature/devtools/FrameMetricsTracker.kt) · [FaultsApi (debug)](core/network/src/debug/java/dev/nativeclients/harbor/core/network/FaultsApi.kt) | 仅 Debug 编译的开发者选项（S9 `StrictMode` 与主线程看门狗、S10 JNI 切换与基准、启动/WS/Session/NET 指标、`FrameMetrics` 慢帧与合批 A/B 开关、HUD 与故障注入） |

行情与交易的数据契约见[共享接口说明](../shared/services/docs/api.md)。

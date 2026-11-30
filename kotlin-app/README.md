# 海港 Android App

本目录承载海港港股模拟交易 Android 工程（Kotlin，View/XML 为主、Jetpack Compose 为辅），是当前仓库唯一活跃的原生客户端实现。

> **当前真实状态（Phase 1–3 已落地）**
>
> 已按 [架构方案](../docs/architecture.md) 完成 **10 个一等核心模块**、**Phase 2 会话/持久化闭环**与 **Phase 3 交易闭环 + Compose 混合架构**：
> - **持久化**：Room `2.8.0`（KSP `2.3.6`，`exportSchema = true` 已生成 `1.json`，含公开行情与按 `userId` 隔离的自选/账户/待确认订单表）、DataStore `1.1.7`（主题/涨跌色/Debug HUD）、Android Keystore `AES/GCM/NoPadding` 加密凭据。
> - **会话、弱网与交易一致性（S1 / S2 / S3 / S4 / S5 / S8）**：显式 `AppContainer` + `SessionContainer` / `SessionManager`（切号取消、401 单飞刷新、`sessionId` 写回屏障）、`ConnectivityManager` 网络句柄切换与 WS 私有主题（`watchlist`/`account`/`orders`）；纯整数分 `MoneyMath`；`TradeManager` 在 `POST /orders` 前先落盘 `pending_orders`，遇断连/504 丢回执保留意图并按 `by-client-id` 查单恢复（S4）；`TradeDeskViewModel` 借 `SavedStateHandle` 恢复草稿与有效确认单的同一 `clientOrderId`（S3）。
> - **View/XML + Jetpack Compose 混合落地**：仅在 `:core:design`、`:feature:trade`、`:feature:account` 启用 Compose（`compose-bom:2025.05.00`），保持单一 Fragment 导航栈、统一通过 `HarborComposeView` 强制 `DisposeOnViewTreeLifecycleDestroyed` 并经 `HarborTheme` 桥接唯一 XML 色板（S8）；已落地 5-Tab（含交易活跃/待确认角标）、完整交易台 + 15 秒倒计时核对弹窗 + 待确认查单恢复区、委托状态时间线详情、Compose 设置页、账户持仓/委托/成交三段联动、个股详情活动委托/买卖联动，以及 `debugImplementation` 隔离的 `:feature:devtools`（Release 零残留）。高频背压与专业 K 线（Phase 4）、社区多媒体（Phase 5）与性能/JNI/R8/Migration（Phase 6）按路线推进。

## 工程内文档（读码、Review、修改与调试）

阅读或 Review 本工程时，无需逐行通读全部源码，优先查阅以下实操手册：

| 文档 | 解决什么问题 |
| --- | --- |
| [Flutter 视角读 Android 生态](docs/ecosystem-for-flutter-devs.md) | 本工程核心库与 Android 机制的白话翻译及与 Dart/Flutter 的真实差异 |
| [代码阅读与 Review 指南](docs/code-reading-and-review.md) | 当前源码与目标 8 模块地图、4 步读码顺序与 PR Review 6 条红线 |
| [功能修改与调试排障手册](docs/modify-and-debug.md) | 改字段/改规则/加页面/改渲染的落点，以及按症状打断点、查日志与复现故障 |
| [DI 选型与 Hilt 对照](docs/di-and-hilt-guide.md) | 显式 `AppContainer`/`SessionContainer` 的原因与 Hilt 机制逐项对照 |
| [Android 环境配置](docs/codex-setup.md) | Android Studio、SDK、JDK 与 Codex 配置 |

外层上游约束见 [产品方案](../docs/product.md)、[设计语言](../docs/design.md)、[架构方案](../docs/architecture.md) 与 [接口契约](../shared/services/docs/api.md)。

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
./gradlew --no-daemon :core:model:test :core:network:testDebugUnitTest :feature:trade:testDebugUnitTest :app:assembleDebug :app:assembleRelease :app:lintDebug
```

APK 位于 `app/build/outputs/apk/debug/app-debug.apk`（Debug 应用 ID 为 `dev.nativeclients.harbor.debug`）与 `app/build/outputs/apk/release/app-release-unsigned.apk`。若 macOS 终端走系统 HTTP 代理拉取依赖，可在 `./gradlew` 后附加 `-Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=<port> -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=<port>`。

## 验收行情链路

1. 打开自选。首屏应出现示例关注和六只证券，分时数据到达后显示行内小图，报价持续更新。
2. 进入腾讯详情，切换分时、日 K、周 K 和月 K。拖动图面应吸附历史读数，推送时保持所选时间，点击「回到最新」结束读数。下滑查看盘口和资金分析。
3. 保持页面可见并停止 mock。页面应保留已有报价和图表，显示连接中断或正在恢复。启动 mock，自动重连完成后提示消失，价格和图表继续更新。也可在等待期间点「重试」。
4. 在详情切到市场，查看指数并切换涨跌榜，再切回自选检查原详情与周期。账户页显示游客欢迎内容，账户操作提示登录接入状态。
5. 回到桌面后重新打开 App，检查行情恢复。

## 当前验证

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
| [HarborDatabase](core/storage/src/main/java/dev/nativeclients/harbor/core/storage/HarborDatabase.kt) · [EncryptedCredentialStore](core/storage/src/main/java/dev/nativeclients/harbor/core/storage/EncryptedCredentialStore.kt) · [AppPreferences](core/storage/src/main/java/dev/nativeclients/harbor/core/storage/AppPreferences.kt) | Room 5 张表（含 `userId` 隔离与导出 schema）、Keystore AES-GCM 加密凭据、DataStore 偏好 |
| [StartupGraph](app/src/main/java/dev/nativeclients/harbor/StartupGraph.kt) · [StartupTracker](app/src/main/java/dev/nativeclients/harbor/StartupTracker.kt) | 冷启动依赖编排（首帧后并发恢复偏好与加密会话）与启动耗时打点 |
| [PublicMarketStore](core/network/src/main/java/dev/nativeclients/harbor/core/network/PublicMarketStore.kt) · [MarketStream](core/network/src/main/java/dev/nativeclients/harbor/core/network/MarketStream.kt) | S1 自选/市场解耦、S5 网络句柄切换重建与私有主题 WS 认证（含 4001 刷新重连） |
| [MainActivity](app/src/main/java/dev/nativeclients/harbor/ui/MainActivity.kt) | 5-Tab 底部导航宿主、跨旋转 `PendingAction` 续接、主题同步与 Debug HUD |
| [WatchlistFragment](feature/market/src/main/java/dev/nativeclients/harbor/feature/market/WatchlistFragment.kt) · [ManageWatchlistFragment](feature/market/src/main/java/dev/nativeclients/harbor/feature/market/ManageWatchlistFragment.kt) | 游客/登录态自选与持仓标记、`ItemTouchHelper` 拖拽排序与 409 版本冲突恢复 |
| [TradeApi](core/network/src/main/java/dev/nativeclients/harbor/core/network/TradeApi.kt) · [TradeManager](core/network/src/main/java/dev/nativeclients/harbor/core/network/TradeManager.kt) · [MoneyMath](core/model/src/main/kotlin/dev/nativeclients/harbor/core/model/MoneyMath.kt) | 6 个交易接口、纯整数分金额计算、提交前 `pending_orders` 落盘与 `504` 丢回执查单恢复（S4） |
| [HarborTheme](core/design/src/main/java/dev/nativeclients/harbor/core/design/HarborTheme.kt) · [HarborComposeView](core/design/src/main/java/dev/nativeclients/harbor/core/design/HarborComposeView.kt) | Compose 与 XML 共享唯一色板 Token、动态涨跌色与强制 `DisposeOnViewTreeLifecycleDestroyed` 宿主封装（S8） |
| [TradeDeskFragment](feature/trade/src/main/java/dev/nativeclients/harbor/feature/trade/TradeDeskFragment.kt) · [TradeDeskViewModel](feature/trade/src/main/java/dev/nativeclients/harbor/feature/trade/TradeDeskViewModel.kt) · [TradeConfirmSheetFragment](feature/trade/src/main/java/dev/nativeclients/harbor/feature/trade/TradeConfirmSheetFragment.kt) | Compose 交易台、五档填价、15 秒倒计时确认弹窗、待确认查单恢复区与 `SavedStateHandle` 进程重建恢复（S3） |
| [AuthFragment](feature/account/src/main/java/dev/nativeclients/harbor/feature/account/AuthFragment.kt) · [AccountFragment](feature/account/src/main/java/dev/nativeclients/harbor/feature/account/AccountFragment.kt) · [OrderDetailFragment](feature/account/src/main/java/dev/nativeclients/harbor/feature/account/OrderDetailFragment.kt) · [SettingsFragment](feature/account/src/main/java/dev/nativeclients/harbor/feature/account/SettingsFragment.kt) | 登录/注册/演示登录、持仓/委托/成交联动、Compose 委托状态时间线详情、Compose 设置页与 Debug 入口 |
| [DevToolsFragment](feature/devtools/src/main/java/dev/nativeclients/harbor/feature/devtools/DevToolsFragment.kt) · [FaultsApi (debug)](core/network/src/debug/java/dev/nativeclients/harbor/core/network/FaultsApi.kt) | 仅 Debug 编译的开发者选项（启动/WS/Session/NET 指标、HUD 开关与远程故障注入） |

行情与交易的数据契约见[共享接口说明](../shared/services/docs/api.md)。

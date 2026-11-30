# 海港 Android App

本目录承载海港港股模拟交易 Android 工程（Kotlin，View/XML 为主、Jetpack Compose 为辅），是当前仓库唯一活跃的原生客户端实现。

> **当前真实状态（Phase 1 已落地）**
>
> 已按 [架构方案](../docs/architecture.md) 完成 **10 个一等核心模块重构**：建立显式 `AppContainer` 与 `StartupGraph` 启动打点（`appCreate / activityCreate / TTID / TTFD / FreshQuote`）、5-Tab 底部导航（自选 / 市场 / 社区 / 交易 / 账户）、`debugImplementation` 隔离的 `:feature:devtools` 开发者选项（收于「账户 → 设置 → 开发者选项」，Release 包零残留），并将自选首屏与 `/api/v1/market` 彻底解耦（**S1** 通过单测验收）。当前已接入公开行情、搜索、K 线与远程故障面板；登录/会话容器、Room 持久化、交易台与社区多媒体将按 Phase 2–5 推进。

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
./gradlew --no-daemon :core:model:test :core:network:testDebugUnitTest :app:assembleDebug :app:assembleRelease :app:lintDebug
```

APK 位于 `app/build/outputs/apk/debug/app-debug.apk`（Debug 应用 ID 为 `dev.nativeclients.harbor.debug`）与 `app/build/outputs/apk/release/app-release-unsigned.apk`。若 macOS 终端走系统 HTTP 代理拉取依赖，可在 `./gradlew` 后附加 `-Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=<port> -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=<port>`。

## 验收行情链路

1. 打开自选。首屏应出现示例关注和六只证券，分时数据到达后显示行内小图，报价持续更新。
2. 进入腾讯详情，切换分时、日 K、周 K 和月 K。拖动图面应吸附历史读数，推送时保持所选时间，点击「回到最新」结束读数。下滑查看盘口和资金分析。
3. 保持页面可见并停止 mock。页面应保留已有报价和图表，显示连接中断或正在恢复。启动 mock，自动重连完成后提示消失，价格和图表继续更新。也可在等待期间点「重试」。
4. 在详情切到市场，查看指数并切换涨跌榜，再切回自选检查原详情与周期。账户页显示游客欢迎内容，账户操作提示登录接入状态。
5. 回到桌面后重新打开 App，检查行情恢复。

## 当前验证

- **2026-11-30（Phase 1：10 模块骨架 + S1 首屏隔离 + 开发者选项 + Mock 故障控制）**：
  - 使用 Android Studio JBR 25 执行 `./gradlew --no-daemon :core:model:test :core:network:testDebugUnitTest :app:assembleDebug :app:assembleRelease :app:lintDebug` 全部通过（`BUILD SUCCESSFUL`）。
  - 单元测试 4/4 通过：`:core:model` 3 项（序号缺口、快速重订阅、图表身份防覆盖）+ `:core:network` 1 项 S1 首屏隔离（`/market` 挂起与 500 报错期间，自选首屏与报价独立就绪且不受破坏）。
  - 共享 mock 服务执行 `npm --prefix shared/services test` 12/12 通过（含新增 `/api/v1/dev/faults` 5 类故障开关与复位集成测试）。
  - **APK 二进制产物审计**：`app-debug.apk`（4.6 MB）包含 `res/layout/fragment_dev_tools.xml` 与 `:feature:devtools` DEX 类；`app-release-unsigned.apk`（3.5 MB）中 `:feature:devtools`、`fragment_dev_tools.xml` 与 `FaultsApi` 均为 **0 残留**。
  - 真机验证待执行：5-Tab 交互、开启「账户 → 设置 → 开发者选项」注入 `/market` 5s 延迟/20Hz 推流观察 HUD 与 S1 真机启动打点。
- **2026-11-29（早期单模块初版验证留档）**：USB 真机验证过脚本构建、安装、启动、停止、按进程查看日志与 `jdb` JDWP 断点命中 `MainActivity.onCreate`。

## 源码入口

| 入口 | 职责 |
| --- | --- |
| [HarborApplication](app/src/main/java/dev/nativeclients/harbor/HarborApplication.kt) · [AppContainer](app/src/main/java/dev/nativeclients/harbor/AppContainer.kt) | 进程入口与显式手工作用域容器，零注解黑盒装配网络、存储、启动图与 Debug 变体入口 |
| [StartupGraph](app/src/main/java/dev/nativeclients/harbor/StartupGraph.kt) · [StartupTracker](app/src/main/java/dev/nativeclients/harbor/StartupTracker.kt) | 冷启动依赖编排与 `appCreate / activityCreate / TTID / TTFD / FreshQuote` 耗时采集 |
| [PublicMarketStore](core/network/src/main/java/dev/nativeclients/harbor/core/network/PublicMarketStore.kt) · [MarketApi](core/network/src/main/java/dev/nativeclients/harbor/core/network/MarketApi.kt) | 拆分的自选首屏与独立市场概览请求（S1 隔离）、默认网络监听与重连协调 |
| [MarketStream](core/network/src/main/java/dev/nativeclients/harbor/core/network/MarketStream.kt) · [FaultsApi (debug)](core/network/src/debug/java/dev/nativeclients/harbor/core/network/FaultsApi.kt) | 应用层 ping/pong 心跳与序号缺口检测，以及仅 Debug 源码集编译的 `/api/v1/dev/faults` 故障控制客户端 |
| [MainActivity](app/src/main/java/dev/nativeclients/harbor/ui/MainActivity.kt) | 5-Tab 底部导航宿主（各自独立返回栈）与可选 Debug 顶部 HUD 状态条 |
| [WatchlistFragment](feature/market/src/main/java/dev/nativeclients/harbor/feature/market/WatchlistFragment.kt) · [CandleChartView](feature/market/src/main/java/dev/nativeclients/harbor/feature/market/CandleChartView.kt) | 自选列表局部刷新 + TTFD 上报，以及 Canvas 自定义 K 线绘制 |
| [DevToolsFragment](feature/devtools/src/main/java/dev/nativeclients/harbor/feature/devtools/DevToolsFragment.kt) | 仅 `debugImplementation` 编译的开发者选项面板（启动与 WS 指标、HUD 开关、远程故障注入） |

行情与交易的数据契约见[共享接口说明](../shared/services/docs/api.md)。

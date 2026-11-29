# 海港 Android App

Android 以仓库的[交互原型](../prototype/README.md)为视觉和导航基准。当前实现自选、公开市场、搜索、个股详情和账户游客态。三入口各自保留页面层级。行情、指数、图表和资金分析读取共享 mock，登录、演示账户和交易入口当前给出游客提示。完整业务范围与技术分工见[产品方案](../docs/product.md)和[架构方案](../docs/architecture.md)。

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
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

APK 位于 `app/build/outputs/apk/debug/app-debug.apk`，Debug 应用 ID 为 `dev.nativeclients.harbor.debug`。

## 验收行情链路

1. 打开自选。首屏应出现示例关注和六只证券，分时数据到达后显示行内小图，报价持续更新。
2. 进入腾讯详情，切换分时、日 K、周 K 和月 K。拖动图面应吸附历史读数，推送时保持所选时间，点击「回到最新」结束读数。下滑查看盘口和资金分析。
3. 保持页面可见并停止 mock。页面应保留已有报价和图表，显示连接中断或正在恢复。启动 mock，自动重连完成后提示消失，价格和图表继续更新。也可在等待期间点「重试」。
4. 在详情切到市场，查看指数并切换涨跌榜，再切回自选检查原详情与周期。账户页显示游客欢迎内容，账户操作提示登录接入状态。
5. 回到桌面后重新打开 App，检查行情恢复。

## 当前验证

- 2026-11-29，使用 Android Studio 随附的 JBR 25 通过命令行构建 Debug APK。APK 签名校验通过，Android 单元测试 3 项、共享 mock 测试 11 项通过。Android Lint 为 0 项错误、8 项依赖或 Wrapper 版本更新提示。
- 将 App 的 Kotlin HTTP 和 WebSocket 客户端接到实际共享 mock，在 JVM 上验证了首屏、持续报价、周期切换、服务不返回 pong 时触发超时，以及服务重启后新连接接收订阅快照。
- 在 USB 真机连接不通时，确认主机 mock 未启动且 ADB 转发缺失。补齐两项后，真机健康检查返回 HTTP 200，自选页的断线提示消失，报价继续更新。图表触摸、前后台行为和 Wi-Fi／蜂窝切换待设备验收。

- 原型对齐更新已通过 Debug 构建、3 项 Android 单元测试和 Lint。实际 mock 的指数、分时小图及资金数据已检查。`--prepare` 在 USB 真机连接时执行通过，后台启动、运行服务复用和转发分支也在隔离环境检查。本版原生截图和三入口返回行为待设备验收。
- USB 真机已验证脚本构建、安装、启动、重启、停止和按进程查看日志。停止后 mock 仍返回 HTTP 200。`--wait-for-debugger` 启动后，终端里的 `jdb` 通过 JDWP 命中 `MainActivity.onCreate` Kotlin 断点。

## 源码入口

| 入口 | 职责 |
| --- | --- |
| [MarketViewModel](app/src/main/java/dev/nativeclients/harbor/market/MarketViewModel.kt) | 监听可见状态和默认网络，管理 HTTP 首屏、重试和当前订阅，向 Fragment 暴露 StateFlow |
| [MarketStream](app/src/main/java/dev/nativeclients/harbor/market/MarketStream.kt) | 处理应用层 ping/pong、按主题验证快照与序号，遇到缺口重建连接 |
| [WatchlistFragment](app/src/main/java/dev/nativeclients/harbor/ui/WatchlistFragment.kt) | 随视图生命周期收集状态，按证券 ID 做差异计算，用 payload 绑定变化的报价 |
| [CandleChartView](app/src/main/java/dev/nativeclients/harbor/ui/CandleChartView.kt) | Canvas 绘制分时线、K 线、成交量和十字线，按柱时间保持历史读数 |

行情与交易的数据契约见[共享接口说明](../shared/services/docs/api.md)。

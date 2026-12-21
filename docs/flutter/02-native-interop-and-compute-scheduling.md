# 02｜长连接和原生层通信怎么做？

在 Flutter 复杂客户端里，一旦同时面对原生长连接 `WebSocket`、C++ 期权批量定价、系统生物识别和 H5 混合页，最核心的架构问题就是：**跨端通信和算力卸载究竟怎么选型？为什么高频场景绝不用 `MethodChannel`？什么场景用 `MethodChannel`、`Isolate`、`Dart FFI` 和 `WebView Bridge`？跨语言的内存、线程、异常和双端打包又怎么守住线上不崩？**

整套治理归结为四条主线：**按“单次边界损耗 × 调用频次”算清帧预算总账来分流通道**（低频系统 UI 走 `MethodChannel`，偶发纯 Dart 重算走 `Isolate`，高频推送与密集计算走 `Dart FFI`，H5 走 `WebView Bridge`）；**高频细碎计算必须“裁剪 + 扁平数组批处理 + 长驻 `Worker Isolate` 复用缓冲”组合出拳**；**以“调用结束后谁继续持有内存”定死 `Dart FFI` 的镜像所有权并拦死跨 ABI 异常**；**把防线延伸到宿主生命周期、`CMake` 16 KB 对齐、真实符号裁剪与 CI 防静默 ABI 漂移**。

---

## 1. 为什么高频场景不用 `MethodChannel`？四条路径的成本账与选型拐点

评判任何跨端或并发方案，都不能只看“某个算法 C++ 比 Dart 快几倍”，必须把一条端到端链路拆成四段耗时，再放进 **60 Hz（16.6 ms）/ 120 Hz（8.3 ms）单帧预算**（扣除引擎布局绘制后，留给非渲染逻辑的安全水位往往只有 2–4 ms）里算总账：

> **单轮端到端耗时 = 端侧数据打包/序列化 + 跨边界传输/线程切换 + 目标侧真实执行 + 回传反序列化与回写**

决定选型的核心只有四个业务变量：**调用频次（次/秒）、单次传输负载大小、单次计算耗时、以及是否依赖系统宿主 UI/生命周期**。

### 1.1 逐条拆穿四类方案的隐藏“固定税”与真实拐点

1. **`MethodChannel`：赢在原生宿主语义，输在高频“5 段固定税”**
   - 一次最简单的 `MethodChannel` 调用，都要完整走过五段路：Dart 经 `StandardMessageCodec` 序列化参数 → 跨 Engine 边界拷贝并投递到平台主线程消息队列 → 原生反序列化并执行 → 原生序列化 `Result` → 切回 Dart UI `Isolate` 反序列化并唤醒 `Future`。
   - **为什么行情长连接推送、K 线增量和期权链计算绝不能走 `MethodChannel`？** 因为它们属于典型的 **“高频、单次计算或负载极细碎”** 场景。实际干活可能只要几十微秒，上面五段编解码、跨线程排队与临时对象分配的固定损耗却比干活本身贵一个数量级；每秒推几十条行情或一屏几十行期权逐条过通道，光是主线程反序列化和年轻代 GC 抖动就会把帧预算直接吃穿。
   - **什么时候反而必须选 `MethodChannel`？** 低频（用户点击触发，秒级甚至分钟级）、天然异步、且强绑定系统窗口与权限框架的能力（如交易指纹认证、系统设置、相册）。此时单次亚毫秒级的编解码税毫无体感，原生插件对 `Activity` 和主线程的承接收益远高于损耗。

2. **纯 Dart `Isolate`：赢在挪出 UI 线程帧预算，输在轻算负优化与队列积压**
   - Dart 的 `Isolate` 内存隔离、靠 `SendPort` / `ReceivePort` 通信，存在两笔税：**隔离区起停税**与**跨堆拷贝/传输税**。
   - **拐点一（轻算绝不进 `Isolate`）**：像期权链里算盈亏平衡、内在价值和时间价值这类简单四则运算，一屏算完不到半毫秒，搬去 `Isolate` 打包、排队再拷回来的总延迟反而更慢，直接留在主 `Isolate` 原地算最划算。
   - **拐点二（周期重算必用长驻 `Worker Isolate` + 丢弃陈旧任务兜底）**：每 10 秒重算一整屏期权链若每次调短命 `Isolate.run`，反复起停会带来周期抖动，必须改为**长驻 `Worker Isolate`** 并只传紧凑 `TypedData`（`Int32List` / `Float64List`）。更要防**任务队列积压与 Worker 异常退出兜底**：如果低端机上一轮计算超时、新一轮请求又进来了，队列绝不能无限排队算过期行情，必须采用 `latest-only` 覆盖策略只保留最新一轮任务，旧轮次直接丢弃；同时监控 Worker `onError` / `onExit`，一旦意外崩溃立刻重建拉起或优雅降级。

3. **`Dart FFI`：赢在零编解码直达机器码，但必须绕开“同步卡帧”与“逐条调用税”**
   - `Dart FFI` 跳过 `Codec` 与平台消息队列，直接按 C 函数指针调用，适合薄接已有 C/C++ 长连接库或复用跨端数学计算库。
   - 两个最致命的误区：**一是同步 `Dart FFI` 不会自动切线程**，在主 `Isolate` 里同步调 C++ 算整屏期权 12 ms，UI 线程就死卡 12 ms；**二是细碎逐条调 FFI 一样亏**，一屏 40 行期权若每行调一次 FFI 加三次堆分配/释放，40 次边界切换和 120 次内存分配照样制造周期抖动。
   - **高频细碎密集计算的终局组合**：**可见区裁剪（把上百行砍成屏幕可见的十几到几十行） + 扁平数组打包批处理（把 N 次 FFI 压成 1 次，彻底消灭 N 倍调用税） + 长驻 `Worker Isolate` 预分配并跨轮复用缓冲（把同步执行彻底挪出 UI 线程且零周期分配抖动）**。

4. **`WebView JavaScript Bridge`**：H5 页面活在 WebView JS 引擎内，评估核心不在吞吐而在页面重载防重复注入、返回键仲裁、双侧 handler 注销与 WebView 内存回收。

### 1.2 带翻盘条件的选型决策表

| 业务特征画像 | 首选方案 | 淘汰其他方案的硬理由 | 条件越线后的演进方向 |
| --- | --- | --- | --- |
| 低频、强耦合系统 UI 与窗口生命周期（指纹认证、系统设置） | `MethodChannel` | 单次编解码税可忽略，原生插件天然对齐 `Activity` 与主线程 | 接口变多易写错字段/方法名时引入 `Pigeon` 生成强类型契约 |
| 偶发、单次 > 4–8 ms 的纯 Dart 重算（大 JSON 解析、文件摘要） | 短命 `Isolate.run` | 无持久状态需复用，用完即毁不占常驻内存 | 频次变为秒级/十秒级周期任务时，切为长驻 `Worker Isolate` |
| 已有 C/C++ 网络底层，高频异步推送（实时行情 `WebSocket`） | `Dart FFI` + `NativeCallable.listener` | 消灭高频逐条 `MethodChannel` 编解码与主线程排队税 | 推送超刷新率时在 Dart 消息中心叠加帧对齐合批背压 |
| 高频、单条细碎但整屏累计耗时的数学计算（期权链定价） | 长驻 `Worker Isolate` + 批量扁平数组 `Dart FFI` | 主线程同步 FFI 卡帧；逐行调 FFI 边界/堆分配税高；纯 Dart 难跨端复用 | 单轮数据规模再涨 10 倍导致跨 `Isolate` 拷贝超过计算本身时，演进为共享原生内存双缓冲 + 轻量代次信号 |
| H5 混合页调端能力与返回拦截 | `WebView Bridge` | 强绑定网页文档会话与既有 JS 协议 | 大图/视频回传避开整块 Base64 塞 JS 字符串，改走本地文件路径或流式上传 |

---

## 2. 长连接与期权计算同样走 `Dart FFI`，为什么契约完全相反？

`Dart FFI` 真正的门槛从不在“查到 C 函数名”，而在 **内存所有权、跨线程回调寿命与异常边界**。判断两条链路怎么设计，尺子只有一条：**跨语言调用返回之后，谁还需要继续持有这块内存，谁就负责分配并提供对应的释放约定**。

| 契约维度 | 原生长连接（`libwebsocketclient.so`） | 期权批量计算（`liboptioncalc.so`） |
| --- | --- | --- |
| 持有方向 | **原生长期持有 `manager`，在后台线程随时主动回调 Dart** | **Dart 喂整屏输入 → 原生同步算完写入 → Dart 立刻取走** |
| 接口形态 | 多函数状态机（`ws_create`/`ws_connect`/`ws_send`/`ws_set_callbacks`/`ws_destroy`/`ws_free_string`） | 单一批量无状态接口 `option_calc`：条目数 `count` + 整型输入（每条 2 项：到期天数、看涨看跌）+ 浮点输入（每条 3 项：中间价、现价、行权价）→ 输出浮点（每条 8 项指标） |
| 内存所有权 | 入参临时 UTF-8 由 Dart `toNativeUtf8()` 分配并在 `finally` 中 `malloc.free`；**回传字符串由原生分配，Dart 读取后必须调用 `ws_free_string` 归还** | **三块扁平数组缓冲全部由长驻 `Worker Isolate` 按最大容量预分配并跨轮复用**，原生只在给定地址读写，零内部分配 |
| 线程与加载 | 原生网络线程经 `NativeCallable.listener` 异步回 Dart；Android `DynamicLibrary.open`，iOS `DynamicLibrary.process()` | `Worker Isolate` 自己加载动态库并独享缓冲，原生指针绝不跨 `Isolate` 共享 |

### 2.1 长连接 FFI 的四条生死防线

1. **绝不跨分配器释放**：Dart 与 C++ 动态库在底层完全可能链接不同的堆分配器。原生分配并回传的字符串指针，只能调原生导出的 `ws_free_string` 归还，拿 Dart 侧 `malloc.free` 硬释放会直接踩坏堆结构。
2. **异步回传指针的存活窗口必须覆盖 Dart 消费结束**：`NativeCallable.listener` 是异步把任务排进 Dart `Isolate` 事件队列的，原生线程调完函数指针就立刻继续往下跑，此时 Dart 还没读那块字符串内存。若原生在回调返回后立刻顺手 `free`，Dart 拿到的必然是悬空野指针。
3. **强引用保活与多核关闭竞态防护**：所有 `NativeCallable` 实例必须作为字段强引用保存在桥接对象里，否则被 GC 回收后原生再推送直接非法地址闪退；关闭时更不能直接先关 Dart 回调指针再销毁原生对象——正确顺序必须先通知原生断开、置位停产标志并等待在途回调排空，再 `close` 函数指针和 `ws_destroy`，且回调入口先判 `isDisposed` 防尾帧重入。
4. **显式销毁 + `NativeFinalizer` 兜底必须先 `detach`**：Hot Restart 或 `Isolate` 异常退出时业务 `dispose` 可能不会执行，必须挂 `NativeFinalizer` 防原生 `manager` 永久泄漏；但正常显式调用 `ws_destroy` 之前必须先对 `NativeFinalizer` 执行 `detach`，否则后续 GC 或退出清理再次触发 finalizer 会造成双重释放（double free）。

### 2.2 期权计算 FFI 的三个深水边界

1. **扁平数组绕开结构体内存对齐陷阱**：跨语言传 C 结构体数组，不同编译器与架构的成员对齐填充（Struct Padding）极易造成隐形错位；退回纯 `int` 和 `double` 扁平数组后布局 100% 确定，两端只需严守“每条几个元素”的步长契约，同时扩容缓冲时必须在没有并发原生调用的独占窗口里先分配新块再释放旧块。
2. **有界扩区间 + 二分法解决 Vega→0 发散，`-1` 哨兵值防误导**：真实期权链每屏都有极度价内或临近到期的合约，其 Vega 导数趋近于零，牛顿法除以极小导数极易发散。改为先探初始区间、同号则逐步扩上界至上限 10、围住零点后固定迭代 200 次二分稳定收敛；无解统一写 `-1`，Dart 侧置空显示，绝不把计算失败伪装成合法的 `0`。
3. **C++ 异常严禁穿透 `extern "C"` 边界**：C ABI 没有 C++ 栈展开机制，任何未捕获异常跨出 FFI 都会直接进程 abort。面对非法到期天数等脏输入，绝不能只靠上层 Dart 调用方记得把下限钳制到 1，必须在 C 桥接入口最外层统一捕获所有异常并转换成确定性哨兵值或错误码返回，把防线钉死在边界本身。

---

## 3. 低频系统能力与 H5 混合页怎么防宿主生命周期踩坑？

低频通道不拼吞吐，线上九成事故都发生在 **“页面旋转了、关掉了、连点了或网页重载了，另一侧还在往旧句柄发消息”**。

### 3.1 `MethodChannel` 定制交易指纹：过程事件与单次 `Result` 彻底拆开

YouFi 没有直接用官方 `local_auth`，是因为交易交互需要感知**“手指按偏失败、但系统认证框仍停在屏幕上等重试”**的逐次过程反馈，而官方插件只返回最终成败。Android 侧自研 `youfi/biometric_auth` 守住了四处硬边界：
- **宿主与 `ActivityAware` 对齐**：用 `FlutterFragmentActivity` 承载 `BiometricPrompt`，由统一 `PluginRegister` 随 `FlutterEngine` 注册与卸载；实现 `ActivityAware`，在屏幕旋转、配置变化或 `Activity` 脱离时立刻清空旧引用，杜绝弹窗访问失效窗口。
- **并发重入锁**：原生用 `AtomicBoolean` 拦住用户连点触发的并发认证，并在平台主线程调起弹窗；认证结束或异常退出时在统一出口复位锁，防死锁把后续认证永久卡死。
- **过程回调与唯一 `Result` 分离**：`MethodChannel` 的 `Result` 只能回复一次，重复回复直接崩溃。逐次失败通过独立回调 `onAttemptFailed` 通知 Dart 更新提示；直到成功、用户取消、多次失败锁定或终止错误，才唯一一次终结 `Result`。
- **对称卸载与双端语义诚实**：Dart 侧在 `finally` 中移除临时 `onAttemptFailed` handler 防串回旧页面；iOS 通过 `LocalAuthentication` 如实区分未录入、权限拒绝与设备不支持（类似通用通道 `youfi/common_plugin` 对 iOS 无公开 API 的“退后台”与系统方向锁直接返回不支持），不强行捏造假一致。

### 3.2 `WebView Bridge`：防重复注入、返回仲裁与双侧注销

H5 容器（`WebViewUtils` → `WebViewPage` → `CommonWebView` → `WebViewBridge` → `JsImagePicker`）承接相机、相册、PDF 选择（限类型与大小）、视频录制（限时与压缩档位）、Scheme 跳转和系统返回拦截：
- **防重复注入与协议归一**：页面加载完成注入统一 `window.YMFlutter` 对象，把不同格式的 JS 入参归一化为 `goback`、`comMsg`、`back_key`，靠 JS 侧 `window.YMFlutter._initialized` 与 Flutter 侧 `_ymFlutterInjected` 双标志防重复注入并在页面重载时同步重置。
- **系统返回键仲裁**：开启 `interceptSystemBack` 后，用户按系统返回键由 Flutter 经 `evaluateJavascript` / `flutter_message` 派发 `back_key` 给 H5，由 H5 判断是否存在未保存草稿后再决定是否回调 `goback` 关页（同时需给 H5 无响应设置超时或二次返回逃生门，防止坏网页把用户死锁在当前页退不出去）。
- **双侧注销与安全/内存回收**：`unregisterHandler` 和 `dispose` 必须同时清理 Dart 本地映射与 `InAppWebViewController` 侧的 handler，防止网页重载后旧回调残留重复触发；同时落地 URL 白名单、严格 SSL 校验、媒体临时文件清理与退出时释放 WebView 实例防止原生渲染进程内存滞留。

---

## 4. 自研原生动态库的双平台构建、上架合规与防静默 ABI 漂移

一旦自建 C++ 动态库（`optioncalc`），跨端工程就必须把 **双平台构建链、商店合规、真实符号裁剪和 ABI 版本防线** 一起收口：

1. **一份 `CMakeLists.txt` 驾驭双端 + 脱离 App 验证**：独立 C++ 仓库保留命令行可执行目标，改参数秒级核验定价与反解公式无需装包；Android 走 NDK `android.toolchain.cmake`（`arm64-v8a` / API 28 / Release → `jniLibs/arm64-v8a/liboptioncalc.so`），iOS 走 `ios-cmake` + Xcode generator（`FRAMEWORK` / 13.0 / 关 Bitcode → 主工程 Embed 签名并移除头文件）。
2. **16 KB 页对齐倒逼工具链升级**：Android 15 与 Google Play 强制要求原生库按 16 KB 内存页对齐，Android 构建配置追加 `-Wl,-z,max-page-size=16384` 与 `-Wl,-z,common-page-size=16384`，其语法支持直接倒逼 `cmake_minimum_required` 从 3.16 升到 3.24；验收时须一并核查 ELF LOAD 段对齐、包内未压缩对齐及全部三方 `.so`。
3. **386 KiB / 370 符号 vs 65 KiB / 2 符号的“假裁剪”教训**：同一份源码，Android 产物比 iOS 大 6 倍，多出 369 个标准库异常与类型信息导出符号，真正给 Dart 用的只有 `option_calc` 一个。构建脚本里跑的 `llvm-strip -d` **只删调试段、根本不动动态符号表**！根因是 NDK 默认静态链标准库且默认全符号导出，必须从编译链接阶段配置默认隐藏可见性（仅显式导出 `option_calc`）并排除静态依赖符号导出，重编后验证体积收益与运行时 `lookup` 正常。
4. **根治比体积更致命的“静默 ABI 漂移”**：手工拷贝 `.so` 且无版本校验极其危险——Dart 运行时按名 `lookup` 符号，两端改偏一个参数宽度或扁平数组步长，编译期一路绿灯、真机直接越界读错内存闪退。必须由 CI 统一产出双端二进制、绑定版本与 SHA-256 清单，并暴露轻量版本查询符号在首次加载或自动化测试中做 ABI 握手校验。

---

## 5. 总结：跨端与算力调度决策清单及一线排障

面对任何新的跨端或密集计算需求，按这五步收口：
1. **算总账选通道**：按四段端到端耗时对照 16.6 ms / 8.3 ms 帧预算——轻算留主线程，偶发重算用 `Isolate.run`，周期重算用长驻 `Worker Isolate`（带 `latest-only` 防积压），低频系统 UI 用 `MethodChannel`，高频原生流或密集 C++ 计算用 `Dart FFI`。
2. **高频细碎必合批**：绝不逐条过 `MethodChannel`，也绝不逐条调 FFI 加逐次堆分配；用“可见区裁剪 + 扁平数组批处理 + 缓冲跨轮复用”把边界税压到最低。
3. **FFI 钉死三份契约**：调用后谁持有内存谁分配谁给释放接口；跨线程回调强引用保活且先停产排空再关指针；C 桥接入口统一捕获 C++ 异常转哨兵值。
4. **低频通道防宿主错位**：`ActivityAware` 清失效引用、`AtomicBoolean` + 单次 `Result` 防并发崩溃、WebView 双侧注销与卡死返回逃生门。
5. **原生二进制进 CI 防漂移**：16 KB 页对齐、真实可见性符号裁剪、CI 产物校验和与 ABI 握手测试闭环。

### 一线排障对照

| 线上症状 | 第一排查入口 | 区分真假根因 |
| --- | --- | --- |
| 迁到 C++ 或 `Isolate` 后列表依然掉帧 | `DevTools` 帧时间线 + 四段耗时埋点（打包拷贝 / Worker 排队 / 执行 / 主线程回写） | 若原生执行仅 2 ms 而整帧超时，真凶多为同步 FFI 占住主线程、跨 `Isolate` 拷大对象树、Worker 积压陈旧任务、或回写引发整表刷新 |
| Hot Restart 或退页后原生层随机崩溃 | 核查 `NativeCallable` 强引用、停产排空顺序与 `NativeFinalizer` `detach` | 区分回调被 GC 变野指针、显式释放漏 `detach` 变 double free、原生后台线程仍在向已关闭回调推送 |
| 改完 C++ 公式后数值乱码或闪退 | 用独立 CLI 目标跑同组参数 + 核对二进制哈希与扁平数组步长 | CLI 正常而 App 乱码，必然是 `.so`/framework 未同步或发生静默 ABI 漂移 |
| Android 15 真机 `dlopen` 加载失败 | 检查 ELF 16 KB 页对齐与 `arm64-v8a` 目录 | 确认自研库、打包压缩对齐及全部三方依赖 `.so` 均满足 16 KB 对齐 |

### 架构复盘压力题

**1. 给你一个高频需求“每秒收到 40 条二进制行情并算衍生指标再刷 UI”，怎么按量化依据评估主线程纯 Dart、`Isolate`、`MethodChannel` 和 `Dart FFI`？**

<details>
<summary>展开口述要点</summary>

- 先按 60 Hz（16.6 ms）/ 120 Hz（8.3 ms）帧预算拆解四段耗时（打包 + 跨边界 + 执行 + 回写），先淘汰边界税错配的方案，再按真机 Profile 实测逐级升级。
- 第一步直接淘汰 `MethodChannel`：每秒 40 次高频细碎调用经 `StandardMessageCodec` 编解码与平台主线程排队，固定税叠加 GC 抖动会直接吃穿帧预算。
- 第二步实测纯 Dart 解析与计算耗时：若单次仅零点几毫秒且可帧合批，留在主 `Isolate` 最优（硬上 `Isolate` 跨堆拷贝反而负优化）；若累计耗时挤占数毫秒帧预算，升级为长驻 `Worker Isolate` + 紧凑 `TypedData` 传输，并配 `latest-only` 防低端机积压旧任务。
- 第三步若已有成熟 C/C++ 底层或密集数值循环仍吃紧且需跨端复用，才上长驻 `Worker Isolate` + 扁平数组批量 `Dart FFI` + 缓冲复用。

</details>

**2. 同样用 `Dart FFI`，为什么长连接和期权计算的内存所有权完全相反？如果期权链单次批量规模再涨 10 倍，现有 `Worker Isolate` 方案会先卡在哪里？**

<details>
<summary>展开口述要点</summary>

- 核心判据是“函数返回后谁还要继续持有这块内存”：长连接由原生长期持有 `manager` 并随时在后台线程主动回推，字符串只能原生分配，Dart 经 `NativeCallable.listener` 读取后调 `ws_free_string` 归还，同时靠强引用保活、先停产排空再关指针、显式销毁前 `detach` `NativeFinalizer` 防野指针和双重释放；期权计算是同步“喂整屏 → 算完 → 取走”闭环，因此由长驻 `Worker Isolate` 预分配并复用三块扁平数组缓冲、原生零分配。
- 若单轮规模再涨 10 倍：先核查可见区裁剪是否失效；若确有超大单轮吞吐，主 `Isolate` 与 `Worker Isolate` 间每轮经 `SendPort` 来回拷贝大数组的耗时会取代数学计算成为新瓶颈，此时需演进为共享原生内存双缓冲配合轻量代次通知，并严控并发读写安全。

</details>

**3. 同样一份 C++ 期权库代码，为什么 Android 产出的 `.so` 比 iOS 大 6 倍、导出 370 个符号？加上手工脚本拷贝和调用方钳制参数，最大的稳定性隐患是什么？**

<details>
<summary>展开口述要点</summary>

- 6 倍体积差与 370 导出符号源于 NDK 默认静态链接标准库且全符号导出，且构建脚本里 `llvm-strip -d` 只删调试段不动动态符号表；根治需在编译链接阶段配置默认隐藏可见性、仅显式导出 `option_calc` 并核验运行时加载。
- 比体积更致命的是两颗稳定性炸弹：一是 C++ 异常穿透 `extern "C"` 会直接 abort 进程，绝不能只靠 Dart 调用方记住钳制下限，必须在 C 桥接入口统一捕获所有异常转哨兵值；二是 Dart 运行时按名 `lookup` 符号，手工拷贝无版本校验时改偏参数或步长会编译全绿、真机直接越界读错内存闪退，必须纳入 CI 产出、绑定 SHA-256 清单并在初始化/集成测试做 ABI 握手校验。

</details>

---

### 前置与延伸阅读

- 前置基础：[00-1 Dart 语言底层语义、内存与异步并发机理](00-1-dart-language-and-concurrency.md) · [00-3 Flutter 状态管理底层机制与工程底座](00-3-state-management-and-engineering.md)
- 关联架构实战：[01 页面实时性怎么保证？](01-realtime-data-cache-and-consistency.md) · [03 高频图表与长列表怎么防卡顿？](03-high-freq-rendering-and-lists.md) · [04 页面保活与复杂交易交互怎么做？](04-trading-flow-security-and-popups.md)

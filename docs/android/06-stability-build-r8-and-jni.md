# 06｜稳定性治理、构建 R8 与 JNI 边界

功能上线之后，决定一个客户端团队能否长期稳定迭代的，往往不再是业务代码写得多快，而是三条看不见但极其致命的工程防线：线上偶发的卡死与 ANR 能不能在开发期提前暴露、发版前的构建产物有没有经过严格瘦身与符号化闭环、以及当团队试图用 C/C++ JNI 换取算力时，是否算清楚了内存安全与包体膨胀的隐性账单。

> **前置基础回查**：理解“为什么主线程阻塞 5 秒会触发 ANR”以及“Kotlin 字节码与泛型擦除为什么影响 R8 混淆”，可先回查 [00-1 Kotlin 与协程底层](00-1-kotlin-and-coroutines-essentials.md) 与 [00-2 Android 平台底座](00-2-android-platform-fundamentals.md#3-主线程消息循环loopermessagequeuehandler-与同步屏障)。

![Android 稳定性治理、构建交付与跨语言边界总览](assets/06-overview-governance-delivery.svg)

---

## 1. 运行期稳定性：从被动接 ANR 到毫秒级卡顿左移

在 Android 上，主线程既是 UI 渲染线程，也是输入事件、组件生命周期回调与大量系统广播的默认派发线程。以最常见的**输入无响应 ANR（5 秒）**为例，其底层计时机制是由系统的 `InputDispatcher` 触发的：当用户点击屏幕，输入事件被派发给应用主线程并同时埋下一颗 5 秒倒计时炸弹；如果主线程此时正被同步磁盘读写、大 JSON 解析或粗粒度锁死死堵住，5 秒内无法处理完该事件，AMS 就会强制弹出 ANR 对话框甚至杀掉进程（前台服务、广播接收器也各有 20s / 10s 的独立超时红线）。

线上收到的 ANR 堆栈往往滞后且失真——因为**只有当用户产生输入且拖满 5 秒后**，系统才会去采集 `traces.txt`；真正卡住主线程 4.8 秒的同步 I/O 可能在采集前 0.2 秒刚刚结束，留下的只是紧随其后的无辜代码。因此成熟客户端的治理思路不是“出了 ANR 再猜”，而是通过**开发期强约束 + 运行期毫秒级采样**把问题左移。

![主线程卡顿预警机制与 R8 构建混淆还原闭环](assets/06-anr-strictmode-r8-chain.svg)

### 1.1 开发期红线：`StrictMode` 的两类策略

`StrictMode` 是 Android 框架内置的违规探测器，适合在 Debug 包启动最早阶段挂载，用极低成本把隐蔽的主线程违规直接变成可见告警：

| 策略维度 | 典型拦截项 | 线上潜伏风险 | 推荐处置动作 |
| --- | --- | --- | --- |
| `ThreadPolicy` | 主线程磁盘读/写、主线程网络访问、自定义耗时调用 | 存储碎片化或闪存抖动时，一次看似很快的文件读取就会演变成数百毫秒卡顿甚至 ANR | Debug 期开启 `penaltyLog()`，对核心团队可叠加 `penaltyFlashScreen()` 强提示 |
| `VmPolicy` | 未关闭的 `Cursor` / 文件流 / SQLite 对象、Activity 实例泄漏 | 文件描述符耗尽（`Too many open files`）或长驻页面引发 OOM | Debug 期记录泄漏源头栈，禁止在 Release 启用以免影响运行开销 |

实践中要注意一个常见误区：不要因为第三方 SDK 或系统内部在冷启动时偶尔触发磁盘读取就彻底关闭 `StrictMode`。合理做法是在构建阶段通过变体隔离让它仅存在于 Debug 路径，并对明确排查过的系统级初始化白名单（如早期 `SharedPreferences` 迁移）做定向收敛，守住业务代码零主线程 I/O 的底线。

### 1.2 独立线程心跳看门狗：在 150ms 捕获真实阻塞栈

`StrictMode` 能抓出明确的磁盘/网络违规，却抓不住纯 CPU 死循环、主线程抢锁、或某次 `View` 布局嵌套过深引起的长耗时。此时需要一条完全独立于主线程 `Looper` 的**心跳看门狗（Watchdog）**：

1. **周期投递探针**：守护线程每隔固定间隔（例如 `50ms`）向主线程 `Handler` 投递一个极轻量的心跳任务，只负责递增原子计数器。
2. **检测回执超时**：守护线程休眠后检查计数器是否推进；一旦累计未推进时间达到告警阈值（例如 `150ms`–`300ms`），说明主线程的某条消息已经连续霸占消息队列超过阈值。
3. **当场抓取调用栈**：由守护线程直接调用 `Looper.getMainLooper().thread.stackTrace`，截断保留顶部核心业务帧，输出带耗时标尺的诊断日志或上报到开发态监控面板。
4. **防风暴去重**：对同一次长阻塞只采样有限次数或按单次阻塞合并上报，避免把诊断本身变成新的性能负担。

相比事后分析系统 ANR 日志，心跳看门狗最大的价值在于**在阻塞发生当下抓现场**。即便某次主线程锁竞争只持续了 `400ms`、远未触发系统 5 秒 ANR，它依然会被如实暴露出来——而在低端机型或高负载场景下，这些 `400ms` 的“亚健康卡顿”正是线上 ANR 爆发的直接前兆。

---

## 2. 构建产物治理：多模块加速、R8 全模式瘦身与零残留防线

把运行期的卡顿监控（`StrictMode`、看门狗、调试面板）搭完后，立刻就会引出下一个架构问题：**这些开发期诊断代码绝不能跟着发版流进线上，而且发版后的 Release 包还必须经过激进的代码裁剪、资源瘦身与混淆，同时保证线上崩溃时能精准还原回源码行号。**

很多团队把“包体优化”和“混淆”拖到发版前一周突击处理，结果往往陷入两难：要么为了怕线上反射崩溃而写下宽泛的 `-keep class com.xxx.** { *; }` 让 R8 形同虚设，要么在 Release 突发 `NoSuchMethodError`、序列化丢字段却还原不出堆栈。构建治理的正确姿势，是从架构第一天就把 **R8 全模式、变体隔离、产物审计与符号还原**做成常态化流水线。

### 2.1 构建速度与变体物理隔离

在多模块 Android 工程中，构建治理首先解决两个结构问题：

- **构建并行与缓存**：在 Gradle 侧开启 `org.gradle.parallel=true` 与 `org.gradle.caching=true`，配合严格的模块单向依赖（业务模块之间不横向互依赖，仅依赖底层稳定的公共模型与能力接口），改一个局部页面不会触发整仓重编译。
- **Debug 与 Release 物理隔离**：调试面板、故障注入器、压测开关、`StrictMode` 与卡顿看门狗，**绝不能只靠 `if (BuildConfig.DEBUG)` 藏在主模块源码里**。更稳妥的做法是把所有调试代码收拢到独立模块，仅通过 `debugImplementation` 接入宿主，Release 构建路径则绑定无操作（No-Op）的空壳实现。这样从依赖图层面就保证了调试界面、调试资源与诊断类不会进入 Release 编译输入。

### 2.2 R8 全模式做了什么，为什么“宽泛 `-keep`”是反模式

自 AGP 8 起，R8 默认运行在 **Full Mode（全模式）**，它在将字节码转为 DEX 的单趟流水线中同时完成四件事：

1. **代码裁剪（Tree Shaking）**：从 `AndroidManifest.xml` 注册的四大组件、Application 及显式 `-keep` 入口出发做可达性分析，删除整个依赖树（包括庞大的第三方库）中从未被调用的类、方法与字段。
2. **深度优化与内联**：移除恒定分支、内联短方法、消除无用包装类与未使用的协程状态机字段，往往能把多 DEX 压缩回单 DEX。
3. **资源瘦身（`isShrinkResources = true`）**：配合代码裁剪剔除未被引用的布局、图标与字符串；再叠加 `resourceConfigurations` 限定实际支持的语言包，避免把第三方库附带的几十种全球语种塞进 `resources.arsc`。
4. **混淆重命名与映射输出**：将类名、方法名压缩为短标识符（同时缩减 DEX 字符串池体积），并生成一份与本次构建严格一一对应的 `mapping.txt`。

**为什么必须写最小化 `-keep` 规则？** 相比早期 ProGuard，R8 **Full Mode** 的激进之处在于它会主动移除未显式声明保留的泛型 `Signature` 属性、无参构造器以及看似未被静态调用的反射目标——这也是为什么依赖运行期反射的老式 Gson 很容易在升级 AGP 8+ 后突然解析出空字段，而依赖编译期代码生成的 `kotlinx.serialization` 与 Room（已自带 `consumer-rules.pro` 随 AAR 自动合并）却能天然免疫。应用层真正需要手写的规则极其有限（通常只有手动反射类、供外部/JNI 调用的精确签名，以及保留行号属性 `-keepattributes SourceFile,LineNumberTable`）。盲目整包 `-keep` 不仅会让包体居高不下，更会阻断 R8 的类合并与内联优化。

### 2.3 实测产物对照与 `Retrace` 闭环

优化有没有效，不能靠体感，必须用同一构建条件下的 APK 拆包数据说话。以本仓库 Android 工程（11 模块，AGP 8.13 + Kotlin 2.2，开启 `isMinifyEnabled = true`、`isShrinkResources = true` 及精简语言集）的实测产物审计为例：

| 构建阶段（Release APK，同源码基线） | APK 总大小 | DEX（压缩 / 原始） | `resources.arsc` | Native `.so` | 关键变化观察 |
| --- | --- | --- | --- | --- | --- |
| 开启 R8 前基线（无 Native） | `12.02 MB` | 3 个 DEX（`10.47 MB` / `29.06 MB`） | `1,021.6 KB` | `58.9 KB` | 大量依赖库未裁剪，含全量多语种资源 |
| 开启 R8 全模式 + 资源瘦身（无 Native） | `2.82 MB`（**-76.5%**） | 1 个 DEX（`2.14 MB` / `4.24 MB`） | `200.8 KB`（**-80.3%**） | `58.9 KB` | 最小化 38 行混淆规则，多 DEX 合并为单 DEX |
| 接入 C++ JNI 模块后（含 2 个 ABI） | `3.35 MB`（`+544 KB`） | 1 个 DEX（基本不变） | `200.8 KB` | `535.5 KB`（双 ABI） | 调试模块 0 残留；但 `.so` 不受 R8 树摇影响 |

有了混淆，就必须把**还原能力**作为同一套闭环来验证：在发版 CI 中将 `app/build/outputs/mapping/release/mapping.txt` 与对应 `versionCode` 永久归档，线上收到诸如 `s8.x3.a(SourceFile:0)` 的崩溃栈时，使用 Android SDK 自带的 `Retrace`（`com.android.tools.r8.retrace.Retrace`）即可精准还原回原始类名、方法名与 Kotlin 源码行号。**没有归档 `mapping.txt` 并做过真实 `Retrace` 演练的混淆配置，绝不算交付完成。**

---

## 3. Native JNI 边界：什么时候值得下沉 C/C++，隐性代价在哪里

上表第三行的实测数据已经埋下了一个伏笔：当工程在 R8 瘦身之后引入一个 C++ JNI 模块，APK 体积立刻反涨了 `544 KB`。这也引出了高级客户端工程师必须具备的最后一项跨界判断力：**什么时候真的值得跨过 JNI 边界下沉到 C/C++，以及跨过去之后会承担哪些隐性成本？**

跨端或前端背景的工程师在接触 Android 时，很容易对 C/C++ JNI 产生两种极端认知：要么认为“凡是性能问题丢给 C++ 就一定更快”，要么觉得 NDK 太神秘完全不敢碰。事实上，现代 ART 虚拟机的 AOT/JIT 编译对常规 Kotlin 数值循环已经优化得非常激进；引入 JNI 不是“免费加速按钮”，而是一次严肃的**跨边界工程权衡**。

![JVM ↔ JNI ↔ C++ 跨语言边界机制与工程权衡矩阵](assets/06-jni-boundary-tradeoff.svg)

### 3.1 跨越 JNI 边界的三条工程底线

当你确实需要将一批连续计算（如大样本信号滤波、图表技术指标、编解码或加密算子）下沉到 C/C++ 时，决定实现是否健壮的核心在于边界设计，而不是 C++ 算法本身：

1. **坚持批量跨界，禁止细粒度往返**：单次 JNI 调用存在固定的栈帧切换与本地引用表维护开销，且 `GetDoubleArrayElements` 等操作在 ART 上可能触发数组内存锁定（pinning）甚至整块堆拷贝。正确做法是在 Kotlin 侧把数据整理为连续的原始数组（如 `DoubleArray` / `FloatArray`）或直接缓冲区（`DirectByteBuffer`），一次性批量传入 C++ 完成整轮运算后再返回，绝不能在循环里逐条回调 JNI。
2. **用 C++ RAII 守住零泄漏红线，并防范局部引用溢出与未决异常**：JNI 不会替你自动垃圾回收已获取的数组指针或本地引用。任何通过 `GetPrimitiveArrayElements` 拿到的指针，都必须封装在轻量 RAII 句柄对象中，确保无论函数正常返回还是中途遇到参数异常提前退出，析构函数都会严格调用 `ReleasePrimitiveArrayElements`（只读输入传 `JNI_ABORT` 避免无意义的回拷，输出数组传 `0` 写回）。此外，在 C++ 循环内若频繁创建 JVM 对象，必须及时调用 `DeleteLocalRef` 避免撑爆每个 JNI 帧仅 **512 个槽位**的局部引用表；且每次调用可能抛异常的 JNI 接口后应检查 `env->ExceptionCheck()`，严禁带着未决异常继续调用其他 JNI 函数导致直接 `Abort`。
3. **为 JNI 模块编写自带的 `consumer-rules.pro`**：Native 侧按静态名称或动态注册绑定 JVM 方法；一旦 R8 把承载 `external fun` 的桥接类重命名或删掉，运行期就会立刻抛出 `UnsatisfiedLinkError`。应把保护规则随 Native 模块打包在 `consumer-rules.pro` 里，只精确保留桥接类的 `native <methods>`，避免污染宿主全局规则。

### 3.2 真实架构盲区：R8 不会裁剪 `.so` 文件

在上面的 APK 实测数据中，藏着一个极易被忽视的架构级细节：当工程引入 C++ JNI 模块并配置了 `arm64-v8a` 与 `armeabi-v7a` 两个 ABI，即使 Release 入口默认走纯 Kotlin 实现、**R8 成功把从未被引用的 Kotlin 桥接类从 DEX 里彻底树摇删除**，`mergeReleaseNativeLibs` 依然会把两个架构的 `lib*.so`（合计 `535.5 KB`）原封不动打进最终 Release APK！

原因很直接：**R8 只分析并裁剪 JVM/ART 字节码，完全看不到 `.so` 动态库与源码之间的静态依赖关系。** 只要 `build.gradle.kts` 声明了对 Native 模块的 `implementation` 依赖，其构建产出的所有 ABI `.so` 就会无条件进入 APK。

这个事实直接导出了三条工业界治理准则：

- **发布格式优先使用 AAB（Android App Bundle）**：由应用商店按用户设备架构按需下发单一 ABI，避免所有用户替多套架构的 `.so` 买单；若必须分发通用 APK，则需明确 `abiFilters` 边界（如现代主流机型优先聚焦 `arm64-v8a`）。
- **算力收益必须以真机同条件基准测试为准**：不要凭直觉假设 C++ 一定快于 Kotlin。小规模数据（几百个点）下，JNI 边界转换和数组拷出极易抵消计算优势；只有在大批量连续计算或必须复用既有 C/C++/Rust 核心库、且在目标真机测出稳定收益时，才值得承担多 ABI 包体、Native 崩溃（`SIGSEGV`）与原生符号表（`native-debug-symbols.zip`）的长期运维成本。
- **明确回退通道**：对非强制依赖的 Native 加速能力，提供接口抽象与纯 Kotlin 对照实现，既便于在 JVM 单元测试与真机上做数值一致性校验（避免浮点精度漂移），也能在极端设备兼容问题出现时一键降级。

---

## 4. 架构师自检追问

1. **为什么线上收到 ANR 时的 `traces.txt` 经常看不出真正的卡顿元凶？** 如果让你给一个中大型 Android App 设计卡顿监测方案，如何在“捕获准确率（阈值选多大）”与“监测自身带来的 CPU/电量开销”之间划界？
2. **如果某个外部 SDK 要求你在应用级 `proguard-rules.pro` 里加一条全局 `-keep class com.sdk.** { *; }`，你会如何评估并反制？** 如何通过分析 `mapping.txt` 或 APK 拆包验证一条混淆规则是否过度保守？
3. **线上反馈某个 Release 版本崩溃栈显示 `a.b.c(Unknown Source)` 或行号全为 `0`，最可能是哪两个配置环节出了问题？** 如何在 CI 阶段通过自动化门禁彻底杜绝“发版后才发现没留 `mapping.txt`”的事故？
4. **假设业务需要做“10,000 条时间序列数据计算 5 条技术指标”，什么情况下该直接用纯 Kotlin 原始数组实现，什么情况下才应该引入 C++ JNI？** 如果引入 JNI，如何证明它在冷门低端机上不会因为包体增大或 `UnsatisfiedLinkError` 反而得不偿失？

---

### 本仓库工程参考锚点

如需对照上述治理机制在本仓库 Android 工程中的真实落地、配置与实测验证，可按以下顺序查阅源码：

- **StrictMode 与主线程心跳看门狗（Debug 专属模块）**：[MainThreadMonitor.kt](../../kotlin-app/feature/devtools/src/main/java/dev/nativeclients/harbor/feature/devtools/MainThreadMonitor.kt)
- **R8 全模式、资源瘦身、ABI 与变体隔离配置**：[app/build.gradle.kts](../../kotlin-app/app/build.gradle.kts) 与 [proguard-rules.pro](../../kotlin-app/app/proguard-rules.pro)
- **C++17 JNI 批处理实现与 RAII 数组释放**：[chart_indicators.cpp](../../kotlin-app/core/chart-native/src/main/cpp/chart_indicators.cpp) 与 [CMakeLists.txt](../../kotlin-app/core/chart-native/src/main/cpp/CMakeLists.txt)
- **Kotlin JNI 桥接、Consumer ProGuard 规则与对照基准**：[NativeChartIndicators.kt](../../kotlin-app/core/chart-native/src/main/java/dev/nativeclients/harbor/core/chartnative/NativeChartIndicators.kt)、[consumer-rules.pro](../../kotlin-app/core/chart-native/consumer-rules.pro) 与 [ChartIndicatorBenchmarkTest.kt](../../kotlin-app/core/chart-native/src/test/java/dev/nativeclients/harbor/core/chartnative/ChartIndicatorBenchmarkTest.kt)

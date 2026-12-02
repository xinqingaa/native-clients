# 06｜稳定性治理、构建 R8 与 JNI 边界

功能上线之后，决定一个客户端团队能否长期稳定迭代的，往往不再是业务代码写得多快，而是三条看不见但极其致命的工程防线：线上偶发的卡死与 ANR 能不能在开发期提前暴露、发版前的构建产物有没有经过严格瘦身与符号化闭环、以及当团队试图用 C/C++ JNI 换取算力时，是否算清楚了内存安全与包体膨胀的隐性账单。

> 前置阅读依次见 [00-1 Android 平台底座、四大组件与工具链](00-1-android-fundamentals.md) 与 [00-2 Kotlin 语言体系与协程并发](00-2-kotlin-language-and-coroutines.md)。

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

### 1.3 读 traces.txt，先找阻塞链，再给线程状态命名

拿到数千行 traces 的第一步是用 ANR reason、发生时间、进程名与 PID 找到对应进程段。同一文件可能同时记录输入法、系统服务和多个应用进程，每段都有自己的主线程。定位目标段里的 `"main" ... tid=1`，注意 ART 的 tid 和 Linux 的 sysTid 含义不同；前者关联运行时线程和部分锁描述，后者用于关联 Perfetto 调度轨迹。沿 main 的栈从顶部等待原语读到第一个解释「业务为什么要等」的调用点，再决定该去哪一个线程继续追。

| 主线程快照 | 下一步找什么证据 | 容易误判的情形 |
| --- | --- | --- |
| Blocked，waiting to lock 某个对象 | 抄下对象标识与 held by thread 编号，在同段找到持有者，看它是否持锁做 I/O、同步 Binder 或再等另一把锁 | 看到 synchronized 就改成另一种锁，而没有缩短临界区 |
| Waiting / TimedWaiting，在 park、await、Future.get 或 join 中 | 谁负责满足条件，任务排在哪个线程池，是否反过来需要主线程回调 | 有超时也可能长过输入超时；其他闲置工作线程正常等待不能作为证据 |
| Native，栈经过 BinderProxy.transactNative 和具体服务代理 | 查同步调用对端 PID、对端 Binder 工作线程、驱动等待和嵌套调用 | 同为 Native 的 nativePollOnce 常常表示主消息队列已空，可能采样太晚 |
| Runnable，栈反复落在排序、解析或布局循环 | 连续取样和 CPU 时间对照，追同一输入规模下的热点；若可运行却分不到 CPU，查调度轨迹 | 单帧 Runnable 不能证明死循环，也不能排除系统整体过载 |

假设主线程在加载设置时 waiting to lock，持有者是后台线程，而它的堆栈顶部正等待 Binder 返回。把主线程读取换成另一个线程执行，若主线程随后同步等待 Future，等待关系只多了一跳。可行的修复是持锁时复制不可变快照，释放锁后进行慢调用，再用版本号校验写回。若业务确实要求一个全新的外部结果，则让页面进入可取消的加载态。修复后用同一慢服务重放，观察主线程是否仍被同一把锁牵住，而非只看一次总耗时下降。

另一种环路没有任何 monitor：主线程 get() 等待单线程执行器里的任务，任务完成前把最后一步 post 给主线程。两个线程都可能显示 Waiting。此时要画出「谁等待谁产生事件」，线程 dump 里不会有 held by 的现成答案。若事发栈只看到主线程在 poll，回到事前看门狗样本、CPU 调度和系统给出的 reason，保留「样本不足」的判断；广播超时、无焦点窗口和应用正在输入处理是不同问题，不能因为主线程当时空闲就排除 ANR。

### 1.4 让 StrictMode 在有历史包袱的团队里生效

首轮只在内部变体启用 penaltyLog，按违规类型、首个业务栈帧、入口和频次聚合。首次读取偏好触发与每滚一项都触发的磁盘访问，应分配不同的修复优先级。将日志与冷启动、首屏、点击确认等操作对齐，先修用户必经且频繁触发的路径。线程策略安装在哪个线程、时间点是否早于初始化都影响覆盖，不能把「这周没有日志」直接当作主线程从不做 I/O。

第二阶段把已有债务的最小调用点列入有负责人和退出条件的临时例外，同一团队在评审中阻止新增违规。必要的临时放宽只包住已知同步调用，在 finally 恢复旧策略，不能放宽整个 Activity 生命周期。迁移完成后从例外中删除，并在慢盘或首次安装下复验，避免热缓存掩盖阻塞。StrictMode 对纯 CPU 循环、所有 native I/O 或跨线程互等没有完备覆盖，这些路径继续用采样和 trace 检查。

等关键路径日志收敛，再在内部测试路径用 penaltyListener 记录并使测试失败，或在受控调试进程启用 penaltyDeath 等严格拦截。先确认测试确实执行到该路径并能捕到故意引入的违规，才把零违规设为门禁。线程策略是线程范围的，测试结束应恢复；线上交付按变体审计。用同一套极严惩罚直接砸在冷启动上，只会让团队在尚未得到第一份可定位日志之前就关掉探测器。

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

### 2.4 从三个产物反查 Release 专属故障

同一变体、同一次构建的 `mapping.txt` 回答类、成员和行号怎样映射；`seeds.txt` 列出被保留规则直接匹配的入口；`usage.txt` 列出被裁剪的类与成员。后两份若未输出，可在诊断构建配置 -printseeds 和 -printusage。一个类不在 seeds 里仍可能被入口间接引用，一个方法在 mapping 中也不能说明它全部调用点都保有原始栈形态。若要解释为什么整个依赖链还在，查合并后的规则，再用 -whyareyoukeeping 针对具体类追保留路径。把这些报告与最终 DEX 对照，才能回答「删没删」「改了什么名」「为什么留」三个问题。

**NoSuchMethodError。** 保存完整异常中的类名和方法描述符，先在同版本最终 DEX 查该签名，核对编译与 releaseRuntimeClasspath 是否选了不同版本的库。直接字节码调用缺方法往往是二进制不兼容；普通反射 getDeclaredMethod 更常抛 NoSuchMethodException，JNI GetMethodID 也会留下 NoSuchMethodError。只有证据指向按字符串查找的方法被删或改名，才为该入口补最小规则。把库版本冲突当混淆问题，整包 keep 后即便偶然恢复，也不能保证下一次依赖解析正确。

**对象能创建，字段却全部为空。** 用同一段含非默认值的固定协议数据分别喂给 debug 与 minified release，检查字段名是否依赖反射、注解是否保留、泛型容器的 Signature 是否可用。若网络键与混淆后的名字脱钩，应由稳定的协议名注解或生成适配器建立映射，再按所用库的 consumer rules 保留必要成员与元数据。回归测试既验证对象成功构造，也断言实际字段值和反向编码的协议键。只断言「没抛异常」会让这类回归穿过整条流水线。

**UnsatisfiedLinkError。** 读完整消息可区分 dlopen 找不到库、依赖库缺失、机器架构不匹配，以及库已经加载但找不到某个 native 实现。前两类先看安装到该设备的 split、ABI 和 ELF 依赖；后一类检查最终桥接类名称、签名、导出符号或 RegisterNatives 返回值。混淆规则只能修补相应的托管入口，不能凭空补一份缺失的 so。重放时记录在哪一步失败：首次加载、注册、首次调用还是回调，切勿把这几个阶段都压成一句「Native 初始化失败」。

## 3. Native JNI 边界：什么时候值得下沉 C/C++，隐性代价在哪里

关于 JDK / Gradle / AGP 如何驱动 NDK / CMake 为不同 ABI 生成库，以及 JNI 在其中的位置，可回看 [00-1 Android 平台底座、四大组件与工具链](00-1-android-fundamentals.md)。进入运行期后，评审重点转为谁持有内存、谁能解析符号以及异常如何回到调用方。

上表第三行的实测数据已经埋下了一个伏笔：当工程在 R8 瘦身之后引入一个 C++ JNI 模块，APK 体积立刻反涨了 `544 KB`。这也引出了高级客户端工程师必须具备的最后一项跨界判断力：**什么时候真的值得跨过 JNI 边界下沉到 C/C++，以及跨过去之后会承担哪些隐性成本？**

跨端或前端背景的工程师在接触 Android 时，很容易对 C/C++ JNI 产生两种极端认知：要么认为“凡是性能问题丢给 C++ 就一定更快”，要么觉得 NDK 太神秘完全不敢碰。事实上，现代 ART 虚拟机的 AOT/JIT 编译对常规 Kotlin 数值循环已经优化得非常激进；引入 JNI 不是“免费加速按钮”，而是一次严肃的**跨边界工程权衡**。

![JVM ↔ JNI ↔ C++ 跨语言边界机制与工程权衡矩阵](assets/06-jni-boundary-tradeoff.svg)

### 3.1 跨越 JNI 边界的三条工程底线

当你确实需要将一批连续计算（如大样本信号滤波、图表技术指标、编解码或加密算子）下沉到 C/C++ 时，决定实现是否健壮的核心在于边界设计，而不是 C++ 算法本身：

1. **坚持批量跨界，禁止细粒度往返**：单次 JNI 调用存在固定的栈帧切换与本地引用表维护开销，且 `GetDoubleArrayElements` 等操作在 ART 上可能触发数组内存锁定（pinning）甚至整块堆拷贝。正确做法是在 Kotlin 侧把数据整理为连续的原始数组（如 `DoubleArray` / `FloatArray`）或直接缓冲区（`DirectByteBuffer`），一次性批量传入 C++ 完成整轮运算后再返回，绝不能在循环里逐条回调 JNI。
2. **用 C++ RAII 守住零泄漏红线，并防范局部引用溢出与未决异常**：JNI 不会替你自动垃圾回收已获取的数组指针或本地引用。任何通过 `GetPrimitiveArrayElements` 拿到的指针，都必须封装在轻量 RAII 句柄对象中，确保无论函数正常返回还是中途遇到参数异常提前退出，析构函数都会严格调用 `ReleasePrimitiveArrayElements`（只读输入传 `JNI_ABORT` 避免无意义的回拷，输出数组传 `0` 写回）。此外，在 C++ 循环内若频繁创建 JVM 对象，必须及时调用 `DeleteLocalRef` 避免撑爆旧 Android 实现中常见上限为 **512** 的局部引用表（Android 8.0 起支持不受该固定上限约束的局部引用）；且每次调用可能抛异常的 JNI 接口后应检查 `env->ExceptionCheck()`，严禁带着未决异常继续调用其他 JNI 函数导致直接 `Abort`。
3. **为 JNI 模块编写自带的 `consumer-rules.pro`**：Native 侧按静态名称或动态注册绑定 JVM 方法；一旦 R8 把承载 `external fun` 的桥接类重命名或删掉，运行期就会立刻抛出 `UnsatisfiedLinkError`。应把保护规则随 Native 模块打包在 `consumer-rules.pro` 里，只精确保留桥接类的 `native <methods>`，避免污染宿主全局规则。

### 3.2 名称绑定、注册表和异常返回共同构成运行期契约

静态注册沿用约定导出 `Java_pkg_Class_method`（有重载时还涉及签名编码），由运行时按托管端声明查找，C++ 侧需避免 C++ 名字改编并保证符号可见。少量接口容易从符号表顺着找到实现，但包名、类名、方法名变化都可能延迟到首次调用才暴露。动态注册通常只导出 `JNI_OnLoad`，在合适的类加载器上下文找到桥接类，用 `RegisterNatives` 把名称、JNI 描述符、函数指针逐项绑定；签名不匹配可在加载阶段就返回错误。这使内部 C++ 函数可以隐藏和改名，代价是注册表本身也要随 Kotlin 声明同步维护。运行时不会替你校验函数指针对应的 C++ 参数布局是否真的正确。

两条路径都可能持有 R8 看不到的名称。动态注册把 Java 名称写在字符串里，仍要保护 FindClass 的类名、注册表的方法名和签名中按名字引用的类型；反方向从 C++ 调 Kotlin 的普通成员也要纳入契约。只保留 native 方法而忽略回调，往往导致算子可以启动、首次上报进度才失败。发布测试应在真实压缩变体下同时走一次加载、一次合法调用、一次错误参数和一次回调。把库里永远无法从正常入口触达的实验桥接类全部 keep，又会模糊哪部分是运行所需的契约。

局部引用的生命周期通常到此次 native 方法返回为止。因此长循环创建几千个字符串，即使每轮都覆盖同一个 C++ 变量，引用表里仍可能留着所有前面的对象。历史实现的 512 上限不能当成跨版本契约；规范保证进入方法时至少有少量初始容量，成批创建前可用 `EnsureLocalCapacity(n)` 检查预留是否成功，失败就停止分配并处理未决异常。预留容量不会释放引用。每轮 DeleteLocalRef，或按块 PushLocalFrame / PopLocalFrame，并只把真正要返回的对象传出帧。附加到 JVM 的长期 native 线程尤其要自己清理局部引用，线程退出时 Detach；JNIEnv 不能缓存给另一线程使用，跨调用保活应使用成对的 NewGlobalRef / DeleteGlobalRef。[Android JNI 引用与线程规则](https://developer.android.com/ndk/guides/jni-tips)

一次调用 Java 回调可能已经抛异常，但 C++ 仍继续顺序执行。先看返回值，再用 `env->ExceptionCheck()` 检查未决异常；已挂异常时只做规范允许的清理（如释放数组、删除引用），沿调用边界返回，让 Java 接到原异常。无条件 ExceptionClear 然后返回正常计算值，会把失败静默变成错误结果。只有契约明确负责翻译异常时才清除并构造替代错误。C++ 异常同样不能逸出 JNI 边界；捕获并映射为托管异常或显式错误结果。RAII 的析构也要遵守未决异常限制，不能在清理阶段再调用任意 Java 日志方法。

### 3.3 真实架构盲区：R8 不会裁剪 `.so` 文件

在上面的 APK 实测数据中，藏着一个极易被忽视的架构级细节：当工程引入 C++ JNI 模块并配置了 `arm64-v8a` 与 `armeabi-v7a` 两个 ABI，即使 Release 入口默认走纯 Kotlin 实现、**R8 成功把从未被引用的 Kotlin 桥接类从 DEX 里彻底树摇删除**，`mergeReleaseNativeLibs` 依然会把两个架构的 `lib*.so`（合计 `535.5 KB`）原封不动打进最终 Release APK！

原因很直接：**R8 只分析并裁剪 JVM/ART 字节码，完全看不到 `.so` 动态库与源码之间的静态依赖关系。** 只要 `build.gradle.kts` 声明了对 Native 模块的 `implementation` 依赖，其构建产出的所有 ABI `.so` 就会无条件进入 APK。

这个事实直接导出了三条工业界治理准则：

- **发布格式优先使用 AAB（Android App Bundle）**：由应用商店按用户设备架构按需下发单一 ABI，避免所有用户替多套架构的 `.so` 买单；若必须分发通用 APK，则需明确 `abiFilters` 边界（如现代主流机型优先聚焦 `arm64-v8a`）。
- **算力收益必须以真机同条件基准测试为准**：不要凭直觉假设 C++ 一定快于 Kotlin。小规模数据（几百个点）下，JNI 边界转换和数组拷出极易抵消计算优势；只有在大批量连续计算或必须复用既有 C/C++/Rust 核心库、且在目标真机测出稳定收益时，才值得承担多 ABI 包体、Native 崩溃（`SIGSEGV`）与原生符号表（`native-debug-symbols.zip`）的长期运维成本。
- **明确回退通道**：对非强制依赖的 Native 加速能力，提供接口抽象与纯 Kotlin 对照实现，既便于在 JVM 单元测试与真机上做数值一致性校验（避免浮点精度漂移），也能在极端设备兼容问题出现时一键降级。

---

## 4. 线上排障与观测实战

**还原 ANR 现场。** 在有访问权限的测试设备上用 `adb pull /data/anr/ ./anr` 保留原始 trace；老系统常见 traces.txt，新系统常按事件生成 anr_*。普通量产设备通常拒绝直接读取，此时尽快执行 `adb bugreport report.zip`，从归档中的 ANR 段、日志与系统服务状态拼接时间线。按目标包、PID、发生时间核对触发原因，避免把相邻进程的一次慢广播认作本次输入超时。日志时间与看门狗的单调时钟需要一次对应关系；如遇重启，不能跨启动直接相减。归档可能包含设备与账号信息，分享前仅截取诊断所需片段。

用两段文字记录结论通常比粘贴上千行栈有效。第一段写观察，例如「输入派发超时，主线程等锁 L，持有者在执行同步磁盘调用」；第二段写可反驳的验证，例如「缩短锁持有区间后，在同样慢盘条件下主线程不再等待 L」。单次栈没有对应持有者、系统无法提供对端栈或样本晚于阻塞，明确留下未知的一跳。再采 Perfetto 的 sched、binder 与应用 trace 补齐，避免把看到的第一个框架方法当成修复位置。

**拆开同条件发布包。** 在 Android Studio 通过 Build → Analyze APK 打开待发布 APK，查看 classes*.dex 的数量、类包贡献、resources.arsc 与 lib/ 下每个 ABI 的条目，再用对比功能打开基线。留意压缩大小与文件原始大小，保持相同构建类型、资源配置、签名方式及打包口径。若 DEX 缩小而 APK 增大，先按目录找正增量；资源表和 so 的字节不会因 DEX 中的引用已消失就按比例减少。前述历史审计为 `12.02 MB → 2.82 MB → 3.35 MB`，新增两种 ABI 的业务库贡献 `+535.5 KB`，总包增量还包含其他打包差异。通用 APK 的两个 ABI 合计值也不能当作单设备分包下载量。

**还原 Java/Kotlin 栈。** 依据变体、版本与构建标识定位同次发布的 mapping.txt，保存完整异常、Caused by 和行号。用 SDK 随附或相应构建工具版本的 r8.jar，执行下列命令；两个环境变量分别指实际 jar 文件与匹配的 mapping 文件。安装布局随工具版本变化，若 SDK 只提供 retrace 启动脚本，可直接用脚本传同样的映射与堆栈参数。

```sh
java -cp "$R8_JAR" com.android.tools.r8.retrace.Retrace "$MAPPING_FILE" stacktrace.txt
```

将还原后的顶层入口和内联展开帧与该版本源码核对。没有源行号时可能只能恢复类与方法或得到多个候选，不能拿另一次构建「恰好可读」的结果补行号。CI 可用受控的混淆栈演练一次还原，并把 APK 摘要、映射文件摘要与归档标识绑定；发布重跑也要生成独立记录。只检查 mapping 文件大小非零，无法识别上一轮构建残留的错误映射。

**还原 C++ SIGSEGV。** 采集保留星号分隔头、signal、fault addr、ABI、backtrace、相对 pc 与 Build ID 的完整 tombstone 或 crash log。发布构建留存匹配的 native-debug-symbols（要源文件与行号应保留 FULL 调试信息）；从归档解出对应 ABI 的带调试信息的 ELF，或使用同次构建未剥离的 so 目录。确认库名与 Build ID 匹配，符号目录指向 ndk-stack 能按库名找到相应 ELF 的那一级。命令如下。

```sh
"$ANDROID_NDK_HOME/ndk-stack" -sym "$UNSTRIPPED_ABI_DIR" -dump tombstone.txt
```

SYMBOL_TABLE 级别一般只能给出函数名；遇到只有地址或问号，依次查 ABI、Build ID、DWARF 行表以及是否误用 APK 中已 strip 的库。顶帧落在 memcpy 也不代表系统库有错，应沿还原出的调用者检查长度、缓冲区生命周期或线程间所有权。与 Java 异常不同，进程收到 SIGSEGV 后不能指望 Kotlin catch 接管并降级；降级策略用于下次启动时绕过故障路径。把一次带行号的调试崩溃与正式变体符号化演练分开，前者不能证明未来的发布包仍有可用符号。

## 5. 架构师自检追问

**1. 为什么线上收到 ANR 时的 `traces.txt` 经常看不出真正的卡顿元凶？ 如果让你给一个中大型 Android App 设计卡顿监测方案，如何在“捕获准确率（阈值选多大）”与“监测自身带来的 CPU/电量开销”之间划界？**

<details>
<summary>展开参考架构思路</summary>

- 先对齐系统原因与时间，单次线程栈可能已错过真正阻塞。
- 内部看门狗用单调时钟与有限采样保留连续证据，排除后台、调试暂停等噪声。
- 按设备和交互场景验证阈值、漏报与监测开销，用系统调度轨迹区分等待和 CPU 饥饿。

</details>
**2. 如果某个外部 SDK 要求你在应用级 `proguard-rules.pro` 里加一条全局 `-keep class com.sdk. { *; }`，你会如何评估并反制？ 如何通过分析 `mapping.txt` 或 APK 拆包验证一条混淆规则是否过度保守？**

<details>
<summary>展开参考架构思路</summary>

- 先列 SDK 反射、注解、回调和 JNI 实际入口，核查 AAR 自带规则。
- 用 seeds、usage、保留原因和 DEX 对照宽规则与精确规则；mapping 单独不能回答为什么保留。
- 同版 minified 包走完整调用路径，记录包体和行为差异再提交规则。

</details>
**3. 线上反馈某个 Release 版本崩溃栈显示 `a.b.c(Unknown Source)` 或行号全为 `0`，最可能是哪两个配置环节出了问题？ 如何在 CI 阶段通过自动化门禁彻底杜绝“发版后才发现没留 `mapping.txt`”的事故？**

<details>
<summary>展开参考架构思路</summary>

- 核对同一次构建的映射，以及源文件、行号和内联位置信息；Unknown Source 自身不能锁定唯一原因。
- 以构建标识及 APK 摘要归档映射和源码版本，发布重跑保留独立记录。
- 在 CI 还原一条已知栈并核对预期入口；缺失信息时报告候选，禁止硬猜源码行。

</details>
**4. 假设业务需要做“10,000 条时间序列数据计算 5 条技术指标”，什么情况下该直接用纯 Kotlin 原始数组实现，什么情况下才应该引入 C++ JNI？ 如果引入 JNI，如何证明它在冷门低端机上不会因为包体增大或 `UnsatisfiedLinkError` 反而得不偿失？**

<details>
<summary>展开参考架构思路</summary>

- 先比较同一输入下两种实现的精度、预热、耗时分布，把拷贝与 JNI 往返算在内。
- 用目标低端机测端到端开销，检查每种交付 ABI 与被安装的实际字节。
- 保留 Kotlin 回退，针对 Release 测加载与动态绑定，并演练同 Build ID 的 native 崩溃符号化。

</details>

---

### 本仓库工程参考锚点

如需对照上述治理机制在本仓库 Android 工程中的真实落地、配置与实测验证，可按以下顺序查阅源码：

- **StrictMode 与主线程心跳看门狗（Debug 专属模块）**：[MainThreadMonitor.kt](../../kotlin-app/feature/devtools/src/main/java/dev/nativeclients/harbor/feature/devtools/MainThreadMonitor.kt)
- **R8 全模式、资源瘦身、ABI 与变体隔离配置**：[app/build.gradle.kts](../../kotlin-app/app/build.gradle.kts) 与 [proguard-rules.pro](../../kotlin-app/app/proguard-rules.pro)
- **C++17 JNI 批处理实现与 RAII 数组释放**：[chart_indicators.cpp](../../kotlin-app/core/chart-native/src/main/cpp/chart_indicators.cpp) 与 [CMakeLists.txt](../../kotlin-app/core/chart-native/src/main/cpp/CMakeLists.txt)
- **Kotlin JNI 桥接、Consumer ProGuard 规则与对照基准**：[NativeChartIndicators.kt](../../kotlin-app/core/chart-native/src/main/java/dev/nativeclients/harbor/core/chartnative/NativeChartIndicators.kt)、[consumer-rules.pro](../../kotlin-app/core/chart-native/consumer-rules.pro) 与 [ChartIndicatorBenchmarkTest.kt](../../kotlin-app/core/chart-native/src/test/java/dev/nativeclients/harbor/core/chartnative/ChartIndicatorBenchmarkTest.kt)

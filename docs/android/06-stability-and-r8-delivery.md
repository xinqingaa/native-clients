# 06｜稳定性治理与构建 R8 交付闭环

功能按期上线之后，真正区分工程团队成熟度的不再是新页面写得多快，而是两条贯穿开发期与发版线的硬防线：**线上偶发的卡顿与 ANR 能不能左移到开发期毫秒级抓现行**，以及**发版前的产物有没有做到调试零残留、R8 全模式极限瘦身、并跑通混淆堆栈 `Retrace` 可追溯闭环**。

本文的**全局核心矛盾**在于：**业务高速迭代与多模块依赖膨胀，与线上滞后失真的 ANR 现场、Release 包体失控、调试代码外泄及混淆后崩溃无法还原之间的冲突**。评审稳定性与构建交付治理时，必须盯紧四个定量维度：

1. **开发期主线程违规清零率**（`StrictMode` 拦截磁盘/网络/泄漏）；
2. **150ms 亚健康阻塞捕获率**（独立线程看门狗在 ANR 发生前抓到真实阻塞栈）；
3. **同条件 Release 构建对比**（构建耗时、DEX/资源拆包体积与 `debugImplementation` 0 残留审计）；
4. **`Retrace` 线上符号还原闭环**（同 `versionCode` 归档 `mapping.txt` 并实测还原通过）。

![Android 稳定性左移治理与构建 R8 交付闭环总览](assets/06-overview-governance-delivery.svg)

---

## 1. 运行期稳定性：从被动接 ANR 到毫秒级卡顿左移

### 1.1 为什么线上拿到的 ANR `traces.txt` 经常找不到真凶？

Android 主线程既是 UI 渲染线程，也是输入事件、组件生命周期与广播的默认派发线程。系统针对不同组件划了三条刚性超时红线：**输入事件无响应 5 秒**（`InputDispatcher` 在派发点击/滑动时埋下倒计时）、**前台广播接收器 10 秒**、**前台服务启动 20 秒**（后台服务更严）。

但生产环境事后拉回的 ANR `traces.txt` 往往严重失真：只有当主线程被彻底堵满整整 5 秒（且用户恰好产生了按键或触摸输入）后，AMS 才会触发全进程栈采集。某次耗时 4.8 秒的同步磁盘读取或 JSON 解析，完全可能在系统抓栈前 0.2 秒刚刚执行完，导致 `traces.txt` 里只留下紧随其后正在正常运行的无辜代码甚至空闲的 `nativePollOnce`。因此，成熟客户端的治理哲学是**不靠事后猜 ANR，而是把卡顿探测左移到百毫秒级与开发期**。

![主线程卡顿预警机制与 R8 构建混淆还原闭环](assets/06-anr-strictmode-r8-chain.svg)

### 1.2 开发期红线：`StrictMode` 与历史包袱团队的三阶段落地

`StrictMode` 是框架内建的零侵入探测器，挂载在 Debug 启动最早阶段即可立刻暴露隐蔽的主线程违规：

| 策略维度 | 典型拦截项 | 线上潜伏风险 | 推荐处置 |
| --- | --- | --- | --- |
| **`ThreadPolicy`** | 主线程读/写磁盘、网络调用、自定义慢调用标记 | 闪存老化或碎片化时，开发机 5ms 的读盘在线上会变成 600ms 卡顿乃至 ANR | Debug 期开启 `penaltyLog()` + 核心团队叠加 `penaltyFlashScreen()` |
| **`VmPolicy`** | 未关闭的 `Cursor`/流/SQLite、泄漏的 `Activity` 实例 | 文件描述符耗尽（`Too many open files`）或堆被拽死触发 OOM | Debug 期记录泄漏源头分配栈，**严禁在 Release 启用**避免额外开销 |

在已有历史债务的中大型团队里，直接一上来开启 `penaltyDeath()` 往往会引发全员抵触甚至“把探测器直接删掉”。可落地的工程节奏是**三阶段渐进收敛**：
1. **第一阶段（只记账、对齐关键路径）**：仅在内部 Debug 变体开 `penaltyLog()`，按违规类型、首个业务栈帧和入口频次聚合，优先修复冷启动、首屏与确认点击等用户必经路径；
2. **第二阶段（隔离老债、封死新增）**：把一时改不完的历史债务放进有负责人和退出期限的定向临时例外——**注意只能精准包住已知同步调用并在 `finally` 恢复原策略，绝不能对整个 `Activity` 生命周期放宽**，同时 Code Review 卡死禁止新增违规；
3. **第三阶段（测试门禁卡口）**：待主路径清零后，在自动化 UI 测试中用 `penaltyListener` 捕获即失败（先用故意引入的违规证明测试确实能触发拦截），确立零违规门禁。

### 1.3 独立线程心跳看门狗：在 150ms 捕获真实阻塞现场

`StrictMode` 抓得住系统明确的 I/O 违规，却抓不住纯 CPU 死循环、主线程抢锁、或某次布局嵌套测量过深造成的卡顿。此时需要一条完全脱离主线程 `Looper` 的**独立心跳看门狗（Watchdog）**：

```kotlin
// 独立后台线程每 50ms 投递一次轻量原子自增；若超过 150ms 未被主线程消费，立刻抓取主线程现场栈
mainHandler.post { tick.incrementAndGet() }
Thread.sleep(50)
if (tick.get() == lastTick && stallElapsedMs >= 150) {
    val stack = Looper.getMainLooper().thread.stackTrace.take(12)
    reportStall(stallElapsedMs, stack) // 同一次长阻塞须合并去重，防上报风暴
}
```

这条机制的价值在于**在卡顿发生当下抓取真凶**：哪怕某次主线程锁竞争只堵了 400ms、远未触及 5 秒 ANR，调用栈也会完整暴露出正在持锁或忙等的代码帧——在线下压测和灰度的低端机型上，消除这些“百毫秒级亚健康卡顿”就是提前消灭线上的 ANR。

### 1.4 读 `traces.txt` 三步法：先找阻塞链，再给线程状态命名

真遇到系统级 ANR 拿到数千行 `traces.txt` 时，按三步剥茧抽丝：
1. **对齐进程与标号**：依据包名、PID 与 `ANR reason` 找到对应进程段里的 `"main" ... tid=1`（区分 ART 的 `tid` 与用于关联 Perfetto CPU 调度的 Linux `sysTid`）；
2. **沿主线程顶部状态找解释点**：从等锁/等待原语往下读到第一个解释“业务为什么在等”的帧；
3. **按四类线程快照追对端**：

| 主线程快照 | 下一步找什么证据 | 常见误判陷阱 |
| --- | --- | --- |
| **`Blocked`（waiting to lock）** | 抄下锁对象与 `held by thread` 编号，找到持锁线程看是否在持锁做 I/O 或同步 Binder | 看到 `synchronized` 就盲目换锁，却没有缩短持锁临界区（持锁复制快照后先放锁再慢调用） |
| **`Waiting / TimedWaiting`** | 看谁负责唤醒（`park`/`await`/`Future.get`），任务排在哪个线程池，是否反过来又等主线程回调 | 遇到“无 monitor 的跨线程互等环”（主线程 `get()` 等子线程，子线程收尾前 `post` 回主线程同步等结果），必须手画“谁等谁”依赖图 |
| **`Native`（`transactNative` vs `nativePollOnce`）** | 经 `BinderProxy` 调服务代理须追对端 PID 与驱动耗时；若落在 **`nativePollOnce`** 通常表示主队列已空、系统采集偏晚 | 不能因为看到 `nativePollOnce` 就判定“不是卡顿”——此时须结合事先抓到的看门狗样本和调度轨迹还原事发窗口 |
| **`Runnable`** | 连续多份样本都停在排序、正则或布局循环，对照 CPU 时间追热点；若 `Runnable` 却分不到 CPU，核查后台线程抢核饥饿 | 单帧 `Runnable` 不能直接等同死循环，也不能忽略系统整体过载 |

---

## 2. 构建产物治理：变体物理隔离、R8 全模式瘦身与符号还原

把开发期探测器和开发者调试实验室接进工程后，发版流水线立刻面临两条刚性考题：**如何保证 100% 不把调试面板和故障注入代码漏进线上？以及如何在启用激进混淆瘦身后，既不炸掉反射/序列化又保证线上堆栈精确还原？**

### 2.1 构建速度与 Debug / Release 物理隔离选型

多模块工程加速的核心是开启 Gradle 并行（`org.gradle.parallel=true`）与构建缓存（`org.gradle.caching=true`），叠加 `:feature` 间禁横向互依赖的拓扑让局部修改只重编受影响模块。

而在**隔离调试代码**这件事上，工业界有两条路：
- **反模式：`if (BuildConfig.DEBUG)` 散落主业务源码**：看似会被编译器常量折叠移除，但调试页面依赖的测试库、日志界面、测试资源依然留在主模块的编译输入与依赖图里，只要一处手误漏掉条件判断（或配置字段误传）就会直接带到线上，Review 极其困难；
- **推荐方案：独立调试模块 + `debugImplementation` 物理隔离**：将调试开关、故障实验室、`StrictMode` 与看门狗全部收拢进独立模块 `:feature:devtools`，主模块只定义极简的无状态探针接口：

```kotlin
// app/build.gradle.kts：从依赖图源头截断，Release 构建压根不编译调试代码与资源
debugImplementation(project(":feature:devtools"))
// Release 侧自动绑定空实现（No-Op），代码审查与二进制扫描可做到严格 0 残留
```

### 2.2 R8 全模式做了什么，为什么“宽泛 `-keep`”是反模式

自 AGP 8 起，R8 默认运行在 **Full Mode（全模式）**，在将 `.class` 转为 `.dex` 的单趟流水线里同步完成四件大事：
1. **可达性树摇（Tree Shaking）**：从 `AndroidManifest.xml` 声明的四大组件、`Application` 及显式 `-keep` 入口出发遍历引用图，彻底删除整棵依赖树（含庞大三方库）中未使用的类、方法与字段；
2. **深度优化与类合并**：消除恒定分支、内联短方法、合并无用接口实现与多余协程状态机类，往往能把多 DEX 压回单 DEX；
3. **资源瘦身（`isShrinkResources = true`）**：剔除无引用的 XML、图片、字体，再配合 `resourceConfigurations` 仅保留业务支持语言（如 `zh`、`en`），阻断三方库夹带全球数十种语言塞满 `resources.arsc`；
4. **短名混淆与映射输出**：将类名、方法名压缩成短字母缩小 DEX 字符串池，同时产出与本次构建唯一匹配的 `mapping.txt`。

**为什么必须写最小化 `-keep`、而不能整包放过？** R8 Full Mode 比早期 ProGuard 更激进：它会主动剥离未显式保留的**无参构造器、泛型 `Signature` 属性以及只通过字符串反射访问的成员**。依赖运行期反射的传统库（如老式 Gson）一旦遇到 Full Mode 很容易出现“对象能建但字段全空”；而以 **KSP/编译器插件在编译期生成静态代码**的现代库（`kotlinx.serialization`、Room 已自带 `consumer-rules.pro` 随 AAR 自动合并）则天生免疫混淆裁剪。应用层真正需要手写的保留规则通常极少（仅保留个别反射/跨界入口及 `-keepattributes SourceFile,LineNumberTable`）。写下一句懒惰的 `-keep class com.xxx.** { *; }`，等于直接废掉 R8 的代码裁剪、内联与类合并能力。

### 2.3 同条件实测产物对照与 `Retrace` 交付闭环

以本仓库 11 模块 Android 工程在相同源码与构建口径下的实测拆包审计为例（AGP + R8 全模式、`isShrinkResources = true`、精简中英文语种资源）：

| 构建阶段（Release APK，同源码基线） | APK 总大小 | DEX（压缩 / 原始） | `resources.arsc` | 关键工程变化观察 |
| --- | --- | --- | --- | --- |
| 开启 R8 前基线（纯 Kotlin） | `12.02 MB` | 3 个 DEX（`10.47 MB` / `29.06 MB`） | `1,021.6 KB` | 大量依赖库未裁剪，夹带全量多语种资源 |
| **开启 R8 全模式 + 资源瘦身（纯 Kotlin）** | **`2.82 MB`（-76.5%）** | **1 个 DEX（`2.14 MB` / `4.24 MB`）** | **`200.8 KB`（-80.3%）** | 仅 38 行最小化混淆规则，多 DEX 压回单 DEX，调试模块 **0 残留** |

*(注：若在 R8 瘦身之后引入 Native C++ 模块，还需额外关注 **R8 只分析字节码、绝不会裁剪 `.so` 动态库** 这一架构盲区——本仓库实测引入双 ABI `.so` 后即便默认走 Kotlin 路径且桥接类已被 R8 删除，通用 APK 仍会增加 `535.5 KB` 回涨至 `3.35 MB`，该机制与 AAB 分包对策在跨语言 JNI 专题中有专门拆解。)*

混淆只是前半程，**没有归档映射并验证过还原的混淆配置绝不算交付完成**。CI 发版流水线必须将 `mapping.txt` 与对应 `versionCode` 及 APK 摘要绑定归档，并定期拿一条受控混淆堆栈用 SDK 自带 `Retrace` 演练还原，确保遇到 `s8.x3.a(SourceFile:0)` 时能毫秒级还原回精确原始类名、方法与源码行号：

```sh
java -cp "$R8_JAR" com.android.tools.r8.retrace.Retrace "$MAPPING_FILE" stacktrace.txt
```

---

## 3. 排障思维与关键证据链

### 3.1 ANR 现场取证与 Perfetto 补齐盲区

有 root/调试权限的测试设备可用 `adb pull /data/anr/` 取原始 trace；普通量产机受权限限制，应第一时间执行 `adb bugreport report.zip` 拼接系统事件与日志。对“单次栈已晚于阻塞或无明确持有者”的悬案，用 Perfetto 同时抓取 `sched`（调度状态）、`binder` 与应用埋点切片，先确认线程究竟是在 **Running（CPU 热点）**、**Runnable（被抢核饥饿）** 还是 **Sleeping/Uninterruptible（等锁或等 I/O）**，再下结论修复，最后在同样慢盘或锁压测条件下复测归零。

### 3.2 用 R8 三产物反查 Release 专属故障

Debug 一切正常、唯独 Release 混淆包崩掉时，不要盲猜加 `-keep`，直接对照同一次构建产出的三份审计报告（按需在诊断构建打开 `-printseeds`、`-printusage` 与 `-whyareyoukeeping`）：
- **`mapping.txt`**：回答类/成员/行号被改成了什么短名；
- **`seeds.txt`**：列出被保留规则直接命中的入口；
- **`usage.txt`**：列出被 R8 彻底删除的类与成员。

| Release 专属异常 | 第一疑点与真假根因区分 | 精准定位与验证动作 |
| --- | --- | --- |
| **`NoSuchMethodError`** | 区分“R8 删改方法”与“编译期与运行时选中不同版本库导致的二进制不兼容” | 查最终 DEX 签名与依赖解析树；仅当确认按字符串反射查找的方法被误删时补最小规则 |
| **对象创建成功，字段全为空 / 默认值** | 反射序列化失去字段原名、无参构造或泛型 `Signature` | 拿同份非默认值协议样本喂给 Debug 与 Release 对照断言所有字段与反序列化键；优先迁移编译期序列化（KSP）而非整包 `-keep` |
| **包体异常膨胀（或想查某大库为何留着）** | 某条宽泛 `-keep` 或三方 AAR `consumer-rules` 锁死了整条依赖链 | 对目标类运行 `-whyareyoukeeping`，配合 Android Studio Analyze APK 按同一构建变体对比 DEX/资源/Native 占比 |

---

## 4. 架构师压力复盘卡

**1. 线上收到用户反馈 App 卡死闪退，但拉到的 ANR `traces.txt` 里主线程栈却正停在 `nativePollOnce` 空闲等待上。为什么会出现这种“矛盾现场”？作为架构师你会怎么设计一整套卡顿预防与定位体系？**

<details>
<summary>展开口述要点</summary>

- **解释矛盾原因**：系统只有当主线程被堵满超时（如输入 5s）且恰好触发采集时才去抓 `traces.txt`；如果 4.8 秒的同步阻塞在系统采集前一瞬间刚好结束，主线程已回到空闲等消息状态，自然就只拍到 `nativePollOnce`。
- **左移治理闭环**：(1) 开发期用分阶段收敛的 `StrictMode` 卡死主线程磁盘/网络 I/O；(2) 内置独立线程心跳看门狗（50ms 探测、150ms 阈值），在阻塞发生**当下**抓取真实主线程调用栈并防风暴合并；(3) 疑难杂症用 Perfetto 对齐 `sched`/`binder` 区分是持锁阻塞、CPU 死算还是调度饥饿。

</details>

**2. 某个商业 SDK 接入文档要求你在 `app/proguard-rules.pro` 里加一条全局 `-keep class com.thirdparty.** { *; }`，你在评审时如何反制并给出可落地的替代流程？**

<details>
<summary>展开口述要点</summary>

- **点明危害**：整包通配符保活会彻底关闭 R8 Full Mode 对该库及其内部传递依赖的树摇、方法内联与类合并优化，把死代码、测试类甚至冗余语种资源全部拖进正式包。
- **反制与验证三步**：(1) 盘点该 SDK 真实靠反射、注解、回调或 JNI 暴露的最小入口集并核查其 AAR 是否自带 `consumer-rules`；(2) 用 `-printseeds`、`-printusage` 与 Analyze APK 实测“宽规则 vs 精确最小规则”的 DEX 体积差；(3) 在真正开启 R8 Full Mode 的 minified Release 包上走通完整调用与回调路径验证。

</details>

**3. 线上某 Release 版本突发崩溃，上报堆栈显示 `a.b.c(Unknown Source)` 或行号全为 `0`，最可能是哪两个构建环节出了疏漏？如何通过 CI 自动化门禁根治“发版后才发现没法还原”的事故？**

<details>
<summary>展开口述要点</summary>

- **定位两大疏漏**：(1) 构建混淆规则忘了保留 `-keepattributes SourceFile,LineNumberTable`（或源码行号在激进优化中丢失）；(2) 符号平台没有绑定到**同一次构建、同一 `versionCode` 与 APK 摘要**对应的 `mapping.txt`（甚至用重跑构建出的另一份映射去强行套用）。
- **CI 自动化门禁**：每次发布构建强制归档带构建指纹的 `mapping.txt`；门禁阶段不只是检查 `mapping.txt` 非空，而是**现场构造一条已知入口的混淆模拟栈，用 `Retrace` 跑通一次自动还原并断言恢复出精确类名与源码行号**，失败则直接阻断发版。

</details>

---

### 本仓库工程参考锚点

- **Debug 专属 `StrictMode` 与 50ms/150ms 主线程心跳看门狗**：[MainThreadMonitor.kt](../../kotlin-app/feature/devtools/src/main/java/dev/nativeclients/harbor/feature/devtools/MainThreadMonitor.kt)
- **Gradle 多模块构建、R8 全模式、资源瘦身与 `debugImplementation` 隔离**：[app/build.gradle.kts](../../kotlin-app/app/build.gradle.kts) · [proguard-rules.pro](../../kotlin-app/app/proguard-rules.pro)

### 前置与延伸阅读

- 前置基础：[00-1 Android 系统底座、运行机制与构建交付链](00-1-android-fundamentals.md) · [00-2 Kotlin 语言体系、协程并发与响应式 Flow](00-2-kotlin-language-and-coroutines.md) · [00-3 Android 应用层开发骨架：组件、UI 体系、Jetpack 与现代架构](00-3-android-app-skeleton-and-architecture.md)
- 关联专题：[07 跨语言 JNI 与端侧高性能计算权衡](07-cross-language-jni-and-native-compute.md)

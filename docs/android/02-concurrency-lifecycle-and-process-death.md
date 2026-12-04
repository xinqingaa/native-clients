# 02｜并发调度、冷启动、组件生命周期与进程重建

在 Android 客户端开发中，绝大多数诡异的线上事故——偶发空指针闪退、切换账号串出前任数据、退到后台拍张照片再切回表单全空、冷启动首屏白屏 5 秒——追根溯源，往往不是某条业务规则算错了，而是**没有把“任务活多久”和“状态归谁管”严谨对齐到 Android 的四层生命周期与多线程并发边界上**。

本文的**全局核心矛盾**在于：**极速冷启动、无感状态存续的体验诉求，与多线程共享内存串写、Fragment 视图离屏销毁及 Android 后台低内存杀进程（Process Death）破坏内存态之间的冲突**。治理并发与寿命边界时，重点盯紧三个定量维度：

1. **TTID / TTFD / Fresh Ready 启动里程碑分布**（严格区分首次无缓存与常规热缓存样本）；
2. **切号与退页场景下的异步写回串污率**（`sessionId` 屏障拦截验证，目标为 `0`）；
3. **`adb shell am kill` 制造真实进程死亡后，栈顶深层页面直接恢复成功率**。

![Android 应用寿命层次与结构化并发作用域总览](assets/02-overview-lifecycle-scope.svg)

---

## 1. 四层显式作用域与并发防串写隔离

### 1.1 多线程共享内存下的两类高频事故

Android 主线程运行单线程 `Looper` 处理生命周期回调与界面绘制，而网络 I/O、数据库与密集计算跑在真正的多核共享内存线程池（`Dispatchers.IO` / `Dispatchers.Default`）上。一旦没有清晰的作用域边界，立刻会爆发两类事故：
- **寿命错配泄漏**：视图已经销毁或页面已关闭，后台协程仍在继续运行并在回调时操作死视图或写入过期状态；
- **跨账号污染**：用户从账号 A 切到账号 B 时，导航栈里的页面容器往往还活着，账号 A 尚未返回的慢请求随后抵达并落盘，把账号 A 的私有资产写进账号 B 的界面或本地表。

### 1.2 作用域组织与依赖装配选型

在架构设计上，把全部异步任务粗暴塞进全局单例（或 `GlobalScope`）会导致失控泄漏；反过来把所有任务全挂在 `viewModelScope` 下，既管不住跨多页面的共享会话（如私有长连接与 401 刷新），在切账号时也无法保证旧账号下存活的页面协程全部停止。

工业界稳健方案是**按“应该随谁一起死亡”划定四层显式作用域**（在依赖装配上，中大型重掌控工程可采用透明的**显式手写作用域容器 `AppContainer + SessionContainer`**，超大型多团队则可用 **Hilt** 编译期生成，两者的作用域生命周期铁律完全一致）：

| 作用域层级 | 存活区间 | 应该承载什么 | 严禁放什么 |
| --- | --- | --- | --- |
| **`AppScope`** | 进程创建 → 进程被杀 | 网络基座、数据库实例、冷启动编排、全局公共流 | 依赖当前登录用户的私有请求或单页回调 |
| **`SessionScope`** | 登录成功 → 登出/切号立即 `cancel()` | 私有接口、令牌单飞刷新、私有 WS 通道、未决事务查单恢复 | 跨越账号边界的全局共享配置 |
| **`ViewModelScope`** | 页面入栈 → 真正出栈（跨屏幕旋转存活） | 页面 UDF 状态机、分页加载、表单与提交协调 | 持有 `Activity` / `View` / `Context` 引用 |
| **`ViewLifecycleScope`** | `onCreateView` → `onDestroyView` | 收集 `StateFlow` 驱动 UI、绑定视图级资源 | 耗时写操作或关键提交（视图进返回栈就会被取消） |

### 1.3 切号双保险与提交临界区屏障

面对账号切换，**单靠 `SessionScope.cancel()` 是不够的**——因为协程取消是协作式的，一条正在临界区跑完网络解析准备切 IO 线程落盘的慢请求，可能恰好赶在取消检测前完成读取。因此会话边界必须设立**双保险**：
1. 切号瞬间在串行互斥锁内**先原子递增 `sessionGeneration`、再 `cancel()` 旧 `SessionScope`** 并清空内存快照；
2. 所有私有数据写入内存或本地表前，**必须在最终发布/落盘的同一个串行边界里校验代次**——绝不能在网络返回时先校验一次、切到 IO 线程挂起后再落盘，中间的挂起缝隙照样允许切号穿透！

```kotlin
// 校验代次与写入动作必须落在同一串行/事务临界区，不能在校验后再次挂起让出执行权
suspend fun <T> commitIfCurrent(requestGen: Long, writeBlock: suspend () -> T): T? =
    commitMutex.withLock {
        if (requestGen != currentSessionGeneration) return@withLock null
        writeBlock()
    }
```

此外必须厘清**“停止订阅”与“终止业务”的分离**：如果是 K 线走势计算或行情观察流，页面退后台时无订阅者就可以靠 `WhileSubscribed(5000)` 暂停省电；但如果是**一笔已经向服务端受理的交易或提交意图**，绝不能随着用户离开页面取消——它应当由前段先落盘、交由 `SessionScope` 协调查单，页面再回来时只需重新订阅暴露出来的进度流即可。

### 1.4 Fragment 视图收集的标准闭环

遵循 Fragment 的双生命周期铁律，在视图层消费状态必须组合使用 `viewLifecycleOwner.lifecycleScope` 与 `repeatOnLifecycle(Lifecycle.State.STARTED)`：
- **为什么缺一不可？** `viewLifecycleOwner` 管的是进出返回栈引发的 `onDestroyView()` 彻底退订销毁，防止回来后叠加重复订阅；`repeatOnLifecycle(STARTED)` 管的是同一视图在 App 按 Home 退后台（`onStop`）时暂停收集、切回前台（`onStart`）时自动重启收集并秒拿 `StateFlow` 最新值。而上游生产者什么时候释放长连接，则由其所在 `SessionScope`/`AppScope` 及 `WhileSubscribed` 策略独立控制。

---

## 2. 冷启动关键路径隔离：从 `Application` 到 TTFD

用作用域管好运行时寿命后，下一个工程硬仗发生在进程刚诞生的前几百毫秒。按系统冷启动链路，`Zygote` fork 出进程后，清单 `ContentProvider.onCreate()` → `Application.onCreate()` → 首屏 `Activity.onCreate()` → 首帧绘制**全在主线程串行执行**。

![冷启动关键路径阻塞 vs 并行启动 DAG 隔离对比](assets/02-cold-start-dag.svg)

### 2.1 读懂冷启动三大观测指标

- **TTID（Time to Initial Display）**：从点击图标拉起进程到第一帧（骨架或缓存首屏）绘制上屏的耗时，系统自动采集。
- **TTFD（Time to Full Display）**：首屏核心业务内容就绪、用户真正能交互的时刻，需业务主动调用 `Activity.reportFullyDrawn()` 打点通知系统（系统也会据此优化 ART 的启动热路径 Profile）。
- **Fresh Ready**：在本地缓存先亮屏的基础上，网络最新快照或长连接首包到达替换完新鲜态的时刻。

### 2.2 消失在 `Application` 计时器之外的隐蔽启动成本

冷启动治理中最有迷惑性的现象是：“自己代码里的 `Application.onCreate` 耗时只有 15ms，但用户眼前的白屏依然接近 2 秒。”常见隐蔽元凶有三个：
1. **Merged Manifest 里的三方 `ContentProvider` 抢跑**：系统绑定进程后，会先在 `Application.onCreate` **之前**同步初始化所有声明自启的 `ContentProvider`（注意核查各 Provider 的 `process` 属性，避免错算跨进程工作）。许多三方 SDK 借此在主线程偷偷读配置、建数据库、注册监听。即便引入 AndroidX App Startup 把多个 Provider 合并成一个 `InitializationProvider`，**把 5 个同步读盘动作合并进同一个初始化入口并不会让磁盘变快**；真正有效的是从自动发现清单移除非首屏节点，改为首次用到该功能时按需显式初始化（并核查传递依赖防止被其他自动节点连带提前触发）。
2. **首次类加载与静态初始化链**：看起来只“new 了一个轻量对象”，但首次触达某个类会触发类加载、校验与静态块执行，顺藤摸瓜拉出一整串反射适配器或序列化引擎。
3. **`by lazy` 只是平移卡顿**：把建库或读全量配置包进 `by lazy` 确实让 `Application.onCreate` 变快了，但如果首屏绘制第一帧刚好第一次读它，卡顿只是从启动前平移到了首屏卡死。同样，Room 的 `builder` 很轻，但第一次真正查询打开数据库文件与迁移校验很重，主线程切忌用阻塞桥等后台首次开库。

### 2.3 首屏最小关键路径 DAG 剪枝

优化冷启动不是简单把所有初始化都丢进并发池一顿乱跑，而是从**“用户第一眼需要看到什么、立刻能点什么”反向画出一张最短有向无环图（DAG）**：
- **首帧前（主线程极简化）**：只装配轻量惰性根容器、读取同步主题配置与挂载诊断探针，先画出有返回/骨架的页面外壳；
- **首屏汇合（严格剪枝）**：并行的异步任务只包含首屏必须的最小数据集（先读本地 Room 缓存瞬间亮屏，同时并行拉取首屏核心接口与恢复会话）；**二级 Tab 的慢接口、历史订单、非核心弹窗哪怕延迟 5 秒或返回 500，也绝不允许进入首屏等待屏障**；
- **首帧后按需预热（错峰限并发）**：切忌在首帧刚刚上屏那一毫秒同时并发拉起几十个次级模块的预热任务——那会瞬间打满 CPU 核与磁盘 I/O，导致用户冷启动后第一次滚动列表比启动本身还卡！合理做法是限制预热并发度并在用户开始滑动交互时让出资源。

---

## 3. 配置变更与进程被杀（Process Death）四层恢复架构

### 3.1 旋转 vs 杀进程的底层分水岭

在客户端测试中最容易被忽略的真机事故是 **Process Death（后台进程被系统低内存回收）**：用户在表单填到一半、或停在下单二次确认弹窗时切出去接电话或拍照，系统 LMKD 为腾内存**静默杀掉了你的 App 进程**，但依然在 `system_server` 里保留着刚才那个任务栈与栈顶深层页面记录。

![配置变更与进程被杀（Process Death）的四层状态恢复策略](assets/02-process-death-recovery.svg)

看清下面两条完全不同的恢复路径，就不会再混用状态容器：
- **屏幕旋转 / 深浅色切换（同进程配置变更）**：`Activity` 销毁重建，但**进程本身没死**。AndroidX `ComponentActivity` 借 `Activity.NonConfigurationInstances` 把堆里的 `ViewModelStore` 原封不动交给新 `Activity`，新页面按原 key 拿到**同一个 `ViewModel` 堆实例**（无需序列化、零重建开销，但也正因 `ViewModel` 比旧视图长寿，绝不能持有旧 `View`/`Binding`）。
- **后台杀进程（Process Death，跨进程重建）**：整个应用进程堆内存归零，`Application`、所有容器单例和 `ViewModel` 实例瞬间蒸发（甚至不走 `onCleared` 或 `onDestroy`）。几分钟后用户从最近任务切回，AMS 重新 `Zygote fork` 一个**全新进程直接拉起栈顶那个深层页面（不会重走启动页！）**，再把退后台时通过 `onSaveInstanceState` / `SavedStateHandle` 跨 Binder 暂存在 `system_server` 的那份轻量 `Bundle` 灌回来。

### 3.2 四层状态存续决策矩阵

| 状态层级 | 存活跨度 | 存储容量与约束 | 适合承载什么 |
| --- | --- | --- | --- |
| **View 临时字段** | 单次视图树存活期间 | 无序列化成本，随旋转或退栈销毁 | 手势滑动偏移、动画进度等随时可抛弃的瞬态 |
| **`ViewModel` 内存态** | 跨越屏幕旋转等配置变更 | 同进程堆内存，**进程被杀归零** | 已解析列表、聚合 `StateFlow`、页面协调协程 |
| **`SavedStateHandle` (`Bundle`)** | 跨越配置变更与**后台杀进程** | **受进程共享 Binder 1MB 上限约束**，需序列化 | 当前 Tab、筛选条件、草稿输入、关键实体 ID 与截止时间戳 |
| **本地磁盘（Room/DataStore）** | 跨越划掉任务、重启与所有杀进程 | 持久化介质，需处理迁移与账号隔离 | 登录凭据、本地权威缓存、**绝不可丢的未决写意图** |

### 3.3 栈顶直达恢复与“过期态”安全退避闭环

当新进程直接在栈顶拉起深层详情或编辑页时，首页根本没建过、全局登录会话也还在从加密存储异步恢复，此时页面恢复必须走通一套**不依赖首页预热的自愈闭环**：

1. **三态会话门卫防闪跳**：在会话尚未恢复就绪时，绝不能用布尔值 `isLoggedIn = false` 同时代表“正在读取磁盘”和“确认为游客”——否则深层页第一次收集就直接被踢去登录页！协调器必须显式区分 `Restoring`（页面先出标题与可返回的等待态）、`Authenticated`、`Guest` 与 `RecoveryError`；
2. **仅凭路由键按账号懒补实体**：登录态就绪后按 `userId + entityId` 先查本地缓存亮出允许字段、缺失则单拉当前实体详情，不为一条详情强行预热整张首页，也不在查询途中使用无代次屏障的旧账号回调覆盖 UI；
3. **带时间语义的过期安全退避**：保存倒计时绝不能只存“还剩 8 秒”，而要存**服务端有效截止时间戳**（同次开机间隔可用单调时钟校正）。假如一个 15 秒倒计时确认弹窗在后台被杀 2 分钟后重建，客户端核对截止时间立刻判定已过期——**绝不盲目自动提交，而是安全退回编辑态并完整保留用户填好的草稿输入**，引导重新核对；若本地磁盘已查出存在尚未闭环的 `pending` 提交意图，**即使 `Bundle` 里还记着“弹窗可见”也必须优先转入查单对账流程**，彻底杜绝二次发单。

---

## 4. 排障思维与关键证据链

### 4.1 区分启动慢在“首帧前”还是“可交互前”

排查冷启动性能时，固定设备、构建变体与账号条件，**把首次建库安装与带缓存冷启动分开统计**，用 `adb shell am force-stop <pkg>` 清场后执行 `adb shell am start -W -n <pkg>/<activity>` 读取系统 `TotalTime` / `WaitTime`，再结合 `reportFullyDrawn` 判断到底是首帧前慢还是首帧后拉数据慢。

进一步用 Android Studio System Trace / Perfetto 录制启动窗口：展开主线程切片定位 `bindApplication`（揪出抢跑 `ContentProvider`）、`Activity` 创建与首帧绘制；出现宽切片时立刻对照线程状态——**持续 Running** 说明主线程自己在死算，改用 CPU Callstack Sampling 火焰图看热点函数；**Runnable 却拿不到 CPU** 说明首帧预热并发太猛抢占调度；**Sleeping / Monitor Contention** 则顺着锁或 I/O 追持有者线程。

### 4.2 用 `am kill` 制造真实进程死亡并验真

开发者选项的“不保留活动”只销毁 Activity 却不清空内存堆里的单例和 `ViewModel`，无法测出真正的 Process Death！标准真机验真口径：
1. 断开调试器、确认无前台服务拉高进程优先级，进入深层编辑/确认页填好输入并记下 `adb shell pidof <pkg>`；
2. 按 Home 退到后台让 `onSaveInstanceState` 完成，执行 `adb shell am kill <pkg>`，再次核对 `pidof` 确认旧进程已彻底消失（切忌用 `force-stop` 或划掉最近任务卡片）；
3. **从最近任务点回原卡片**，核对进程产生了全新 PID、直接落回原栈顶深层页、草稿完整保留，并分别验证“倒计时已过期安全退回编辑态”与“已提交未回执先按原幂等键查单”。

### 4.3 沿着 LeakCanary 引用链找首个应断开的所有者

做内存泄漏排查时，不要一看到单个转场残留就盲改，多进出返回栈几次（特意制造 Fragment 活着但旧 `onDestroyView` 已过）抓取保留堆分析。沿着 GC Root 到已销毁旧视图的强引用链向下读，找到**第一处寿命跨越边界的持有点**：是单例挂了长监听、Fragment 成员变量没置空 `ViewBinding`，还是用了 `lifecycleScope` 导致收集协程死拽着旧视图引用？修复后用完全相同的进出次数复测，确认旧视图实例与订阅数归零。

---

## 5. 架构师压力复盘卡

**1. 某个 Fragment 页面每次从下一页返回都会多收一份数据流，而且按 Home 退到后台之后抓包发现后台刷新依然在空跑。这两个现象各自对应哪一层问题，该如何拆开治理？**

<details>
<summary>展开口述要点</summary>

- **“返回多收一份流”**：收集端绑定错了宿主——用了跟随 Fragment 实例寿命的 `lifecycleScope` 而非 `viewLifecycleOwner.lifecycleScope`。进栈只销毁旧 View、实例依然存活，返回重建视图时又启动了全新收集协程导致叠加泄漏；改用 `viewLifecycleOwner` 即可在 `onDestroyView()` 彻底销毁收集者。
- **“退后台还在跑上游”**：需检查两处——收集侧是否套用了 `repeatOnLifecycle(STARTED)` 在 `onStop` 暂停订阅；以及生产者侧（如共享 `StateFlow`）是否错用了 `Eagerly/Lazily` 而非 `WhileSubscribed(5000)`，导致最后一个页面暂停收集后上游长连接仍存活空跑。

</details>

**2. 当用户正在深层页面触发了一笔私有数据请求并随后立刻切换账号，为什么单纯在切换瞬间调用 `SessionScope.cancel()` 依然可能发生旧账号数据写进新账号数据库？该如何补全防线？**

<details>
<summary>展开口述要点</summary>

- **解释穿透窗口**：Kotlin 协程取消是协作式的，当切换账号信号发出时，旧请求可能恰好刚从网络层读完字节并正跨向写盘分支，在下一个挂起点检查前顺手完成了写入；或者只做了“读前校验代次”，切 IO 线程挂起一瞬被新账号抢先切换，老任务紧接着又落盘了。
- **双保险闭环**：切号临界区内**先原子递增作废 `sessionGeneration`、再 `cancel()` 旧作用域并重建新会话**；所有私有写回（内存态与 Room 落盘）必须在同一把串行锁或事务边界内先核对 `requestGeneration == currentGeneration` 再写入，校验后绝不再做任何挂起让出执行权，且持久化表强制带 `userId` 分区。

</details>

**3. 某深层编辑页带有一个 15 秒确认倒计时弹窗。如何通过实测证明“用户在弹窗停留期间进程被后台杀掉、两分钟后从最近任务切回”不会发生两类事故：一是崩溃或闪回首页，二是按过时价格自动重发？**

<details>
<summary>展开口述要点</summary>

- **真实杀进程验真**：断开调试器退后台后用 `adb shell am kill` 确认旧 PID 消失，直接从最近任务拉起（新 PID 直接落回栈顶深层页、绝不依赖首页初始化）。
- **无首页与时间过期防护**：延迟会话恢复时先呈现带返回出口的 `Restoring` 态（绝不用 `isLoggedIn=false` 误踢登录），会话就绪后只凭路由键懒补当前实体；弹窗在 `SavedStateHandle` 保存草稿与**服务端截止时间戳**而非剩余秒数，重建后校验已超期则自动退回编辑态保留草稿不重发；若磁盘已记录未决 `pending` 意图则优先跳转查单对账。

</details>

---

### 本仓库工程参考锚点

- **惰性根容器与冷启动 DAG 编排**：[AppContainer.kt](../../kotlin-app/app/src/main/java/dev/nativeclients/harbor/AppContainer.kt) · [StartupGraph.kt](../../kotlin-app/app/src/main/java/dev/nativeclients/harbor/StartupGraph.kt) · [StartupTracker.kt](../../kotlin-app/app/src/main/java/dev/nativeclients/harbor/StartupTracker.kt)
- **会话作用域与切号写回屏障**：[SessionContainer.kt](../../kotlin-app/core/network/src/main/java/dev/nativeclients/harbor/core/network/SessionContainer.kt) · [SessionManager.kt](../../kotlin-app/core/network/src/main/java/dev/nativeclients/harbor/core/network/SessionManager.kt)
- **`SavedStateHandle` 跨进程重建恢复**：[TradeDeskViewModel.kt](../../kotlin-app/feature/trade/src/main/java/dev/nativeclients/harbor/feature/trade/TradeDeskViewModel.kt) · [CommunityViewModel.kt](../../kotlin-app/feature/community/src/main/java/dev/nativeclients/harbor/feature/community/CommunityViewModel.kt)
- **对应自动化单测**：`PublicMarketStoreTest`、`SessionIsolationTest`、`TradeDraftSavedStateTest`

### 前置与延伸阅读

- 前置基础：[00-1 Android 系统底座、运行机制与构建交付链](00-1-android-fundamentals.md) · [00-2 Kotlin 语言体系、协程并发与响应式 Flow](00-2-kotlin-language-and-coroutines.md) · [00-3 Android 应用层开发骨架：组件、UI 体系、Jetpack 与现代架构](00-3-android-app-skeleton-and-architecture.md)
- 关联专题：[01 实时网络、长连接保活与弱网恢复](01-realtime-network-and-ws.md) · [05 本地持久化、Schema 迁移与金融级幂等恢复](05-storage-migration-and-consistency.md)

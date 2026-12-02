# 02｜并发调度、冷启动、组件生命周期与进程重建

在 Android 客户端开发中，绝大多数诡异的线上 Bug——偶发空指针崩溃、切换账号串数据、退后台再回来表单全丢、冷启动卡白屏 5 秒——追根溯源，往往不是某段业务逻辑写错了，而是**没有把“任务活多久”和“状态归谁管”对齐到 Android 的四层生命周期上**。

本文围绕 **四层作用域与并发隔离、冷启动关键路径调度、组件生命周期与进程被杀（Process Death）恢复** 三个通用核心场景，梳理 Android 架构设计中最关键的寿命边界。

![Android 应用寿命层次与结构化并发作用域总览](assets/02-overview-lifecycle-scope.svg)

---

## 1. 四层作用域与结构化并发隔离

### 1.1 主线程模型与多线程现实

Android 应用进程启动时，主线程由 `Looper` + `MessageQueue` + `Handler` 构成单线程消息循环，所有组件生命周期回调、输入事件分发与视图绘制都在这条线程上串行执行。而网络 I/O、数据库读写、图片解码与指标计算则分散在多个后台线程池上。

与单线程事件循环模型不同，Android 后台协程运行在**真正的多核共享内存线程**上（`Dispatchers.IO` / `Dispatchers.Default`）。一旦缺乏清晰的作用域归属，就会立刻暴露两类典型事故：
- **生命周期泄漏**：页面已经关闭，发起请求的协程还在后台跑，返回后直接操作已销毁的视图或把旧数据塞进全局缓存；
- **跨账号污染**：用户从账号 A 切到账号 B 时，导航栈里的页面和 `ViewModel` 往往还活着，账号 A 尚未返回的慢请求随后到达并落盘，把账号 A 的私有数据写进了账号 B 的界面或本地表。

### 1.2 用四层显式作用域管住一切任务

把所有异步任务按“**应该随谁一起结束**”划归到四个严格嵌套的作用域，几乎可以根除 90% 的异步竞态与泄漏：

| 作用域层级 | 存活区间 | 应该承载什么 | 严禁放什么 |
| --- | --- | --- | --- |
| **`AppScope`** | 进程创建 → 进程终止 | 网络客户端、数据库单例、冷启动编排、全局公共流 | 依赖具体登录用户的私有请求或页面回调 |
| **`SessionScope`** | 登录成功 → 登出 / 切号立即 `cancel()` | 当前用户的私有接口、令牌单飞刷新、私有长连接、未决事务恢复 | 跨越账号边界的全局公共资源 |
| **`ViewModelScope`** | 页面入栈 → 真正出栈（跨屏幕旋转存活） | 页面 UDF 状态机、分页加载、筛选与表单提交协调 | 持有 `Activity` / `View` / `Context` 引用 |
| **`ViewLifecycleScope`** | `onCreateView` → `onDestroyView` | 收集 `StateFlow` 驱动 UI、动画与视图级资源绑定 | 耗时业务写操作（视图一销毁就会被意外中断） |

在账号切换场景下，单靠 `cancel()` 旧 `SessionScope` 还不够——因为取消是协作式的，处于临界区的慢请求可能恰好在取消信号到达前完成了网络读取。因此，成熟的会话容器需要**双保险**：
1. 切号瞬间在互斥锁内**先原子递增 `sessionId`、再 `cancel()` 旧 `SessionScope`** 并清空内存态；
2. 所有私有数据写回内存或磁盘前，统一经过 `commit(requestSessionId)` 屏障校验 `requestSessionId == currentSessionId`，不匹配则静默丢弃。

### 1.3 视图收集的隐蔽陷阱：`launch` vs `repeatOnLifecycle`

在 Fragment 中，绝对不要用 `lifecycleScope`（绑定的是 Fragment 实例寿命，而非视图寿命）去收集流，否则 Fragment 进返回栈后视图已销毁、订阅却仍在后台跑，回栈重建视图时还会叠加出重复订阅。

正确模式始终是在 `viewLifecycleOwner.lifecycleScope` 中配合 **`repeatOnLifecycle(Lifecycle.State.STARTED)`**：页面不可见（`onStop`）时自动取消上游收集、释放长连接或媒体订阅；回到前台（`onStart`）时自动无缝重连恢复。

---

## 2. 冷启动关键路径隔离：从 `Application` 到 TTFD

冷启动是用户打开应用的第一印象，也是最容易被“顺手塞进 `Application.onCreate` 的初始化代码”拖垮的环节。

### 2.1 读懂三个真实指标

- **`Application.onCreate` → 首帧呈现（TTID, Time to Initial Display）**：系统拉起进程、创建 Application 与首屏 Activity，直到第一帧绘制上屏。**任何放在 `Application.onCreate` 里的同步建库、读磁盘、反射初始化第三方 SDK 都会直接拉长白屏时间。**
- **首屏内容就绪（TTFD, Time to Full Display）**：首屏核心业务数据加载完毕、用户真正可以交互，客户端主动调用 `Activity.reportFullyDrawn()` 通知系统打点（系统也会借此生成更准确的 ART 启动配置文件）。
- **实时新鲜态（Fresh Ready）**：在本地缓存先亮屏的基础上，网络最新快照与长连接同步到达的时刻。

![冷启动关键路径阻塞 vs 并行启动 DAG 隔离对比](assets/02-cold-start-dag.svg)

### 2.2 启动编排的三条铁律

1. **同步路径极简化**：`Application.onCreate` 只装配轻量惰性依赖容器（`by lazy`）与必要的主题/探针，把磁盘 I/O（读本地缓存、解密凭据）和网络请求全部移出主线程。
2. **首屏关键路径严格剪枝**：首屏只等待展示首屏所必需的最小数据集（优先用本地缓存瞬间亮屏，再并行拉取最新核心接口）；二级 Tab 或非核心模块的慢接口（哪怕延迟 5 秒或返回 500）**绝不允许进入首屏汇合屏障**，应延迟到用户切换 Tab 或首屏就绪后再低优先级拉取。
3. **建立可观测的启动打点**：在开发与基准构建中记录各关键节点的精确时间戳与耗时任务名，并把慢接口注入作为常态化回归手段，避免某个新需求不知不觉把冷启动拖慢几百毫秒。

---

## 3. 组件生命周期与进程被杀（Process Death）恢复

### 3.1 为什么说 Process Death 是 Android 最容易漏测的雷区？

很多客户端开发者对“屏幕旋转不丢状态”很熟悉（知道放进 `ViewModel` 就行），却常常忽略 Android 独有的高频真实场景——**后台进程被系统低内存回收（Low Memory Killer / Process Death）**。

当用户在表单填到一半、或者停在支付/下单二次确认弹窗时，切出去回了一条微信、拍了一张照片，系统为了给相机腾内存，**悄无声息地杀掉了你的应用进程**，但依然在系统任务管理器里保留了你的 Activity 返回栈记录。几分钟后用户切回来：
- Android 会创建一个**全新的进程、全新的 `Application`、全新的空单例容器和全新的 `ViewModel`**；
- 同时，系统只把之前通过 `onSaveInstanceState` 写进跨进程 `Bundle` 的那一点点数据原样还给重建后的 Activity / Fragment / `SavedStateHandle`；
- 如果你的页面直接假设“全局单例一定已经初始化好”或“上一个页面传进来的内存对象还在”，App 切回来瞬间就会崩溃或丢光用户输入！

![配置变更与进程被杀（Process Death）的四层状态恢复策略](assets/02-process-death-recovery.svg)

### 3.2 四层状态的合理分工

把数据放进错误的层级，轻则丢状态，重则直接触发 `TransactionTooLargeException` 崩溃：

1. **视图与普通字段**：只放动画状态、手势临时坐标等随时可丢弃的信息。
2. **`ViewModel` 内存态**：承载完整的列表模型、已解析对象与协程流，用来平滑度过屏幕旋转与深浅色切换；但必须默认它**随时可能在后台被清零**。
3. **`SavedStateHandle`（底层是 `Bundle`）**：唯一能穿透 Process Death 的轻量页面状态载体，适合保存**当前 Tab、筛选条件、滚动锚点、表单草稿、确认弹窗的业务 ID 与过期时间戳**。切记 Android 的 Binder 事务缓冲区上限约为 1MB（整个进程所有组件共享），**严禁把大列表或完整实体塞进 `Bundle`**，通常应控制在几十 KB 以内。
4. **本地磁盘持久化（Room / DataStore / 加密存储）**：凡是“丢了就会造成资损、重复提交或用户被迫重登”的关键数据——如登录凭证、未决事务意图、本地离线草稿——必须在动作发起前落盘，并在新进程重建时优先从磁盘恢复、再向服务端对账。

### 3.3 进程重建后的“过期态”处理

能把草稿从 `SavedStateHandle` 恢复回来还只是及格线；真正优雅的恢复必须处理**时间推进后的业务有效性**：
- 例如一个带 15 秒倒计时的确认弹窗，在后台被杀 2 分钟后重建：客户端根据保存的服务端过期时间戳立刻判定“已过期”，**绝不盲目自动重发请求**，而是安全退回编辑态并保留用户填写的价格/数量草稿，提示重新核对；
- 若用户点完“确认提交”后才在等待回执时被杀，重启后则从磁盘读取未决意图，先按幂等 ID 查单对账，避免重复提交。

---

## 4. 架构师自检追问

1. 为什么在 Fragment 中收集 `StateFlow` 必须使用 `viewLifecycleOwner.lifecycleScope` + `repeatOnLifecycle(STARTED)`，而不是直接用 `lifecycleScope.launch`？两者在页面进返栈和退后台时的行为有何区别？
2. 切换账号时，既然已经对旧 `SessionScope` 调用了 `cancel()`，为什么仓储写回层仍然需要校验 `sessionId` 屏障？
3. 在 Android 真机上模拟 `adb shell am kill` 杀进程重建后，如果一个子页面直接依赖全局单例里的某个内存列表才能渲染，会发生什么？如何优雅解耦？
4. 为什么不能图省事把整个页面 `UiState`（包含几十条列表项）序列化后直接放进 `SavedStateHandle` 来对抗 Process Death？

---

### 本仓库工程参考锚点

- 惰性根容器与冷启动 DAG：[AppContainer.kt](../../kotlin-app/app/src/main/java/dev/nativeclients/harbor/AppContainer.kt) · [StartupGraph.kt](../../kotlin-app/app/src/main/java/dev/nativeclients/harbor/StartupGraph.kt) · [StartupTracker.kt](../../kotlin-app/app/src/main/java/dev/nativeclients/harbor/StartupTracker.kt)
- 会话作用域与切号写回屏障：[SessionContainer.kt](../../kotlin-app/core/network/src/main/java/dev/nativeclients/harbor/core/network/SessionContainer.kt) · [SessionManager.kt](../../kotlin-app/core/network/src/main/java/dev/nativeclients/harbor/core/network/SessionManager.kt)
- `SavedStateHandle` 跨进程恢复：[TradeDeskViewModel.kt](../../kotlin-app/feature/trade/src/main/java/dev/nativeclients/harbor/feature/trade/TradeDeskViewModel.kt) · [CommunityViewModel.kt](../../kotlin-app/feature/community/src/main/java/dev/nativeclients/harbor/feature/community/CommunityViewModel.kt)
- 对应自动化单测：`PublicMarketStoreTest`、`SessionIsolationTest`、`TradeDraftSavedStateTest`

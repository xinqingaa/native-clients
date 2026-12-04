# 00-2｜Kotlin 语言体系、协程并发与响应式 Flow

摸清了 Android 系统底层运行机制与构建交付链后，接下来要吃透的是 Android 现代开发的唯一主力语言——**Kotlin**。

对于已经熟练掌握 JavaScript、TypeScript 或 Dart 的工程师而言，Kotlin 的表层语法半天就能上手；真正拉开“会写语法”和“高级 Android 架构师”差距的，是对**语言底层编译形态**和**协程 / Flow 并发模型**的透彻理解：为什么 KSP 正在全面取代运行期反射？为什么 `inline` 和 `reified` 能打破 JVM 泛型擦除？`suspend` 到底如何做到“挂起却不阻塞线程”？为什么 `catch (e: Exception)` 吞掉 `CancellationException` 会酿成严重并发事故？Android 的多线程共享内存现实又给协程提出了哪些强约束？

本篇沿着**「编译与互操作边界 → 类型系统与不可变建模 → 函数式与零开销抽象 → 协程完整并发体系 → 响应式 Flow 与多线程衔接」**五层递进讲透。

---

## 1. 语言定位、编译链路与 JVM/ART 互操作边界

Kotlin 是一门面向多平台的静态类型现代语言，在 Android 上它先由 `kotlinc` 编译为标准 **JVM 字节码（`.class`）**，再经 D8/R8 转为 ART 执行的 **DEX 指令**。它最大的工程成功之一是与既有海量 Java / Android SDK 实现 **100% 双向互操作**，但这种兼容性也立下了几条必须清楚的底层边界。

### 1.1 编译产物、`@kotlin.Metadata` 与 KSP 编译期代码生成

当你写下一个 `.kt` 文件时，编译与元信息流转如下：

1. `kotlinc` 将 `.kt` 编译成标准 `.class` 字节码，Kotlin 独有的概念（属性、扩展函数、空安全、默认参数、`suspend` 状态机）都被翻译成 JVM 能看懂的普通类、静态方法与字段；
2. 为了让其他 Kotlin 模块或运行期工具在只有 `.class` 字节码时依然能还原“哪些参数可空、哪些是 `internal`、哪些是挂起函数”，编译器会在每个生成的类上附带运行期可见的 **`@kotlin.Metadata`** 注解（压缩编码的 Protobuf 元数据）；
3. **KSP（Kotlin Symbol Processing）为何取代运行期反射与 APT**：早年依赖注解处理器 APT（需把 Kotlin 转成 Java Stub，编得极慢）或运行期反射（如老式 Gson 强依赖成员名称和泛型 `Signature`）。现代主流基建（Room、`kotlinx.serialization`、Moshi Codegen）全面转向 **KSP 或编译器插件**——在编译期直接读取 Kotlin 符号表生成确定性的强类型代码，既大幅加快增量编译，又在 R8 Full Mode 激进裁剪混淆时天然免疫“反射找不到字段”的崩溃。

### 1.2 与 Java 互操作时最易踩的四条边界

| 边界点 | 底层原因 | 工程避坑准则 |
| --- | --- | --- |
| **平台类型（`String!`）击穿空安全** | Java API 默认没有可空性标注，Kotlin 无法判断它能否返回 `null`，将其视作“平台类型 `T!`”放行编译 | 调用没有 `@Nullable`/`@NonNull` 标注的 Java/Android SDK 时，显式用可空类型承接（`val s: String? = ...`），把空检查收口在边界处 |
| **泛型类型擦除（Type Erasure）** | JVM 运行期不保留 `List<String>` 中的 `String` 实参，与 Java 一致 | 运行期无法直接写 `if (x is List<String>)`；需要保留类型信息时，用 `inline fun <reified T>` 在编译期把真实 `Class<T>` 内联展开 |
| **无受检异常（No Checked Exceptions）** | Kotlin 取消了 Java 强制 `throws IOException`，避免大量无意义空 `catch` | 调用可能抛 I/O 或解析异常的挂起/同步函数时，**编译器不会提醒你 `try/catch`**；重要边界须显式封装结果类型（`sealed interface Result`） |
| **互操作注解** | `object` 方法、默认参数、属性在 Java 侧默认需通过 `Companion` 或全参调用 | 若供 Java 调用，可按需使用 `@JvmStatic`、`@JvmOverloads`、`@JvmField`；纯 Kotlin 模块无需滥加 |

---

## 2. 类型系统、空安全与现代数据建模

一门语言的表达力，首先体现在它如何用类型系统把**非法状态挡在编译期**，同时不付出无谓的运行期内存与装箱代价。

### 2.1 基础类型、装箱代价与空安全底层实现

- **原始类型 vs 装箱对象**：非空的 `Int`、`Long`、`Double` 在 JVM 字节码里直接映射为原生 `int`、`long`、`double`（栈上分配，零堆开销）；但一旦声明为**可空 `Int?`** 或放进**泛型集合 `List<Int>` / `Array<Int>`**，就会被迫装箱为堆上的 `java.lang.Integer` 对象。在高频渲染、图表计算或 JNI 传递场景下，必须使用 **`IntArray` / `FloatArray` / `DoubleArray`** 等原始数组彻底规避装箱与 GC 抖动。
- **空安全不是只停在编译期**：Kotlin 提供 `?.`（安全调用）、`?:`（Elvis 默认值）、`!!`（非空强断言）以及智能转换（Smart Cast）。在字节码层面，编译器会自动给每个 `public` 方法的非空参数插入 `Intrinsics.checkNotNullParameter(arg, "arg")`——一旦 Java 代码、反射或老式反序列化把 `null` 塞进非空字段，就会在入口立刻失败暴露，而不是带着脏 `null` 流到下游深处才炸。
- **顶层与底层类型**：`Any` 是所有非空类型的根（对应 Java `Object`）；`Unit` 是有意义的“无返回值单例”（让泛型函数无需为 `void` 写特例）；**`Nothing`** 则是所有类型的子类型，代表“永不正常返回”（如总是抛异常或死循环的函数），因此 `val x = user?.name ?: throw IllegalStateException()` 才能在类型系统里完美推导出 `x` 为非空 `String`。

### 2.2 类层次与不可变数据建模

Kotlin 的类设计默认偏向安全与不可变：

1. **默认 `final`（不可继承）**：Kotlin 类和方法默认封闭，必须显式标记 `open` 或 `abstract` 才能继承，从源头减少“脆弱基类”问题。
2. **属性与幕后字段（`field`）**：声明 `val/var` 实际生成私有字段 + `getter`/`setter`；自定义访问器时用 `field` 指向真实存储槽位，纯计算属性（只写 `get() = ...`）不会生成多余存储字段。
3. **`data class` 的红利与暗坑**：编译器基于**主构造函数里的属性**自动生成 `equals()`、`hashCode()`、`toString()`、`copy()` 与解构函数，天然契合单向数据流（UDF）的不可变状态建模。**注意两个暗坑**：(a) 定义在类体 `{}` 内而非主构造函数里的字段**不参与 `equals` 和 `copy`**；(b) `copy()` 是浅拷贝，如果字段包含可变 `MutableList`，拷贝后的新旧对象仍指向同一份列表！
4. **`object` 与 `companion object`**：`object` 编译为线程安全的饿汉静态单例（`INSTANCE`）；`companion object` 则是挂载在类上的真实静态伴生对象实例（可实现接口、持有状态），不只是静态方法容器。
5. **`sealed interface / sealed class`（状态建模利器）**：相比只能列举固定常量的 `enum`，密封类型允许每个子类携带各自不同的强类型数据，同时在编译期封闭所有子类型集合——配合 `when` 表达式无需写危险的 `else` 分支，日后新增一种业务态时，**编译器会自动标红全工程每一处漏处理的判断点**：

```kotlin
sealed interface SyncResult {
    data class Ready(val epoch: Long, val items: List<Quote>) : SyncResult
    data object Stale : SyncResult
    data class Failed(val reason: String, val retryable: Boolean) : SyncResult
}
```

6. **`value class`（内联值类）**：用 `@JvmInline value class Cents(val raw: Long)` 包装领域 ID 或整数分金额，既能彻底防止把 `orderId` 错传成 `userId`、把元错算成分的低级 Bug，又会在编译期擦除包装壳，**绝大多数非可空非泛型场景下零额外对象分配**。

---

## 3. 函数式能力、内联零开销抽象与属性委托

Kotlin 把函数作为一等公民，让回调、集合变换、DSL 与资源管理极其简洁，但理解它背后的字节码成本才能写出既优雅又高性能的客户端代码。

### 3.1 高阶函数成本与 `inline` / `noinline` / `crossinline` / `reified`

在 JVM 上，每一个普通 Lambda 编译后都会变成实现 `FunctionN` 接口的类：不捕获外部变量时复用全局单例（零分配）；一旦**捕获了外部局部变量**，每次调用都会在堆上 `new` 一个新的 Lambda 对象封装捕获值——放在 `onDraw` 或高频循环里就会迅速制造 GC 垃圾。

**`inline` 的本质是编译期代码展开**：给接收 Lambda 的短小工具函数加上 `inline`，编译器直接把函数体与 Lambda 字节码复制到调用点，消除 `Function` 对象与虚方法调用实现**零抽象开销**。由此衍生三个高频关键字：
- **`noinline`**：多个 Lambda 参数中，需要存进成员变量或传给非内联函数的那一个，单独标记 `noinline` 禁止展开；
- **`crossinline`**：内联 Lambda 默认允许 `return` 非局部返回直接退出外层函数；若该 Lambda 会在子线程或另一个回调对象里被间接调用，须标记 `crossinline` 禁止非局部返回；
- **`reified`（泛型实化）**：因为 `inline` 已展开到调用处，编译器知道调用处真实的泛型实参 `T`，加上 `reified` 后函数体内即可直接访问 `T::class.java`、`value is T`，突破 JVM 泛型擦除限制。

> **克制使用 `inline`**：只适合短小且以高阶函数或 `reified` 为核心的基础工具；给几十行的业务函数加 `inline` 只会让调用点字节码和 DEX 体积无谓膨胀。

### 3.2 扩展函数、作用域函数与 `Sequence`

- **扩展函数是静态派发**：`fun View.show()` 编译为静态方法 `show(View)`，既不能访问原类 `private` 成员，也不会随运行期子类多态改变目标——**调用哪一个扩展函数完全由变量的编译期声明类型决定**。
- **五大作用域函数清晰选型**：

| 函数 | 引用对象 | 返回值 | 最清晰的使用场景 |
| --- | --- | --- | --- |
| **`let`** | `it` | Lambda 末行 | 配合 `?.let { ... }` 做可空转换，或限定临时变量作用域 |
| **`apply`** | `this` | **对象自身** | 对象初始化与链式属性配置（`Paint`、`Intent`、`OkHttpClient.Builder`） |
| **`also`** | `it` | **对象自身** | 不干扰主链路地顺手执行副作用（打日志、校验、调试埋点） |
| **`run`** | `this` | Lambda 末行 | 访问对象成员并算出新结果，或无接收者 `run { ... }` 隔离代码块 |
| **`with`** | `this` | Lambda 末行 | 对已知非空对象连续调用多个方法并汇总返回值 |

- **集合两条工程常识**：(1) **只读 `List<T>` 不等于不可变**，它背后仍可能是正在被别处修改的 `MutableList`，跨线程或传给 UI/DiffUtil 前应拷贝快照（`.toList()`）；(2) **`Iterable` vs `Sequence`**：普通链式变换每步都会新建整份中间列表，数据量较大且存在多步链式变换或短路操作（`first`/`take`）时，先转 `.asSequence()` 启用惰性逐元素流水线。

### 3.3 属性委托与 `by lazy` 的线程陷阱

`val db by lazy { buildDatabase() }` 利用属性委托把初始化推迟到首次读取那一刻。注意 `lazy` 有三种线程模式：`SYNCHRONIZED`（默认，双重检查锁）、`PUBLICATION`（允许多线程并发算但胜出一次生效）、`NONE`（零锁开销，**仅限确定只在主线程访问的字段**）。

*(切记：在 Fragment 里对 View 使用 `by lazy` 极其危险——Fragment 进返回栈后 `onDestroyView` 销毁了旧视图，但 `lazy` 缓存死握着旧 View 引用，返回栈弹出重建后读到的仍是已经离屏的死视图！)*

---

## 4. Kotlin 协程完整并发体系

协程的核心价值，是用**顺序直觉的代码结构表达异步逻辑，同时用结构化并发彻底管住任务的寿命、取消与异常**。

![Kotlin 协程 CPS 状态机与调度器线程模型](assets/00-2-coroutine-cps-dispatchers.svg)

### 4.1 `suspend` 的底层真相：CPS 状态机如何做到“挂起不阻塞线程”？

“协程不是轻量级线程，而是**编译器生成的回调状态机（Continuation Passing Style）**。”把编译改写后的签名放在眼前就一目了然：

```kotlin
// 源码声明：suspend fun fetchDetail(id: String): Detail
// 编译器改写后的 JVM 签名近似为：
fun fetchDetail(id: String, continuation: Continuation<Detail>): Any? // 返回 Detail 或 COROUTINE_SUSPENDED
```

1. **切分状态与保存现场**：函数里每调用一次其他 `suspend` 函数就是一个挂起点。编译器给每个挂起点分配整数 `label`（`0, 1, 2...`），把跨越挂起点的局部变量全部提升为 `Continuation` 对象的字段存到堆上；
2. **挂起 = 保存 `label` 并立即 `return`**：当主线程执行到挂起网络请求时，函数把 `label` 改为 `1`、将自身 `Continuation` 作为回调注册给底层异步库，然后**立刻 `return COROUTINE_SUSPENDED` 退出当前调用栈**；
3. **主线程为什么完全不卡？** 因为主线程此时已经从函数返回，立刻解放去跑下一拍 VSync 渲染或响应点击；挂起态的协程只占几十字节堆对象，**零线程阻塞**。几百毫秒后后台 IO 线程拿到回包，调用 `continuation.resumeWith(result)`，经拦截器向主线程 `Handler` 投递恢复消息，主线程再次进入状态机直接 `switch` 跳到 `label = 1` 取出局部变量更新 UI。

### 4.2 `CoroutineContext` 与三类核心 `Dispatcher`

每个协程携带一份不可变 `CoroutineContext`，用 `+` 组合四大要素：`Job` + `CoroutineDispatcher` + `CoroutineName` + `CoroutineExceptionHandler`。`withContext(dispatcher)` 在不开启新协程的情况下安全切线程，完毕后自动切回调用方：
- **`Dispatchers.Main`**：底层包装 Android 主线程 `Handler`，用于 UI 渲染与状态收集；`Main.immediate` 在当前已在主线程时直接同步执行，省去多排一次 `MessageQueue` 延迟一帧；
- **`Dispatchers.Default`**：线程数等于 CPU 核心数（最少 2 个），专为 **CPU 密集计算**（JSON 解析、`DiffUtil`、排序、指标计算）服务；
- **`Dispatchers.IO`**：弹性线程池（默认上限 64，可 `limitedParallelism(n)` 隔离限流），且**底层与 `Default` 共享同一套工作线程对象**——从 `Default` 切到 `IO` 时常无需真正切换操作系统线程，零上下文切换开销。

### 4.3 结构化并发、`Job` vs `SupervisorJob` 与协作式取消

Kotlin 强制任何协程必须属于某个 `CoroutineScope`（**严禁滥用 `GlobalScope`**），形成一棵父子 `Job` 树：父协程必须等所有子协程结束才算完成，取消父协程会瞬间级联取消整棵子树。

![结构化并发：Job 与 SupervisorJob 异常传播对照](assets/00-2-structured-concurrency-tree.svg)

1. **`Job` vs `SupervisorJob`**：普通 `Job`（含 `coroutineScope {}`）是**双向联动、全有或全无**，任一子协程失败立刻上报父协程并取消所有兄弟（适合“缺一不可”的聚合请求）；`SupervisorJob`（含 `supervisorScope {}`、`viewModelScope`、应用级 `AppScope`）是**仅向下取消、故障隔离**，单个子任务失败不会连坐兄弟协程（适合独立面板与常驻协调器）。
2. **`launch` vs `async` 异常差异**：`launch` 未捕获异常立刻向上传播（或进根级 `CoroutineExceptionHandler`）；`async` 把异常暂存在 `Deferred` 里直到 `.await()` 才抛出——但只要它挂在普通 `Job` 下，**不等 `.await()` 也会先取消父协程**！
3. **协作式取消与禁吞 `CancellationException` 铁律**：`job.cancel()` 只是置为取消态，协程要走到挂起点或显式检查 `ensureActive()` 才会抛出 `CancellationException` 退出。因为 `CancellationException` 继承自 `Exception`，业务仓库层写统一异常兜底时**必须在第一行放行它**：

```kotlin
try {
    Result.Success(api.fetch())
} catch (e: Exception) {
    if (e is CancellationException) throw e // 绝不能吞掉取消信号，否则退页/切号任务根本停不下来！
    Result.Failure(e)
}
```

如果取消后必须完成不可中断的短清理（如关闭句柄或保存临界态），须包裹在 `withContext(NonCancellable) { ... }` 中。

### 4.4 协程并发原语：`Mutex`、`Channel` 与 `select`

在 Android 多线程共享内存模型下，传统的 `synchronized` 会**阻塞整个底层线程**，挂起期间持有它极易耗尽线程池或诱发死锁。协程提供三类非阻塞原语：
- **`Mutex`**：`mutex.withLock { ... }` 抢不到锁时只是**挂起协程**而不阻塞线程（支撑 401 Single-Flight 与单笔交易串行锁；注意 **`Mutex` 不可重入**，同一协程持锁再请求自身会永久自锁）；
- **`Channel`**：点对点热队列，支持按容量选型——`RENDEZVOUS`（0 缓冲配对）、`BUFFERED`（有界队列配合 `trySend` 感知满队熔断）、`CONFLATED`（最新覆盖）；
- **`select`**：让单协程同时多路复用监听多个 `Channel` 与超时闹钟，谁先就绪处理谁，适合收拢 WebSocket 的“收包 + 订阅变更 + 心跳超时”为无锁顺序状态机。

---

## 5. 响应式数据流：Flow、StateFlow 与 SharedFlow

单次异步返回用 `suspend`，随时间持续演进的数据序列统一用 **`Flow`** 表达。

### 5.1 冷流 `Flow` 与 `flowOn` 黄金规则

普通 `Flow` 是**冷流（Cold Stream）**：创建时一行不跑，只有下游调 `collect` / `first` 时才启动生产，且每个收集者触发一次独立上游执行。常用操作符中，`debounce` 用于搜索防抖，`combine` 实时合成为统一 `UiState`，**`flatMapLatest`** 会在新搜索词或新网络句柄到达时自动取消上一轮未完成流，根治旧响应覆盖新结果。

**`flowOn(Dispatchers.IO)` 的唯一方向**：它**只改变它上方所有上游操作符与生产者的执行调度器，绝不影响下方 `collect` 的线程**（Context Preservation），确保 UI 收集端永远安全留在主线程。

### 5.2 热流 `StateFlow` 与 `SharedFlow`

| 特性 | `StateFlow` | `SharedFlow` |
| --- | --- | --- |
| **初始值与最新态** | 必须有初始值，随时可读 `.value`；新订阅者立刻拿到最新态 | 无初始值要求，按 `replay` 决定是否重放历史事件 |
| **去重与覆盖** | 自带 `equals` 防抖 + **Conflate 最新覆盖** | 不做相等去重，支持 `extraBufferCapacity` 与溢出策略 |
| **典型用途** | **页面 `UiState`**、登录会话态、连接状态 | 多播广播事件、一次性 UI 副作用（Toast、跳转） |

在 `ViewModel` 中将冷流转为页面 `StateFlow` 的生产级标配是 `WhileSubscribed(5_000)`：

```kotlin
val uiState: StateFlow<UiState> = repository.observeStream()
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000), UiState.Loading)
```

配合视图层 `repeatOnLifecycle(STARTED)`：退后台超过 5 秒无活跃收集者即自动释放上游长连接省电；而屏幕旋转重建视图只需几百毫秒（`< 5s`），上游保持不断流、新视图无缝秒接最新状态。

### 5.3 背压（Backpressure）治理三件套

当上游推流远快于下游消费（如 25fps 行情推送压向渲染线程）时，Flow 提供三种背压策略：
1. **`buffer()`**：生产与消费拆到两个并发协程中间加缓冲队列，每条数据依然逐一消费（适合不能丢的日志或事务事件）；
2. **`conflate()`**：下游忙时直接丢弃积压中间态，只交出**最新到达的一条**（适合进度条与最新报价）；
3. **`collectLatest { ... }`**：不仅丢弃排队旧值，**还会立即取消正在运行中的旧值消费协程**切去处理新值（适合实时搜索、网络句柄切换重建）。

### 5.4 多线程共享内存现实与 Android 作用域衔接

学到这里必须刻下一条与前端/跨端截然不同的平台警示：**在 Dart / JS 里，主循环默认单线程（单 Isolate）运行，异步回调之间天然串行，极少在同一时刻出现两个线程同时改写同一块业务字段的竞态；而 Android 上的 `Dispatchers.IO` 与 `Dispatchers.Default` 是真正的多核多线程共享内存模型。**

这意味着：哪怕使用了协程，如果在多个后台协程里直接裸读写共享可变 `MutableMap`、或者不设 `CoroutineScope` 寿命边界和写回屏障，照样会爆发并发覆盖、内存可见性与切账号串数据事故。Android 如何用 `Context`、`ViewModel`、`SavedStateHandle` 与显式容器把协程彻底关进“寿命笼子”里，紧接着将在应用层骨架与并发恢复专题中彻底打通。

---

## 6. 基础自检追问（含口述要点）

**1. 为什么仓库层统一异常兜底 `try { ... } catch (e: Exception)` 时，如果漏掉单独放行 `CancellationException`，会在退页或切号时埋下隐蔽 Bug？**

<details>
<summary>展开口述要点</summary>

- Kotlin 协作式取消依赖挂起函数检测到 `Job` 取消时抛出 `CancellationException` 沿栈优雅退出。
- 由于 `CancellationException` 继承自 `Exception`，泛泛拦截 `Exception` 并转成 `Result.Failure` 返回，等于活生生吞掉了取消信号。
- 后果是协程以为请求只是普通网络报错，继续向下重试、写本地缓存甚至更新 UI，造成已销毁页面空跑或旧账号错误写进新账号界面。

</details>

**2. `StateFlow` 与 `SharedFlow(replay = 1)` 都能让新订阅者拿到最近一条数据，为什么架构中通常用 `StateFlow` 暴露 `UiState`、却避免用它发一次性 Toast 或跳转事件？**

<details>
<summary>展开口述要点</summary>

- `StateFlow` 强制初始值、自带 `equals` 去重且 Conflate 保留最新快照，非常契合“页面当前应该画什么”。
- 但如果把一次性提示放进 `StateFlow`：一方面连续两次相同报错会被 `equals` 去重吞掉第二次；另一方面屏幕旋转重订阅时，新视图会立刻收到刚才已经弹过一遍的错误并再次弹出。一次性副作用应走带唯一 ID 的状态消费项或 `SharedFlow(replay = 0)` / `Channel`。

</details>

**3. 在 `ViewModel` 中把冷流转为 `StateFlow` 时，为什么 `SharingStarted.WhileSubscribed(5000)` 比 `Eagerly` 或 `Lazily` 更契合 Android 生命周期？**

<details>
<summary>展开口述要点</summary>

- `Eagerly` 与 `Lazily` 一旦启动上游，即使 App 退后台完全不可见（`onStop`），只要 `ViewModel` 没被清掉，长连接或数据库监听就会在后台一直空转耗电。
- `WhileSubscribed(5000)` 配合视图层的 `repeatOnLifecycle(STARTED)`：退后台超过 5 秒无观察者即取消上游释放资源；屏幕旋转重建只需几百毫秒远小于 5 秒，上游无缝续命不断流。

</details>

**4. 既然 `inline` 能消灭 Lambda 对象分配并配合 `reified` 突破泛型擦除，为什么不给工程里所有带 Lambda 的函数都无脑加上 `inline`？**

<details>
<summary>展开口述要点</summary>

- `inline` 的原理是在编译期把完整函数体字节码直接复制到每一个调用点；若给几十行的业务方法加 `inline` 并被调用上百次，会导致 `.class` 与 `.dex` 体积成倍膨胀、挤占指令缓存。
- 此外，内联 Lambda 不能作为普通对象保存（除非标 `noinline`），且公有内联函数无法访问类内 `private` 成员。它只属于短小工具或必须 `reified` 的基础设施。

</details>

---

### 前置与延伸阅读

- 前置系统底座：[00-1 Android 系统底座、运行机制与构建交付链](00-1-android-fundamentals.md)
- 应用层完整骨架：[00-3 Android 应用层开发骨架：组件、UI 体系、Jetpack 与现代架构](00-3-android-app-skeleton-and-architecture.md)
- 七大架构场景专题：[01 实时网络](01-realtime-network-and-ws.md) → [02 并发与进程重建](02-concurrency-lifecycle-and-process-death.md) → [03 渲染与混合栈](03-rendering-lists-and-compose-interop.md) → [04 图片与短视频](04-media-images-and-short-video.md) → [05 持久化与一致性](05-storage-migration-and-consistency.md) → [06 稳定性与 R8 交付](06-stability-and-r8-delivery.md) → [07 跨语言 JNI 计算](07-cross-language-jni-and-native-compute.md)

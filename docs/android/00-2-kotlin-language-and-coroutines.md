# 00-2｜Kotlin 语言完整体系与协程并发模型

摸清了 [00-1 Android 平台底座、四大组件与工具链](00-1-android-fundamentals.md) 后，接下来要吃透的就是 Android 现代开发的唯一主力语言——**Kotlin**。

对于已经熟练掌握 JavaScript、TypeScript 或 Dart 的工程师而言，Kotlin 的表层语法半天就能上手；真正拉开“会写语法”和“高级 Android 架构师”差距的，是对**语言底层编译形态**和**协程/Flow 并发模型**的透彻理解：为什么 `inline` 和 `reified` 能打破 JVM 泛型擦除？为什么空安全遇到 Java 或反射会失效？`suspend` 到底如何做到“挂起却不阻塞线程”？为什么 `catch (e: Exception)` 吞掉 `CancellationException` 会酿成严重并发事故？

本篇按一门语言的自然逻辑体系，沿着**「编译与 JVM 互操作 → 类型系统与数据建模 → 函数式与零开销抽象 → 协程完整并发体系 → Flow 响应式流」**五层递进讲透。

---

## 1. 语言定位、编译链路与 JVM/ART 互操作边界

Kotlin 是一门面向多平台的静态类型现代语言，在 Android 上它编译为标准 **JVM 字节码**，再经 D8/R8 转为 ART 执行的 **DEX 指令**。它最大的工程成功之一是与既有海量 Java / Android SDK 实现 **100% 双向互操作**，但这种兼容性也带来了几条必须清楚的底层边界。

### 1.1 编译产物与 `@kotlin.Metadata` 的真实作用

当你写下一个 `.kt` 文件时，编译链路如下：

1. `kotlinc` 将 `.kt` 编译成标准 `.class` 字节码，此时 Kotlin 独有的概念（属性、扩展函数、空安全、默认参数、协程签名）都已翻译成 JVM 能看懂的普通类、静态方法与字段。
2. 为了让其他 Kotlin 模块（或 KSP、反射库）在只有 `.class` 字节码时依然能还原出“哪些参数可空、哪些是 `internal`、哪些是挂起函数”，编译器会在每个生成的类上附带一个运行期可见的 **`@kotlin.Metadata`** 注解（压缩编码的 Protobuf 元数据）。
3. 进入打包阶段，D8/R8 将 `.class` 转换为 `.dex`；如果开启了 R8 混淆且某个类需要运行期反射读取 Kotlin 元数据，就必须注意 `@Metadata` 是否被裁剪。

### 1.2 与 Java 互操作时最易踩的四条边界

| 边界点 | 底层原因 | 工程避坑准则 |
| --- | --- | --- |
| **平台类型（`String!`）击穿空安全** | Java API 默认没有可空性标注，Kotlin 无法判断它能否返回 `null`，将其视作“平台类型 `T!`”放行编译 | 调用没有 `@Nullable`/`@NonNull` 标注的 Java/Android SDK 时，显式用可空类型承接（如 `val s: String? = ...`），把空检查收口在边界处 |
| **泛型类型擦除（Type Erasure）** | JVM 运行期不保留 `List<String>` 中的 `String` 实参，与 Java 一致 | 运行期无法直接写 `if (x is List<String>)`；需要保留类型信息时，用 `inline fun <reified T>` 在编译期把真实 `Class<T>` 内联展开 |
| **无受检异常（No Checked Exceptions）** | Kotlin 认为 Java 强制 `throws IOException` 导致大量空 `catch` 反而降低健壮性，故取消了受检异常 | 调用可能抛 I/O 或解析异常的挂起/同步函数时，**编译器不会提醒你 `try/catch`**；重要边界须显式封装结果类型（如 `sealed interface Result`） |
| **互操作注解** | `object` 方法、默认参数、属性在 Java 侧默认需通过 `Companion` 或全参调用 | 若供 Java 调用，可按需使用 `@JvmStatic`、`@JvmOverloads`、`@JvmField`；纯 Kotlin 模块无需滥加 |

---

## 2. 类型系统、空安全与现代数据建模

一门语言的表达力，首先体现在它如何用类型系统把**非法状态挡在编译期**，同时不付出无谓的运行期内存与装箱代价。

### 2.1 基础类型、装箱代价与空安全底层实现

- **原始类型 vs 装箱对象**：非空的 `Int`、`Long`、`Double` 在 JVM 字节码里直接映射为原生 `int`、`long`、`double`（栈上分配，零堆开销）；但一旦声明为**可空 `Int?`** 或放进**泛型集合 `List<Int>` / `Array<Int>`**，就会被迫装箱为堆上的 `java.lang.Integer` 对象。在高频渲染、图表计算或 JNI 传递场景下，必须使用 **`IntArray` / `FloatArray` / `DoubleArray`** 等原始数组彻底规避装箱与 GC 抖动。
- **空安全不是只停在编译期**：Kotlin 提供 `?.`（安全调用）、`?:`（Elvis 默认值）、`!!`（非空强断言）以及智能转换（Smart Cast）。在字节码层面，编译器会自动给每个 `public` 方法的非空参数插入 `Intrinsics.checkNotNullParameter(arg, "arg")`——一旦 Java 代码、反射或老式 Gson 反序列化把 `null` 塞进非空字段，就会在入口立刻失败暴露，而不是带着脏 `null` 流到下游深处才炸。
- **顶层与底层类型**：`Any` 是所有非空类型的根（对应 Java `Object`）；`Unit` 是有意义的“无返回值单例”（让泛型函数无需为 `void` 写特例）；**`Nothing`** 则是所有类型的子类型，代表“永不正常返回”（如总是抛异常或死循环的函数），因此 `val x = user?.name ?: throw IllegalStateException()` 才能在类型系统里完美推导出 `x` 为非空 `String`。

### 2.2 类层次与不可变数据建模

Kotlin 的类设计默认偏向安全与清晰：

1. **默认 `final`（不可继承）**：与 Java 默认允许随意继承相反，Kotlin 类和方法默认封闭，必须显式标记 `open` 或 `abstract` 才能继承，从源头减少“脆弱基类”问题。
2. **属性与幕后字段（`field`）**：Kotlin 没有公开裸字段的概念，声明 `val/var` 实际生成私有字段 + `getter`/`setter`；自定义访问器时用 `field` 指向真实存储槽位，若纯计算属性（只写 `get() = ...`）则根本不会生成多余的存储字段。
3. **`data class` 的红利与暗坑**：编译器自动基于**主构造函数里的属性**生成 `equals()`、`hashCode()`、`toString()`、`copy()` 与解构函数 `componentN()`，天然契合单向数据流（UDF）的不可变状态建模。**注意两个暗坑**：(a) 定义在类体 `{}` 内而非主构造函数里的字段，**不参与 `equals` 和 `copy`**；(b) `copy()` 是浅拷贝，如果字段包含可变 `MutableList`，拷贝后的新旧对象仍指向同一份列表！
4. **`object` 与 `companion object`**：`object` 编译为线程安全的饿汉静态单例（`INSTANCE`）；`companion object` 则是挂载在类上的真实静态伴生对象实例（可以实现接口、持有状态），不只是静态方法容器。
5. **`sealed class / sealed interface`（状态建模利器）**：相比只能列举固定常量的 `enum`，密封类型允许每个子类携带各自不同的强类型数据（如 `Loading`、`Content(items, stale)`、`Error(code, retryable)`），同时在编译期封闭所有子类型集合——配合 `when` 表达式无需写危险的 `else` 分支，日后新增一种业务态时，**编译器会自动标红全工程每一处漏处理的判断点**。
6. **`value class`（内联值类）**：用 `@JvmInline value class UserId(val raw: String)` 包装领域 ID 或整数分金额 `Cents(val value: Long)`，既能彻底防止把 `orderId` 错传成 `userId` 的低级 Bug，又会在编译期擦除包装壳，**绝大多数非可空非泛型场景下零额外对象分配**。

---

## 3. 函数式能力、内联零开销抽象与属性委托

Kotlin 把函数作为一等公民（函数类型 `(A) -> B`），让回调、集合变换、DSL 与资源管理极其简洁，但理解它背后的字节码成本才能写出既优雅又高性能的客户端代码。

### 3.1 高阶函数成本与 `inline` / `noinline` / `crossinline` / `reified`

在 JVM 上，每一个普通 Lambda 在编译后都会变成一个实现 `FunctionN` 接口的类：
- 如果 Lambda **不捕获**外部局部变量，编译器会复用全局单例，零重复分配；
- 如果 Lambda **捕获了**外部变量，每次调用都会在堆上 `new` 一个新的 Lambda 对象封装捕获值——放在 `onDraw` 或高频循环里就会迅速制造 GC 垃圾。

**`inline` 的本质是编译期代码展开**：给接收 Lambda 的工具函数加上 `inline`，编译器不再生成 `Function` 对象和虚方法调用，而是直接把函数体和传入的 Lambda 字节码原样复制到调用点，实现**零抽象开销**。由此衍生出三个高频关键字：

- **`noinline`**：当一个 `inline` 函数有多个 Lambda 参数，其中某个 Lambda 需要存进成员变量或传给非内联函数时，单独标记 `noinline` 禁止它被展开。
- **`crossinline`**：内联 Lambda 默认允许直接写 `return` 退出外层调用函数（非局部返回）；但如果该 Lambda 会在另一个执行上下文（如子线程 `Runnable` 或另一个对象回调）里被间接调用，就不允许直接退出外层函数，须标记 `crossinline` 禁止非局部返回。
- **`reified`（泛型实化）**：因为 `inline` 函数在编译期已经被展开到了调用处，编译器完全知道调用处真实的泛型参数 `T` 是什么类型——加上 `reified` 后，函数体内就能直接写 `T::class.java`、`value is T`，完美突破 JVM 泛型擦除限制（广泛用于序列化解码、ViewModel 获取与 Intent 跳转封装）。

> **克制使用 `inline`**：只适合短小且以高阶函数或 `reified` 为核心的工具函数；给几十行的普通业务逻辑加 `inline` 只会让调用处字节码和 DEX 体积膨胀，毫无收益。

### 3.2 扩展函数、作用域函数与 `Sequence`

- **扩展函数是静态派发**：`fun View.show()` 实际上被编译成静态方法 `show(View)`，它既不能访问原类的 `private` 成员，也不会因为运行时子类重写而改变调用目标——**调用哪一个扩展函数，完全由变量的编译期声明类型决定**。
- **五大作用域函数清晰选型**：

| 函数 | 引用对象方式 | 返回值 | 最清晰的使用场景 |
| --- | --- | --- | --- |
| **`let`** | `it` | Lambda 末行结果 | 配合 `?.let { ... }` 做可空安全转换，或限定临时变量作用域 |
| **`apply`** | `this` | **对象自身** | 对象初始化与链式属性配置（如配置 `Paint`、`Intent`、`OkHttpClient.Builder`） |
| **`also`** | `it` | **对象自身** | 不干扰主链路地顺手执行副作用（打日志、校验、调试埋点） |
| **`run`** | `this` | Lambda 末行结果 | 既要访问对象成员又要算出新结果，或无接收者 `run { ... }` 隔离代码块 |
| **`with`** | `this` | Lambda 末行结果 | 对已知非空对象连续调用多个方法并汇总返回值 |

- **集合的两条工程常识**：
  1. **只读 `List<T>` 不等于不可变**：Kotlin 的 `List` 接口只是没有暴露 `add/remove` 方法，它背后指向的仍可能是一个正在被其他线程修改的 `MutableList`；跨线程或跨模块传递状态时，应显式拷贝快照（`.toList()`）或使用真正不可变集合。
  2. **`Iterable` vs `Sequence`**：普通集合的 `.filter { ... }.map { ... }.first()` 是**及早求值**，每一步都会新建一整份中间临时列表；当数据量较大（数千条以上）且存在多步链式变换或短路操作（`first` / `take`）时，先转 `.asSequence()` 启用**惰性逐元素流水线**，可省去全部中间集合分配。

### 3.3 属性委托与 `by lazy` 的线程陷阱

`val db by lazy { buildDatabase() }` 利用属性委托将首次初始化推迟到真正读取该属性的那一刻，非常适合冷启动瘦身。但要注意 `lazy` 有三种模式：
- `LazyThreadSafetyMode.SYNCHRONIZED`（默认）：双重检查锁，保证多线程下只初始化一次；
- `LazyThreadSafetyMode.PUBLICATION`：允许多线程并发算，但只有第一个胜出结果生效；
- `LazyThreadSafetyMode.NONE`：零锁开销，**仅限确定只在主线程访问的 View/UI 绑定**。

*(切记：在 Fragment 里对 View 使用 `by lazy` 极其危险——因为 Fragment 进返回栈后 `onDestroyView` 销毁了旧视图，但 `lazy` 缓存的值还死握着旧 View 引用，返回栈弹出重建视图后读到的仍是已经离屏的死视图！)*

---

## 4. Kotlin 协程完整并发体系

在协程之前，Android 客户端写异步只有两条苦路：要么在回调里层层嵌套（异常难统一、取消难追踪、极易内存泄漏），要么手写线程池与锁（线程创建成本高、切换线程更新 UI 繁琐）。**Kotlin 协程的核心价值，是用顺序直觉的代码结构表达异步逻辑，同时用结构化并发彻底管住任务的寿命、取消与异常。**

![Kotlin 协程 CPS 状态机与调度器线程模型](assets/00-2-coroutine-cps-dispatchers.svg)

### 4.1 `suspend` 的底层真相：CPS 状态机如何做到“挂起不阻塞线程”？

“协程不是轻量级线程，而是**编译器生成的回调状态机**。”理解这句话，协程就彻底不再神秘：

1. **签名改写**：你写的 `suspend fun fetchDetail(id: String): Detail`，编译器会悄悄给它追加一个隐藏参数 `continuation: Continuation<Detail>`，并将字节码返回值改为 `Any?`。
2. **切分状态与保存现场**：函数里每调用一次其他 `suspend` 函数就是一个潜在挂起点。编译器给每个挂起点分配整数 `label`（`0, 1, 2...`），把跨越挂起点的局部变量全部提升为 `Continuation` 对象的字段存在堆上。
3. **挂起 = 保存 `label` 并立即 `return`**：当主线程执行到挂起点（如网络请求）时，函数把 `label` 改为 `1`、把自身 `Continuation` 作为回调注册给底层异步库，然后**立刻 `return COROUTINE_SUSPENDED` 退出当前函数调用栈**。
4. **为什么主线程完全不卡？** 因为主线程此时已经从函数返回了，可以立刻去跑下一拍 VSync 渲染或响应点击；挂起态的协程只占几十字节堆对象，**零线程阻塞**。几百毫秒后后台 IO 线程拿到网络回包，调用 `continuation.resumeWith(result)`，通过拦截器往主线程 `Handler` 投递恢复消息，主线程再次进入状态机直接 `switch` 跳到 `label = 1`，取出局部变量顺畅更新 UI。

### 4.2 `CoroutineContext` 与三类核心 `Dispatcher`

每个协程都携带一份不可变上下文 `CoroutineContext`，像键值 Map 一样用 `+` 组合四大要素：`Job` + `CoroutineDispatcher` + `CoroutineName` + `CoroutineExceptionHandler`。

`withContext(dispatcher)` 可以在不开启新协程的情况下安全切线程，完毕后自动切回调用方线程：
- **`Dispatchers.Main`**：底层包装了 Android 主线程 `Handler`，用于 UI 渲染与状态收集；`Main.immediate` 在当前已在主线程时直接同步执行，省去多排一次 `MessageQueue` 延迟一帧。
- **`Dispatchers.Default`**：线程数等于 CPU 核心数（最少 2 个），专为 **CPU 密集计算**（JSON 反序列化、`DiffUtil`、排序、图表指标）服务，避免线程过多互相抢核切换。
- **`Dispatchers.IO`**：弹性线程池（默认上限 64，可按需 `limitedParallelism(n)` 创建隔离限流视图），且**底层与 `Default` 共享同一套工作线程对象**——从 `Default` 切到 `IO` 时常常无需真正切换操作系统线程，零上下文切换开销。

### 4.3 结构化并发、`Job` vs `SupervisorJob` 与协作式取消

Kotlin 强制要求任何协程都必须运行在某个 `CoroutineScope` 内（**严禁滥用 `GlobalScope`**），由此形成一棵严格的父子 `Job` 树：父协程必须等所有子协程结束才算完成，取消父协程会瞬间级联取消整棵子树。

![结构化并发：Job 与 SupervisorJob 异常传播对照](assets/00-2-structured-concurrency-tree.svg)

理解异常与取消时，最关键的是分清三件事：

1. **`Job` vs `SupervisorJob`**：
   - 普通 **`Job`**（以及 `coroutineScope { }` 块）是**双向联动、全有或全无**：任一子协程抛出未捕获异常，会立刻上报父协程并取消所有兄弟协程——适合“合并多个必选接口、缺一不可”的聚合请求。
   - **`SupervisorJob`**（以及 `supervisorScope { }`、`viewModelScope`、应用级 `AppScope`）是**仅向下取消、故障隔离**：单个子协程失败不会连坐干掉父级和其他正常运行的兄弟协程——适合承载多个独立面板或常驻连接的作用域。
2. **`launch` vs `async` 的异常差异**：`launch` 抛出未捕获异常会立刻向上传播（或交由根级 `CoroutineExceptionHandler` 兜底）；`async` 会把异常暂存在 `Deferred` 里，直到调用 `.await()` 时才抛出——但如果它挂在普通 `Job` 下，**不等 `.await()` 也会先取消父协程**！
3. **协作式取消与两条铁律**：
   - `job.cancel()` 只是把状态置为 `Cancelling`，协程要运行到挂起点或显式调用 `ensureActive()` / `yield()` 才会抛出 `CancellationException` 退出。CPU 密集循环里务必定期 `ensureActive()`。
   - **绝对禁止吞掉 `CancellationException`**！业务仓库层写 `try { ... } catch (e: Exception) { ... }` 时，必须在第一行写 `if (e is CancellationException) throw e`，否则会把取消信号误当成普通网络报错吃掉，导致页面关闭或切账号时任务根本停不下来。
   - 如果取消后必须做不可中断的收尾清理（如关文件句柄、提交关键状态落盘），需包裹在 `withContext(NonCancellable) { ... }` 中执行。

### 4.4 协程并发原语：`Mutex`、`Channel` 与 `select`

在 Android 多线程共享内存模型下，协程提供了比 `synchronized` 更契合挂起语义的同步工具（`synchronized` 会**阻塞整个底层线程**，严重时可耗尽线程池引发死锁）：
- **`Mutex`（非阻塞互斥锁）**：`mutex.withLock { ... }` 抢不到锁时只是**挂起协程**而不阻塞线程，完美支撑第 01 篇的 401 Single-Flight 单飞刷新与第 05 篇的单笔交易串行锁。*(注意：`Mutex` **不可重入**，同一协程在持有锁期间再次请求同一把锁会永久自锁！)*
- **`Channel`（协程间通信管道）**：点对点热队列，支持按容量选型——`RENDEZVOUS`（容量 0，收发配对）、`BUFFERED`（有界缓冲，配合 `trySend` 实现满队快速感知与熔断）、`CONFLATED`（只留最新值覆盖旧值）。
- **`select`（多路复用）**：允许单协程同时监听多个 `Channel` 与超时事件，谁先就绪先处理谁，非常适合把 WebSocket 的“收包 + 订阅变更 + 心跳超时”收拢在一个无锁顺序状态机里。

---

## 5. 响应式数据流：Flow、StateFlow 与 SharedFlow

单次异步返回用 `suspend`，持续随时间演进的数据序列（实时报价、数据库变化、UI 状态）则统一用 **`Flow`** 表达。

### 5.1 冷流 `Flow` 与 `flowOn` 的黄金规则

普通 `Flow` 是**冷流（Cold Stream）**：创建它时内部代码一行都不会跑，只有下游调用终端操作符（`collect` / `first`）时才会触发执行，且每个收集者都会独立触发一次完整上游生产。

- **高频转换操作符**：`map` / `filter`（映射过滤）、`debounce`（搜索框防抖）、`combine`（把多个流最新值实时合成为统一 `UiState`）、**`flatMapLatest`**（新搜索词或新网络句柄到来时，自动取消上一轮未完成的下游流，彻底杜绝旧响应覆盖新结果）。
- **`flowOn(Dispatchers.IO)` 的唯一方向**：`flowOn` **只改变它上面所有上游操作符与生产者的执行线程，绝不影响它下游的 `collect` 线程**——这叫上下文保留（Context Preservation），因此下游永远可以安心留在主线程更新 UI，绝不会因为上游切了线程导致在子线程误操作 View。

### 5.2 热流 `StateFlow` 与 `SharedFlow`

| 特性 | `StateFlow` | `SharedFlow` |
| --- | --- | --- |
| **初始值与最新态** | 必须有初始值，随时可读 `.value`；新订阅者立刻收到当前最新值 | 无初始值要求，按 `replay` 决定是否重放历史事件 |
| **去重与覆盖** | 自带 `equals` 防抖（连续 emit 相等对象不触发下游）+ **Conflate 最新覆盖** | 不做相等去重，支持自定义 `extraBufferCapacity` 与 `BufferOverflow`（如 `DROP_OLDEST`） |
| **典型场景** | **页面 `UiState`**、登录会话态、连接状态 | 多播广播事件、一次性 UI 副作用（Toast、导航跳转） |

- **冷流转热流的生产级标配**：在 `ViewModel` 中将仓库的冷流转为 `StateFlow` 时，推荐使用：
  `upstreamFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000), initialValue)`
  - 退到后台且超过 5 秒没有 UI 订阅者时，自动停止上游流释放长连接/数据库监听；
  - 屏幕旋转重建视图通常只需几百毫秒（`< 5s`），上游流**保持不断流**，新视图无缝秒接最新状态，兼顾省电与丝滑。

### 5.3 背压（Backpressure）治理三件套

当上游生产速度远快于下游消费（如每秒 25 帧实时推流而主线程每帧渲染需 20ms）时，Flow 提供三种清晰的背压策略：
1. **`buffer()`**：把生产和消费解耦到两个并发协程中间加缓冲队列，提高吞吐，但**每一条数据仍会被逐一消费**（适合不能丢的日志或事务事件）；
2. **`conflate()`**：下游忙不过来时自动丢弃中间积压旧值，只把**最新到达的那一条**交给下游（适合进度条、最新报价）；
3. **`collectLatest { ... }`**：不仅丢弃排队旧值，**还会立刻取消正在运行中的旧值消费协程**，马上切去处理新值（适合实时搜索刷新、网络句柄切换重建长连接）。

---

## 6. 基础自检追问（含参考思路）

**1. 为什么在 Kotlin 仓库层封装统一异常捕获 `try { ... } catch (e: Exception)` 时，如果忘了单独放行 `CancellationException`，会在页面退出或切账号时埋下极隐蔽的 Bug？**

<details>
<summary>展开参考思路</summary>

- Kotlin 的协作式取消机制依赖挂起函数在检测到 `Job` 被取消时抛出 `CancellationException`，通知当前调用栈优雅终止并向上收敛。
- `CancellationException` 继承自 `IllegalStateException` → `Exception`；如果泛泛捕获 `Exception` 并转换成业务错误态（如 `Result.Failure`）返回，取消信号就被“吞掉”了。
- 后果是协程以为请求只是普通失败、并没有被取消，会继续往下执行重试、写缓存或更新 UI，导致页面已销毁却仍在后台跑任务，甚至切账号后把旧账号错误态写进新账号界面。

</details>

**2. `StateFlow` 与 `SharedFlow(replay = 1)` 看起来都能让新订阅者拿到最近一次数据，为什么架构中通常用 `StateFlow` 暴露 `UiState`、用 `SharedFlow`（或状态消费）处理一次性事件？**

<details>
<summary>展开参考思路</summary>

- `StateFlow` 强制要求初始值（保证 UI 任何时刻都有可渲染的确定状态）、自带 `equals` 去重（相同状态不触发无效 UI 刷新）且天然 Conflate（高频变化只保留最新态），非常契合状态快照。
- 反之，一次性事件（如“连续两次弹出同一条报错 Toast”）如果放进 `StateFlow`，一方面会被 `equals` 去重吞掉第二次提示，另一方面屏幕旋转重新订阅时会把刚才已经弹过的 Toast 再弹一遍；而 `SharedFlow(replay = 0)` 或把一次性事件建模为带唯一 ID 的状态消费项，才能避免旋转重复弹出。

</details>

**3. 既然 `inline` 函数能消除 Lambda 对象分配，还能配合 `reified` 绕过 JVM 泛型擦除，为什么不给所有接收 Lambda 的函数都无脑加上 `inline`？**

<details>
<summary>展开参考思路</summary>

- `inline` 的原理是在编译期把整个函数体字节码原封不动复制到每一个调用点；如果函数体很长且在工程里被调用上百次，会导致最终 `.class` 与 `.dex` 方法数/体积显著膨胀，甚至影响指令缓存局部性。
- 此外，被内联的 Lambda 不能当作普通对象保存下来（除非标 `noinline`），且公有 `inline` 函数内部不能访问所在类的 `private` 成员。因此 `inline` 只适合短小、高频或必须 `reified` 的基础设施工具函数。

</details>

**4. 在 `ViewModel` 中把冷流转为 `StateFlow` 时，为什么 `SharingStarted.WhileSubscribed(5000)` 比 `SharingStarted.Eagerly` 或 `SharingStarted.Lazily` 更适合大多数 Android 页面？**

<details>
<summary>展开参考思路</summary>

- `Eagerly` 与 `Lazily` 一旦启动上游流，即使 App 退到后台不可见（`onStop`），只要 `ViewModel` 没销毁，上游长连接、定位或数据库观察就会一直空跑耗电。
- `WhileSubscribed(5000)` 配合视图层的 `repeatOnLifecycle(STARTED)` 构成完美搭档：退到后台超过 5 秒无活跃收集者即自动取消上游省电省流量；而屏幕旋转导致视图重建只需几百毫秒（远小于 5 秒），不会触发无谓的断流重连。

</details>

---

### 下一步衔接阅读

基础地基已全部铺齐，建议按以下顺序推进六篇高阶场景专题：
- [01 实时网络、长连接保活与弱网恢复](01-realtime-network-and-ws.md)
- [02 并发调度、冷启动、组件生命周期与进程重建](02-concurrency-lifecycle-and-process-death.md)
- [03 渲染管线、高频列表、自定义绘制与 Compose 互操作](03-rendering-lists-and-compose-interop.md)
- [04 多媒体性能治理：大图内存与短视频秒开架构](04-media-images-and-short-video.md)
- [05 本地持久化、Schema 迁移与金融级幂等恢复](05-storage-migration-and-consistency.md)
- [06 稳定性治理、构建 R8 与 JNI 边界](06-stability-build-r8-and-jni.md)

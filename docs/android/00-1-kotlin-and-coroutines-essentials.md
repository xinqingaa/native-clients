# 00-1｜Kotlin 核心机制与协程底层模型

如果说后面六篇专题讲的是“高并发、弱网、渲染与存储这些硬仗怎么打”，那么本篇和 [00-2 Android 平台底座](00-2-android-platform-fundamentals.md) 解决的是更靠前的问题：**Kotlin 语法糖编译到 JVM/ART 后到底变成了什么？协程为什么能挂起却不阻塞线程？结构化并发和 Flow 到底在管什么？**

把这四个底层底座捋顺，再去读后面各篇的并发作用域、单飞锁、背压合批和 R8 混淆，就不会觉得概念悬在半空。

---

## 1. 高频 Kotlin 机制的真实编译形态

写 Kotlin 时最容易产生错觉的地方，是把“语言层面的优雅语法”当成“运行时免费的魔法”。实际上，Kotlin 代码最终都要编译成 JVM 字节码再转为 ART 的 DEX 指令，理解它背后的真实形态，就能一眼看穿性能边界和互操作坑点：

| 语言特性 | 编译后的真实形态 | 工程中必须注意的边界 |
| --- | --- | --- |
| **空安全（`String` vs `String?`）** | 编译器在公开方法入口自动插入 `Intrinsics.checkNotNullParameter` 断言 | 遇到 Java/SDK 返回的**平台类型（`String!`）**或反射/Gson 反序列化时，编译期空安全会失效，非空字段在运行期仍可能变 `null` 触发 NPE |
| **密封类（`sealed interface / class`）** | 编译为受限继承层级的普通类，子类型集合在编译期封闭 | 配合 `when` 实现**穷尽检查**（常用于建模 `UiState`、`Result` 与状态机），新增一种状态时编译器会自动标红所有漏处理的分支 |
| **扩展函数（`fun Foo.bar()`）** | 编译为普通静态方法 `bar(Foo receiver)`，不修改原类结构 | 它是**静态派发**而非多态重写——调用哪个扩展函数取决于变量的编译期声明类型，而不是运行期真实子类 |
| **内联与泛型实化（`inline` / `reified`）** | 编译器把函数体和 lambda 字节码直接展开到调用点，消除匿名 `Function` 对象分配 | 仅适合短小且接收 lambda 的工具函数；内联后配合 `reified T` 可保留真实 `T::class.java`，但 `inline` 也会放大调用处字节码体积，不可滥用 |
| **属性委托（`by lazy`）** | 编译为持有 `Lazy<T>` 包装对象的字段，默认 `SYNCHRONIZED` 加双重检查锁 | 适合冷启动延迟装配重量级单例；但在明确单线程（如纯主线程 View 绑定）中，`NONE` 模式可省去不必要的同步锁 |

> **给跨端工程师的一句直觉**：Kotlin 的 `data class`、`sealed` 与扩展函数在日常写法上和 Dart 非常接近，但 Kotlin 运行在 JVM/ART 之上——受历史泛型擦除（Type Erasure）和 Java 互操作影响，反射与序列化边界需要格外小心，这也是后面第 06 篇谈 R8 混淆规则的直接背景。

---

## 2. 协程底层原理：挂起不阻塞线程到底是怎么做到的？

初学协程时最常见的误解是“协程 = 轻量级线程”。**更准确的说法是：Kotlin 协程是一套由编译器自动生成的状态机框架，运行在普通 Java 线程池之上。**

![Kotlin 协程 CPS 状态机与调度器线程模型](assets/00-1-coroutine-cps-dispatchers.svg)

### 2.1 `suspend` 的本质：CPS（续体传递风格）状态机

当你写下一个 `suspend fun loadUser(): User` 并用同步风格连续调用网络和数据库时，Kotlin 编译器在幕后做了三件事：

1. **改写函数签名**：给每个 `suspend` 函数偷偷多塞一个隐藏参数 `continuation: Continuation<User>`，把返回值类型改为 `Any?`（因为函数既可能直接返回结果，也可能返回一个特殊哨兵值 `COROUTINE_SUSPENDED`）。
2. **按挂起点切分状态机**：函数里每调用一次其他 `suspend` 函数，编译器就给它分配一个整数编号 `label`（`0, 1, 2...`），并把跨越挂起点的局部变量提升为 `Continuation` 对象的成员变量，保存在堆上。
3. **挂起 = 保存现场 + 直接 `return`**：当执行到网络请求这种真正需要等待的挂起点时，函数把 `label` 推进到下一步，把自身这个 `Continuation` 当作回调交给底层异步库，然后**立刻 `return COROUTINE_SUSPENDED` 退出当前调用栈**。

理解第 3 步就彻底明白了“**挂起不阻塞线程**”的真相：
- **阻塞（如 `Thread.sleep`、同步 Socket 读取）**：操作系统把当前线程挂起，线程干等着什么也干不了；如果发生在主线程，UI 立刻卡死掉帧甚至 ANR。
- **挂起（`suspend`）**：主线程执行完前半段代码、把回调对象放好后直接返回，**马上就能腾出手去画下一帧 UI 或响应用户点击**；几百毫秒后后台 IO 线程拿到数据，调用 `continuation.resumeWith(result)`，通过调度器向主线程投递一条恢复消息，主线程再次进入状态机跳到 `label = 1`，把之前存好的局部变量取出来继续往下跑。

### 2.2 `CoroutineContext` 与三类核心 `Dispatcher`

每个协程都携带一份不可变的键值集合 `CoroutineContext`，核心由四件套组成：`Job`（管寿命和取消）、`CoroutineDispatcher`（管切到哪个线程跑）、`CoroutineName`（调试名）和 `CoroutineExceptionHandler`（未捕获异常兜底）。

用 `withContext(Dispatchers.IO) { ... }` 切换线程时，本质上是在挂起点把后续续体交给目标调度器执行，完毕后再自动切回原调度器：

- **`Dispatchers.Main`**：绑定 Android 唯一的主线程 `Looper`。只做 UI 更新和极轻量状态分发；`Main.immediate` 在本身已在主线程时直接同步执行，避免多绕一圈 `Handler.post` 延迟一帧。
- **`Dispatchers.Default`**：线程数上限等于 CPU 核心数（最少 2 个），专为 **CPU 密集型计算**（大 JSON 解析、列表 `DiffUtil`、K 线指标计算）设计，避免过多线程互相抢占 CPU 上下文切换。
- **`Dispatchers.IO`**：默认上限 64 线程（且与 `Default` 共享底层线程对象池，切调度器时常可零线程切换），专为**阻塞式 I/O**（磁盘文件、Room 查询、老式阻塞网络库）设计。

---

## 3. 结构化并发：作用域、取消与异常传播

没有结构化并发的异步代码（如早期回调、裸开线程或滥用 `GlobalScope`）最大的问题是“发出去就管不住”——页面关了任务还在跑，引发内存泄漏和幽灵状态写回。

Kotlin 的**结构化并发（Structured Concurrency）**强制规定：**任何协程都必须在某个 `CoroutineScope` 内启动，形成严格的父子 `Job` 树**，并遵守三条铁律：
1. 父协程必须等所有子协程都结束，自己才算真正完成；
2. 取消父协程（`scope.cancel()`），会立刻级联取消整棵子树上的所有子协程；
3. 子协程抛出未捕获异常时，如何影响父级和兄弟，取决于树根用的是普通 `Job` 还是 `SupervisorJob`。

![结构化并发：Job 与 SupervisorJob 异常传播对照](assets/00-1-structured-concurrency-tree.svg)

### 3.1 为什么应用级与页面级作用域几乎都用 `SupervisorJob`？

- **普通 `Job`（全有或全无）**：适合“多个并发子任务必须全部成功才算成功”的聚合操作（如 `coroutineScope { async { a() }; async { b() } }`）。只要 A 失败，立刻取消 B 节省资源并把异常抛给调用方。
- **`SupervisorJob`（故障隔离）**：适合彼此独立的长驻作用域（如 `AppScope`、`SessionScope`、`viewModelScope`）。一个 Tab 里的请求抛异常，绝不应该把同作用域里正在运行的长连接或另一个 Tab 的任务连坐干掉。

### 3.2 协作式取消与一个高频致命坑

调用 `job.cancel()` 不会像粗暴杀线程那样强行中断代码，它只是把协程状态标为 `Cancelling`，等协程运行到下一个**挂起点**（或手动调用 `ensureActive()` / `yield()`）时，由挂起函数抛出 `CancellationException` 优雅退出。

因此有两个高频坑点必须牢记：
1. **CPU 死循环不会自动响应取消**：在 `Dispatchers.Default` 里写了一个跑几百毫秒的 `for` 循环，如果不定期检查 `ensureActive()`，即使页面关闭调用了 `cancel()`，循环也会硬生生跑完。
2. **严禁在 `catch (e: Exception)` 里吞掉 `CancellationException`**：这是业务代码里最隐蔽的协程 Bug。一旦你在仓库层写了 `try { ... } catch (e: Exception) { return Error }` 却忘了把 `if (e is CancellationException) throw e` 放行，就会把协程取消信号伪装成普通业务失败，导致页面关闭或切号时父协程无法感知取消、继续执行后续逻辑！

---

## 4. 冷流 `Flow` 与热流 `StateFlow` / `SharedFlow`

在 Android 架构中，单次异步结果用 `suspend` 函数表达，而**随时间持续变化的事件或状态**（如行情推送、数据库变动、页面 `UiState`）则统一用 `Flow` 家族表达。分清冷流与热流，是看懂后面所有状态管理与背压设计的前提：

| 类型 | 冷 / 热 | 没有订阅者时 | 新订阅者加入时 | 典型工程职责 |
| --- | --- | --- | --- | --- |
| **`Flow`** | 冷流（Cold） | 什么都不干 | 每次 `collect` 从头独立执行一遍上游生产者 | 数据库查询流、网络分页流、可复用的数据转换管线 |
| **`StateFlow`** | 热流（Hot） | 始终持有最新 `value` | 立刻重放当前最新值；且自带**相等性去重（`equals`）**与**最新值覆盖（Conflate）** | 暴露页面 `UiState`、会话态、连接状态（天然适配屏幕旋转重订阅） |
| **`SharedFlow`** | 热流（Hot） | 可配置 `replay` 缓存 | 按 `replay` 决定是否补发历史；支持配置缓冲与溢出策略（`DROP_OLDEST`） | 广播多播流、一次性 UI 副作用事件（如 Toast / 导航指令） |

**背压（Backpressure）直觉**：当上游发射速度远快于下游消费速度（例如每秒 20 帧实时行情而列表渲染跟不上）时，普通 `Flow` 会自动挂起上游；但在 UI 渲染场景我们往往不想堵死上游，而是只关心**最新状态**——此时使用 `conflate()`、`collectLatest`（新值到达立即取消旧值的渲染协程）或 `StateFlow` 的自带覆盖语义，即可把无用的中间帧自然丢弃，这也是第 01 篇和第 03 篇治理高频刷新的核心语言基础。

---

## 5. 自检速测

1. `suspend` 函数为什么既能让代码按顺序写，又不会卡住主线程？它底层生成的 `Continuation` 对象保存了什么？
2. 为什么在仓库层封装通用错误捕获时，遇到 `CancellationException` 必须重新抛出？如果把它吞掉了会发生什么？
3. 同样是热流，为什么页面的 `UiState` 几乎总是用 `StateFlow` 而不是 `SharedFlow(replay = 0)`？
4. 下一步建议衔接阅读：[00-2 Android 平台底座、四大组件与主线程机制](00-2-android-platform-fundamentals.md)，随后进入 [01 实时网络](01-realtime-network-and-ws.md) 与 [02 并发与生命周期](02-concurrency-lifecycle-and-process-death.md)。

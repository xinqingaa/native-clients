# Flutter/Dart 工程师视角读海港 Android 生态

本文件是工程内阅读手册的“翻译地图”，帮助有资深 Dart / Flutter 背景的开发者快速读懂海港 Android 工程用到的生态库与核心概念，**重点指出相似直觉背后的真实平台差异**，避免按名称机械套用导致误判。

> **状态说明**：本手册覆盖 [架构方案](../../docs/architecture.md) 确立的目标技术栈。其中部分库（如 Retrofit、Room、DataStore、Compose）将在后续分阶段落地，落地前请以 [代码阅读与 Review 指南](code-reading-and-review.md) 中的“当前已有代码映射”为准。

---

## 1. 一张表看懂本工程核心库

| 层次 | 海港 Android 选型 | 最接近的 Flutter / Dart 类比 | 必须警惕的 Android 真实差异 |
| --- | --- | --- | --- |
| **并发与异步** | Kotlin Coroutines + `StateFlow` / `SharedFlow` | `Future` / `async-await` + `Stream` / `ValueNotifier` | Dart 默认单 Isolate 事件循环；Android 是**多线程共享内存**，协程切线程（`Dispatchers.IO` / `Main` / `Default`）有真实并发与可见性问题，且**强制绑定 `CoroutineScope` 生命周期**（父取消子全取消）。 |
| **依赖装配与作用域** | 显式 `AppContainer` + `SessionContainer` | 手写构造函数注入 / 作用域 `ProviderContainer` | 详见 [DI 选型与 Hilt 对照](di-and-hilt-guide.md)。不用 Hilt 注解黑盒，所有对象创建与切号销毁都在两个容器文件里肉眼可见。 |
| **状态与页面逻辑** | `ViewModel` + 不可变 `UiState`（UDF）+ `SavedStateHandle` | `Bloc` / `Riverpod StateNotifier` | Android 存在**配置变化（旋转/切深色）**与**进程被杀重建（Process Death）**：`ViewModel` 能活过旋转，但**活不过杀进程**；只有 `SavedStateHandle` 和磁盘（Room/DataStore）能活过杀进程。 |
| **HTTP + WS 网络** | `OkHttp` + `Retrofit` + `kotlinx.serialization` | `Dio` + 接口声明 + `freezed`/`json_serializable` | `Retrofit` 用接口 + 注解描述 HTTP 端点，可读性像 API 文档；`kotlinx.serialization` 是**编译期生成解析代码**（不依赖 JVM 反射，R8 混淆不易炸）。WS 复用同一套 `OkHttpClient` 连接池与拦截器。 |
| **本地持久化** | `Room`（SQLite）+ `DataStore` + Keystore 加密凭据 | `Drift/sqflite` + `SharedPreferences` + `flutter_secure_storage` | `Room` 查询可直接返回 `Flow<T>`，表变动自动推流给 UI；表结构改动必须写 `Migration`（否则升级直接崩溃）。`DataStore` 替代旧 `SharedPreferences`，避免主线程阻塞触发 ANR。 |
| **主体 UI（列表/K 线）** | Android View / XML + `Fragment` + `RecyclerView` + 自定义 `Canvas` View | 命令式原生树（Flutter 里几乎不会直接写） | View 是**有状态的可变对象树**，不是 Flutter 那样每帧重建不可变 Widget。`Fragment` 有**两套生命周期**（Fragment 实例 vs `viewLifecycleOwner`），收集 `Flow` 必须绑 `viewLifecycleOwner` 否则必然内存泄漏或重复订阅！ |
| **声明式局部 UI** | Jetpack Compose（通过 `ComposeView` 嵌在 Fragment 内） | Flutter Widget 树 | Compose 的 `@Composable` 函数与 Flutter `build()` 很像，但它是靠**快照状态读取追踪（Snapshot）做局部重组（Recomposition）**，而不是靠 `setState` 整棵子树重跑；且嵌入 Fragment 时必须设置组合释放策略。 |
| **多模块构建** | Gradle 多模块（`:app` / `:core:*` / `:feature:*`） | Dart monorepo 多 package（Melos） | Gradle 模块既是**代码可见性边界**（`internal` 只在模块内可见），也是**增量编译与缓存边界**；依赖写 `implementation` 还是 `api` 会直接决定改一行代码触发多少模块重编。 |

---

## 2. Flutter 工程师转 Android 最容易踩的 5 个直觉坑

在 Review 代码或排查 Bug 时，遇到以下 5 处务必慢下来核对：

1. **以为页面退出就自动停止监听**
   - Flutter 里 `State.dispose()` 会清掉 controller/subscription；Android Fragment 进后台栈（被另一个 Fragment 盖住）时，**Fragment 实例没死，但它的 View 已经被销毁了**！
   - **Review 要点**：Fragment 里收集 `StateFlow` 必须用 `viewLifecycleOwner.lifecycleScope.launch { viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) { ... } }`，绝对不要直接用 `lifecycleScope.launch`（不带 `viewLifecycleOwner` 和 `repeatOnLifecycle`）。
2. **把“旋转屏幕不丢状态”当成“杀进程不丢状态”**
   - Flutter 常见误区是把草稿放内存 Bloc/Provider 里就以为安全了；Android 切后台内存吃紧时系统会直接杀进程，再切回来系统会按导航栈重建 Activity/Fragment，但**内存里的 `ViewModel` 和 `AppContainer` 全是全新空的**。
   - **Review 要点**：交易草稿走 `SavedStateHandle`，已点击提交的 `clientOrderId` 必须落盘 Room `pending_orders`。
3. **以为 `suspend` 函数天生就在后台线程跑**
   - Dart 的 `async` 默认仍在主 Isolate，耗时计算要显式 `Isolate.run`；Kotlin 的 `suspend` 只是**可挂起**，具体跑在哪个线程由调用上下文和 `withContext(Dispatchers.IO/Default)` 决定（`viewModelScope` 默认在主线程 `Dispatchers.Main.immediate` 启动！）。
   - **Review 要点**：网络/磁盘/JSON 解析/K 线大计算必须在内部显式切到 `Dispatchers.IO` 或 `Dispatchers.Default`（主线程安全原则），绝不能在主线程做同步磁盘 I/O。
4. **把 `RecyclerView` 刷新想成 Flutter `ListView.builder`**
   - 直接 `notifyDataSetChanged()` 会导致整屏闪烁、丢掉点击态和掉帧。
   - **Review 要点**：高频行情列表必须走 `ListAdapter` + `DiffUtil.ItemCallback`（按稳定 `instrumentId` 判同），并通过 `getChangePayload` 只局部刷新变动的价位/涨跌字段。
5. **忽略 Android 的 R8 Release 混淆裁剪**
   - Flutter Release 是 Dart AOT，很少因为“反射字段名被改掉”导致线上解析失败；Android Release 默认开 R8，会改类名/字段名甚至裁掉看似没调用的代码。
   - **Review 要点**：所有网络/存储模型使用 `@Serializable`（编译期生成），并定期打 Release 包实测核心路径与 `mapping.txt` 还原。

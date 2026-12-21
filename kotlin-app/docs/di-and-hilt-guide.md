# DI 选型说明：显式作用域容器与 Hilt 对照

本文件解释海港 Android 工程为什么选择**显式手写作用域容器（`AppContainer` + `SessionContainer`）**（见 [架构方案 ADR-02](../../docs/android/product/architecture.md#1-核心架构决策记录adr)），同时系统拆解 Android 工业界最常见的 **Hilt** 到底在做什么、两者如何一一对应，以及真实团队何时该上 Hilt。

---

## 1. 先对齐本质：DI（依赖注入）真正解决什么问题？

不论在 Flutter（`Provider` / `Riverpod` / `get_it`）还是 Android（手写容器 / `Hilt` / `Koin`），DI 解决的从来不是“省几行 `new` 代码”，而是三件事：

1. **依赖倒置与可测试性**：`WatchlistViewModel` 只依赖 `MarketRepository` 接口，不自己 `new OkHttpClient()`；写单测时可以把真实网络换成可控的 `FakeMarketRepository`。
2. **依赖装配集中管理**：所有对象的构造顺序、共享关系在一个地方可见，而不是散落在十几个 Fragment 里互相传参。
3. **明确的作用域生命周期（最核心！）**：
   - `OkHttpClient` 应该全局活一份（**AppScope**）；
   - 登录后的 `AuthTokenProvider`、私有仓库、私有协程树应该随登录创建、**退出或切账号时整棵销毁**（**SessionScope**）；
   - 页面状态应该随导航目的地销毁（**ScreenScope**）。

---

## 2. 本工程方案：显式 `AppContainer` + `SessionContainer`

本工程不引入 Hilt 注解处理器，直接用纯 Kotlin 代码写出两级容器：

```text
HarborApplication
 └── AppContainer（进程级单例：OkHttpClient、ConnectivityMonitor、DataStore、PublicWsCoordinator）
      └── SessionManager（持有 MutableStateFlow<SessionState>）
           ├── Guest（游客态：无私有会话容器）
           └── Authenticated(sessionId, SessionContainer)
                ├── sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                ├── AuthTokenProvider（绑定当前 sessionId）
                ├── WatchlistRepository / AccountRepository / OrderRepository
                └── OrderRecoveryCoordinator
```

### 为什么它最适合现阶段的海港工程？

- **零黑盒，Review 成本最低**：点开 `AppContainer.kt` 和 `SessionContainer.kt` 两个文件，所有对象的依赖关系、初始化先后（配合冷启动 DAG）和切号回收逻辑 100% 肉眼可见，不需要在 `build/generated/ksp/` 里翻生成代码。
- **切账号硬隔离极其直观**：退出或切换账号时，`SessionManager` 只需 `oldSession.close()`（内部调用 `sessionScope.cancel()` 并释放私有订阅）再构造新的 `SessionContainer(newSessionId)`。谁死了、谁新建了，打一个断点就能验证。
- **零编译期注解处理开销**：少一层 KSP/Dagger 注解生成，增量编译更轻快，报错信息直接是标准 Kotlin 编译错误而不是晦涩的 Dagger 依赖图报错。
- **架构纪律完全不打折**：模块间依然严格依赖 `:core:model` 的接口，只有在 `:app` 组合根（Composition Root）才把具体实现装配在一起。

---

## 3. Hilt 到底是什么？与手写容器的逐项对照

**Hilt** 是 Google 基于 **Dagger** 封装的 Android 官方推荐 DI 框架。它的本质是：**在编译期（KSP/KAPT）扫描你的注解，自动帮你生成类似 `AppContainer` 和 `ViewModelFactory` 的样板 Java/Kotlin 代码**，零运行时反射开销。

如果你以后去读大厂或存量 Android 工程，记住下面这张对照表，就能瞬间把 Hilt 代码翻译回你熟悉的手写容器心智：

| 概念 / 问题 | 本工程显式容器 | Hilt 对应写法 | Hilt 背后实际生成的东西 |
| --- | --- | --- | --- |
| 根容器入口 | `HarborApplication` 持有 `AppContainer` | `@HiltAndroidApp class HarborApplication` | 编译期生成 `SingletonComponent`，挂在 Application 上 |
| 全局单例 | `AppContainer` 里的 `val okHttpClient by lazy` | `@Singleton` + `@InstallIn(SingletonComponent::class)` | 在 `SingletonComponent` 里用双重检查锁缓存单例 |
| 教框架如何构造第三方类（如 OkHttp） | 在 `AppContainer` 里直接写构造代码 | `@Module` + `@Provides fun provideOkHttp(): OkHttpClient` | 生成工厂方法调用你的 `@Provides` 函数 |
| 接口绑定实现类 | `val repo: MarketRepo = MarketRepoImpl(...)` | `@Module` + `@Binds abstract fun bindRepo(impl: MarketRepoImpl): MarketRepo` | 编译期直接将接口指向实现类，不额外生成包装调用 |
| 把依赖塞进 Activity / Fragment | `Fragment` 从宿主拿 `AppContainer` + `ViewModelFactory` | `@AndroidEntryPoint class DetailFragment` | 字节码插桩/生成父类，在 `onAttach` 时自动注入字段与 ViewModel 工厂 |
| 构造带参数的 ViewModel | 显式写 `ViewModelProvider.Factory` | `@HiltViewModel class DetailViewModel @Inject constructor(...)` | 自动生成 `ViewModelFactory` 并自动注入 `SavedStateHandle` |
| **登录会话级作用域（切账号销毁重建）** | **`SessionContainer` 普通类，切号 `cancel()` 后 `new` 一个新的** | **需自定义 `@DefineComponent` + `EntryPoint` 手动管理 Component 引用** | **即便用了 Hilt，自定义 Session 作用域仍需手写生命周期管理器**（Hilt 内置只有 Singleton / ActivityRetained / ViewModel / Activity / Fragment，没有内置 UserSession 作用域！） |

> **一个很重要的架构师认知**：上面最后一行是很多中级 Android 开发者都容易忽略的盲区——Hilt 并没有内置“登录会话作用域”。在涉及频繁切账号、多账号隔离的金融/社交 App 中，哪怕全项目用了 Hilt，账号级容器通常也需要自定义 Component 配合显式重建，或者用类似本工程的显式 Session 管理器来保证强隔离。

---

## 4. 什么条件下应该从手写容器迁移到 Hilt？

遵循**按真实复杂度演进**的判断标准：

- **坚持手写容器的条件**（当前海港）：模块数在 10 个以内、核心对象图几十个、团队或个人优先追求**极高可读性、透明的冷启动顺序控制、以及直观的切号作用域管理**。
- **值得引入 Hilt 的条件**：多人并行开发的超大型工程（数十个 Feature 模块、上百个 ViewModel），手写 `ViewModelFactory` 与跨模块装配样板代码已经多到容易人为漏传参数、且团队成员均熟悉 Dagger/Hilt 编译报错排查。

**演进兼容性**：因为本工程所有类都坚持**构造函数注入（Constructor Injection）且面向接口编程**，未来如果真想切到 Hilt，几乎不需要改动任何业务类或仓库的内部逻辑，只需要给构造函数补上 `@Inject` 并把 `AppContainer` 拆成 `@Module` 即可。

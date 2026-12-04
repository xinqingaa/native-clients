# 00-3｜Android 应用层开发骨架：组件、UI 体系、Jetpack 与现代架构

在摸清 Android 系统底层运行机制以及 Kotlin 语言与协程并发后，迈入真实工程场景专题之前，还差一块最核心的中间拼图：**一个现代 Android 应用自身的代码骨架，究竟是如何组织组件、绘制画面、管住状态寿命并划分模块边界的？**

如果不先打通这一层，直接去读后续的冷启动隔离、列表局部刷新、Compose 混合栈或 Process Death 恢复，就会感觉概念突兀跳跃。本篇沿着**「`Context` 与四大组件宿主 → View 与 Compose 双 UI 运行骨架 → Jetpack 状态寿命与多模块架构 → 应用沙箱、后台约束与现代生态地图」**四层因果主线，把应用层底盘一次性铺平。

---

## 1. `Context` 体系与四大组件协作边界

桌面或后端程序通常有一个由开发者完全掌控的 `main()` 入口；而 Android 把应用拆成交互窗口、后台执行、事件响应与数据共享四大标准组件——它们必须在清单（或动态回调）中向系统登记，**全部由 `system_server`（AMS）跨 Binder 实例化并驱动生命周期，开发者严禁自己 `new Activity()` 或 `new Service()`**。

![Android Context 能力边界、Activity 交错时序与 Fragment 双生命周期](assets/00-3-components-and-lifecycle.svg)

### 1.1 `Context` 体系与能力边界

在源码底层，`Context` 采用装饰器模式包装了系统能力（真正干活的实现类是 `ContextImpl`）。`Application`、`Activity` 与 `Service` 虽然都继承自 `Context`，但携带的能力上下文与存活寿命完全不同，混用是客户端内存泄漏与崩溃的头号源头：

| `Context` 类型 | 寿命区间 | 独有能力 / 适用场景 | 绝对红线 |
| --- | --- | --- | --- |
| **`Application` Context** | 随应用进程创建直到进程被杀 | 读资源与配置、初始化 Room/DataStore/网络单例、启动 Service、发全局广播 | **不能用于弹出 `Dialog` 或做带页面主题的视图膨胀（inflate）**——它不归属任何窗口，也没有 `Activity` 级主题覆盖信息 |
| **`Activity` Context** | 随当前窗口创建与销毁 | 拥有独立 `Window` 与页面主题信息，负责渲染视图树、弹窗与页面跳转 | **严禁传给全局单例或长寿命异步回调**——页面关闭后若仍被 GC Root 拽住，整棵 View 树和里面的 Bitmap 会永久泄漏 |
| **`Service` Context** | 随后台组件运行区间生灭 | 访问系统服务、承载带通知栏的前台服务 | 同样无界面窗口，不能直接挂载页面级弹窗 |

### 1.2 `Activity`：窗口宿主、A→B 交错时序与任务栈

`Activity` 是用户唯一能直接看到并触摸到的交互壳子，内部绑定一个 `PhoneWindow` 和一棵以 `DecorView` 为根的视图树：

1. **看懂 A→B 跳转的真实交错时序（而不仅仅是背 7 个回调名）**：
   - 当页面 A 跳转到全屏页面 B 时，系统并不是等 A 彻底跑完 `onStop()` 再创建 B，而是严格执行：**`A.onPause()` → `B.onCreate()` → `B.onStart()` → `B.onResume()`（B 此时已完整亮相绘制上屏） → `A.onStop()`**。
   - **这条时序立下两条铁律**：第一，**`onPause()` 里绝不能做同步磁盘写盘、网络等待或锁竞争**，因为 B 的 `onCreate` 在等 A 的 `onPause` 返回，多卡 200ms 用户就会感知页面跳转卡顿；第二，真正重型的订阅释放（停止传感器、释放播放器、解绑长连接）与现场保存（紧接着触发的 `onSaveInstanceState`）统一放在 **`onStop()`**，此时用户已经看到了新页面 B，完全不会感到掉帧。
   - 当上方只弹出一个**半透明弹窗或进入分屏失焦**时，A 只走到 `onPause()`（仍可见但无焦点），并不会走 `onStop()`；真正退出或配置重建才走 `onDestroy()`。
2. **配置变更（Configuration Change）的默认销毁重建**：屏幕旋转、切换系统深浅色、更改系统字号或语言时，Android 默认销毁并重建整个 `Activity`（`onDestroy → onCreate`），以便重新从 `values-night`、横屏布局等资源目录匹配最精确的样式。这也是为什么不能把页面逻辑状态直接写在 `Activity` 字段里。
3. **任务栈（Task）与 4 种启动模式**：系统把顺序打开的 Activity 压入后进先出返回栈。除了默认的 `standard`（每次新建压栈）、消息推送常用的 `singleTop`（已在栈顶则复用并回调 `onNewIntent`）与极少使用的 `singleInstance`（全局独占任务栈），现代单 Activity 主壳标准配置为 **`singleTask`**——只要主壳已在栈内，再次拉起时系统会自动将其上方所有临时页面弹栈销毁，并把新参数交由 `onNewIntent` 处理。
4. **现代页面返回值协议**：带返回值的跨页面调用（选相册、申请权限）已彻底废弃老式 `startActivityForResult` + 脆弱的整数 `requestCode`，统一采用类型安全且天然兼容低内存进程重建的 **`ActivityResultContracts`**。

### 1.3 单 `Activity` + `Fragment` 与双生命周期铁律

早期每开一个新页面就建一个 `Activity` 既耗内存、切换又重，共享底部 5-Tab 导航栏极其麻烦。因此现代原生 View 架构普遍采用**「单 Activity（导航主壳）+ 多 Fragment（具体页面）」**，由 `FragmentManager` 管理内部页面事务与返回栈（BackStack）。

`Fragment` 事务有两类基础动作：`add + hide/show`（保留旧视图在内存，切换极快但常驻内存开销大）与 **`replace`（压入返回栈时销毁旧视图树省内存，弹出时重走建视图）**。在工业界主流的 `replace` 栈模式下，必须刻进本能的是 **`Fragment` 的双生命周期分离**：

- **Fragment 实例寿命（`lifecycleScope`）**：`onCreate()` → 真正出栈或宿主销毁时的 `onDestroy()`；
- **Fragment 视图寿命（`viewLifecycleOwner.lifecycleScope`）**：`onCreateView()` → 压入返回栈被新页盖住时的 `onDestroyView()`。

当页面 A 跳转到页面 B 并把 A 压入返回栈时，系统执行 A 的 `onDestroyView()` **拆掉视图树释放内存，但 A 的 Fragment 实例依然活在返回栈内存中**；按返回键回到 A 时，系统保留同一 Fragment 实例并再次回调 `onCreateView()`。这直接决定了写 Fragment 的两条铁律：

```kotlin
// 铁律 1：收集状态流必须绑定 viewLifecycleOwner + repeatOnLifecycle(STARTED)
override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
    viewLifecycleOwner.lifecycleScope.launch {
        viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.uiState.collect { render(it) }
        }
    }
}
// 铁律 2：onDestroyView() 必须把成员变量持有的 binding / adapter 置空，切断实例对旧视图树的强引用
```

如果误用 Fragment 自身的 `lifecycleScope.launch`，视图被销毁时订阅协程根本不会退出；每次进出返回栈还会**再开一条新协程叠在上面**，造成内存泄漏与重复渲染雪崩。

### 1.4 `Service`、`BroadcastReceiver` 与 `ContentProvider`

| 组件 | 核心定位 | 最易踩的误区与现代演进 |
| --- | --- | --- |
| **`Service`** | 脱离具体界面运行的后台能力组件（`startService` 独立运行 vs `bindService` 与调用方绑定共生） | **最大误区：以为 `Service` 自动运行在后台线程**——错！所有四大组件生命周期回调默认全部跑在主线程，耗时任务不手动切线程在 20 秒就会触发 ANR。Android 8+ 严禁应用退后台后长期跑纯后台服务，用户强感知任务（播放、导航）须升格为挂常驻通知的**前台服务（Foreground Service）**；可延迟必达的异步任务（日志、同步）统一改用 **`WorkManager`**。 |
| **`BroadcastReceiver`** | 跨组件、跨进程事件收发入口（清单静态注册 vs 代码动态注册） | `onReceive()` 跑在主线程且限时约 **10 秒**。Android 8+ 禁止在清单静态注册大多数隐式系统广播，防止某个系统事件同时拉起几十个 App 引发唤醒雪崩；监听网络变更改用 `ConnectivityManager.NetworkCallback`，应用内通信改用 `Flow`。 |
| **`ContentProvider`** | 基于统一 `content://` URI 与权限授权的跨进程数据与文件共享协议 | 跨应用分享文件禁止传裸路径 `file://`（Android 7+ 直接抛 `FileUriExposedException`），须由 **`FileProvider`** 授予临时读写 URI 权限。**冷启动暗坑**：所有清单合并进来的 `ContentProvider.onCreate()` 会**早于 `Application.onCreate()`** 在主线程同步执行，第三方库常借此无感自启从而悄悄拖慢首帧。 |

---

## 2. Android 双 UI 体系基础：View / XML 与 Jetpack Compose

搞定页面壳子后，接下来要理清状态如何变成屏幕像素、触摸输入又如何回传给业务逻辑。现代 Android 同时存在两套 UI 体系，它们并非新旧简单替换，而是基于完全不同的渲染与更新哲学。

![Android 双 UI 体系：View 命令式骨架 vs Jetpack Compose 声明式管线](assets/00-3-ui-view-and-compose.svg)

### 2.1 View / XML 命令式体系完整链路

1. **窗口到视图树的桥梁**：每个 `Activity` 内部持有一个 `PhoneWindow`（管理标题栏与背景），其根容器是一个叫 `DecorView` 的帧布局，业务 XML 布局就塞在它的 `content` 槽位里。而真正连接系统 `WindowManagerService` 与 `Choreographer`、负责发起绘制遍历和接收触摸输入的核心引擎，叫做 **`ViewRootImpl`**。
2. **`measure → layout → draw` 三步曲与 `MeasureSpec`**：每当一帧需要刷新，视图树从根向下走三遍流水线：
   - **`measure`（算尺寸）**：父容器把自己的剩余空间要求和子 View 的 `LayoutParams` 合成一个 32 位压缩整数 **`MeasureSpec`**（含三种模式：`EXACTLY` 精确固定值、`AT_MOST` 不能超过的最大上限、`UNSPECIFIED` 无约束自由测量），自顶向下递归算出每个控件的测量宽高；
   - **`layout`（定位置）**：父容器根据测量结果和对齐规则，逐层调用子控件的 `layout(l, t, r, b)` 钉死四个边界坐标；
   - **`draw`（录指令）**：在硬件加速下，CPU 并非逐像素画进位图，而是把绘制命令录制成硬件加速的 `DisplayList`（`RenderNode`），随后同步给独立的 `RenderThread` 驱动 GPU 光栅化。
   - **关键性能分水岭**：只改颜色或文字且控件尺寸不变时，调 **`invalidate()`** 仅重录绘制阶段（轻量）；一旦修改宽高或结构调用 **`requestLayout()`**，会沿着视图树一路向上标脏直到 `ViewRootImpl`，把整条链路的 `measure` 和 `layout` 重跑一遍（代价高昂）。
3. **U 型触摸事件分发责任链（手势冲突的底层物理协议）**：用户手指触碰屏幕后，一轮事件流（`ACTION_DOWN` → 多次 `ACTION_MOVE` → `ACTION_UP` 或 `ACTION_CANCEL`）遵循清晰的 **U 型传递链**：
   - **自顶向下问询**：`Activity.dispatchTouchEvent` → 外层 `ViewGroup.dispatchTouchEvent`（先询问 `onInterceptTouchEvent`，若不拦截则往下传）→ 叶子 `View.onTouchEvent`；
   - **自底向上冒泡**：如果叶子 View 在 `onTouchEvent` 返回 `false`（不消费），事件逐层回吐给父容器的 `onTouchEvent` 兜底处理；
   - **必须记住的三条分发规律**：(a) **`ACTION_DOWN` 决定本轮手势归属**——如果某控件在 `DOWN` 时返回 `false`，同一轮后续的 `MOVE`/`UP` 系统根本不会再发给它；(b) **半路抢夺补发 `ACTION_CANCEL`**——若外层 `ScrollView` 在 `DOWN` 时放行给了内部控件，但在几个 `MOVE` 后判定用户在纵向滚动、从 `onInterceptTouchEvent` 返回了 `true`，系统会立刻给内部子控件补发一次 `ACTION_CANCEL` 通知它清理按压态与速度追踪，随后的移动全部交由父容器独占；(c) **子控件主动锁流**——自定义横向控件一旦检测出明确横向拖动，须调用 **`parent.requestDisallowInterceptTouchEvent(true)`** 让父容器停止拦截本轮手势。
4. **`ViewBinding` 与 `RecyclerView` 五角色解耦**：
   - `ViewBinding` 为每个 XML 自动生成类型安全的绑定类，编译期保证控件 ID 存在与可空性，彻底取代运行时易空指针的 `findViewById`；
   - `RecyclerView` 是长列表核心底座，把早年耦合在一起的列表能力解耦为五个专职角色：`LayoutManager`（管排版、方向与触发回收）、`Adapter`（数据到视图的桥梁）、`ViewHolder`（缓存子控件引用免去重复查找）、`ItemDecoration`（分割线与吸顶装饰）与 `ItemAnimator`（增删移动动画）。依靠“滑出视口回收壳子 → 滑入新位置复用重绑”机制，避免滑动过程中不断在主线程解析膨胀（`inflate`）新 XML 导致掉帧。

### 2.2 Jetpack Compose 声明式体系基础

Jetpack Compose 放弃了“先从 XML 膨胀出一棵可变控件树，再命令式调用 `tv.text = ...` 修改局部属性”的路径，转向现代声明式范式：**`UI = f(State)`**。

1. **三阶段执行模型**：每当状态变动需要更新画面时，Compose 依次经过 **组合（Composition）**（运行 `@Composable` 函数产出或更新节点树描述）→ **布局（Layout）**（强制单遍测量原则，子组件只允许测量一次以防深度嵌套出现 $O(2^N)$ 指数级测量爆炸）→ **绘制（Drawing）**（把节点直接画到底层画布）。
2. **状态提升、`remember` 与 `Snapshot` 局部重组**：
   - **状态提升（State Hoisting）**：让 `@Composable` 尽量无状态——父级把只读状态往下传，子组件只把点击/输入回调往上浮，确保单向数据流与极佳的可预览性；
   - **`remember` vs `rememberSaveable`**：`@Composable` 函数随时可能被重组重新执行，必须用 `remember` 把临时局部变量存进当前组合槽位中才不会每次被重置；而需要跨屏幕旋转与 Process Death 保留的轻量 UI 状态（如折叠态、搜索框草稿）则用 `rememberSaveable` 自动接通 `Bundle`；
   - **与 Flutter 的本质直觉差异**：虽然代码长得和 Flutter `Widget.build()` 很像，但 Flutter 调 `setState` 通常会重新执行整个对应 `Element` 节点的 `build()` 产出新的不可变 Widget 树；而 Compose 编译器结合运行期 **`Snapshot` 快照系统**，精确追踪到“哪一小块可组合作用域读取了哪个 `State`”。状态变化时只定向唤醒读取了它的最小作用域发生**局部重组（Recomposition）**，参数没变的兄弟和子节点直接智能跳过：

```kotlin
@Composable
fun OrderSubmitBar(priceText: String, canSubmit: Boolean, onSubmit: () -> Unit) {
    Column {
        Text(text = priceText) // priceText 变时仅定向重组这一小块作用域
        Button(enabled = canSubmit, onClick = onSubmit) { Text("确认下单") }
    }
}
```

3. **副作用边界（为什么不能在 `@Composable` 体里直接发网络请求）**：组合函数可能因为重组一秒钟运行数十次，甚至在并行/推测执行中途被丢弃。所有修改外部世界或启动异步协程的动作（如埋点曝光、进入页面触发一次性弹窗、注册监听）必须收拢进受组合生命周期保护的副作用 API：**`LaunchedEffect(key)`**（进入组合时开启协程，退出组合或 `key` 改变时自动取消重启）、**`DisposableEffect(key)`**（用于需要成对注销的系统监听，强制要求写 `onDispose`）以及采集流的标准入口 **`collectAsStateWithLifecycle()`**。

### 2.3 为什么生产级工程长期处于 View + Compose 混合共存？

中大型原生工程几乎不会在存量项目上“一刀切全面重写”，而是让两套体系各打各的强项：
- **View / XML 的不可替代区**：需要极致掌控 `DiffUtil` + Payload 局部微刷新的高频列表（`RecyclerView`）、每秒 60–120 帧零分配自定义绘制的金融 K 线/复杂手势图表（`Canvas`）、以及硬件图层直出的全屏视频播放器（`SurfaceView`）；
- **Jetpack Compose 的高杠杆区**：状态联动极复杂的表单、带实时倒计时与多步状态机的确认抽屉、设置页与设计系统组件复用——把命令式下极易漏改的几十个 `visibility = GONE/VISIBLE` 收拢成清晰的声明式状态映射。

两者在混合栈中如何守住单一导航宿主、组合释放与深浅色主题同步，将在后续的渲染管线与混合栈专题中深入展开。

---

## 3. Jetpack 架构套件、UDF 状态流与多模块工程骨架

有了组件宿主与渲染体系，应用一旦长到十几个页面和几十个接口，最紧迫的问题就变成：**状态放哪里才不会在旋转或杀进程后失踪？多个异步回调同时回来怎么防止覆盖打架？模块怎么拆才能避免网状耦合和编译雪崩？**

![Android 现代应用分层架构、UDF 单向数据流与 Gradle 多模块拓扑](assets/00-3-modern-architecture-layers.svg)

### 3.1 状态寿命三件套：`Lifecycle`、`ViewModel`、`SavedStateHandle`

这是 Android 最具平台特色、也是从前端或跨端转型时最容易漏测的一套寿命边界：

| 组件 | 存活原理与寿命边界 | 后台进程被杀（Process Death）后 | 应该承载什么 |
| --- | --- | --- | --- |
| **`Lifecycle`** | 标准状态机观察者，精准感知组件 `CREATED`/`STARTED`/`RESUMED`/`DESTROYED` | 随新进程宿主重新从头触发 | 控制流收集的自动启停、动画/定位/传感器的按可见性启停 |
| **`ViewModel`** | 同进程内屏幕旋转等配置变更时，借 `Activity.NonConfigurationInstances` 在堆内存中原封不动交接给新实例 | **瞬间归零消失**（新进程会重新构造一个空 `ViewModel`） | 完整内存列表、实时聚合 `StateFlow`、页面协调协程；**严禁持有 `View` / `Activity`** |
| **`SavedStateHandle`** | 退后台 `onStop` 前后经 `Bundle` + `Binder` 序列化拷贝进 `system_server` 内存暂存 | **跨新进程自动灌回重生**（但受 `00-1` 所讲 1MB Binder 共享上限严格约束） | 恢复锚点：当前 Tab、筛选条件、滚动位置、输入草稿、关键实体 ID 与截止时间戳 |

### 3.2 官方分层、UDF 单向数据流与返回分发

现代 Android 架构指南收敛出清晰的职责分层与单向数据流：

- **UI 层（Screen + `ViewModel`）**：界面只负责“消费不可变 `UiState` 渲染画面 + 把用户操作封装为显式 `Action` 发给 `ViewModel`”，绝不直接碰数据库或网络库；
- **Domain 层（按需引入）**：只有当某个复杂业务规则需要跨多个 `Repository` 编排或在多处复用时，才抽取独立 `UseCase`；简单 CRUD 页面直接由 `ViewModel` 调 `Repository`，拒绝为了形式分层制造大量只做一行透传的空壳类；
- **Data 层（`Repository` + 数据源，SSOT 单一事实源）**：由 `Repository` 统一整合本地持久化（Room/DataStore）与远端网络数据源，对外暴露单一权威流，保证全应用不同页面看到的数据永远出自同一真相源。

在状态建模上，推荐用密封类型把所有合法状态封死在编译期，同时注意**把“持久状态”与“一次性事件（Toast 提示、导航跳转）”区分开**——把一次性弹窗塞进普通 `StateFlow` 布尔字段，屏幕旋转重订阅时会再弹一次，必须按独立事件通道或“带唯一 ID 的状态消费项”处理：

```kotlin
sealed interface OrderConfirmState {
    data object Loading : OrderConfirmState
    data class Ready(val priceCents: Long, val quantity: Int, val submitting: Boolean) : OrderConfirmState
    data class Failed(val reason: String, val retryable: Boolean) : OrderConfirmState
}
```

而在多页面与弹出层共存的导航结构中，系统返回手势/返回键统一由 **`OnBackPressedDispatcher`** 分发：Fragment 返回栈与 Compose 的 `BackHandler` 都注册在同一个宿主调度器上，按后进先出优先级抢占；只有当确认抽屉处于显示状态时才激活拦截关闭弹层，普通状态则直接放行交由单 Activity 下的 Fragment 多 Tab 返回栈处理，从源头避免两套返回逻辑互相打架。

### 3.3 依赖装配直觉：显式作用域容器 vs Hilt

中大型客户端绝对不能靠满天飞的全局 `object` 单例管理数据库、网络与用户信息——一旦遇到**用户退出或切换账号需要整棵销毁旧用户内存态与在途协程**，或者**单元测试需要替换假数据仓库**，全局静态单例就会变成最顽固的污染源。解决之道是按寿命显式划分**作用域容器**：

- **显式手写作用域容器（如进程级 `AppContainer` + 登录态 `SessionContainer`）**：靠普通构造函数逐层传递接口实例。所有对象何时创建、谁依赖谁、切账号时如何调用 `SessionScope.cancel()` 整棵销毁，在两个容器文件里肉眼一目了然，零注解代码生成黑盒，极其适合深度掌握原理与高效 Code Review。
- **编译期 DI 框架（如 Hilt / Dagger）**：通过 `@Inject`、`@Singleton` 等注解在编译期自动生成装配图，适合动辄几十个业务模块、上百个 `ViewModel` 的大型多团队协作以消除手工工厂样板代码，代价是增加了 KSP/APT 编译耗时、堆栈排查绕弯以及跨作用域边界容易被注解隐藏。

### 3.4 Gradle 多模块工程拓扑

随着业务膨胀，把全部代码塞进单个 `:app` 模块会引发两个灾难：任意界面改一行就触发整仓重编，且页面间互相随手引用形成死锁网。工业界标准采用严格的三层单向模块拓扑：

- **`:app`（装配与宿主壳）**：只做 `Application` 初始化、顶层容器装配、冷启动依赖编排与跨 Feature 导航路由协调；
- **`:feature:*`（平级业务模块）**：如行情、社区、交易、账户。**硬红线：Feature 模块之间严禁直接互相依赖**！例如社区页点击某个标的跳转详情，或者详情页点击下单触发登录并续接原动作，只能通过 `:core:model` 声明的路由契约接口交由 `:app` 路由协调器中转；
- **`:core:*`（稳定基础设施）**：如 `design`、`network`、`storage` 与纯 Kotlin JVM 库 **`:core:model`**（不依赖任何 Android SDK，确保核心领域计算、金额与序号校验能以毫秒级在本地 JVM 跑完单测）。

配合模块边界，必须守好两条 Gradle 工程纪律：模块内部实现类统一标为 **`internal`** 防止跨模块误用；在依赖声明里默认使用 **`implementation`** 把三方库隐藏在模块内部，绝不随手写成 **`api`**——一旦底层依赖改用 `api` 暴露出去，不仅破坏封装，更会导致底层库微小改动沿传递链一路击穿，让所有上游模块丧失增量编译缓存全量重编。

---

## 4. 应用沙箱、系统权限、后台约束与主流生态地图

### 4.1 与操作系统打交道的三条硬边界

1. **应用沙箱与分区存储**：每个 App 在 `/data/data/<package>` 拥有隔离的内部私有存储（`filesDir` 存持久文件、`cacheDir` 存可随时被系统清理的临时缓存，免权限且随卸载彻底清空）。但一旦要访问用户相册、下载目录等外部公共区域，必须遵守 Android 10+ 推行的 **Scoped Storage（分区存储）**——通过 `MediaStore` 或系统文件选择器按授权 URI 访问，告别早期全盘 `WRITE_EXTERNAL_STORAGE` 裸路径读写。
2. **动态运行时权限与最小授权**：危险权限（相机、定位、通知等）不仅要在清单声明，更必须在业务真正触达的那一刻动态向用户解释并申请；架构上必须把“拒绝一次”和“勾选不再提示的永久拒绝（引导跳转系统设置）”作为正常业务分支设计，不能默认用户一定会点同意。
3. **后台执行约束（Doze 与 ROM 冻结）**：自 Android 6 引入 **Doze（低电耗打盹模式）** 与 App Standby，叠加各厂商 ROM 激进的后台冻结策略，应用退到后台几分钟后网络访问与普通定时器就会被系统强行截断。现代 Android 客户端早已放弃“双进程保活对抗系统”的旧思路，而是顺应平台约束：长连接与高频渲染**只在用户可见的前台活跃、退后台主动释放并在回前台时快速同步快照**；可延迟且要求跨重启必达的任务（如离线日志、同步）交给 **`WorkManager`**；用户明确感知且需要持续运行的任务（如语音播放、导航）才挂上通知栏升格为前台服务。

### 4.2 现代 Android 主流生态与后续场景导航图

下表将现代 Android 工程最核心的生态基建与其对应的底层问题收口在一起，指明每块基建在后续哪一篇高阶架构专题中展开深挖：

| 技术领域 | 工业界主流基建 | 解决什么基础问题 | 深入攻坚架构场景专题 |
| --- | --- | --- | --- |
| **网络与序列化** | OkHttp + Retrofit + `kotlinx.serialization` | 进程级连接池、WebSocket 长连接与零反射编译期序列化 | 01 实时网络、长连接保活与弱网恢复 |
| **启动、寿命与并发** | Coroutines + `ViewModel` + `SavedStateHandle` + Startup | 四层作用域防串写、冷启动 DAG 剪枝与 Process Death 恢复 | 02 并发调度、冷启动、组件生命周期与进程重建 |
| **渲染与混合 UI** | `RecyclerView` + 自定义 `Canvas` + Jetpack Compose | 16.6ms 帧预算、位掩码局部刷新、零分配绘制与混合栈边界 | 03 渲染管线、高频列表、自定义绘制与 Compose 互操作 |
| **图片与音视频** | Coil / Glide + Media3 (`ExoPlayer` + `SimpleCache`) | Bitmap 下采样内存治理与短视频大缓存队列 + 小播放器池 | 04 多媒体性能治理：大图内存与短视频秒开架构 |
| **本地持久化** | Room（SQLite WAL）+ DataStore + Keystore | 异步偏好、无损 Schema 迁移与金融级写前落盘查单闭环 | 05 本地持久化、Schema 迁移与金融级幂等恢复 |
| **稳定性与交付** | `StrictMode` + 心跳看门狗 + 多变体隔离 + R8 | 卡顿 ANR 监控左移、Debug 物理隔离、R8 瘦身与 `Retrace` 还原 | 06 稳定性治理与构建 R8 交付闭环 |
| **端侧 Native 计算** | CMake + NDK + JNI（C/C++ `.so`） | 跨语言成本模型、四种内存通道、`.so` 包体盲区与 `ndk-stack` | 07 跨语言 JNI 与端侧高性能计算权衡 |

---

## 5. 基础自检追问（含口述要点）

**1. 页面 A 跳转到全屏页面 B 时，系统的真实生命周期顺序为什么是 `A.onPause → B.onCreate/onStart/onResume → A.onStop`？这对业务代码分配在 `onPause` 还是 `onStop` 施加了什么硬约束？**

<details>
<summary>展开口述要点</summary>

- **系统交互因果**：系统必须先让当前栈顶的 A 让出输入焦点并暂停动画（`onPause`），然后立刻初始化并绘制新页面 B 直到用户看到 B 亮相（`B.onResume`），最后才在后台通知已被完全遮挡的 A 进入不可见态（`A.onStop`）。
- **硬约束**：`B.onCreate()` 一直在等 `A.onPause()` 返回才能启动。因此 **`onPause()` 只能做极轻量的暂停（甚至留空），绝不允许写同步写盘、网络等待或拿全局锁**；释放长连接订阅、关闭定位/播放器以及触发保存现场等重动作，应当留到用户已经看不见 A 时的 **`onStop()`** 执行。

</details>

**2. 在 Fragment 中收集 `StateFlow` 驱动界面时，为什么既不能直接用 `lifecycleScope.launch`，又必须记得在 `onDestroyView()` 把 `ViewBinding` 置空？**

<details>
<summary>展开口述要点</summary>

- **双生命周期分离根因**：当 Fragment 在单 Activity 返回栈中被新页面压入后台时，系统回调 `onDestroyView()` 销毁视图树节省内存，但 **Fragment 实例本身依然活在内存中**，此时 `lifecycleScope` 根本没有取消。
- **双重事故**：(a) 若成员变量还强引用着 `ViewBinding` 或 `Adapter`，存活的 Fragment 实例会死拽着整棵本该被 GC 的旧 View 树导致严重内存泄漏；(b) 若用 `lifecycleScope.launch`，视图销毁时订阅不会停，用户返回重走 `onCreateView()` 又会再开一条协程，进出一次栈多叠一层重复收集。
- **标准解**：一律绑定 `viewLifecycleOwner.lifecycleScope` 配合 `repeatOnLifecycle(STARTED)`，并在 `onDestroyView()` 置空视图引用。

</details>

**3. 把一个支持横向拖动和缩放的自定义控件放进纵向滚动页面里，在 U 型触摸事件分发链中，为什么“不在 `ACTION_DOWN` 一刀切禁止父拦截”，而是靠 `touchSlop` 方向仲裁与 `ACTION_CANCEL` 协作？**

<details>
<summary>展开口述要点</summary>

- **U 型链条特点**：事件从外层纵向父容器 `dispatchTouchEvent → onInterceptTouchEvent` 向下传递给子控件。若在 `ACTION_DOWN` 就立刻调用 `requestDisallowInterceptTouchEvent(true)`，用户手指落在图表区域想往下滑浏览整页内容时，外层页面会被彻底锁死。
- **正常协作路径**：`DOWN` 时只记下起点坐标并放行；等手指移动越过系统阈值 `touchSlop` 再算斜率：若是横向主导拖动或双指缩放，才调用 `requestDisallowInterceptTouchEvent(true)` 锁定本轮事件流直到 `UP`；若是纵向滑动则放行让父容器拦截——此时系统会给子控件补发一次 **`ACTION_CANCEL`**，子控件收到它时干净清除按压态与速度追踪即可。

</details>

**4. `ViewModel`、`SavedStateHandle` 与本地磁盘持久化各自防止什么数据丢失？在多模块工程里把底层模块的 `implementation` 随手写成 `api`，又会触发什么工程连锁问题？**

<details>
<summary>展开口述要点</summary>

- **三层状态防线**：`ViewModel` 借同进程 `NonConfigurationInstances` 抗屏幕旋转等配置变更，但后台被系统低内存回收（Process Death）时会全量归零；`SavedStateHandle` 经 `Bundle` + Binder 暂存在 `system_server` 抗杀进程，但受共享 1MB 上限限制只能存 ID/草稿等轻量锚点；涉及登录态或未决交易等绝不可丢的事实必须提前落盘 Room/DataStore/Keystore。
- **`implementation` 滥用成 `api` 的后果**：把底层传递依赖直接暴露给全链路所有上游模块。不仅破坏封装让上层能绕过门面直调内部三方库，更会击穿 Gradle 编译隔离——底层只要改一个公开签名，整条传递链上的所有业务模块全部丧失增量缓存被迫重新编译。

</details>

---

### 前置与延伸阅读

三篇基础底座（[00-1 系统底座与工具链](00-1-android-fundamentals.md) → [00-2 Kotlin 语言与协程并发](00-2-kotlin-language-and-coroutines.md) → 本篇 `00-3`）已形成从 Linux/ART 底层到应用组件、双 UI 体系与多模块架构的完整认知闭环。接下来可按以下顺序推进高阶工程场景专题：

- [01 实时网络、长连接保活与弱网恢复](01-realtime-network-and-ws.md)
- [02 并发调度、冷启动、组件生命周期与进程重建](02-concurrency-lifecycle-and-process-death.md)
- [03 渲染管线、高频列表、自定义绘制与 Compose 互操作](03-rendering-lists-and-compose-interop.md)
- [04 多媒体性能治理：大图内存与短视频秒开架构](04-media-images-and-short-video.md)
- [05 本地持久化、Schema 迁移与金融级幂等恢复](05-storage-migration-and-consistency.md)
- [06 稳定性治理与构建 R8 交付闭环](06-stability-and-r8-delivery.md)
- [07 跨语言 JNI 与端侧高性能计算权衡](07-cross-language-jni-and-native-compute.md)

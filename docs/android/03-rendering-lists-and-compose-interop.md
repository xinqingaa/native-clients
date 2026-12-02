# 03｜渲染管线、高频列表、自定义绘制与 Compose 互操作

客户端用户体验最直接的标尺是流畅度——列表滑起来是否跟手、高频数据跳动时是否闪烁、复杂图表拖动时是否掉帧、混合页面切深浅色是否撕裂。要系统性治理这些问题，不能靠“加个缓存”或“少写点布局”的直觉碰运气，必须从 **Android 帧渲染管线、列表局部刷新与手势仲裁、自定义 Canvas 零分配绘制，以及 View/Compose 混合边界** 四个层面建立清晰认知。

> **前置基础回查**：理解“为什么主线程耗时和同步屏障会导致掉帧”以及“为什么 `onDraw` 分配对象会触发 GC 卡顿”，可先回查 [00-2 Android 平台底座](00-2-android-platform-fundamentals.md#3-主线程消息循环loopermessagequeuehandler-与同步屏障)。

---

## 1. Android 帧渲染管线与掉帧（Jank）的本质

在 60Hz 屏幕上，每一帧的总预算只有 **16.6ms**（120Hz 高刷屏更是压缩到 **8.3ms**）。一帧画面从代码状态变成屏幕像素，需要跨过两个进程与两条线程的接力：

![Android 帧渲染管线总览](assets/03-overview-render-pipeline.svg)

1. **VSync 节拍与 `Choreographer`**：显示硬件每 16.6ms（或 8.3ms）发出一次 VSync 脉冲。当业务代码调用 `invalidate()` 或 `requestLayout()` 时，`ViewRootImpl` 并不会立刻重绘，而是往主线程 `MessageQueue` 插入一个**同步屏障**并向 `Choreographer` 预约下一拍 VSync 异步回调，确保绘制任务能跳过普通业务消息优先出队。
2. **UI 主线程（`ViewRootImpl`）**：VSync 到达后，主线程在同一帧内依次执行 **输入事件（Input）→ 动画（Animation）→ 视图遍历（Traversal：`measure` 算尺寸 / `layout` 定位置 / `draw` 录指令）**。注意现代 Android 的 `draw()` 并不是用 CPU 逐像素画图，而是把绘制指令录制成硬件加速的 `DisplayList`（`RenderNode`）。
3. **`RenderThread` 与 GPU**：录制完成后，主线程与独立的 **`RenderThread`** 经过一个极短的 `Sync` 同步点，把变动的 `RenderNode` 与位图纹理上传给 `RenderThread`；之后主线程立刻解放，由 `RenderThread` 驱动 Skia / HWUI 将命令提交给 GPU 光栅化。
4. **`SurfaceFlinger` 合成上屏**：系统合成服务在下一拍 VSync 到来前，将应用窗口缓冲、状态栏、输入法等多个图层交给硬件合成器（HWC）或 GPU 合成，最终呈现到屏幕。

**掉帧（Jank）的时间账非常透明**：假设 60Hz 屏幕下这一帧只剩 16.6ms，如果主线程在 `measure/layout`（例如深层嵌套 `ConstraintLayout`/`LinearLayout` 多次二次测量）花掉了 11ms，`RenderThread` 上传大纹理又花了 8ms，合计 `19ms > 16.6ms` 错过 VSync 截止点，显示缓冲来不及交换，屏幕只能把上一帧再多显示 16.6ms——用户肉眼立刻感受到“顿了一下”。

### 用 `FrameMetrics` 量化帧率，而不是凭肉眼感觉

从 Android 7.0（API 24）起，系统提供 `Window.OnFrameMetricsAvailableListener`，可以在独立后台 `HandlerThread` 上无侵入采集每一帧的精确耗时拆解（如布局测量耗时、绘制录制耗时、同步耗时、GPU 命令提交耗时）。工程实践中通常维护一个最近 120 帧的滑动窗口，持续观测 **慢帧比例（`> 16.6ms` 占比）** 与 **P95 帧耗时**，作为高频刷新与列表优化前后同条件 A/B 对照的客观基线。

---

## 2. 高频列表刷新与自定义 Canvas 零分配绘制

看清了 16.6ms 的帧时间账后，就能精准定位移动端最容易击穿帧预算的两个“耗电大户”：**高频局部刷新的长列表（`RecyclerView`）**，以及**密集重绘、带多手势交互的自定义画布（`Canvas`）**。

### 2.1 高频更新场景下的 `RecyclerView` 治理

当列表既要支持用户快速滚动，又要承接每秒十几次的实时字段更新时，最容易踩两个坑：**整行闪烁**和**滑动掉帧**。

- **四级缓存的真实命中顺序**：当列表滚入一个新位置时，`RecyclerView` 会按 `Scrap`（本帧布局内临时拆下的屏内视图）→ `CachedViews`（刚滑出屏幕的最近几项，保留原始数据，滚回来**直接复用、连 `onBindViewHolder` 都省了**）→ `ViewCacheExtension`（自定义扩展）→ `RecycledViewPool`（只保留壳子、需要重新 `onBind`，但省去了昂贵的 XML `inflate`）依次查找，全部未命中才被迫 `onCreateViewHolder` 创建新视图。因此遇到“外层列表嵌套内层网格/横滑列表”的异构流时，把内层多个 `RecyclerView` 绑定到同一个共享 `RecycledViewPool` 并调大对应 `viewType` 容量，能立竿见影消除滑出新卡片时的卡顿。
- **为什么裸调 `notifyItemChanged` 会闪烁，而整数位掩码 Payload 不会？** 很多人以为闪烁只是重绘慢，其实根因在 `DefaultItemAnimator`：当没有传 Payload 时，`DefaultItemAnimator` 默认 `supportsChangeAnimations = true`，它为了做旧内容到新内容的交叉淡入淡出动画，会**额外拉出第二个 `ViewHolder` 同时做透明度渐变**——在每秒刷新多次的列表里，整行文字和图片就会疯狂闪烁！而在 `DiffUtil.ItemCallback.getChangePayload` 中返回一个紧凑的 **整数位掩码（`Int` bitmask，零装箱集合分配）** 后，动画器知道这是“就地局部更新”，直接复用当前 `ViewHolder` 调用三参 `onBindViewHolder(holder, pos, payloads)`：仅当价格位为 1 才改价格 `TextView`，仅当走势位为 1 才刷迷你折线图，其余静态字段与图标纹丝不动。

![RecyclerView 局部刷新复用与自定义 Canvas 手势冲突仲裁](assets/03-recyclerview-canvas-gestures.svg)

### 2.2 自定义 Canvas 的两条生死线：零分配 `onDraw` 与手势仲裁

对于专业图表（K 线、分时、热力图、自定义波形）这类高频重绘控件，标准布局组件无法胜任，必须下沉到自定义 `View.onDraw(canvas)`：

1. **`onDraw` 严格零临时对象分配**：`onDraw` 在拖动、缩放或高频推送时每秒可被调用 60–120 次。如果在 `onDraw` 里随手 `Paint()`、`Path()`、`RectF()`、`DecimalFormat()` 或做集合 `map/filter` 生成临时 `List`，会瞬间制造大量短命对象，频繁触发 ART 年轻代 GC 抢占帧预算。正确写法是：**所有 `Paint` / `Path` / 原始数组缓冲区（`FloatArray`）全部预分配为成员变量复用**；指标计算全部放在 `Dispatchers.Default` 后台线程用原始数组算完再一次性提交给视图绘制。
2. **父子嵌套手势冲突仲裁（理解事件分发链）**：Android 的触摸事件按 `Activity → 父 ViewGroup.dispatchTouchEvent → 父 onInterceptTouchEvent → 子 View.onTouchEvent` 自顶向下传递。把支持横向拖动、双指缩放、长按十字线的自定义画布放进可纵向滚动的详情页（`ScrollView` / `NestedScrollView`）时，每来一个 `ACTION_MOVE`，父容器都有权在 `onInterceptTouchEvent` 里半路把事件抢走并给子 View 发一个 `ACTION_CANCEL`。
   - **不要在 `ACTION_DOWN` 就一刀切禁用父拦截**——否则用户手指落在图表区域想往下滑看页面下方内容时，整个详情页会被锁死滑不动；
   - **标准方向仲裁**：在 `ACTION_DOWN` 只记录起点坐标，等到手指移动越过系统阈值 `touchSlop` 时再按斜率裁决：一旦检测到**横向主导拖动、双指缩放或长按读数激活**，立即调用 `parent.requestDisallowInterceptTouchEvent(true)` 锁定本轮手势事件流，直到 `ACTION_UP` / `ACTION_CANCEL` 结束再释放；若判定为**纵向主导滑动**，直接放行给父容器顺滑滚动页面。
3. **历史视口时间锚定**：实时数据不断推入时，如果用户正在向左拖动查看历史区间，客户端绝不能简单按数组下标把视口“硬拉回最新”，而应锚定当前视口右侧的**时间戳**，新数据只在末尾追加、保持用户正在阅读的历史区间纹丝不动，直到用户主动点击“回到最新”。

---

## 3. Jetpack Compose 原理与 View 混合栈工程边界

View/XML 与自定义 Canvas 擅长掌控底层列表缓存与逐像素绘制，但面对高度动态联动的状态表单、倒计时弹窗和复杂设置页时，命令式手动同步数十个控件的可见性与状态极易出错——这正是现代 Android 团队引入 **Jetpack Compose**、形成混合技术栈的真实动因。

### 3.1 Compose 的性能模型：组合、状态追踪与跳过重组

Jetpack Compose 用声明式组合取代了命令式 View 树，每一帧经历 **组合（Composition）→ 布局（Layout）→ 绘制（Drawing）** 三个阶段。Compose 性能优化的核心只有一件事——**缩小重组范围，让未变化的 Composable 被智能跳过（Skippable）**：

- **状态读取尽量下推**：如果一个高频变化的数值（如实时报价或倒计时）在页面顶层 Composable 就被读取，整个页面的组合树都会跟着重组；把状态读取下推到只依赖该字段的叶子组件或 Lambda（如 `Modifier.graphicsLayer { ... }` / `drawBehind { ... }`）里，甚至可以完全跳过组合与布局阶段，直达绘制阶段。
- **参数稳定性与不可变模型**：使用基础类型、`data class` 不可变字段与稳定集合，避免在组合期间把不稳定可变集合或每次新建的普通对象直接透传进子组件导致跳过失效。
- **列表稳定 `key`**：`LazyColumn` 必须提供稳定业务 `key`，防止局部增删或状态更新引发整个列表错位重组。

### 3.2 View 与 Compose 混合栈的五条硬边界

绝大多数生产级 Android 工程都不是“全 XML”或“全 Compose”，而是 **View 与 Compose 长期共存**。混合栈最怕边界模糊导致内存泄漏、双导航栈打架和视觉撕裂。经过验证的稳健混合架构必须守住五条铁律：

![View 与 Jetpack Compose 混合栈架构边界](assets/03-view-compose-interop.svg)

1. **单一导航宿主**：由 Fragment 统一掌管多 Tab 返回栈、转场与系统返回键，**绝不**在同一应用里再混入一套 Navigation Compose 形成两套互相割裂的导航栈。
2. **强制视图生命周期销毁组合**：Fragment 内嵌 `ComposeView` 时，必须显式设置 `ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed`。默认策略绑定的是窗口分离而非 Fragment 视图销毁——当 Fragment 进返回栈销毁视图时，如果不配此策略，整个 Compose 组合树与内部协程会一直泄漏在内存里！
3. **单一状态真相源**：View 页面与 Compose 页面共享同一套 `ViewModel` / Repository 暴露的 `StateFlow`（View 用 `repeatOnLifecycle(STARTED)`，Compose 用 `collectAsStateWithLifecycle()`），绝不各维护一份状态副本。
4. **唯一设计 Token 源**：颜色、字号与深浅色主题以 XML 资源（`values` / `values-night`）为唯一定义源，Compose 主题层直接从同一资源和偏好流动态桥接，确保切换深浅色或动态业务色板时，View 页与 Compose 页瞬间同步、零视觉割裂。
5. **混用边界停留在页面与弹层层级**：让 View/XML 承担强项（高频 `RecyclerView`、专业自定义 Canvas 图表），让 Compose 承担强项（复杂联动表单、倒计时确认抽屉、设置与时间线页），**严禁在 `RecyclerView` 的单个 Item 内部嵌套 `ComposeView`**，避免滚动复用时反复创建/销毁组合容器引发严重卡顿。

---

## 4. 架构师自检追问

1. 为什么 `View.onDraw()` 里哪怕只创建了几个很小的 `RectF` 或临时 `List`，在 120Hz 高刷屏快速拖动图表时依然可能造成明显卡顿？如何通过字节码检查或 Profiler 确认 `onDraw` 真正做到了零分配？
2. 在高频更新列表中，`DiffUtil` 返回自定义对象集合作为 Payload 与返回单个原始 `Int` 位掩码相比，有什么实质区别？为什么直接调用不带 Payload 的 `notifyItemChanged` 会引起列表闪烁？
3. 在 Fragment 中使用 `ComposeView` 时，如果忘了配置 `DisposeOnViewTreeLifecycleDestroyed`，在什么具体操作路径下一定会发生组合树与内存泄漏？
4. 当一个横向可拖拽、双指可缩放的图表嵌入纵向 `ScrollView` 时，如果仅在 `ACTION_DOWN` 就立刻调用 `requestDisallowInterceptTouchEvent(true)` 会导致什么体验灾难？正确的仲裁时机是什么？

---

### 本仓库工程参考锚点

- 帧率观测与高频列表局部刷新：[FrameMetricsTracker.kt](../../kotlin-app/feature/devtools/src/main/java/dev/nativeclients/harbor/feature/devtools/FrameMetricsTracker.kt) · [QuoteListAdapter.kt](../../kotlin-app/feature/market/src/main/java/dev/nativeclients/harbor/feature/market/QuoteListAdapter.kt) · [SparklineView.kt](../../kotlin-app/feature/market/src/main/java/dev/nativeclients/harbor/feature/market/SparklineView.kt)
- 零分配 Canvas 图表、指标引擎与手势仲裁：[ChartIndicators.kt](../../kotlin-app/core/model/src/main/kotlin/dev/nativeclients/harbor/core/model/ChartIndicators.kt) · [ChartViewport.kt](../../kotlin-app/core/model/src/main/kotlin/dev/nativeclients/harbor/core/model/ChartViewport.kt) · [CandleChartView.kt](../../kotlin-app/feature/market/src/main/java/dev/nativeclients/harbor/feature/market/CandleChartView.kt) · [ChartScrollView.kt](../../kotlin-app/feature/market/src/main/java/dev/nativeclients/harbor/feature/market/ChartScrollView.kt)
- View / Compose 混合宿主与主题桥接：[HarborTheme.kt](../../kotlin-app/core/design/src/main/java/dev/nativeclients/harbor/core/design/HarborTheme.kt) · [HarborComposeView.kt](../../kotlin-app/core/design/src/main/java/dev/nativeclients/harbor/core/design/HarborComposeView.kt) · [TradeDeskScreen.kt](../../kotlin-app/feature/trade/src/main/java/dev/nativeclients/harbor/feature/trade/TradeDeskScreen.kt)
- 对应自动化单测：`ChartIndicatorsTest`、`ChartViewportTest`、`BackpressureCoalescingTest`

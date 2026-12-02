# 03｜渲染管线、高频列表、自定义绘制与 Compose 互操作

客户端用户体验最直接的标尺是流畅度——列表滑起来是否跟手、高频数据跳动时是否闪烁、复杂图表拖动时是否掉帧、混合页面切深浅色是否撕裂。要系统性治理这些问题，不能靠“加个缓存”或“少写点布局”的直觉碰运气，必须从 **Android 帧渲染管线、列表局部刷新与手势仲裁、自定义 Canvas 零分配绘制，以及 View/Compose 混合边界** 四个层面建立清晰认知。

> **前置基础回查**：理解“为什么主线程耗时和同步屏障会导致掉帧”以及“为什么 `onDraw` 分配对象会触发 GC 卡顿”，可先回查 [00-1 Android 平台底座、四大组件与工具链](00-1-android-fundamentals.md)。

---

## 1. Android 帧渲染管线与掉帧（Jank）的本质

在 60Hz 屏幕上，每一帧的总预算只有 **16.6ms**（120Hz 高刷屏更是压缩到 **8.3ms**）。一帧画面从代码状态变成屏幕像素，需要跨过两个进程与两条线程的接力：

![Android 帧渲染管线总览](assets/03-overview-render-pipeline.svg)

1. **VSync 节拍与 `Choreographer`**：显示硬件每 16.6ms（或 8.3ms）发出一次 VSync 脉冲。当业务代码调用 `invalidate()` 或 `requestLayout()` 时，`ViewRootImpl` 并不会立刻重绘，而是往主线程 `MessageQueue` 插入一个**同步屏障**并向 `Choreographer` 预约下一拍 VSync 异步回调，确保绘制任务能跳过普通业务消息优先出队。
2. **UI 主线程（`ViewRootImpl`）**：VSync 到达后，主线程在同一帧内依次执行 **输入事件（Input）→ 动画（Animation）→ 视图遍历（Traversal：`measure` 算尺寸 / `layout` 定位置 / `draw` 录指令）**。注意现代 Android 的 `draw()` 并不是用 CPU 逐像素画图，而是把绘制指令录制成硬件加速的 `DisplayList`（`RenderNode`）。
3. **`RenderThread` 与 GPU**：录制完成后，主线程与独立的 **`RenderThread`** 经过一个极短的 `Sync` 同步点，把变动的 `RenderNode` 与位图纹理上传给 `RenderThread`；之后主线程立刻解放，由 `RenderThread` 驱动 Skia / HWUI 将命令提交给 GPU 光栅化。
4. **`SurfaceFlinger` 合成上屏**：系统合成服务在下一拍 VSync 到来前，将应用窗口缓冲、状态栏、输入法等多个图层交给硬件合成器（HWC）或 GPU 合成，最终呈现到屏幕。

一帧是否迟到，要看它是否赶上自己的呈现截止点。主线程可能在录制下一帧时，GPU 仍然在处理上一帧；合成器还要等待缓冲就绪的 fence。各线程的工作有重叠，不能简单把 Profiler 上几条轨道的最长切片相加，再与 16.6ms 比较。若某一阶段长期产出慢于消费节拍，屏幕会重复显示旧内容；若只有一帧偶发变慢，还要看此前的缓冲与调度余量。

### 1.1 双缓冲、三重缓冲与手指跟随感

先把图表当成一张不断改画的纸。显示硬件扫描一帧需要时间，若应用同时改写正在显示的图像，同一屏可能混入两个时刻的内容。双缓冲用两个可交换的缓冲隔开生产与消费：显示端读取一个，应用在另一个上绘制；提交就绪的缓冲后，要等消费者释放可写的槽位才能继续。Android 用 BufferQueue 和同步 fence 协调生产、排队、获取与释放，实际在途缓冲数取决于窗口、系统版本与调度策略。RenderNode 中录制的指令与最终供合成器消费的像素缓冲也处在不同层次。[Android 图形缓冲队列](https://source.android.com/docs/core/graphics/arch-bq-gralloc)

增加第三个可用缓冲后，显示端占一个、下一帧已排队时，生产者仍可能拿到另一个继续绘制。如果上一拍偶发推迟，流水线可以吸收部分波动，减少因等待空槽造成的后继空转。代价是已画好的帧可能排队更久：手指已经移到右边，下一次显示的却是更早采样的坐标。延迟取决于实际队列深度、帧调度与合成时机，不能固定写成“三重缓冲必加一帧”。持续每拍算不完的图表，即使再加槽位也会耗尽余量。评价优化时要同时观察帧间隔和输入到呈现的延迟，否则稳定输出落后手指的图像，也可能得到一张漂亮的帧率曲线。

### 1.2 用 FrameMetrics 把同一个慢帧分到不同环节

API 24 起，硬件加速窗口可以注册 Window.OnFrameMetricsAvailableListener。先看 TOTAL_DURATION，再从下列四组时间寻找下一次跟踪的方向。系统还有动画、交换缓冲等指标；四组便于定位工作位置，不能相加代替总耗时。下表中的 API 字段均属于 FrameMetrics。[FrameMetrics 字段与版本](https://developer.android.com/reference/android/view/FrameMetrics)

| 耗时组 | 实际在等什么 | 优先追哪段代码或哪条线程 |
| --- | --- | --- |
| INPUT_HANDLING_DURATION | 本帧处理输入事件的时间 | MOVE 中是否扫描所有数据点、同步通知多个观察者或做格式化 |
| LAYOUT_MEASURE_DURATION | 视图树测量与布局 | 高频字段变化是否触发 requestLayout；行宽、高度与父容器约束是否反复变化 |
| DRAW_DURATION | 主线程绘制阶段，硬件加速下通常在录制或更新绘制指令 | 哪个 View 的 onDraw 在构造路径、排字或遍历不可见数据 |
| SYNC_DURATION 与 COMMAND_ISSUE_DURATION | 同步渲染状态、向 GPU 发出命令，两个数应分别保留 | 到 RenderThread 轨道核实同步与命令提交，结合纹理、图层与栅栏判断压力来源 |

同样是拖动十字线，若输入桶高，先把命中查找从整表扫描变为对可见时间轴的索引；若输入很轻而 DRAW 高，则检查每次移动是否重录整个背景。COMMAND_ISSUE 描述提交命令所花的时间，不能独自证明 GPU 光栅化慢。API 31 起可结合 GPU_DURATION 和 DEADLINE，再在支持的设备上用系统跟踪的 FrameTimeline 核对实际呈现。监听器本身要轻量；保留样本时复制所需数值，避免异步引用会被复用的 FrameMetrics 对象。

---

## 2. 高频列表刷新与自定义 Canvas 零分配绘制

看清了 16.6ms 的帧时间账后，就能精准定位移动端最容易击穿帧预算的两个“耗电大户”：**高频局部刷新的长列表（`RecyclerView`）**，以及**密集重绘、带多手势交互的自定义画布（`Canvas`）**。

### 2.1 高频更新场景下的 `RecyclerView` 治理

当列表既要支持用户快速滚动，又要承接每秒十几次的实时字段更新时，最容易踩两个坑：**整行闪烁**和**滑动掉帧**。

- **四级缓存的真实命中顺序**：当列表滚入一个新位置时，`RecyclerView` 会按 `Scrap`（本帧布局内临时拆下的屏内视图）→ `CachedViews`（刚滑出屏幕的最近几项，保留原始数据，滚回来**直接复用、连 `onBindViewHolder` 都省了**）→ `ViewCacheExtension`（自定义扩展）→ `RecycledViewPool`（只保留壳子、需要重新 `onBind`，但省去了昂贵的 XML `inflate`）依次查找，全部未命中才被迫 `onCreateViewHolder` 创建新视图。因此遇到“外层列表嵌套内层网格/横滑列表”的异构流时，把内层多个 `RecyclerView` 绑定到同一个共享 `RecycledViewPool` 并调大对应 `viewType` 容量，可减少新建成本，前提是各适配器相同 viewType 确实代表兼容的 ViewHolder。
- **为什么裸调 `notifyItemChanged` 会闪烁，而整数位掩码 Payload 不会？** 很多人以为闪烁只是重绘慢，其实根因在 `DefaultItemAnimator`：当没有传 Payload 时，`DefaultItemAnimator` 默认 `supportsChangeAnimations = true`，它为了做旧内容到新内容的交叉淡入淡出动画，会**额外拉出第二个 `ViewHolder` 同时做透明度渐变**——在每秒刷新多次的列表里，整行文字和图片就会疯狂闪烁！而在 `DiffUtil.ItemCallback.getChangePayload` 中返回一个紧凑的 **整数位掩码（`Int` bitmask，可合并字段标志，跨 Any 接口仍可能装箱）** 后，动画器知道这是“就地局部更新”，直接复用当前 `ViewHolder` 调用三参 `onBindViewHolder(holder, pos, payloads)`：仅当价格位为 1 才改价格 `TextView`，仅当走势位为 1 才刷迷你折线图，其余静态字段与图标纹丝不动。

![RecyclerView 局部刷新复用与自定义 Canvas 手势冲突仲裁](assets/03-recyclerview-canvas-gestures.svg)

#### 刚滑进屏幕的行，能否在上一帧提前准备？

RecyclerView 的 GapWorker 利用两次遍历之间的机会在 **UI 线程**预取。LayoutManager 依据滚动方向、距离和待出现的位置登记候选项，GapWorker 汇总任务、优先处理更快需要的候选，尝试在截止点前创建或绑定 ViewHolder，已准备的结果进入缓存。如果预测方向正确，下一次布局就不必在滚入的当拍支付全部 inflate 与 bind 成本。它不会在后台线程随意创建 Android View，也不保证某一行一定预取。立即需要的任务、成本估计失准或复杂的绑定都可能挤占当前时间余量。

这解释了为何给横向子列表设置很大的初始预取数有时更慢。外层滚进新卡片，内层一次预取十几项，用户真正看见的却只有三项；调度器花时间绑定不可见文本，反而推迟了下一次输入。应先从首屏可见数量估算需求，跟踪 RV Prefetch、创建与绑定切片，以及随后真正命中的项。缓存和共享池还会延长持有图片或子树的时间，需要同时看内存峰值；未测量就把每个 viewType 的池调大，只会把一次滑动问题移到另一页。

`setHasFixedSize(true)` 声明的是 **RecyclerView 自己的尺寸不受适配器内容变化影响**。占满父容器的列表可满足条件，即使每行高度不同；包住三行内容的 wrap_content 列表则可能随插入第四行而变高。这一承诺让 RecyclerView 在适用的更新路径中避免因自身尺寸可能改变而重新请求外层布局，内部变动的子项仍可能重测。稳定 itemId 回答另一个问题：刷新或移动前后的两个位置是否属于同一个实体？唯一且跨排序不变的 Long ID 有助于匹配现存 Holder、保持视觉连续和组织动画，并不保证内容或几何未变。用 position 当 ID，头部插入一项后整张表的身份就错位了。[RecyclerView API](https://developer.android.com/reference/androidx/recyclerview/widget/RecyclerView)

一个完整更新需要同时维护身份、内容与展示。DiffUtil 的 areItemsTheSame 对应业务身份，areContentsTheSame 对应所有会改变显示或无障碍语义的字段；如果启用稳定 ID，两套身份规则应相容。向异步差分提交新的不可变列表快照，若把同一可变对象原地改完又当新旧版本提交，差分时两边看到的都是新值，根本推不出变更。还应让点击监听按点击时的绑定身份取值，位置失效时忽略；不能捕获第一次绑定时的 position，等排序改变后再去操作另一个实体。

Payload 只是“在当前全量基线上，这些字段需要从**最新模型**重读”的提示。离屏 Holder 可能收不到它，多次局部更新可能合并；空列表、未知 payload、持有身份不符、首次绑定或恢复后创建新 Holder 都应走全量绑定。合并多个位掩码后按字段从新模型赋值，不要按收到的次数在 View 上累加。全量路径要覆盖涨跌色、可见性、图标占位、选中态与 contentDescription，并取消旧图片加载。可做一个小实验：先把涨的行滚出屏幕，在离屏期间让它变跌，返回再旋转。首次出现的内容必须与始终在屏幕内接受局部更新的结果一致。

### 2.2 自定义 Canvas 的绘制与交互边界：零分配 `onDraw` 与手势仲裁

对于专业图表（K 线、分时、热力图、自定义波形）这类高频重绘控件，标准布局组件无法胜任，必须下沉到自定义 `View.onDraw(canvas)`：

1. **`onDraw` 严格零临时对象分配**：`onDraw` 在拖动、缩放或高频推送时每秒可被调用 60–120 次。如果在 `onDraw` 里随手 `Paint()`、`Path()`、`RectF()`、`DecimalFormat()` 或做集合 `map/filter` 生成临时 `List`，会瞬间制造大量短命对象，频繁触发 ART 年轻代 GC 抢占帧预算。正确写法是：**所有 `Paint` / `Path` / 原始数组缓冲区（`FloatArray`）全部预分配为成员变量复用**；指标计算全部放在 `Dispatchers.Default` 后台线程用原始数组算完再一次性提交给视图绘制。
2. **父子嵌套手势冲突仲裁（理解事件分发链）**：Android 的触摸事件按 `Activity → 父 ViewGroup.dispatchTouchEvent → 父 onInterceptTouchEvent → 子 View.onTouchEvent` 自顶向下传递。把支持横向拖动、双指缩放、长按十字线的自定义画布放进可纵向滚动的详情页（`ScrollView` / `NestedScrollView`）时，每来一个 `ACTION_MOVE`，父容器都有权在 `onInterceptTouchEvent` 里半路把事件抢走并给子 View 发一个 `ACTION_CANCEL`。
   - **不要在 `ACTION_DOWN` 就一刀切禁用父拦截**——否则用户手指落在图表区域想往下滑看页面下方内容时，整个详情页会被锁死滑不动；
   - **标准方向仲裁**：在 `ACTION_DOWN` 只记录起点坐标，等到手指移动越过系统阈值 `touchSlop` 时再按斜率裁决：一旦检测到**横向主导拖动、双指缩放或长按读数激活**，立即调用 `parent.requestDisallowInterceptTouchEvent(true)` 锁定本轮手势事件流，直到 `ACTION_UP` / `ACTION_CANCEL` 结束再释放；若判定为**纵向主导滑动**，直接放行给父容器顺滑滚动页面。
3. **历史视口时间锚定**：实时数据不断推入时，如果用户正在向左拖动查看历史区间，客户端绝不能简单按数组下标把视口“硬拉回最新”，而应锚定当前视口右侧的**时间戳**，新数据只在末尾追加、保持用户正在阅读的历史区间纹丝不动，直到用户主动点击“回到最新”。

### 2.3 两根手指为什么能让视口瞬移？

单指测试看不出的错误，常发生在缩放结束的一刻。ACTION_DOWN 时第一根手指落在 x=100，第二根落在 x=400。代码一直读取 getX(0) 并保存上次 x；第一根抬起后，剩下那根在下一次 MOVE 可能占据 index 0。两次采样差了约 300 像素，程序误以为用户横向猛拖，连带惯性滚动也得到一个虚假的大速度。index 仅是本次 MotionEvent 中的槽位，pointerId 才标识本轮手势中持续存在的那根手指。[Android 多指触摸](https://developer.android.com/develop/ui/views/touch-and-input/gestures/multi)

1. DOWN 登记 activePointerId 与基线坐标；每次 MOVE 通过 findPointerIndex(activePointerId) 找到本事件中的下标再读坐标。若查不到，结束该段拖动或重建基线，不能用无效 index 继续计算差值。
2. POINTER_DOWN 后转入缩放状态，用两指的焦点与间距驱动缩放，将焦点下的时间或价格固定在相同屏幕位置。缩放期间暂停单指速度积分，否则焦点和单指偏移会重复作用于视口。
3. POINTER_UP 用 actionIndex 得到离场者的 ID。本事件仍包含即将抬起的那根。若抬起主指，从剩余指中选接替者，并立即以它**当前**的 x/y 重设拖动基线；若抬起副指，保留原主指。两种情况下从缩放退回拖动都要重设最后采样与速度历史，不能接着用双指焦点当单指起点。
4. 最后一指 UP 才按当前有效手势决定点击或惯性；CANCEL 无条件清除延迟长按、活动 ID、速度追踪与父拦截请求。父容器可能在子 View 收到足以判定方向的 MOVE 前就拦截，因此有冲突时应让父容器也执行一致的方向判定，必要时采用嵌套滚动协议。

### 2.4 哪些像素值得缓存成硬件层？

DisplayList 能复用录好的绘制指令，硬件层则把子树光栅化到离屏纹理，再由 GPU 合成。若一块复杂图表内容静止，只做短暂平移或透明度动画，缓存纹理可以减少重复绘制；动画结束后释放临时层。若蜡烛、网格和十字线每拍一起 invalidate，离屏纹理几乎每帧重画，还要支付额外显存、带宽和合成成本。画布越大、像素密度越高，代价越明显。把全屏图表长期设成 LAYER_TYPE_HARDWARE 并不能推导出帧时间会下降。

更细的边界是把变化频率不同的内容分开：坐标变换或视口范围改变时才重算静态刻度，手指移动只失效十字线，行情更新只重算受影响的数据区。后台生成的原始数组在交给 UI 后必须保持只读，或在明确定义的交换点轮换缓冲，避免后台继续改写 UI 正在遍历的数组。缓存键至少要覆盖尺寸、缩放、主题和字体配置；否则打开大字号后，省下的重绘换来的是刻度重叠。最终用同一段缩放与拖动比较慢帧、分配和图层成本，再决定是否保留硬件层。

---

## 3. Jetpack Compose 原理与 View 混合栈工程边界

View/XML 与自定义 Canvas 擅长掌控底层列表缓存与逐像素绘制，但面对高度动态联动的状态表单、倒计时弹窗和复杂设置页时，命令式手动同步数十个控件的可见性与状态极易出错——这正是现代 Android 团队引入 **Jetpack Compose**、形成混合技术栈的真实动因。

### 3.1 Compose 的性能模型：组合、状态追踪与跳过重组

Jetpack Compose 用声明式组合取代了命令式 View 树，一次完整更新可以经历 **组合（Composition）→ 布局（Layout）→ 绘制（Drawing）** 三个阶段。Compose 性能优化的核心只有一件事——**缩小重组范围，让未变化的 Composable 被智能跳过（Skippable）**：

- **状态读取尽量下推**：如果一个高频变化的数值（如实时报价或倒计时）在页面顶层 Composable 就被读取，使读取处所属的可重启作用域失效，子调用能否跳过还取决于参数与自身状态；把状态读取下推到只依赖该字段的叶子组件或 Lambda（如 `Modifier.graphicsLayer { ... }` / `drawBehind { ... }`）里，甚至可以完全跳过组合与布局阶段，直达绘制阶段。
- **参数稳定性与不可变模型**：使用基础类型、`data class` 不可变字段与稳定集合，避免在组合期间把不稳定可变集合或每次新建的普通对象直接透传进子组件导致跳过失效。
- **列表稳定 `key`**：`LazyColumn` 必须提供稳定业务 `key`，防止局部增删或状态更新引发整个列表错位重组。

理解这三个建议，可以从“同一个 remember 到底在哪里”入手。Compose 编译器在可组合调用中插入 group 与位置标记；运行时的 SlotTable 记录组的结构、顺序以及槽中的 remembered 值等信息。它不是一棵 Android View 树，最终参与布局绘制的节点另有结构。经典 SlotTable 实现用间隙缓冲维护紧凑的组和槽数组：顺序遍历利于读，相邻插入移除可以利用间隙，跨很远的结构编辑仍有移动成本。这是理解运行时的实现模型，应用不应依赖内部数组布局。[Compose Runtime 设计说明](https://android.googlesource.com/platform/frameworks/support/+/androidx-main/compose/runtime/design/how-compose-works.md)

设想一个用户正在编辑第三行草稿，列表头部插入一行。若只根据调用位置认身份，原第三个位置的 remember 就可能落到另一项；业务 key 给运行时额外的身份线索，让同一项移动后能找到原组。key 处理结构身份，Snapshot State 的读取则决定**哪个作用域被数据变动唤醒**。给每行一个正确 key，并不能阻止它读取的全局时钟每秒使自己失效。反过来，手指位置若只改变绘制，可以在绘制阶段才读取，使布局和组合阶段无需为这次变化重新执行。

Kotlin 2.0.20 起 Compose Compiler 默认启用 Strong Skipping Mode。可重启的 composable 通常即使含不稳定参数也可跳过；比较稳定参数时用 equals，不稳定参数用实例身份，编译器还会记忆带捕获值的 lambda。条件是本组本身无需因被观察的状态变化重新执行。一个每次都新建但内容相等的普通 List 可能让身份比较失败；把同一个普通可变 List 原地改写又可能让 UI 没有失效信号。应提供可观察且语义正确的状态，再讨论跳过。把可变类标成 @Immutable 相当于向编译器许下不成立的承诺，可能直接留下旧画面。[Strong skipping 规则](https://developer.android.com/develop/ui/compose/performance/stability/strongskipping)

要判断一处无效重组来自参数还是读取位置，先对实际使用的 Kotlin/Compose 插件与 release 变体启用 Compose Compiler Metrics 和 reports（现代插件对应 metricsDestination 与 reportsDestination）。模块统计说明有多少函数符合跳过条件；composables 报告列出 restartable/skippable 及参数稳定性，classes 报告可追到使某个 UI 模型不稳定的字段。报告描述的是编译结果，不会记录一次拖动里具体执行了几次。带着“父层不断创建新列表”这样的假设去看运行时计数，再比较传入同一不可变快照后的行为，比追求一个模块的 skippable 百分比更有意义。

### 3.2 View 与 Compose 混合栈的五条硬边界

绝大多数生产级 Android 工程都不是“全 XML”或“全 Compose”，而是 **View 与 Compose 长期共存**。混合栈最怕边界模糊导致内存泄漏、双导航栈打架和视觉撕裂。经过验证的稳健混合架构必须守住五条铁律：

![View 与 Jetpack Compose 混合栈架构边界](assets/03-view-compose-interop.svg)

1. **单一导航宿主**：由 Fragment 统一掌管多 Tab 返回栈、转场与系统返回键，**绝不**在同一应用里再混入一套 Navigation Compose 形成两套互相割裂的导航栈。
2. **强制视图生命周期销毁组合**：Fragment 内嵌 `ComposeView` 时，必须显式设置 `ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed`。现代默认策略考虑 detach 与池化容器释放；显式绑定 Fragment 的视图寿命可避免临时分离引发不合时宜的重建。是否泄漏需要检查实际保留链。
3. **单一状态真相源**：View 页面与 Compose 页面共享同一套 `ViewModel` / Repository 暴露的 `StateFlow`（View 用 `repeatOnLifecycle(STARTED)`，Compose 用 `collectAsStateWithLifecycle()`），绝不各维护一份状态副本。
4. **唯一设计 Token 源**：颜色、字号与深浅色主题以 XML 资源（`values` / `values-night`）为唯一定义源，Compose 主题层直接从同一资源和偏好流动态桥接，确保切换深浅色或动态业务色板时，View 页与 Compose 页瞬间同步、零视觉割裂。
5. **混用边界停留在页面与弹层层级**：让 View/XML 承担强项（高频 `RecyclerView`、专业自定义 Canvas 图表），让 Compose 承担强项（复杂联动表单、倒计时确认抽屉、设置与时间线页），本混合架构优先维持整页边界；若在池化列表内使用 ComposeView，须验证组合复用、业务 key 与释放时机，避免滚动复用时反复创建/销毁组合容器引发严重卡顿。

---

### 3.3 配置变化和系统返回怎样跨过两套 UI？

字体缩放尤其容易暴露主题桥接的漏洞。XML 的文字使用 sp，Compose 的 Typography 也应保留可缩放的 sp 语义；若先把 XML dimension 解析成像素再直接当 sp 传入，会重复应用密度或字体缩放。尽量让两边读取同一份语义字号与颜色映射，由各自的文字系统在当前 Configuration 下解析。Android 14 的大字体支持非线性缩放，手算单一 fontScale 倍数并不等价于平台转换。切换夜间模式、大字号与显示大小后，分别验证常态和错误态文本、按钮最小高度、截断与滚动；静态缓存的颜色和 Paint.textSize 也要跟随配置更新。

系统返回从宿主的 OnBackPressedDispatcher 进入，Compose 的 BackHandler 通过相同的 owner 注册回调；多个启用回调按分发顺序竞争，最靠前消费的那一个不会自动继续传给下一层。把“当前有确认弹层”表达为状态，仅在弹层可见时启用关闭弹层的处理，普通页面返回交给 Fragment 导航宿主。若使用具有独立 Window 的 Dialog，还要统一 onDismissRequest 的状态更新，避免窗口已消失但页面仍启用拦截。用户按一次先关闭覆盖层，再按一次才退出详情；回调里无条件再次调用同一 dispatcher 可能递归，手动关弹层后又 pop 则一次退两层。旋转、硬件返回与系统手势返回都应按同一状态序列验证，预测返回还要检查手势取消后页面保持原状。

## 4. 线上排障与观测实战

### 4.1 建立一段可反复采样的滑动窗口

在同一设备固定刷新率、应用变体、数据规模与更新频率，先完成一次预热，再执行 `adb shell dumpsys gfxinfo <pkg> reset`。按同一路径滑动列表或拖动图表，操作结束立即读 `adb shell dumpsys gfxinfo <pkg> framestats`。替换包名，按窗口与 PROFILEDATA 表头解析近期帧，注意时间戳单位为纳秒以及设备版本、缺失值与 FLAGS。先隔离进入页面和转场，再比较实际操作期间的长尾。gfxinfo 保留的是有限历史，长时间混合操作后才读可能已经丢掉最慢的那一段。[Android 渲染性能诊断](https://developer.android.com/topic/performance/vitals/render)

应用内按窗口登记 listener，在后台 Handler 将每个有效样本的总时长、阶段耗时与交互标签复制到环形数组，例如保留最近 120 帧。窗口未满要记实际样本数；回调的 dropCountSinceLastInvocation 表示观测报告来不及消费，不能直接计成屏幕掉帧。报告 P95、超预算比例和样本数，按刷新率与页面状态分组；API 31 及以上可对照 DEADLINE，较早版本用实际刷新周期作估计并注明限制。退出时注销 listener。若慢帧只出现在首次进入，分开报告首次绑定和稳定滚动，别让大量轻帧淹没问题。

### 4.2 沿一次图表抖动追到对象创建处

同一段拖动若 DRAW 偶尔升高，先用系统跟踪标记 onDraw、数据准备与 GC，再在支持分配记录的调试进程打开 Android Studio Profiler 的 **Record Java/Kotlin allocations**。从进入稳定拖动前开始记录，数秒后停止，按类和分配调用栈筛选目标 View；检查字符串拼接、格式化、集合装箱和每次重建的几何对象。对比静止时与同样手势时的调用次数。留存堆快照只会看到当时仍活着的对象，大量已经回收的短命对象要靠分配记录才能看到。

若发现标签格式化发生在每次 MOVE 所触发的 draw 内，可在数据或可见刻度变化时生成标签再复用。改后重录，确认同一路径的分配次数下降，再关闭高开销记录，回到接近发布的变体比较慢帧与输入响应。Java/Kotlin 分配跟踪无法证明底层 GPU 或原生库完全零分配，也不能把 GC 和慢帧的时间接近直接写成因果。若分配下降而 SYNC 仍高，转看 RenderThread、缓冲等待与纹理更新。

### 4.3 从重组计数返回具体的状态读取点

在可检查的调试构建打开 Layout Inspector，选中 Compose 树，开启重组与跳过计数，重置计数后只做一次可重复操作，例如展开确认框并让倒计时跳三次。查顶层、标题与倒计时叶子各自的 recomposition/skip 增量。静态标题被父调用访问但成功跳过，与每次都重新执行标题，是不同的现象；若叶子读取时钟则其更新本来就是预期。离开组合又进入会产生新实例，计数也会重新开始。不要横向比较两个生命周期不同的节点累计值。

若整个表单都跟着时钟变化，将读取下推到倒计时文本，重复同一操作；若传给静态列表的参数仍在变化，用编译器报告定位身份比较，再查上游是否每次复制集合或捕获新对象。最后验证过期按钮确实禁用、主题切换仍生效，以及发布配置下实测的帧预算。计数少却漏更新，比多一次成本很小的重组更糟；Inspector 观察到的是调试条件中的执行次数，并不提供每个函数的实际耗时。

## 5. 架构师自检追问

**1. 图表拖动时每隔几秒停一拍，怎样区分输入计算、分配抖动和渲染队列等待？**

<details>
<summary>展开参考架构思路</summary>

- 从同一动作窗口的 FrameMetrics 与系统跟踪定位慢帧所在阶段，保留刷新率和窗口样本数。
- 用分配调用栈验证 onDraw 的短命对象，关闭重型探针后重复基线对照。
- 若主线程很轻，检查 RenderThread 与 BufferQueue 的等待，区分吞吐和输入延迟。
</details>

**2. 同一行在持续可见时正确，滚出再滚回却显示旧涨跌色，首先检查什么？**

<details>
<summary>展开参考架构思路</summary>

- Holder 可换实体，离屏时 payload 可被丢弃，首次与空 payload 绑定必须覆盖全部显示字段。
- 稳定 ID 标识实体，DiffUtil 比较不可变内容；位掩码仅提示需从最新模型重读哪些字段。
- 测试离屏更新、头部插入与恢复，观察完整绑定、局部绑定和动画复用三条路径。
</details>

**3. 一个 Compose 表单退栈后仍更新，怎样核实是组合、业务任务还是返回处理出了问题？**

<details>
<summary>展开参考架构思路</summary>

- 分清 Fragment、旧视图、组合与 ViewModel 的寿命，记录销毁时点与订阅数。
- 核对 DisposeOnViewTreeLifecycleDestroyed 和生命周期感知收集，再看业务生产者是否本就由会话持有。
- 验证 BackHandler 只在弹层可见时启用，一次返回消费一个状态变化；若怀疑泄漏，查旧视图的真实保留链。
</details>

**4. 单指纵滚正常，双指缩放后抬起主指却突然跳图，为什么调大 touchSlop 无效？**

<details>
<summary>展开参考架构思路</summary>

- 阈值管方向识别，跳变源自把不同 pointerId 的坐标当作同一指的连续采样。
- POINTER_UP 排除 actionIndex 所指的离场者，从剩余指重建基线并清除旧速度。
- 测两种抬指顺序、父容器接管与 CANCEL，确认纵向页面滚动和横向历史锚点都可恢复。
</details>

---

### 本仓库工程参考锚点

- 帧率观测与高频列表局部刷新：[FrameMetricsTracker.kt](../../kotlin-app/feature/devtools/src/main/java/dev/nativeclients/harbor/feature/devtools/FrameMetricsTracker.kt) · [QuoteListAdapter.kt](../../kotlin-app/feature/market/src/main/java/dev/nativeclients/harbor/feature/market/QuoteListAdapter.kt) · [SparklineView.kt](../../kotlin-app/feature/market/src/main/java/dev/nativeclients/harbor/feature/market/SparklineView.kt)
- 零分配 Canvas 图表、指标引擎与手势仲裁：[ChartIndicators.kt](../../kotlin-app/core/model/src/main/kotlin/dev/nativeclients/harbor/core/model/ChartIndicators.kt) · [ChartViewport.kt](../../kotlin-app/core/model/src/main/kotlin/dev/nativeclients/harbor/core/model/ChartViewport.kt) · [CandleChartView.kt](../../kotlin-app/feature/market/src/main/java/dev/nativeclients/harbor/feature/market/CandleChartView.kt) · [ChartScrollView.kt](../../kotlin-app/feature/market/src/main/java/dev/nativeclients/harbor/feature/market/ChartScrollView.kt)
- View / Compose 混合宿主与主题桥接：[HarborTheme.kt](../../kotlin-app/core/design/src/main/java/dev/nativeclients/harbor/core/design/HarborTheme.kt) · [HarborComposeView.kt](../../kotlin-app/core/design/src/main/java/dev/nativeclients/harbor/core/design/HarborComposeView.kt) · [TradeDeskScreen.kt](../../kotlin-app/feature/trade/src/main/java/dev/nativeclients/harbor/feature/trade/TradeDeskScreen.kt)
- 对应自动化单测：`ChartIndicatorsTest`、`ChartViewportTest`、`BackpressureCoalescingTest`

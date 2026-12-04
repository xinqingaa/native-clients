# 03｜渲染管线、高频列表、自定义绘制与 Compose 互操作

渲染与交互流畅度是客户端用户体验最直接的标尺：高频推送跳动时行与行之间是否闪烁、专业图表双指缩放与长按跟手度如何、动态表单和传统列表混在一个页面里会不会撕裂掉帧。要系统性治理渲染问题，不能靠“加个缓存”或“少套几层布局”的直觉碰运气，必须从 **16.6ms 帧流水线延迟权衡、高频列表与零分配 Canvas 绘制、以及 View/Compose 混合栈硬边界** 三个层面打透底层因果。

本文的**全局核心矛盾**在于：**60Hz（`16.6ms`）乃至 120Hz（`8.3ms`）刚性帧渲染预算，与高频实时数据刷新、密集交互自定义图表及业务快速迭代诉求之间的冲突**。治理渲染与 UI 架构时，重点锁定四个定量维度：

1. **`FrameMetrics` 慢帧率与 P95 帧耗时**（拆开主线程与 GPU 提交各阶段，区分首次进入与稳定滚动）；
2. **输入到呈现的跟随延迟**（防止用高队列缓冲换来虚假流畅曲线却拖慢跟手度）；
3. **`onDraw` 期间内存分配速率**（排查年轻代 GC 抖动引发的周期性掉帧）；
4. **Compose 重组 / 跳过计数**（`Layout Inspector` 与 Compiler Reports 验证状态下推是否命中叶子）。

---

## 1. Android 帧渲染管线、缓冲区权衡与慢帧分段归因

### 1.1 跨进程、跨线程的帧渲染接力赛

![Android 帧渲染管线总览](assets/03-overview-render-pipeline.svg)

一帧画面从代码状态变为屏幕像素，需要跨过两条线程与两个进程的紧密接力：
1. **VSync 节拍与 `Choreographer`**：显示硬件每 `16.6ms`（120Hz 高刷屏压缩到 **`8.3ms`**）发出一次 VSync 同步脉冲。当视图调 `invalidate()` 或 `requestLayout()` 时，`ViewRootImpl` 往主线程队列插入**同步屏障**并预约下一拍 VSync 异步回调，确保绘制优先跳过普通消息出队；
2. **主线程录制（Input → Animation → Traversal）**：VSync 到来后，主线程依次执行触摸输入、属性动画推进与视图遍历（`measure / layout / draw`）。现代硬件加速下，`draw()` 并不做 CPU 逐像素光栅化，而是把绘制命令录制成高度优化的 `DisplayList`（`RenderNode`）；
3. **Sync 同步点与 `RenderThread`**：主线程与独立的 **`RenderThread`** 通过一个极短的 Sync 点交接变动的 `RenderNode` 与纹理；随后主线程立刻解放去接下一拍输入，由 `RenderThread` 驱动 Skia / HWUI 向 GPU 提交绘图命令；
4. **`SurfaceFlinger` 合成上屏**：系统合成服务在下一拍 VSync 到来前，通过 `BufferQueue` 与硬件同步栅栏（Sync Fence）协调应用窗口、状态栏、输入法等多层图形缓冲，交给硬件合成器（HWC）或 GPU 合成显示。

*(关键认知：因为主线程录制、GPU 光栅化与合成器存在流水线重叠，在 Profiler 里简单把几条轨道的最大切片相加去和 16.6ms 比是不准确的——主线程录制下一帧时 GPU 可能还在光栅上一帧；在 120Hz 模式下，一旦某一环流水线余量被吃掉，屏幕就会在未赶上截止点 `DEADLINE` 时重复显示上一帧。)*

### 1.2 双缓冲 vs 三重缓冲：平滑帧率与手指跟随感的隐藏取舍

为什么同样偶尔超时一拍，有的页面滑起来干脆跟手，有的页面却总感觉图表“滞后手指半拍”？根源在 `BufferQueue` 协调生产与消费的排队深度：
- **双缓冲**：显示端扫描前缓冲的同时，应用端在后缓冲绘制下一帧。只要主线程 + GPU 偶发超出 16.6ms 错过同步点，因为前缓冲还没释放可写槽位，应用就被迫干等一整拍形成双倍间隔卡顿；但好处是**只要出画，反映的永远是紧贴当前触控的最新坐标**；
- **三重缓冲**：增加第三个可用缓冲后，即使上一帧仍在排队等展示，生产者依然能拿到空槽继续绘制下一帧，从而吸收偶发波动、大幅减少空等掉帧让 FPS 曲线变得好看。但它的**隐性代价是队列加深导致输入到呈现的延迟变长**：用户手指已经向右拖出一段距离，屏幕上显示的却是队列前面更早一拍采样的坐标。因此专业交互图表的优化评审，**绝不能只看平均帧率，必须同时盯住帧间隔分布与输入跟随延迟**；而每帧稳定都算不完的重型绘制，再加几层缓冲也救不回来。

### 1.3 用 `FrameMetrics` 把慢帧分到具体责任桶

自 API 24 起，硬件加速窗口可注册 `Window.OnFrameMetricsAvailableListener`，把同一帧的总耗时按阶段拆进独立观测桶（API 31 起还可结合 `GPU_DURATION` 与 `DEADLINE` 对照系统 `FrameTimeline` 核验是否真正超时错帧）：

| 耗时桶 | 实际代表什么阶段 | 首选排查路径 |
| --- | --- | --- |
| **`INPUT_HANDLING_DURATION`** | 本帧处理触摸输入事件耗时 | 检查 `ACTION_MOVE` 中是否扫全表做命中查找、同步格式化文本或发全量通知 |
| **`LAYOUT_MEASURE_DURATION`** | 视图树重新测量与布局 | 高频字段刷新是否误触发了 `requestLayout()`（例如数字宽度没固定导致整行重测） |
| **`DRAW_DURATION`** | 主线程录制绘制指令（`onDraw`） | 追查哪个自定义 View 在 `onDraw` 里反复构造 `Path`、排字或遍历不可见数据 |
| **`SYNC` + `COMMAND_ISSUE`** | 主线程同步状态 + 向 GPU 发命令 | 对照 `RenderThread` 轨道，核查大纹理上传、过多离屏硬件图层或栅栏等待（注意它描述命令提交时间，不能单独等同 GPU 光栅慢） |

---

## 2. 高频列表治理与自定义 Canvas 零分配绘制

看清帧时间账后，原生体系最常见、也最能拉开资深工程师差距的两个战场是：**每秒跳动十几次的 `RecyclerView` 长列表**，以及**密集重绘且带多指手势竞争的自定义 `Canvas` 图表**。

![RecyclerView 局部刷新复用与自定义 Canvas 手势冲突仲裁](assets/03-recyclerview-canvas-gestures.svg)

### 2.1 高频更新下的 `RecyclerView` 治理

当列表既要支持高速甩滑（Fling），又要承受后台每秒十几次的局部价格/状态推送时，最容易同时引爆**整行闪烁**与**滑动掉帧**：

1. **四级缓存命中顺序与内存代价**：条目滚入视口时，`RecyclerView` 依次按 **`Scrap`**（本帧布局内临时拆下的屏内视图）→ **`CachedViews`**（刚滑出视口外默认 2 项的最近视图，连绑定好的业务数据都留着，回滑直接贴上连 `onBindViewHolder` 都省了）→ **`ViewCacheExtension`**（自定义扩展）→ **`RecycledViewPool`**（清掉数据只留控件壳子，复用省去了昂贵的 XML `inflate`，但必须重跑 `onBindViewHolder`）查找。对于外层列表内嵌横向子列表的异构流，把所有内层子列表绑定到同一个共享 `RecycledViewPool` 并调大对应 `viewType` 容量能大幅降低建视图耗时——前提是各适配器同一 `viewType` 布局完全兼容，且**必须同步监测内存峰值**（大缓存池会拉长旧卡片与图片引用的存活时间）。
2. **`GapWorker` 预取边界与 `setHasFixedSize`**：`GapWorker` 利用帧间空档在 UI 线程预先创建或绑定即将进入屏幕的 `ViewHolder`；因此给横向子列表设置过大的 `initialPrefetchItemCount` 往往适得其反——用户屏幕只看得到 3 项，外层滑入时内层却一口气预绑十几个不可见项直接挤爆当前帧预算！此外，当列表自身宽高不受条目增删影响时开启 `setHasFixedSize(true)`，阻止局部更新向父容器蔓延重测重排；若启用稳定 ID（`hasStableIds`），其身份规则必须与 `DiffUtil.areItemsTheSame` 严格一致，切忌拿 `position` 当 ID（头部插一行就全表身份错位）。
3. **为什么裸调 `notifyItemChanged` 会闪烁，而不可变快照 + 整数位掩码 Payload 不会？** 提交给 `ListAdapter + DiffUtil` 的必须是**不可变列表快照**（原地修改同一个可变对象再提交，新旧版本看到的是同一份数据，永远差分不出差异）。更为隐蔽的是：`DefaultItemAnimator` 默认启用了变更交叉淡入动画（`supportsChangeAnimations = true`），不传 Payload 时会额外拉出第二个 `ViewHolder` 做透明度渐变，高频刷新下整行文字图片立刻狂闪！而在 `getChangePayload` 返回紧凑的**整数位掩码（`Int` bitmask）**后，动画器识别为就地局部更新，直接复用现存 `ViewHolder` 触发三参局部绑定：

```kotlin
override fun onBindViewHolder(holder: QuoteHolder, pos: Int, payloads: MutableList<Any>) {
    val mask = payloads.fold(0) { acc, p -> acc or (p as? Int ?: return onBindViewHolder(holder, pos)) }
    if (mask == 0) return onBindViewHolder(holder, pos) // 首次绑定、身份变化或空载荷必须走全量绑定
    if (mask and MASK_PRICE != 0) holder.renderPrice(getItem(pos))
    if (mask and MASK_SPARK != 0) holder.renderSparkline(getItem(pos))
}
```

*(防串图铁律：离屏 `ViewHolder` 收不到增量 Payload 且多次局部刷新可能被合并，因此位掩码只是“提示从最新模型重读哪些字段”，绝不能在 View 原状态上做相对累加；空 Payload 与全量绑定必须覆盖涨跌色、占位图、选中态与无障碍文本在内的全部控件。)*

### 2.2 自定义 Canvas 零分配绘制与硬件层取舍

专业金融 K 线、分时、波形或热力图无法靠拼装标准 `TextView` 胜任，必须下沉到自定义 `View.onDraw(canvas)`：

- **铁律一：`onDraw` 严格零临时对象分配**：`onDraw` 在拖动或高频推送时每秒执行 60–120 次。如果在里面随手 `Paint()`、`Path()`、`RectF()`、`DecimalFormat()` 或用集合操作符生成临时 `List`，数秒内就会制造海量短命对象反复引爆年轻代 GC 掉帧。全部画笔、路径与原始坐标数组（`FloatArray`）必须在初始化期预分配复用；技术指标在 `Dispatchers.Default` 上用原始数组算完后，以只读快照或在明确同步交换点轮换缓冲区交给 UI 绘制（避免后台线程正在改写 UI 正在遍历的同一块数组）。同时，当夜间模式或系统大字号变化时，静态缓存的颜色与 `Paint.textSize` 必须跟着更新。
- **铁律二：哪些内容值得缓存成硬件层（`LAYER_TYPE_HARDWARE`）？** `DisplayList` 只复用绘制命令，硬件层则会把子树光栅化进离屏 GPU 纹理再参与合成。若一块复杂图形静止不动只做短暂平移或透明度动画，临时硬件层能省掉重绘；但**对蜡烛、网格和十字线几乎每拍都变的实时图表，长期打开 `LAYER_TYPE_HARDWARE` 会导致每帧重画整张离屏纹理，白白多付显存、带宽与纹理拷贝账**！正确策略是按更新频率分层重绘（缩放/视口范围变更才重算静态刻度与背景网格，十字线移动只失效顶层读数），并实测慢帧分布后再决定是否启用临时硬件层。

### 2.3 专业图表多指手势仲裁与历史视口锚定

将支持横向拖动、双指缩放与长按十字线的自定义图表放进纵向滚动页时，必须同时防住“父子滑动打架”和“双指缩放抬起第一指导致图面瞬移”两大痛点：

1. **方向斜率仲裁**：`ACTION_DOWN` 只记起点与主指 `pointerId` 并放行（绝不一开始就锁死父拦截，否则手指落在图表上想上下看页面会滑不动）；等 `ACTION_MOVE` 越过 `touchSlop` 后按斜率裁决——横向拖动、双指缩放或长按十字线激活时立即调 `parent.requestDisallowInterceptTouchEvent(true)` 锁定本轮事件流；纵向滑动则直接放行给父容器。
2. **用 `pointerId` 追踪手指并优雅交接（防抬指跳变）**：在多指缩放时直接写 `getX(0)` 是重大隐患——当第一指抬起时，原本在 `index 1` 的第二指瞬间补位到 `index 0`，差值突跳几百像素就会让图面和惯性速度猛跳一大截！必须全程用 `pointerId` 寻址，并在 `ACTION_POINTER_UP` 做好基线交接：

```kotlin
when (event.actionMasked) {
    MotionEvent.ACTION_POINTER_UP -> {
        val liftedIdx = event.actionIndex
        if (event.getPointerId(liftedIdx) == activePointerId) {
            val newIdx = if (liftedIdx == 0) 1 else 0 // 选剩余手指接替主指
            activePointerId = event.getPointerId(newIdx)
            lastX = event.getX(newIdx) // 立刻以接替手指当前真实坐标重设基线，并重置速度追踪
        }
    }
}
```

3. **`ACTION_CANCEL` 兜底清理**：父容器半路截胡或系统中断触发 `ACTION_CANCEL` 时，无条件撤掉长按定时器、清空速度追踪与活动 `pointerId`。
4. **历史视口时间戳锚定**：新行情不断推入末尾时，只要用户向左滑动离开了最新端，就以**当前视口右边界的时间戳**为锚点，新数据只追加在序列末尾，确保用户正在研判的历史区间纹丝不动，直到主动点击“回到最新”才恢复跟随。

---

## 3. Jetpack Compose 性能模型与 View 混合栈五条硬边界

### 3.1 UI 技术体系选型矩阵

| 界面场景 | 首选技术选型 | 核心架构依据 |
| --- | --- | --- |
| **高频局部微刷新长列表** | View：`RecyclerView` + `ListAdapter` + 位掩码 Payload | 精准复用成熟 `ViewHolder` 与四级缓存，零组合对象开销，高频跳动下控帧最稳 |
| **专业多手势密集交互图表** | View：自定义 `Canvas`（预分配 + 原始数组 + 手势仲裁） | 完全掌控 `onDraw` 内存零分配、`pointerId` 与硬件图层策略 |
| **强状态联动表单 / 抽屉 / 设置页** | Jetpack Compose（Fragment 内嵌 `ComposeView`） | 声明式状态映射消灭大量命令式显隐同步样板代码，配合设计 Token 迭代极快 |

### 3.2 Compose 重组治理：状态下推、Strong Skipping 与诊断

Compose 经历 **组合 → 布局 → 绘制** 三阶段，核心优化只有一条：**把状态读取下推到最小作用域，让未变化节点被智能跳过（Skippable）**。

- **状态延迟读取（直达绘制阶段）**：如果一个高频倒计时或滑动偏移量在父级 Composable 就被解包读取，每次变化都会令父级作用域重跑组合；而把状态或 `State` 读取推迟到叶子组件，甚至传进 `Modifier.graphicsLayer { ... }` 或 `drawBehind { ... }` 的 Lambda 里，就能**完全跳过组合与布局阶段，只在绘制阶段读取更新**：

```kotlin
// 反例：父级直接读 animatedAlpha，每帧触发父级及兄弟组件重组
// 正例：将读取延迟到图形层 Lambda 内，完全跳过组合与布局，直达 RenderNode 绘制阶段
Box(Modifier.graphicsLayer { alpha = animatedAlphaState.value }) { StaticHeader() }
```

- **稳定性与 Strong Skipping Mode**：Compose 编译器插入位置组与槽表（SlotTable）追踪 remembered 状态，因此 `LazyColumn` 必须配唯一稳定业务 `key`（防头部插行导致下方项的 `remember` 错位）。自 Kotlin 2.0.20 起 Compose 默认开启 Strong Skipping Mode——稳定参数按 `equals` 对比、不稳定参数（如默认标准 `List`）按实例引用身份（`===`）判断是否跳过，且带捕获值的 Lambda 自动记忆。但前提是你传入语义正确的不可变快照：若上游每次刷新都重新复制一个内容相同的普通 `List`，`===` 检查照样失败；而**若为了骗过编译器把真正会原地改写的类标成 `@Immutable`，则会导致界面根本不刷新的严重 Bug**！配合 Compose Compiler Metrics/Reports 的 `classes` 与 `composables` 报告，即可精准揪出使模型不稳定的字段源头。

### 3.3 View 与 Compose 混合栈五条硬边界

![View 与 Jetpack Compose 混合栈架构边界](assets/03-view-compose-interop.svg)

生产级应用长期处于 View 与 Compose 共存态，要防止双导航栈打架、组合泄漏与视觉割裂，必须死守五条边界：
1. **单一导航宿主与返回调度**：由 Fragment 统一掌管多 Tab 返回栈，**绝不在同一应用再引入一套 Navigation Compose 搞双导航栈**；系统返回手势（含预测性返回）统一经 `OnBackPressedDispatcher` 分发——Compose 的 `BackHandler` 仅在覆盖层可见时启用，消费关闭弹层后状态同步关闭，避免手动关弹层又连带弹出底层页面一次退两层。
2. **强制绑定视图寿命销毁组合**：Fragment 内嵌 `ComposeView` 必须设置 `ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed`，确保压入返回栈销毁旧视图树时同步清理组合记忆。
3. **单一 `StateFlow` 真相源**：View 侧用 `viewLifecycleOwner + repeatOnLifecycle(STARTED)`、Compose 侧用 `collectAsStateWithLifecycle()` 共同消费同一份 `ViewModel` 状态流。
4. **唯一设计 Token 源与防重复 `sp` 缩放**：颜色、深浅色与动态涨跌色以 XML 资源（`values` / `values-night`）和偏好流为唯一源头，Compose 主题层直接桥接；文字字号保留 `sp` 语义由各自排版系统按当前 `Configuration` 解析（尤其 Android 14+ 支持非线性字体缩放），绝不能把 XML 维度先转为像素再当 `sp` 喂给 Compose 造成双重放大。
5. **混用边界停留在页面与弹层层级**：不在高频复用的 `RecyclerView` 单行内部反复嵌 `ComposeView`（若不得已用于异构列表，须专门评估组合复用与滚动卡顿代价）。

---

## 4. 排障思维与关键证据链

### 4.1 用同一滑动窗口区分“主线程录制慢”还是“GPU/队列堵”

排障切忌在每次改完代码后凭手感滑动下结论，务必建立固定刷新率、数据规模与操作路径的对照采样窗口：
- 系统侧：`adb shell dumpsys gfxinfo <pkg> reset` 后滑完固定轨迹立刻执行 `dumpsys gfxinfo <pkg> framestats`，解析每帧纳秒级时间轴（注意先剥离首次进入页面转场，避免大量轻帧淹没稳定滑动的长尾，且 `gfxinfo` 仅保留有限近期历史）；
- 应用侧：在 Debug 包按窗口挂载 `FrameMetrics` 监听器，用后台环形数组记录最近 120 帧总耗时、慢帧占比与 P95，且单独计数回调来不及消费的 `dropCountSinceLastInvocation` 防止误算成掉帧。
- **分段归因**：`INPUT` 高查 `MOVE` 命中扫描；`DRAW` 偶发跳高立刻在 Profiler 开启 **Record Java/Kotlin allocations**（只录短短几秒稳定拖动期），对比分配调用栈揪出 `onDraw` 里的字符串拼接、格式化或临时集合（静态堆快照看不到已回收的短命垃圾）；若主线程各桶都很轻而 `SYNC` / 整体掉帧依然高，转系统 Trace 核对 `RenderThread` 纹理上传或 `BufferQueue` 栅栏等待。

### 4.2 用重组计数反查具体状态读取点

遇到 Compose 表单或弹层掉帧，在 Android Studio **Layout Inspector** 打开重组计数并清零，只做一次可重复动作（如展开确认抽屉让倒计时跳 3 秒）：核对顶层容器、静态标题与倒计时叶子的 `recomposition / skip` 增量——如果静态标题跟着倒计时一起上涨而非被跳过，顺藤摸瓜看是顶层提前解包读取了时钟状态，还是上游每次重新复制了不稳定集合参数；改完下推后复测，并回到接近发布配置的包上验证实际帧预算（注意 Inspector 仅反映调试态执行次数，不代表真实耗时，且重组次数少却漏更新比多一次轻重组更糟）。

---

## 5. 架构师压力复盘卡

**1. 某自定义 K 线图表在拖动时每隔一两秒就会卡顿一拍，而单独看单帧逻辑计算不到 2ms。如何快速区分这是“输入计算慢”、“`onDraw` 分配引发的 GC 抖动”还是“三重缓冲排队等待”？**

<details>
<summary>展开口述要点</summary>

- **先用 `FrameMetrics` 分桶**：在固定手势窗口采 P95 与慢帧样本，看耗时尖峰落在 `INPUT_HANDLING_DURATION`（输入）、`DRAW_DURATION`（录制）还是 `SYNC/GPU` 阶段。
- **抓短命分配栈区分 GC 抖动**：`DRAW` 周期性毛刺多半不是画得慢，而是年轻代分配爆了触发 GC。用 Profiler 录制几秒稳定拖动的 Allocation 调用栈（而非静态堆快照），专门揪出 `onDraw` 里的 `DecimalFormat`、`Path` 或临时集合分配。
- **核查帧调度与跟随延迟**：若主线程各桶都很轻，转系统 Trace 对照 `RenderThread`、`BufferQueue` 栅栏等待及输入到呈现延迟，判断是否存在图形缓冲积压或重型离屏硬件层每帧重画。

</details>

**2. 实时行情列表在一直停留屏幕上时涨跌色刷新完全正常，但快速滑出屏幕再滑回来后，某几行却显示着旧涨跌色甚至保留了上一只股票的迷你折线图，排查的第一顺位是什么？**

<details>
<summary>展开口述要点</summary>

- **离屏不收增量 Payload 与 Holder 复用错位**：`RecyclerView` 的 `ViewHolder` 被复用给新条目或离屏期间状态多次变动时，可能根本收不到之前的增量 Payload，或者收到多次合并。
- **三点核心核查**：(1) 空 Payload、首次绑定以及身份发生变化时是否严格退回到**全量绑定路径**覆盖包括涨跌色、折线图、选中态和辅助描述在内的全部控件；(2) `getChangePayload` 位掩码是否只用于提示“从最新模型重读该字段”，而非在 View 原状态上做相对累加；(3) 提交给 `DiffUtil` 的列表是否每次都是独立不可变快照（且启用了稳定 ID 时业务身份是否一致）。

</details>

**3. 在 View + Compose 混合页面里，为什么在图表或列表上单指纵滑页面正常，但双指缩放刚抬起第一根手指时图表突然猛跳一大截？把 `touchSlop` 调大能解决吗？**

<details>
<summary>展开口述要点</summary>

- **调大 `touchSlop` 完全无效**：`touchSlop` 只负责判定刚开始移动的方向斜率阈值，抬指瞬移的根因是**把数组槽位下标 `getX(0)` 当成了同一根手指的持续标识**。
- **正确修法**：全程用 `pointerId` 配合 `findPointerIndex(activePointerId)` 追踪主指；进入双指缩放态暂停单指速度积分；在 `ACTION_POINTER_UP` 时用 `actionIndex` 判别离场手指，若主指离场，立刻选定剩余手指为新主指并以它**此刻最新的坐标**重置基线与清空速度追踪，彻底消灭几百像素的坐标跳变。

</details>

---

### 本仓库工程参考锚点

- **帧率观测与高频列表位掩码局部刷新**：[FrameMetricsTracker.kt](../../kotlin-app/feature/devtools/src/main/java/dev/nativeclients/harbor/feature/devtools/FrameMetricsTracker.kt) · [QuoteListAdapter.kt](../../kotlin-app/feature/market/src/main/java/dev/nativeclients/harbor/feature/market/QuoteListAdapter.kt) · [SparklineView.kt](../../kotlin-app/feature/market/src/main/java/dev/nativeclients/harbor/feature/market/SparklineView.kt)
- **零分配 Canvas K 线、原始数组指标与多指手势仲裁**：[ChartIndicators.kt](../../kotlin-app/core/model/src/main/kotlin/dev/nativeclients/harbor/core/model/ChartIndicators.kt) · [ChartViewport.kt](../../kotlin-app/core/model/src/main/kotlin/dev/nativeclients/harbor/core/model/ChartViewport.kt) · [CandleChartView.kt](../../kotlin-app/feature/market/src/main/java/dev/nativeclients/harbor/feature/market/CandleChartView.kt) · [ChartScrollView.kt](../../kotlin-app/feature/market/src/main/java/dev/nativeclients/harbor/feature/market/ChartScrollView.kt)
- **View / Compose 混合宿主与 XML Token 主题桥接**：[HarborTheme.kt](../../kotlin-app/core/design/src/main/java/dev/nativeclients/harbor/core/design/HarborTheme.kt) · [HarborComposeView.kt](../../kotlin-app/core/design/src/main/java/dev/nativeclients/harbor/core/design/HarborComposeView.kt) · [TradeDeskScreen.kt](../../kotlin-app/feature/trade/src/main/java/dev/nativeclients/harbor/feature/trade/TradeDeskScreen.kt)
- **对应自动化单测**：`ChartIndicatorsTest`、`ChartViewportTest`、`BackpressureCoalescingTest`

### 前置与延伸阅读

- 前置基础：[00-1 Android 系统底座、运行机制与构建交付链](00-1-android-fundamentals.md) · [00-3 Android 应用层开发骨架：组件、UI 体系、Jetpack 与现代架构](00-3-android-app-skeleton-and-architecture.md)
- 关联专题：[01 实时网络、长连接保活与弱网恢复](01-realtime-network-and-ws.md) · [07 跨语言 JNI 与端侧高性能计算权衡](07-cross-language-jni-and-native-compute.md)

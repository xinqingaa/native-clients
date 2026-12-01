# 海港 Android 架构方案

本文件是海港（Harbor）客户端的**强约束上游架构文档**，对标**高级客户端开发 / 客户端架构师**标准，明确工程骨架、核心选型取舍（ADR）、关键链路责任、高阶工程场景与交付治理基准。

> **范围说明**
>
> - **当前阶段专注 Android**（Kotlin，View/XML 为主、Jetpack Compose 为辅）；**iOS 阶段当前暂停**，文末仅保留未来双端共享的契约边界。
> - 产品与游客态规则见 [产品方案](product.md)，视觉 Token 见 [设计语言](design.md)，HTTP/WS 与故障注入契约见 [接口方案](../shared/services/docs/api.md)。
> - 本文讲**为什么这样设计、边界在哪、代价是什么**；具体怎么读代码、怎么 Review、怎么改功能、怎么调试，统一归属 `kotlin-app/docs/`。

---

## 1. 核心架构决策记录（ADR）

所有影响全局的技术选型在此钉死，不留“实现时再说”的模糊空间：

| 编号 | 决策主题 | 选定方案 | 不选的方案 | 选择理由与代价 |
| --- | --- | --- | --- | --- |
| **ADR-01** | 模块拓扑 | **10 个一等核心模块**：`:app` + 4 个 `:core:*`（`model`/`network`/`storage`/`design`）+ 4 个平级业务 `:feature:*`（`market`/`community`/`trade`/`account`）+ 首期随行的 `:feature:devtools`（`debugImplementation` 隔离，Release 零残留）。仅后期 C++ 性能对照专项按需增加基准模块 `:core:chart-native`。 | 单模块平铺；或把社区多媒体与调试面板边缘化为后期临时外挂 | 金融实时一致性与多媒体/长列表性能优化同为高级客户端架构师的必备核心能力，必须从第一天就纳入统一模块拓扑；`:feature:devtools` 从 Phase 1 起就服务所有场景调试与观测，通过 Gradle 构建变体保证 Release 零残留。 |
| **ADR-02** | 依赖注入与作用域 | **显式手写作用域容器**（`AppContainer` + 可整体销毁重建的 `SessionContainer`） | Hilt / Dagger 注解生成 | 零代码生成黑盒，面向 Flutter/Dart 背景学习者极易通读对象创建顺序、作用域边界和切账号回收逻辑；仍严格坚持面向接口装配。与 Hilt 的机制对照见 [DI 选型与 Hilt 对照](../kotlin-app/docs/di-and-hilt-guide.md)。 |
| **ADR-03** | 状态与数据流 | 统一 **UDF 单向数据流**（不可变 `UiState` + 显式 `Action` + 一次性 `Effect`），ViewModel 暴露 `StateFlow` | 分散的多 `LiveData` / 双向数据绑定 / 在 View 回调里直接写业务判断 | 状态迁移集中、纯函数式 Reducer 易于单测与 Code Review，View 与 Compose 消费同一套状态出口。代价是需控制大状态对象频繁拷贝，列表与 K 线高频项需局部拆分或节流。 |
| **ADR-04** | 网络与序列化 | `OkHttp`（HTTP + WebSocket）+ 显式 `JSONObject` 映射，HTTP 共用可取消的 `readData` | Retrofit 与编译期序列化暂缓 | 沿用已验证的错误信封、取消与会话刷新路径。代价是字段映射手写，契约变化由集成测试把关。若多模块重复维护映射或接口数量显著增长，再评估声明式接口。 |
| **ADR-05** | 本地存储与 SSOT | `Room`（行情快照、当前账号账本快照、待确认订单意图）+ `DataStore`（外观与涨跌色偏好）+ Keystore 加密凭据存储 | 纯内存无落盘；或全塞 `SharedPreferences` | 离线展示、进程被杀恢复、下单结果不明查单、数据库 Schema 升级与回滚兼容都依赖真实持久层。代价是需维护数据表账号隔离与迁移测试。 |
| **ADR-06** | UI 与混合栈边界 | 单 Activity + Fragment 导航为主；列表与 K 线用 View/XML；交易弹层、订单时间线与设置用 Fragment 内嵌 `ComposeView` | 全 Compose；或同时引入两套导航栈（Fragment + Navigation Compose） | 覆盖存量 Android View 体系（Fragment/RecyclerView/自定义 Canvas View）与 Compose 混合互操作核心难点，且导航与返回栈保持单一事实源。 |
| **ADR-07** | 金额与精度 | 协议传输十进制字符串；客户端领域层统一转为**整数分（`Long`）或 `BigDecimal`**，严禁 `Double`/`Float` 参与金额计算 | `Double` 直接加减乘除 | 避免浮点精度漂移，展示格式化与账本计算严格分离。 |
| **ADR-08** | 高阶场景可见化与验证 | **“App 内置 Debug 工程实验室（`debugImplementation` 隔离）+ 共享 mock `/api/v1/dev/faults`”双联动** | 仅靠纸面推导、纯终端日志或无法复现压力的 1fps 演示 | **一切高阶场景必须在 App 内可触发、可体验、可观测**（慢接口、丢回执、高频推流、心跳静默、FPS/启动/WS HUD、JNI A/B 切换、ANR 注入、切地址），同时通过 `src/debug` 与 `src/release` 隔离确保 Release 包零残留。 |

---

## 2. 模块拓扑与依赖红线

```mermaid
flowchart TD
    APP[":app<br/>Application / 启动DAG / AppContainer / 5-Tab导航宿主"]

    FM[":feature:market<br/>自选 / 市场 / 搜索 / 详情 / 专业K线View"]
    FC[":feature:community<br/>图文瀑布流 / 路演短视频流 / 多媒体性能"]
    FT[":feature:trade<br/>交易台 / Compose交易弹层 / 幂等提交与撤单"]
    FA[":feature:account<br/>登录注册 / 持仓 / 订单时间线 / Compose设置"]
    FD[":feature:devtools<br/>debugImplementation: 开发者选项与故障实验室"]

    CD[":core:design<br/>XML Token / Compose主题桥接 / 公共控件"]
    CN[":core:network<br/>OkHttp / DTO 映射 / WS状态机 / 拦截器"]
    CS[":core:storage<br/>Room / DataStore / 加密凭据 / 迁移"]
    CM[":core:model<br/>纯Kotlin领域与契约模型 / 错误与状态枚举"]
    CJ[":core:chart-native<br/>专项基准: NDK / JNI C++ 指标对照"]

    APP --> FM
    APP --> FC
    APP --> FT
    APP --> FA
    APP -. 仅 Debug 编译接入 .-> FD
    APP --> CN
    APP --> CS
    APP --> CD

    FM --> CD
    FM --> CN
    FM --> CS
    FM --> CM
    FM -. JNI 基准对照 .-> CJ

    FC --> CD
    FC --> CN
    FC --> CS
    FC --> CM

    FT --> CD
    FT --> CN
    FT --> CS
    FT --> CM

    FA --> CD
    FA --> CN
    FA --> CS
    FA --> CM

    FD --> CD
    FD --> CN
    FD --> CS
    FD --> CM

    CN --> CM
    CS --> CM
    CD --> CM
```

### 模块依赖红线（Review 必查）

1. **Feature 间禁止直接依赖**：`:feature:market`、`:feature:community`、`:feature:trade`、`:feature:account` 互相不可引用，跨 Feature 跳转与事件协作（如社区标的胶囊直达个股详情、个股详情拉起交易、未登录触发登录并续接原动作）通过 `:core:model` 定义的契约接口与 `:app` 路由协调器完成。
2. **`:core:model` 保持纯 Kotlin（JVM 库，无 Android 依赖）**：确保领域规则、金额计算、协议版本/序号校验可以毫秒级在 JVM 上执行单测。
3. **数据与网络层不感知 UI 技术**：`:core:network` 与 `:core:storage` 不引用 Fragment、View 或 Compose。

---

## 3. 作用域容器与生命周期治理

核心目标：**让每一条协程、每一条订阅、每一份缓存都有唯一明确的宿主与死亡时机**。彻底禁止把会话态和长连接散落塞进某个页面或 Activity ViewModel。

```mermaid
flowchart TB
    subgraph APP["AppScope（随应用进程存活）"]
        A1["AppContainer<br/>OkHttpClient / 公共 HTTP API / ConnectivityMonitor<br/>AppPreferences(DataStore) / StartupGraph<br/>PublicMarketStore / PublicWsCoordinator"]
    end

    subgraph SESS["SessionScope（随当前登录态存活；退出或切号时整棵销毁重建）"]
        S1["SessionContainer (sessionId + supervisorScope)<br/>AuthTokenProvider / 私有 HTTP API / 私有WS通道<br/>UserRoomDao(按userId隔离) / PendingOrderStore<br/>WatchlistRepo / AccountRepo / OrderRepo"]
    end

    subgraph SCR["ScreenScope（随导航目的地存活；配置变化保留，出栈或进程销毁按规则清理）"]
        V1["Feature ViewModel + SavedStateHandle<br/>页面UiState / 筛选条件 / K线视口 / 交易草稿"]
    end

    APP --> SESS
    SESS --> SCR
```

### 作用域归属与清理规则

| 作用域 | 持有内容 | 结束 / 切换时必须发生的动作 |
| --- | --- | --- |
| **AppScope** | 配置、依赖工厂、网络状态监听、主题/涨跌色偏好、公开行情缓存、公共 WebSocket 协调器、诊断探针 | 进程存活期间常驻；前台可见性变化驱动公共 WS 暂停与恢复 |
| **SessionScope** | 当前登录用户 `sessionId`、独立 `CoroutineScope(SupervisorJob())`、访问凭据与刷新锁、私有 WS 认证态与订阅、当前用户的私有仓储、待确认交易意图 | **退出或切账号时**：1) 立即 `cancel()` 整个 `SessionScope` 协程树；2) 关闭/去认证私有 WS；3) 内存态切回游客态或新建下一个 `SessionContainer`；4) 任何携带旧 `sessionId` 的迟到回调一律在写回边界丢弃 |
| **ScreenScope** | 页面级 `ViewModel`、`SavedStateHandle`、输入草稿、图表历史视口、滚动位置、单次搜索任务 | 页面退出导航栈时 `viewModelScope` 取消；消费者退出时减少 WS topic 引用计数；配置变化时由 ViewModel 保留；进程被杀时靠 `SavedStateHandle` + Room 恢复关键上下文 |
| **TransactionScope（一次下单提交）** | `previewId`、`clientOrderId`、15 秒倒计时、提交与查单恢复状态 | 发起 `POST /orders` **之前**落盘到 Room `pending_orders` 表；拿到终态或明确未受理错误后清理；超时/断连/杀进程重启后仍可按 `clientOrderId` 恢复 |

---

## 4. 六大底座骨架设计

### 4.1 冷启动依赖编排（Startup DAG）与首屏隔离

- **三个明确观测里程碑**：
  1. **TTID（Time to Initial Display）**：首帧绘制完成（系统 `reportFullyDrawn` 之前，展示骨架或本地缓存）。
  2. **TTFD（Time to Full Display）**：当前入口（自选首页）达到可交互状态并渲染出首屏数据（调用 `reportFullyDrawn()` 打点）。
  3. **Fresh Quote Ready**：实时行情首包快照到达，报价刷新为最新状态。
- **初始化分层原则**：
  - **主线程同步（严格最小化，预算尽可能低）**：仅初始化基础日志/崩溃钩子、创建 `AppContainer` 轻量外壳与读取同步主题配置；**严禁在 `Application.onCreate` 做磁盘全量扫描、建库阻塞、网络请求或同步初始化非首屏 SDK**。
  - **异步并发（不阻塞首帧）**：读取本地加密会话状态（决定游客态还是恢复 `SessionContainer`）、加载本地 Room 缓存行情快照渲染首屏、拉取自选证券资料与报价。
  - **严格首屏依赖隔离**：自选首页仅依赖「证券资料 + 当前自选列表 + 对应报价」，**绝不等待市场概览（`/api/v1/market`）、资金流向、K 线或账户历史订单**。市场概览推迟到进入「市场」Tab 时触发（或低优先级独立异步拉取，失败与慢响应零影响自选首页）。
  - **懒加载**：Compose 运行时、自定义 K 线重型资源、图表历史分页与后续 JNI 库仅在首次进入对应页面时初始化。

### 4.2 实时通信与弱网/切网状态机

```mermaid
stateDiagram-v2
    [*] --> Idle: 无前台活跃消费者
    Idle --> Connecting: 前台可见且有订阅消费者
    Connecting --> Authenticating: 收到 hello(epoch, heartbeatInterval) 且处于登录态
    Connecting --> Subscribed: 收到 hello 且处于游客态
    Authenticating --> Subscribed: 收到 authenticated
    Authenticating --> Reconnecting: 4001 凭据失效 -> 尝试刷新凭据
    Subscribed --> Subscribed: 正常收包(校验 epoch 与单topic连续 sequence)
    Subscribed --> Resyncing: 发现 sequence 缺口或 epoch 变化
    Resyncing --> Subscribed: 重新 subscribe 收到最新 snapshot
    Subscribed --> Reconnecting: 心跳超时(未收pong) / 断网 / 网络切换 / 异常断开
    Reconnecting --> Connecting: 指数退避(含抖动) + 确认网络可用
    Subscribed --> Idle: 应用进入后台或消费者归零(延迟宽限后释放)
```

- **单连接多路复用 + 引用计数**：整个 App 维护单一连接协调器（避免每个页面或每个列表行各自建连）。按 `topic`（如 `quote:HK.00700`、`candles:HK.00700:1d`、`orders`）做消费者引用计数，计数由 `0 -> 1` 发送 `subscribe`，由 `1 -> 0` 发送 `unsubscribe`。
- **切网与假死识别**：通过 `ConnectivityManager.NetworkCallback` 监听默认网络变更与能力丢失；同时按服务端 `hello.heartbeatInterval`（20s）维护应用层 `ping/pong` 超时窗口，即使底层 TCP 在 Wi-Fi 切蜂窝时未立即抛出 RST，也能在超时窗口内判定连接假死并触发重建。
- **陈旧数据标记**：进入 `Reconnecting` 或 `Resyncing` 时，UI 保留上次有效报价但显式标出“连接中断 / 正在恢复”与最后更新时间；只有新连接收到对应 topic 的 `snapshot` 后才恢复为新鲜态。

### 4.3 状态管理、本地持久化与交易一致性

- **SSOT（单一事实源）分层**：
  - 服务端是自选、资金、持仓、委托与成交的**最终权威账本**；
  - 客户端 Room 数据库是本地持久化事实源（缓存公开证券/最近行情、当前用户私有快照、待确认订单意图）；
  - 页面 ViewModel 从 Repository 暴露的 `Flow` 派生不可变 `UiState`，不让多个页面各自存一份互相打架的持仓或余额副本。
- **交易幂等与进程重建闭环**：
  - 核对页保存 `previewId`、价格/数量与 `expiresAt`（服务端时钟基准），草稿存入 `SavedStateHandle` 抵抗进程被杀。
  - 点击提交前生成并落盘 `PendingOrderIntent(userId, clientOrderId, previewId, instrumentId, side, limitPrice, quantity, createdAt)`。
  - 若请求超时、断连或进程被杀重启，`OrderRecoveryCoordinator` 自动按 `clientOrderId` 调 `GET /orders/by-client-id/{clientOrderId}`：查到则对齐真实状态；未查到且仍在合理窗口内则按原 `(previewId, clientOrderId)` 幂等重试；明确收到 `PREVIEW_EXPIRED` 且查无委托才移除意图并提示用户重新核对。

### 4.4 渲染背压、自定义 K 线与 View/Compose 混合边界

- **协议消费与 UI 渲染解耦（背压策略）**：
  - WebSocket 收包线程仅负责解析 JSON、校验 `epoch`/`sequence`、更新内存最新态（合批 Map），绝不逐条直接触发主线程全量刷新。
  - UI 订阅层对高频报价采用时间窗合并/节流（例如 100–200ms 合批发射），`RecyclerView` 使用 `ListAdapter + DiffUtil` 配合 `getChangePayload` 仅刷新变动的价位/涨跌色文本，不触发整行 `onBindViewHolder` 或闪烁。
- **自定义 K 线 View 边界**：
  - 绘制阶段（`onDraw`）严禁分配 `Paint`、`Path`、`RectF`、`DecimalFormat` 等临时对象；坐标与可见柱范围预计算好再绘制。
  - 触摸手势：横向拖动与长按十字线触发时调用 `parent.requestDisallowInterceptTouchEvent(true)` 接管父容器滚动；新行情推送到达时，若用户正处于历史读数/拖动视口，仅更新最新柱数据，**不强制把视口拉回最新**。
  - 预留纯接口 `ChartIndicatorCalculator`：前期由 Kotlin 在后台调度器计算 MA/EMA/BOLL，后期在 `:core:chart-native` 提供 C++ JNI 实现做同负载对照。
- **View 与 Compose 混合页面分工与铁律**：

| 页面 | 实现方式 | 架构用意 |
| --- | --- | --- |
| 应用外壳与 5-Tab 底部导航 | 单 Activity + 5 个独立导航栈的 Fragment 容器 + 底部 5-Tab 导航栏（自选/市场/社区/交易/账户） | 掌握 Fragment 生命周期、多返回栈状态保存与恢复 |
| 自选、搜索、自选管理 | `RecyclerView` + `ListAdapter`/`DiffUtil` + `ItemTouchHelper` | 高频局部刷新（Payload）与拖拽重排 |
| 市场、账户 | `RecyclerView` 多类型条目 | 指数卡、广度条、平铺行混排与局部更新 |
| 个股详情与专业 K 线 | View/XML + 自定义 `CandleChartView`（Canvas：分时/VWAP、日周月K、MA/BOLL、VOL/MACD/RSI）+ 五档盘口 | 测量/布局/绘制、零分配 `onDraw`、手势冲突与高频更新 |
| 社区（图文动态流 + 路演短视频流） | `:feature:community`：`RecyclerView`（多图 1/4/9 宫格 + Coil + `RecycledViewPool`）+ `ViewPager2` + `Media3/ExoPlayer` | 一等核心多媒体战场：大图内存/Bitmap OOM 治理、长异构列表流畅度与短视频预加载/首帧起播优化 |
| 交易台与交易弹层 | Fragment 内嵌 `ComposeView` / `BottomSheetDialogFragment` 承载 `ComposeView` | 复杂表单联动、15 秒倒计时、五档填价与步骤状态机 |
| 订单详情时间线、设置与开发者选项 | `Fragment` 承载 `ComposeView`（开发者选项入口收于设置页底部，仅 `debugImplementation` 接入） | Fragment/Compose 互操作、主题桥接与 Debug/Release 构建变体隔离 |

- **混合互操作五条铁律**：
  1. 导航归 Fragment 统一管理，不引入第二套导航栈（Navigation Compose）。
  2. `ComposeView` 统一配置 `ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed`，避免 Fragment 视图销毁后组合泄漏。
  3. View 与 Compose 读取同一份 `ViewModel` 的 `StateFlow`（View 侧用 `repeatOnLifecycle(STARTED)`，Compose 侧用 `collectAsStateWithLifecycle()`）。
  4. 颜色 Token 以 `:core:design` 的 XML 资源（`values` / `values-night`）为唯一来源，Compose 主题从同一资源桥接；涨跌色（红涨绿跌 / 绿涨红跌）统一从 `AppPreferences` 的 `StateFlow` 驱动。
  5. 不在 `RecyclerView` 单行内嵌 `ComposeView`，混用边界停留在页面与弹层层级。

### 4.5 可观测性、构建与交付治理底座

- **轻量内建观测探针（Debug / Benchmark 可查）**：
  - 启动打点：记录 `Application.onCreate` → `MainActivity.onCreate` → TTID → TTFD → Fresh Quote 各节点耗时与阻塞任务名。
  - 渲染与主线程健康度：Debug 构建启用 `StrictMode`（检测主线程磁盘/网络 I/O）；接入 `FrameMetricsAggregator` 统计高频行情和 K 线拖动时的慢帧/冻帧比例；提供主线程卡顿阈值采样日志（辅助定位 ANR 根因）。
- **构建、R8 与包体治理**：
  - 建立三项量化基线：Clean Build / 增量构建耗时、Release APK/AAB 各组成部分体积（DEX / 资源 / 字体 / Native so 占比）、R8 混淆后的关键业务冒烟与 `mapping.txt` 堆栈还原验证。
  - 字体与静态资源优化需在候选包上实测中文证券名、等宽数字（tabular）、字重与回退效果。
- **升级与回滚兼容**：
  - Room 导出 schema JSON（`exportSchema = true`），每次表结构变更附带 `Migration` 单元测试；显式网络映射仅读取契约字段，并为新增可选字段提供安全默认值，演练新旧契约及回滚场景。

---

## 5. 四条核心运行时链路

### 链路 1：冷启动到自选首页可用（支持游客态与登录态）

```mermaid
sequenceDiagram
    participant Sys as Android系统
    participant App as HarborApplication / StartupDAG
    participant Act as MainActivity
    participant Store as Storage(Room/DataStore)
    participant Net as Network(HTTP/WS)

    Sys->>App: 进程创建 -> onCreate()
    App->>App: 仅同步初始化轻量外壳与主题配置
    Sys->>Act: onCreate() -> 建立导航宿主与首帧(TTID)
    par 并行异步启动任务(不阻塞首帧)
        App->>Store: 读取加密凭据 -> 决定游客态或创建SessionContainer
        App->>Store: 读取上次缓存的证券资料与报价快照 -> 渲染缓存首屏
        App->>Net: 拉取 /instruments + 自选(/watchlist/example 或 /watchlist) + /quotes
    end
    Net-->>Act: 首屏必需数据汇合 -> 渲染并上报 TTFD (reportFullyDrawn)
    Note over Act,Net: /market(市场概览) 不在首屏关键路径，延迟至切入市场Tab或独立低优先级拉取
    Act->>Net: 启动公共WS(登录态附带authenticate) -> 订阅当前可见报价topic
    Net-->>Act: 收到 snapshot -> 标记 Fresh Quote Ready
```

### 链路 2：游客按操作触发登录 & 切账号硬隔离

1. 游客在个股详情点击「交易」或「加自选」→ 路由层记录 `PendingAction`（如 `OpenTrade(HK.00700, BUY)`）→ 弹出登录/注册弹层。
2. 登录成功 → `AppContainer` 签发新 `sessionId`，创建全新 `SessionContainer`，在现有 WS 连接发送 `authenticate` 或建立认证通道 → 消费 `PendingAction`，无缝继续打开交易弹层。
3. 用户点击「退出」或「切换账号」→ `AppContainer` **先原子递增/替换 `sessionId` 并 `cancel()` 旧 `SessionContainer` 协程树** → 清理旧内存快照、关闭私有订阅 → 若此前有账号 A 的慢请求恰好在网络层返回，因 `requestSessionId != currentSessionId` 在仓储写回前直接丢弃，绝不进入 UI 或账号 B 的本地表。

### 链路 3：网络切换 / 心跳假死到行情恢复

1. 设备从 Wi-Fi 切至蜂窝或服务端触发 `wsDropPong` → `ConnectivityMonitor` 收到网络切换回调，或 `MarketStream` 超过心跳宽限未收到 `pong`。
2. 状态机转入 `Reconnecting`，向 UI 发布连接中断状态（保留现有报价并标明陈旧），关闭旧 socket。
3. 新网络就绪后按指数退避重建连接 → 收到新 `epoch` 的 `hello` → 若已登录先认证（4001 时串行触发单飞 `refreshToken`）→ 重新订阅当前引用计数 > 0 的所有 topic。
4. 收到各 topic 的新 `snapshot` 后重置单 topic `sequence` 基线，覆盖旧状态并清除断线提示。

### 链路 4：委托提交、进程被杀与结果不明恢复

1. 用户在交易 Compose 弹层点击「核对」→ 调 `POST /orders/previews`，将 `previewId`、价格、数量、`expiresAt` 写入 `SavedStateHandle`。
2. 点击「确认提交」→ 生成 `clientOrderId` → **先写入 Room `pending_orders` 表** → 调 `POST /orders(previewId, clientOrderId)`。
3. 若发生超时、断连（或 mock 开启 `dropNextOrderCommitResponse`）甚至进程被系统回收：
   - 恢复后 `OrderRecoveryCoordinator` 扫描当前用户的 `pending_orders`；
   - 先调 `GET /orders/by-client-id/{clientOrderId}`：若服务端已受理，直接对齐服务端最新状态（可能已部分成交/全部成交/待成交）并清理本地 pending 记录；
   - 若服务端未查到且未过期，按原 `(previewId, clientOrderId)` 幂等重试；若明确返回 `PREVIEW_EXPIRED` 且查无委托，清理 pending 记录并提示用户重新核对。
4. 撤单与成交竞态：点击撤单只发送意向，最终状态完全以服务端返回的 `Order` 与 `orders` topic 快照为准，绝不在客户端把已成交股数回滚。

---

## 6. 三梯队 · 14 项高阶工程场景与验证矩阵

以下 14 项场景是海港对标**高级客户端开发 / 架构师**的核心验收面（覆盖金融实时一致性 + 社交多媒体显性性能优化），全部要求通过 **Debug 工程实验室 + 共享 mock** 在 App 内可直观体验与量化观测，直接映射到 [九个能力域](README.md#九篇核心正文大纲)：

### 第一梯队：底座骨架（Phase 1–3 必须全部打通）

| # | 场景 | 压力/复现手段 | 必须拿到的验证证据 | 能力域 |
| --- | --- | --- | --- | --- |
| **S1** | 冷启动慢接口隔离 | 开启 mock `/market` 5s 延迟或 500 报错 | 自选首页 TTID/TTFD 不受阻塞；启动打点日志证明并行与隔离 | 01, 02, 04, 08 |
| **S2** | 游客升级登录 & 切号竞态 | 注入慢响应，让账号 A 请求在切至账号 B 后返回 | JVM 竞态单测 + 真机实测：旧响应被 `sessionId` 屏障拦截，零串数据 | 01, 04, 05 |
| **S3** | 进程被杀（Process Death）恢复 | `adb shell am kill` 或开发者选项“不保留活动”模拟核对页被杀 | 重入后交易草稿/待查单意图仍在，过期引导重核对，不崩溃不丢状态 | 02, 03, 04, 05 |
| **S4** | 下单受理后丢回执的幂等恢复 | 开启 mock `dropNextOrderCommitResponse` | 按 `clientOrderId` 查单恢复同一笔委托，服务端账本仅有一笔订单 | 04, 05, 09 |
| **S5** | 切网（Wi-Fi ↔ 蜂窝）与心跳假死 | 开启 mock `wsDropPong` + 真机可达地址切网 | 超时识别假死、旧报价标陈旧、退避重连并以新快照恢复新鲜态 | 02, 05, 06, 08 |

### 第二梯队：渲染、并发、混合栈与多媒体性能（Phase 4–5 核心硬骨头）

| # | 场景 | 压力/复现手段 | 必须拿到的验证证据 | 能力域 |
| --- | --- | --- | --- | --- |
| **S6** | 高频行情推送背压与局部刷新 | 开启 mock 20–30 msg/s 高频压测模式，持续滚动自选列表 | 合批节流前后对比：`FrameMetrics` 慢帧率下降、DiffUtil Payload 生效、无闪烁 | 01, 03, 05, 08 |
| **S7** | 自定义 K 线手势冲突与零分配绘制 | 在详情页纵向滚动与 K 线横滑/十字线交叉操作 + 高频推送 | 手势互不打架、历史视口不被新 tick 拉回、Profiler 观察 `onDraw` 内存分配平稳 | 03, 08 |
| **S8** | View 与 Compose 混合栈边界 | 反复进出交易 BottomSheet、订单时间线与设置页，切换深浅色与涨跌色 | 无组合泄漏、View/Compose 主题与涨跌色同步、软键盘与单返回栈行为一致 | 02, 03, 04, 06 |
| **S13** | 社区多图长列表内存峰值与流畅度 | `:feature:community` 图文流（mock 本地生成的 4K/1080p/720p 真实多图 + 游标分页快速狂滑） | Memory Profiler 对比下采样/三级缓存前后 Bitmap 峰值与 GC 次数；离屏取消请求生效、`RecycledViewPool` 降低滑动掉帧 | 01, 03, 05, 08 |
| **S14** | 路演短视频起播首帧与播放器池治理 | `:feature:community` 竖屏短视频流（`ViewPager2` + `Media3/ExoPlayer` 播放本地生成真实 MP4 + HTTP Range 分片限速） | 对比无预加载 vs 邻页预缓冲/边下边播的首帧起播耗时（TTFF）；验证播放器池复用、`SurfaceView`/`TextureView` 渲染差异与离屏释放无泄漏 | 02, 03, 05, 08 |

### 第三梯队：底层边界、可观测与交付治理（Phase 6 专项打透）

| # | 场景 | 压力/复现手段 | 必须拿到的验证证据 | 能力域 |
| --- | --- | --- | --- | --- |
| **S9** | 主线程卡顿与 ANR 根因定位 | 构造可控主线程磁盘 I/O / 锁竞争 / 阻塞样本 | StrictMode 告警 + 主线程卡顿采样/Perfetto Trace 定位根因，对照修复前后数据 | 02, 08, 09 |
| **S10** | K 线指标计算的 JNI / C++ 对照 | 同输入大样本 K 线分别跑纯 Kotlin 与 `:core:chart-native`（C++ JNI） | 同条件对比计算耗时 + JNI 拷贝开销 + ABI 体积增量 + Native 堆栈还原，给出是否值得引入的结论 | 01, 06, 07, 08, 09 |
| **S11** | 构建速度、R8 混淆与字体/资源体积治理 | 引入定制数字/中文字体并开启 Release R8 裁剪 | Clean/增量构建基线、APK Analyzer 占比分析、字体子集与回退检查、R8 包核心路径冒烟与 mapping 还原（含验证 `:feature:devtools` 零残留） | 03, 07, 08, 09 |
| **S12** | Schema 迁移与线上回滚兼容演练 | 升级 Room 表结构并模拟服务端新增/裁剪字段与版本回滚 | `MigrationTestHelper` 通过、未知字段不崩溃、回滚场景下未完成订单仍可查回 | 05, 07, 09 |

---

## 7. 当前现状差距与分阶段演进路线

### 现有实现与目标架构的真实差距

当前源码状态与构建、真机记录见 [Android 工程 README](../kotlin-app/README.md)。S13、S14 的性能结论以同条件真机记录为准。

### 分阶段实施路线（每阶段均同步更新 `kotlin-app/docs/`）

1. **Phase 1｜10 模块核心骨架、开发者面板与启动隔离**：扩展 `shared/services` 可控故障开关 → 一次性建立 10 模块拓扑（含首期随行的 `:feature:devtools` 调试面板与 `AppContainer`）+ Startup DAG + 基础观测探针 → 迁移现有公开行情并解耦市场概览依赖 → 验收 **S1**。
2. **Phase 2｜会话作用域、持久化与切网状态机**：引入 Room + DataStore + 加密凭据 → 落地登录/注册/游客升级与 `SessionContainer` 销毁重建隔离 → 完善自选管理与 WS 切网/心跳状态机 → 验收 **S2、S5**。
3. **Phase 3｜交易台闭环、Compose 互操作与幂等恢复**：以 Fragment 内嵌 `ComposeView` 落地独立交易台、交易核对弹层、订单时间线与设置页 → 实现 `SavedStateHandle` + `pending_orders` 事务恢复与账户闭环 → 验收 **S3、S4、S8**。
4. **Phase 4｜高频渲染背压与专业 K 线打磨**：落地高频推流背压节流、DiffUtil Payload、专业 Canvas K 线（分时/VWAP、日周月K、MA/BOLL、VOL/MACD/RSI）、手势拦截与零分配绘制 → 验收 **S6、S7**。
5. **Phase 5｜社区图文长列表与路演短视频性能优化**：落地 `shared/services` 社区 Feed 接口与本地真实图片/MP4 生成托管脚本（支持 HTTP Range 与限速）→ 在 `:feature:community` 攻克多图内存/Bitmap 峰值与 `ViewPager2 + Media3/ExoPlayer` 短视频预加载、首帧起播与播放器池复用 → 验收 **S13、S14**。
6. **Phase 6｜架构师级底层治理专项**：逐项完成主线程卡顿/ANR（**S9**）、C++ JNI 对照（**S10**）、构建/R8/字体与包体治理及 Release 零残留验证（**S11**）、Room 迁移与回滚兼容（**S12**），并按需反推沉淀 `docs/android/` 核心原理正文。

---

### Phase 5 作用域与资源决策

- 图文使用 View/XML、RecyclerView 与 Coil，图片解码尺寸由 View 决定，共用有限内存和磁盘缓存。图文和视频仅在社区可见后加载，分页状态由页面 ViewModel 管理。个人互动通过既有会话容器续接、刷新与隔离。
- 路演使用 ViewPager2、Media3 的 `DefaultPreloadManager` 与页面持有的播放器池。最多两个播放器实例，只有当前页绑定 Surface 并播放。邻页缓存仅保留前后各一页，当前页缓冲不足时优先当前页。离屏停止预取、解绑 Surface 和释放播放器，返回用稳定 ID 和位置恢复。默认 `SurfaceView`，低版本上若滑动出现遮盖异常，使用 Debug 对照验证后再决定设备回退策略。
- 社区复用现有一级导航顺序。标的点击由宿主导航进入个股详情，公开报价复用行情仓储。`src/debug` 装配测试开关和诊断展示，Release 使用固定生产策略。

## 8. 未来 iOS 阶段的共享契约边界（当前暂停）

待 Android 阶段全部吃透并验收完成后，再启动 `swift-app/`（Swift + SwiftUI）。届时双端继续保持：

- **共用**：[产品方案](product.md)、[设计语言](design.md)、[接口与故障契约](../shared/services/docs/api.md) 及 `shared/services` 本地服务。
- **独立**：语言运行时、并发模型（Kotlin Coroutines vs Swift Concurrency）、生命周期宿主、持久化实现与 UI 渲染，不做跨端代码共享，也不机械照搬 Android 类名与分层。

# 01｜实时网络、长连接保活与弱网恢复

移动端实时业务（金融行情、即时通讯、订单状态同步、直播弹幕）最难的从来不是“在实验室 Wi-Fi 下把接口调通”，而是**真实网络随时会抖动、多网卡切换、静默假死，且用户的账号与页面寿命会并发交错**。一旦放到地铁、电梯、弱信号或 Wi-Fi 切 5G 的现场，缺乏架构治理的客户端立刻就会暴露一连串连锁事故：并发刷新把有效会话踢下线、链路半死却显示在线、切网后死磕旧网卡十几秒、重连后旧 HTTP 覆盖新推送、高频行情把主线程拖垮掉帧。

本文的**全局核心矛盾**在于：**低延迟、强一致的实时同步体验，与移动弱网多网卡波动、多线程并发写回竞态以及 16.6ms 渲染预算之间的冲突**。评审实时网络架构时，必须同时盯紧四个定量维度：

1. **建连与切网恢复耗时**（从系统路由切换到新主题 `snapshot` 就绪上屏的耗时）；
2. **并发 401 刷新单飞率**（同代凭据过期瞬间实际发出的 refresh 请求数，目标严格为 `1`）；
3. **弱网陈旧态与序号自愈率**（断网/缺口期间是否零错误累加且清晰标注 `Stale`）；
4. **高频推流下的端到端延迟与帧预算**（`IN/s vs PUB/s` 消费比及列表滚动慢帧率）。

![Android 实时网络与弱网恢复通用分层架构总览](assets/01-overview-realtime-network.svg)

---

## 1. HTTP 链路边界、实时通道选型与并发 401 单飞刷新

### 1.1 实时通道选型：短轮询 vs SSE vs WebSocket

并非所有“实时需求”都该无脑上 WebSocket，架构评审首先要在通信形态与能耗成本间做选型：

| 方案 | 通信方向与复用能力 | 移动弱网与省电成本 | 适用边界与失效场景 |
| --- | --- | --- | --- |
| **短轮询（HTTP Polling）** | 单向拉取，每次都要经过 HTTP 头冗余开销 | 高频轮询极其耗电且浪费网关连接 | 仅适合低频（30s+）或降级兜底；秒级行情会产生海量无效请求 |
| **SSE（Server-Sent Events）** | 服务端向客户端单向长流推送，原生走 HTTP/HTTPS | 断线天然支持 `Last-Event-ID` 续传，穿透代理友好；但**无法客户端动态发帧调整订阅** | 适合单向 AI 流式文本输出、固定频道通知；不适合多标的动态高频增删订阅与双向心跳探活 |
| **WebSocket** | **全双工二进制/文本帧**，一条 TCP 连接多路复用数百个主题 | 需要自己实现应用层双向心跳与重连状态机 | **金融行情、IM、高频实时状态同步标准解**：客户端按可见页面用引用计数动态发送 `subscribe`/`unsubscribe`，一条通道通吃公共与私有推送 |

### 1.2 OkHttp 基础设施的四条工程红线

在 Android 上，OkHttp 往往同时服务普通 HTTP、图片库与 WebSocket。不必陷入源码内部参数细节，上线前守住四条硬边界即可避开 90% 的连接池事故：
1. **全进程复用唯一基座 `OkHttpClient`**：每个独立实例都自建 `Dispatcher` 线程池和 `ConnectionPool`。反复新建实例不仅失去 HTTP/1.1 Keep-Alive 与 HTTP/2 多路复用收益，弱网堆积时还会耗尽文件描述符（FD）；局部改超时必须通过 `baseClient.newBuilder()` 派生共享底层池。
2. **分段超时必须配合 `callTimeout` 兜底**：只配 `connectTimeout` 和 `readTimeout` 挡不住“滴水式慢响应”——只要服务端每几秒吐 1 个字节，单次请求能悬垂数分钟把线程池卡死。生产环境必须设置总超时 `callTimeout`，并审慎评估关闭意外跨域重定向（`followRedirects(false)`）。
3. **严格区分传输层重试与业务层幂等**：收到网络异常不足以证明服务端没收到请求。对于下单、支付、发帖等**非幂等写操作，严禁依赖拦截器自动重试**，可靠恢复必须上移至业务层按幂等键先查单再决策。
4. **理清拦截器层级与刷新独立调度**：通用业务 Header 与请求日志挂在 `Application Interceptor`（整次调用只跑一次），每次实际网络报文观测挂在 `Network Interceptor`。特别注意：**同步拦截器或 `Authenticator` 里若并发等待刷新，切忌把刷新请求排回同一个可能已满额的单主机调度队列里导致饥饿死锁**——刷新请求要么运行在独立隔离调度路径并跳过 401 递归，要么由业务调用释放连接名额后挂起等待会话协调器。

### 1.3 并发 401 刷新风暴与 Single-Flight 单飞闭环

现代鉴权普遍采用「短效 `accessToken`（AT）+ 长效 `refreshToken`（RT）」并开启 **Refresh Token Rotation（刷新令牌轮换）**——每次用 `RT1` 换取 `AT2 / RT2` 后旧 `RT1` 立即作废；一旦服务端再次收到 `RT1`，会判定为重放攻击，**直接把整个会话连同刚签发的 `AT2` 全部吊销**。因此首页并发 3 个私有接口同时撞上 `401` 时，若各自带 `RT1` 去刷，第二个请求就会瞬间把第一个刚救活的账号踢下线。

![并发 401 刷新风暴 vs Single-Flight 单飞刷新](assets/01-auth-single-flight.svg)

行业标准解是 **「会话级 Single-Flight 单飞协调器 + 代次屏障 + `SessionScope` 托管」**，其完整因果闭环如下：

```kotlin
// 关键思想：入锁只管核对版本与认领/复用在途 CompletableDeferred；出锁挂起等网络，切号先作废代次
suspend fun awaitValidToken(failedToken: String, callerGeneration: Long): TokenResult {
    val deferred = mutex.withLock {
        if (callerGeneration != currentGeneration) return TokenResult.SessionInvalidated
        if (currentToken != failedToken) return TokenResult.Refreshed(currentToken)
        inFlightRefresh ?: sessionScope.async { executeRefreshAndPersist() }.also { inFlightRefresh = it }
    }
    return deferred.await()
}
```

1. **会话级锁 + 共享在途结果**：不用全局网络大锁（避免把公开接口卡死），而是在当前会话维护一把轻量 `Mutex`。入锁后先核对当前 Token 是否已被上一棒更新，若没变则创建或复用同一个在途 `Deferred`——**出锁后再挂起等待**，这不仅消除了成功路径的重复刷新，更避免了“第一棒超时失败后，排队的第二、第三棒继续轮流再超时一遍”的串行卡死；
2. **`SessionScope` 托管刷新寿命**：绝不能让刷新请求继承“触发 401 那条页面协程”的生命周期！试想页面关闭或 WS 断开瞬间刚好触发了 `refresh(RT1)`，请求到达服务端完成了轮换，调用方协程取消导致客户端没来得及把 `RT2` 落盘，整个会话直接报废。把刷新托管在 `SessionScope` 上，调用方只挂起等待；只有用户主动登出或切账号销毁整棵 `SessionScope` 时，刷新才随之终止；
3. **三类刷新结果的确定性分流**：

| 刷新期间结果 | 协调器核查边界 | 发布给等待者与落盘动作 |
| --- | --- | --- |
| **refresh 明确拒绝（401/403）** | 核对响应仍属于当前会话代次（刷新自身永不递归进 401 链） | 在受保护提交区内清理凭据、失效私有会话退回游客态，终止本批等待者 |
| **无网、DNS 失败或超时** | 缺少服务端否定凭据的证据（不可误判失效） | **保留本地 RT 供下次恢复**，向调用方返回可重试错，禁止死循环自动重刷 |
| **刷新途中发生切号（A→B）** | 提交前校验响应捕获的 `sessionGeneration == currentGeneration` | 哪怕账号 A 最终刷新成功，也不得落盘、不得重放、不得清理 B 的新凭据，静默丢弃 |

*(注：若服务端已轮换 RT 但回包在半路超时丢失，单靠客户端无法凭空还原新 RT，需保留旧 RT 配合服务端宽限契约或在下一次明确拒绝后引导重登；写入新 `AT/RT` 必须作为一个记录原子替换加密存储。)*

---

## 2. 长连接保活、TCP 半开假死与 Android 多网卡切网

### 2.1 为什么 TCP 断开时客户端经常“毫无察觉”？

许多开发以为监听了 WebSocket 的 `onFailure` / `onClosed` 就万事大吉。但在真实移动网络下，最隐蔽、最高发的是 **TCP 半开假死（Half-Open Connection）**：
1. 正常断开依赖双方交换 `FIN` 或 `RST` 报文，读线程收到才会立刻抛 `EOFException` / `SocketException`；
2. 但在进电梯、家用路由器断电、或运营商基站 NAT 网关静默几分钟回收端口映射时，**中间链路直接蒸发，没有任何一方给手机发 `FIN` 或 `RST`**；
3. 只要客户端不主动写字节探测，本机 Linux 内核的 TCP 状态机就会一直停在 `ESTABLISHED`，上层读协程无限挂起，画面彻底冻结在“显示在线、实际失联”。

系统内置的 TCP Keep-Alive 探测周期长达小时级且常被网关过滤，因此移动端长连接**必须依赖应用层双向心跳**：握手 `hello` 帧由服务端统一下发心跳间隔（如 `20s`），客户端按单调时钟发出 `ping` 后启动一个**有限宽限期（如 `10s`）的 `pong` 闹钟**；超时未回立刻判定假死，主动 `cancel()` 底层 Socket 切入重连状态机。并发模型上，用单协程 `select` 同时复用**收包通道、订阅变更通道与最近超时闹钟**，即可把心跳、订阅增删与收包收拢在无锁顺序状态机中。

![TCP 半开假死探测与 Android 多网络切网重建机制](assets/01-ws-keepalive-handoff.svg)

### 2.2 Android 多网卡共存真相与路由绑定

从 Wi-Fi 走向 5G 时，简单在网络回调里调旧 `OkHttpClient` 重连往往要卡死十几秒——因为在 Android 底层，**Wi-Fi 与蜂窝在过渡期是同时存活的多网卡环境**，系统通过 `ConnectivityManager` 为每张可用网卡分配独立的 `Network` 对象与 `networkHandle`。旧客户端的连接池里还粘着半死的旧 Wi-Fi Socket，DNS 缓存也可能还连在旧路由上。

原生 Android 彻底解决切网慢的架构标准是三步联动：
1. **监听系统默认路由句柄流**：用 `ConnectivityManager.registerDefaultNetworkCallback`（而非已废弃的全局网络广播）把每一次默认网络切换转化为 `Network` 句柄流；
2. **`collectLatest` 抢占式防双循环**：下游用 `collectLatest` 订阅路由流；一旦新 `Network` 到达，上一条正在旧网卡上执行重连和指数退避的协程瞬间被取消，杜绝“两条连接循环同时跑”；
3. **强制把传输层绑定到新 `Network`**：基于该 `Network` 从基础 `OkHttpClient` 派生出绑定了 **`socketFactory(network.socketFactory)`、`dns { network.getAllByName(it) }` 与全新 `ConnectionPool()`** 的专属客户端建连，强制 TCP 握手与 DNS 查询 100% 走新网卡，瞬间摆脱半死旧路由。

### 2.3 握手 101 成功 ≠ 实时可用，以及退避与 Doze 策略

在运维与状态机设计上，必须把“已连接”严谨拆成四道关口：**传输打开（HTTP 101）→ 认证通过（私有用 Header 或首帧 `auth`，避免将长期凭据塞入 URL）→ 订阅已发出 → 主题首帧 `snapshot` 就绪**。切网后只要还没收到通过序号校验的 `snapshot`，UI 依然必须展示“正在同步 / 数据陈旧”，不能凭握手成功或一次 `pong` 就提前摘掉提示；每个订阅应按“连接代次 + 主题”独立计时首帧超时，防止同连接上另一个主题的消息替卡死的主题续命。

重连退避必须采用**带上限的随机抖动指数退避（Full Jitter）**：`delay(n) ~ Uniform(0, min(maxDelay, base * 2^n))`，防止全网闪断恢复时百万客户端同一秒打穿网关；且**不能仅因 101 握手成功就清零退避计数 `n`**，必须等收到有效基线快照并稳定后才清零，避免“每次能握手却永远卡在首帧”的空转风暴。同时顺应 Android Doze 与后台冻结机制：普通实时业务坚持**前台活跃建链、退后台延迟宽限后主动释放 Socket 并标记陈旧、回前台快速重连补快照**，不与系统省电策略硬刚。

---

## 3. 实时流一致性屏障与双轨背压消费

连得稳只是前半程，乱序、丢包、切号与高频推流同时涌入时，决定业务可信度的是以下两道防线。

![实时流一致性屏障与高频背压双轨消费管线](assets/01-stream-consistency-backpressure.svg)

### 3.1 `epoch + sequence` 缺口治理与四类高频竞态

面对实时增量缺口，客户端存在两条路线：一条是在本地开缓冲区缓存乱序包、发补包请求苦等对端回传（实现复杂、边界状态极易雪崩）；另一条是工业界金融与强一致实时流更稳健的方案——**`epoch + sequence` 校验与缺口熔断重拉全量 `snapshot`**：
- **`epoch`**：服务端每次重启或重置内存态都会递增新纪元；握手记录后每帧比对 `frame.epoch == currentEpoch`，不匹配即旧基线彻底作废，整条重连；
- **`sequence`**：每个 Topic 必须以全量 `snapshot` 确立起始序号 `lastSeq`，后续增量必须严格满足 `seq == lastSeq + 1`；一旦出现跳跃缺口（期望 11 却收到 12），**立刻熔断该订阅并重订全量 `snapshot` 重置基线**，绝不跳过缺口带错运算。

叠加以下三类高频竞态防线，即可守住数据一致性：

| 竞态场景 | 失控后果 | 标准工程防线 |
| --- | --- | --- |
| **断网 / 重连窗口期** | 画面突然清成白屏或反复闪 Loading | 保留最后一份已验证数据并叠加轻量 `Stale` 提示，新 `snapshot` 到达后无缝覆盖摘除 |
| **首屏慢 HTTP vs 实时 WS** | 慢返回的 HTTP 种子覆盖已抵达的最新推送，价格“倒退” | 写回前核验标的当前是否已进入活跃 WS 订阅并比较 `asOf` 时间戳，旧不覆新 |
| **切号 / 登出时旧请求迟到** | 账号 A 慢回包在切到账号 B 后落盘，引发严重串号事故 | 单调递增 `sessionId` 屏障 + `cancel()` 旧 `SessionScope`，所有写回提交前校验 `requestSessionId == currentSessionId` |

### 3.2 入口有界熔断与双轨背压消费

当行情推流达到 `20–30 msg/s` 且用户正在快速滑列表时，消费端跟不上生产端立刻会暴露两个灾难：收包连着无界队列会导致内存飙升直至 OOM，而每来一条就切主线程刷新一次则会打穿 Choreographer 每 `16.6ms` 的 VSync 预算。

稳健的消费管线由两道防线串联（注意与 Dart 单 Isolate 不同，Android 的 OkHttp 回调与协程运行在多线程共享内存下，**从收到包、校验序号到合批发射必须经 `Channel` 或单协程状态机严格串行化**）：
1. **入口有界通道 + 快速熔断**：OkHttp `onMessage` 运行在 IO 线程，非阻塞写入固定容量的有界缓冲（如容量 64 的 `Channel`）。一旦 `trySend` 失败说明消费者已严重积压、无法继续证明序号连续，**宁可主动 `cancel()` 连接触发重连用一张全量 `snapshot` 瞬间追平**，也绝不无界堆积过期增量拖垮进程。
2. **双轨分流消费**：
   - **轨道 A（可覆盖的高频增量，如列表报价/最新一根 K 线）**：进入约 `100–200ms` 的时间窗合批器，按 `topic / id` 做 **`latest-wins`（新值覆盖同键旧值）**，窗口结束一次性批量发射给 UI 配合 Payload 局部刷新（窗口大小直接决定可见延迟与流畅度，须在目标机型同口径校准）；
   - **轨道 B（不可延迟或基准帧，如全量 `snapshot`、订单成交、余额变动）**：**绕过时间窗延迟，0 延迟直通状态层**，确保恢复瞬间与交易反馈毫不迟滞。

---

## 4. 排障思维与关键证据链

### 4.1 用 `EventListener` 给慢请求精准分段

遇到“接口偶发耗时 3 秒却没有服务端慢日志”时，为单次 Call 挂载按单调时钟打点的 `EventListener` 还原交换阶段：
- 先看有没有走连接复用：若出现 `connectionAcquired` 而跳过 DNS 与握手，说明直接复用了空闲连接；
- 区分各段独立耗时与失败重试：`dnsStart..End` 看解析、`secureConnectStart..End` 看 TLS（注意 `connectStart..End` 已包含 TLS 切勿重复相加）；若发生重定向或备用路由切换会产生多段尝试，必须保留失败段记录，否则先失败后成功的真实卡顿会被平均值掩盖；
- 分离客户端排队与首包等待：对比 `callStart` 到 `connectionAcquired`（排查是否卡在前置拦截器或 `Dispatcher` 单主机并发上限排队），以及 `requestHeadersEnd/requestBodyEnd` 到 `responseHeadersEnd`（包含 RTT 与服务端排队，注意 `responseHeadersStart` 常在阻塞读响应头前触发，不可当作首字节真实到达点）。

### 4.2 用连接代次时间线区分三类“画面冻结”

遇到用户反馈“行情画面卡住不动”时，线上日志聚合记录 `sessionGeneration / networkHandle / connectionId / topic / epoch / lastSeq / lastPongAge / snapshotAge`，对照三个问题一眼定位真因：
1. **是否半开假死？** 看 `ping` 发出后 `lastPongAge` 是否持续突破宽限期——只看内核显示在线不可信；
2. **是否订阅或快照生产卡死？** 若 `lastPongAge` 很新鲜但 `snapshotAge` 一直增长或停在某代 `epoch` 无快照，问题在升级后认证/订阅受理或后端快照生成阻塞；
3. **是否消费端过载熔断循环？** 观察 `lastSeq` 与有界 `Channel` 满队熔断计数——若反复建连拿完快照几秒后立刻因满队重置，说明下游合批窗口或 UI 渲染线程阻塞反推爆了入口缓冲。

---

## 5. 架构师压力复盘卡

**1. 一条即将关闭的 WebSocket 或页面协程触发了 401 刷新，随后用户立刻切换了账号。此时谁拥有这个刷新任务？刷新结果回来时如何确保既不截断正常轮换、又不污染新账号？**

<details>
<summary>展开口述要点</summary>

- **归属权**：刷新任务必须由当前会话作用域（`SessionScope`）统一托管，调用方只持有等待句柄；页面销毁或单条 WS 断开绝不能取消正在路上的 Token Rotation 请求，防止服务端已轮换而客户端漏存新 `RT` 导致会话报废。
- **切号双保险屏障**：切换账号瞬间，协调器在串行临界区内**先递增作废旧 `sessionGeneration`、再 `cancel()` 旧 `SessionScope` 并在独立槽位建立新会话**。即使旧刷新回包赶在取消前成功或失败返回，在提交落盘与清理边界上核对 `responseGeneration != currentGeneration`，一律静默丢弃，绝不允许覆写或误删新账号的加密凭据。

</details>

**2. 设备从弱 Wi-Fi 切到 5G 后，为什么新 WebSocket 已经返回 `101 Switching Protocols` 甚至收到了一次 `pong`，画面上依然应该保留旧数据并标记为“同步中 / 陈旧”？**

<details>
<summary>展开口述要点</summary>

- **四阶段证明不同事实**：`101` 只说明传输层升级成帧、`pong` 只证明对端进程能回心跳，两者都不能证明私有认证已过、所需 Topic 已完成订阅、以及最新基线快照已经下发。
- **正确切换时机**：在切网窗口保留上一份已验证快照并显式标出 `Stale`（防白屏或盲目按旧数据决策）；按“连接代次 + Topic”启动独立首帧超时，只有当对应 Topic 通过 `epoch` 校验的首帧全量 `snapshot` 到达、重置连续 `sequence` 基线后，才清除 `Stale` 恢复实时态并清零重连退避计数。

</details>

**3. 面对每秒 30 条的高频行情推流，在哪里允许丢弃旧值覆盖、哪里绝不能丢？如果消费端因为页面严重卡顿实在处理不过来，有界队列满了怎么办？**

<details>
<summary>展开口述要点</summary>

- **双轨边界**：先在入口通过有界通道按顺序完成 `epoch/sequence` 验序（验序前绝不乱丢包导致算错基线），之后分双轨——**轨道 A（报价、最新 K 线柱等可覆盖展示态）**进入 `100–200ms` 时间窗按 ID 做 `latest-wins` 合批再局部刷 UI；**轨道 B（全量快照、订单成交、资金变动等强一致事件）** 0 延迟直通状态层绝不合并丢弃。
- **满队熔断自愈**：如果连容量 64 的入口有界 `Channel` 都打满了，说明消费端已严重滞后且无法继续证明增量连续；此时绝不扩无界队列拖垮内存，而是**主动 `cancel()` 重建连接，直接拉一张最新全量 `snapshot` 瞬间追平**，然后排查下游阻塞源头。

</details>

---

### 本仓库工程参考锚点

- **进程级 `OkHttpClient` 复用与超时边界**：[AppContainer.kt](../../kotlin-app/app/src/main/java/dev/nativeclients/harbor/AppContainer.kt)
- **401 Single-Flight 单飞刷新与切号屏障**：[SessionManager.kt](../../kotlin-app/core/network/src/main/java/dev/nativeclients/harbor/core/network/SessionManager.kt)
- **多网络句柄监测与路由绑定重连**：[ConnectivityMonitor.kt](../../kotlin-app/core/network/src/main/java/dev/nativeclients/harbor/core/network/ConnectivityMonitor.kt) · [MarketStream.kt](../../kotlin-app/core/network/src/main/java/dev/nativeclients/harbor/core/network/MarketStream.kt)
- **入口有界通道、序号校验与双轨背压合批**：[PublicMarketStore.kt](../../kotlin-app/core/network/src/main/java/dev/nativeclients/harbor/core/network/PublicMarketStore.kt) · [MarketFrameCoalescer.kt](../../kotlin-app/core/network/src/main/java/dev/nativeclients/harbor/core/network/MarketFrameCoalescer.kt)
- **对应自动化单测**：`SessionIsolationTest`、`NetworkHandoffRecoveryTest`、`BackpressureCoalescingTest`（位于 `kotlin-app/core/network/src/test/`）

### 前置与延伸阅读

- 前置基础：[00-1 Android 系统底座、运行机制与构建交付链](00-1-android-fundamentals.md) · [00-2 Kotlin 语言体系、协程并发与响应式 Flow](00-2-kotlin-language-and-coroutines.md) · [00-3 Android 应用层开发骨架：组件、UI 体系、Jetpack 与现代架构](00-3-android-app-skeleton-and-architecture.md)
- 关联专题：[02 并发调度、冷启动、组件生命周期与进程重建](02-concurrency-lifecycle-and-process-death.md) · [05 本地持久化、Schema 迁移与金融级幂等恢复](05-storage-migration-and-consistency.md)

# 01｜实时网络、长连接保活与弱网恢复

移动端实时业务（即时通讯、金融行情、协作编辑、直播弹幕）最难的从来不是“把接口调通”，而是**网络随时会抖动、切换、静默假死，且用户的账号与页面状态会并发变化**。在实验室 Wi-Fi 下跑得极其流畅的客户端，一旦放到地铁、电梯、弱信号或 Wi-Fi 切 5G 的真实环境里，就会暴露出一连串连锁问题：无故掉登录、页面假活不更新、切网后卡死十几秒、重连后数据错乱，甚至高频推送把主线程拖垮。

本文围绕 **HTTP 连接与并发鉴权、WebSocket 保活与 Android 切网机制、实时流一致性与背压治理** 三个递进场景，系统拆解 Android 客户端的底层运行机制与工业级解决方案。

> **前置基础回查**：若对协程挂起、结构化取消、`StateFlow` 或 Android 主线程消息机制尚不熟，建议先花 10 分钟通读 [00-1 Kotlin 与协程底层](00-1-kotlin-and-coroutines-essentials.md) 与 [00-2 Android 平台底座](00-2-android-platform-fundamentals.md)。

![Android 实时网络与弱网恢复通用分层架构总览](assets/01-overview-realtime-network.svg)

---

## 1. HTTP 链路边界与并发 401 刷新风暴

### 1.1 连接池、超时与重试的红线

在 Android 上，OkHttp 几乎是所有网络层（原生请求、Retrofit、图片库、媒体播放器）的共同底座。它最容易被忽视的不是用法，而是资源与语义边界：

- **必须进程级复用 `OkHttpClient`**：每个 `OkHttpClient` 实例都持有独立的 `Dispatcher` 线程池和 `ConnectionPool`。反复新建实例不仅失去 HTTP/1.1 Keep-Alive 与 HTTP/2 多路复用收益，还会在弱网堆积时迅速耗尽系统文件描述符（FD）与线程数。需要局部定制超时或代理时，应当通过 `baseClient.newBuilder()` 派生，共享底层连接池与调度器。
- **分段超时必须配合总超时**：只配 `connectTimeout` 和 `readTimeout` 在移动弱网上并不安全。如果服务端极慢地“滴水式”吐字节，每次间隔都没超过 `readTimeout`，单次请求可能悬垂数分钟。生产环境必须同时加上 `callTimeout` 给整条调用链路兜底，并按安全要求评估是否关闭自动重定向（`followRedirects(false)`）以防意外跨域或降级跳转。
- **区分网络层重试与业务层幂等**：OkHttp 默认的 `retryOnConnectionFailure` 只覆盖连接尚未发出的底层传输失败；对于下单、支付、发帖这类**非幂等写请求**，绝不能依赖拦截器自动重试，否则一次响应超时就可能扣两次款。写请求的可靠恢复必须上移到业务层，通过客户端幂等键（`clientOrderId` / `requestId`）与服务端查单对账完成。
- **看懂 OkHttp 拦截器责任链的位置差异**：一次请求从上到下依次经过 `Application Interceptor` → `RetryAndFollowUpInterceptor`（处理重定向、重连与 `Authenticator` 401 重试）→ `BridgeInterceptor`（补齐 Header/Gzip）→ `CacheInterceptor` → `ConnectInterceptor`（从连接池拿 Socket）→ `Network Interceptor` → `CallServerInterceptor`。因此，**业务通用 Header 与日志**应挂在应用层拦截器（整次调用只跑一次），而**真实网络耗时与重定向后的实际报文**只能在 `Network Interceptor` 里观测；把 401 自动刷新直接塞进 `Network Interceptor` 会破坏重试链路的语义清晰度。

搞定了单次 HTTP 请求的连接与超时，紧接着就会在“有登录态的并发请求”里撞上第一个线上高发事故：Token 过期瞬间引发的并发刷新风暴。

### 1.2 并发 401 刷新风暴与 Single-Flight 单飞锁

现代移动端鉴权普遍采用「短效 `accessToken` + 长效 `refreshToken`」，并且服务端为了防窃取通常会开启 **Refresh Token Rotation（刷新令牌轮换）**——每次用 `RT1` 换取新 `AT2 / RT2` 后，旧的 `RT1` 会立即作废；一旦服务端再次收到 `RT1`，会直接判定为重放攻击，**把整个会话连同刚签发的 `AT2` 一起吊销**。

这在客户端并发请求场景下会引发一个经典线上事故：当 `AT1` 过期瞬间，首页并发发出的 3 个接口同时拿到 `401`，各自带着 `RT1` 去刷 Token，第二个请求直接把第一个刚刚救活的会话踢下线，用户莫名其妙被退出登录。

![并发 401 刷新风暴 vs Single-Flight 单飞刷新](assets/01-auth-single-flight.svg)

工业界标准的解法是 **Single-Flight（单飞刷新）+ 双重检查 + 作用域解耦**：

1. **会话级互斥锁**：不要给整个网络层加全局大锁（那样会把不需要登录的公开接口也卡死），而是在当前登录会话上维护一把轻量协程 `Mutex`。
2. **入锁后先比对再发请求**：A、B 两个协程拿着失效的 `AT1` 进入刷新逻辑。A 先抢到锁，真正发起一次 `refresh(RT1)`，拿到 `AT2 / RT2` 后在不可取消上下文中原子写入本地加密存储并更新内存凭证；随后 B 进入锁，第一件事是比对**当前内存里的 Token 是否已经不再等于自己刚才失败时用的 `AT1`**——若是，直接拿着 `AT2` 返回并重放原请求，完全不触发第二次网络刷新。
3. **最容易漏掉的取消边界**：千万不要让刷新请求继承“触发 401 的那条调用方协程”的生命周期！试想：一个即将关闭的页面或一条马上断开的 WebSocket 触发了 `refresh(RT1)`，请求刚到服务端完成了轮换，调用方协程被取消，导致客户端没来得及把 `RT2` 落盘——下一次请求只能拿作废的 `RT1`，整个会话瞬间废掉。正确做法是**把刷新任务托管到更高一级的 `SessionScope` 上执行**，调用方只挂起等待结果；只有用户主动登出或切账号导致整个 `SessionScope` 销毁时，刷新才随之取消。

---

## 2. 长连接保活、TCP 半开假死与 Android 切网机制

HTTP 短请求解决的是“客户端主动拉取”，但行情、聊天、订单状态变更需要服务端实时推送，此时必须引入 WebSocket 长连接。与单次请求“发完就结束”不同，长连接要跨越几十分钟甚至数小时的移动网络波动，最先暴露出来的就是链路假死与多网卡切换问题。

### 2.1 为什么 TCP 断开时客户端经常“毫无察觉”？

许多开发者以为只要监听了 WebSocket 的 `onFailure` / `onClosed`，断线就能立刻触发重连。但在真实移动网络中，最常见、最致命的是 **TCP 半开假死（Half-Open Connection）**，它的完整演变过程如下：

1. 正常情况下，TCP 断开依赖双方交换 `FIN` 报文（四次挥手）或由对端内核返回 `RST` 复位包，客户端的读线程收到后才会立刻抛 `EOFException` / `SocketException` 触发 `onClosed` / `onFailure`；
2. 但在移动场景下——手机进入地下室或电梯、家用路由器断电重启、或运营商基站 NAT 网关在静默几分钟后悄悄回收了端口映射表——**中间链路直接蒸发，没有任何一方给手机发 `FIN` 或 `RST` 包**；
3. 只要客户端不主动往这个 Socket 上写字节并等待对端确认，本机 Linux 内核的 TCP 状态机就会一直停留在 `ESTABLISHED`，上层读协程无限挂起等待，界面卡在“看起来在线、其实早已失联”的假活状态。

操作系统自带的 TCP Keep-Alive 探测周期通常长达小时级且常被运营商网关过滤，因此移动端长连接**必须依赖应用层双向心跳**（或协议层 Ping/Pong 配合显式超时）：

- 由服务端在握手 `hello` 帧中统一下发心跳周期（如 `20s`），方便按业务高峰期动态调整；
- 客户端定时发出 `ping` 后，必须启动一个**有限宽限期（如 `10s`）的 `pong` 倒计时**；
- 一旦超时未收到 `pong`，立刻判定链路假死，主动 `cancel()` 底层 Socket 并切入重连状态机。

在并发模型上，用单协程 `select` 同时复用**订阅变更通道、收包通道与最近超时闹钟**，可以把连接内的心跳计时、订阅增删与收包解析收拢在一个无锁顺序状态机中，避免多线程读写定时器与订阅集合带来的竞态。

![TCP 半开假死探测与 Android 多网络切网重建机制](assets/01-ws-keepalive-handoff.svg)

### 2.2 Android 切网的底层真相：多网卡共存与 `Network` 句柄绑定

另一个极具 Android 平台特色的问题是 **Wi-Fi ↔ 蜂窝网络切换**。

在桌面系统或简单跨端封装里，网络状态往往被抽象成单一的 `wifi / mobile / none` 枚举；但在 Android 底层，**Wi-Fi 与蜂窝网络在切换过渡期是同时存活的多网卡环境**，系统通过 `ConnectivityManager` 为每个活跃网络分配独立的 `Network` 对象与 `networkHandle`。

如果客户端在收到网络变化回调后，只是简单关闭旧 WebSocket、再用原来的 `OkHttpClient` 重连，经常会出现以下现象：
- 旧 `OkHttpClient` 的连接池里还留着半死的旧连接，或 DNS 解析仍粘在旧网卡上；
- 在旧 Wi-Fi 信号微弱但尚未彻底断开的十几秒里，重连请求不断往旧网卡撞，直到漫长的系统超时后才真正切到 5G。

原生 Android 彻底解决这个问题的做法非常直接：
1. **监听系统默认网络句柄流**：使用 `ConnectivityManager.registerDefaultNetworkCallback`（而非已废弃的全局网络广播），拿到每一次默认路由切换对应的新 `Network` 句柄，并以流的方式向下游广播。
2. **用抢占式取消保证单重连循环**：下游通过 `collectLatest` 订阅路由流；一旦新 `Network` 到来，旧路由上的连接和指数退避循环立刻被取消，杜绝“两条重连循环同时在跑”的并发灾难。
3. **显式把传输层绑定到新 `Network`**：通过 `Network.fromNetworkHandle(handle)` 取出系统网络对象，从基础 `OkHttpClient` 派生出绑定了 **`socketFactory(network.socketFactory)`、`dns { network.getAllByName(it) }` 与全新 `ConnectionPool()`** 的专属客户端去建链。这样 TCP 握手和 DNS 查询 100% 强制走新网卡，实现毫秒级切网恢复。

### 2.3 重连风暴防护与前后台策略

- **指数退避 + 上限（Exponential Backoff）**：断链重连必须按 `1s → 2s → 4s → 8s …` 递增退避（线上大规模服务通常还会叠加随机抖动 Jitter），防止服务端发布或网络闪断时，海量在线客户端在同一秒涌入把网关打穿。
- **WebSocket 鉴权失效（如 `4001`）与单飞刷新联动**：长连接握手或运行期间收到会话过期错误码时，不能盲目拿着旧 Token 死循环重连，而要先触发上文的 Single-Flight Token 刷新，拿到新凭证再重建连接；若刷新也失败，则优雅降级为未登录态公共通道。
- **不与系统 Doze 机制硬刚**：Android 6+ 的 Doze 模式和各厂商后台冻结策略会迅速限制后台进程的网络访问。除非是必须强保活的 IM/推送通道（且需走厂商推送通道而非自建长连接），普通实时业务应当**前台活跃建链、退后台主动释放 Socket 并将状态记为陈旧、回前台快速重连拉快照**，兼顾省电与恢复速度。

---

## 3. 实时流一致性、竞态治理与高频背压

连得稳只是前半程，真正决定业务可信度的是后半程：**网络乱序、丢包、切账号、高频推流同时压过来时，UI 展现的状态是否依然一致且流畅**。

![实时流一致性屏障与高频背压双轨消费管线](assets/01-stream-consistency-backpressure.svg)

### 3.1 `epoch + sequence`：识别重启与序号缺口

把增量消息直接往内存状态上累加非常危险——只要丢过一条增量，或者服务端重启过一次，客户端本地就会带着错误状态一直错下去。一套可靠的实时协议必须具备两个轻量元数据：

- **`epoch`（服务端实例/会话纪元）**：服务端每次重启或重置内存态都会生成新 `epoch`。客户端在握手 `hello` 帧记录当前 `epoch`，之后每条推送都校验 `frame.epoch == currentEpoch`；一旦不匹配，说明服务端状态已切换，旧基线作废，必须立即重连拉新快照。
- **`sequence`（单 Topic 严格单调递增序号）**：订阅一个 Topic 后，首帧必须是全量 `snapshot`（确立该 Topic 的起始序号 `lastSeq`）；后续每条增量 `event` 必须严格满足 `seq == lastSeq + 1`。
- **遇到缺口（如期望 `11` 却收到 `12`）怎么办？** 在金融行情或强一致账本场景下，客户端**不要**自己缓存乱序包苦等补发，也不要跳过缺口硬着头皮继续算——最稳健的做法是立即熔断当前订阅或连接，触发服务端重新下发一次全量 `snapshot` 重置基线。

### 3.2 四类高频竞态的防御边界

| 竞态场景 | 失控后果 | 通用工程解 |
| --- | --- | --- |
| **断网 / 重连窗口期** | 界面突然变空白或闪烁全屏 Loading，用户无法阅读 | 保留最后一份有效数据，叠加轻量 `Stale`（陈旧）标识，新快照到达后无缝覆盖并清除标记 |
| **首屏 HTTP 种子 vs WS 推流** | 慢返回的 HTTP 首屏响应覆盖掉已经到达的最新 WS 推送，价格“倒退” | 写回前校验该标的当前是否已进入活跃 WS 订阅，并比较服务端时间戳 `asOf`，旧数据不覆盖新数据 |
| **切换 / 退出账号时旧请求迟到** | 账号 A 的慢响应在切换到账号 B 后落盘，导致严重串号事故 | 维护单调递增的 `sessionId` 屏障：切号瞬间先递增 `sessionId` 并 `cancel()` 旧 `SessionScope`，所有私有写回前校验 `requestSessionId == currentSessionId`，不匹配直接丢弃 |
| **高频推流打爆消费者** | IO 线程把 `onMessage` 无限堆进无界队列，内存飙升直至 OOM，或每秒刷新主线程 30 次导致严重掉帧 | **入口限流 + 双轨分流**（见下文） |

### 3.3 入口有界熔断与双轨背压消费

当行情推流达到 `20–30 msg/s` 甚至更高，而手机恰好在快速滚动列表或处于低端机负载下时，消费端很容易跟不上生产端。如果收包层直接连着无界队列，内存很快被撑爆；如果每来一条都切主线程更新 UI，Choreographer 每 16.6ms 一次的 VSync 会被连续打穿。

稳健的消费管线需要两道防线：

1. **入口有界通道 + 快速熔断**：OkHttp 的 `onMessage` 回调运行在底层 IO 线程，应当非阻塞地写入一个**固定容量的有界缓冲（如容量 64 的 `Channel`）**。一旦缓冲区打满（说明消费端已严重滞后），宁可主动 `cancel()` 连接触发重连并用一条全量 `snapshot` 瞬间追平最新态，也绝不堆积过期消息拖垮进程。
2. **双轨分流消费（可覆盖增量 vs 强一致事件）**：
   - **轨道 A（可覆盖的高频增量，如股票报价、K 线最新柱）**：进入一个约 `100–200ms` 的时间窗合批器，按 `topic / id` 做 **`latest-wins`（保留最新值覆盖旧值）**，窗口结束一次性批量发射给 UI，配合 `RecyclerView` 的 `DiffUtil` Payload 做局部字段刷新。用户肉眼在 160ms 内本就无法分辨连续跳动 5 次的数字，合批后主线程刷新频次可直降 70%+。
   - **轨道 B（不可延迟或基准帧，如重连后的全量 `snapshot`、订单成交、账户余额变动）**：**绕过时间窗延迟，0 延迟直通状态层**，确保断线恢复和交易反馈的即时性不受背压节流拖累。

*(注：与 Dart 单 Isolate 事件循环不同，Android 的 OkHttp 回调与协程默认运行在多线程共享内存模型下，上述所有状态迁移、合批缓冲与会话切换屏障都必须通过 `Channel`、`Mutex` 或不可变 `StateFlow` 严格串行化，绝不能把多线程回调直接裸写进可变集合。)*

---

## 4. 架构师自检追问

合上本文，试着用自己的语言回答这四个真实面试与架构评审高频题：

1. **刷新令牌轮换场景下**，如果一个即将关闭的 WebSocket 触发了 `401` 并发起 `refreshToken`，随后 Socket 因切网被取消，客户端怎样设计协程作用域才能既不中断正在进行的 Token 轮换，又能在用户主动切账号时立刻终止它？
2. **Android 切网（Wi-Fi → 5G）时**，为什么仅仅关闭旧连接并复用原有 `OkHttpClient` 重连经常会卡顿十几秒？如何利用 `ConnectivityManager` 彻底消除路由粘滞？
3. **面对 25 msg/s 的高频推送**，为什么收包缓冲区应该设为有界（满队熔断重连）而不是无界队列？并且为什么行情报价适合 160ms `latest-wins` 合批，而全量 `snapshot` 与订单成交帧必须走直通轨道？
4. **TCP 半开假死与序号缺口**在底层表现上有什么本质区别？两者为什么最终都指向“丢弃不确定增量、以服务端全量 Snapshot 重置基线”这一共同终点？

---

### 本仓库工程参考锚点

如需对照真实代码与单测验证上述机制，可查阅以下文件（阅读顺序由浅入深）：

- 超时与客户端实例：[AppContainer.kt](../../kotlin-app/app/src/main/java/dev/nativeclients/harbor/AppContainer.kt)
- 单飞刷新与切号屏障：[SessionManager.kt](../../kotlin-app/core/network/src/main/java/dev/nativeclients/harbor/core/network/SessionManager.kt)
- 多网络句柄监测：[ConnectivityMonitor.kt](../../kotlin-app/core/network/src/main/java/dev/nativeclients/harbor/core/network/ConnectivityMonitor.kt)
- WebSocket 保活、路由绑定与序号校验：[MarketStream.kt](../../kotlin-app/core/network/src/main/java/dev/nativeclients/harbor/core/network/MarketStream.kt)
- 重连状态机与双轨背压合批：[PublicMarketStore.kt](../../kotlin-app/core/network/src/main/java/dev/nativeclients/harbor/core/network/PublicMarketStore.kt) · [MarketFrameCoalescer.kt](../../kotlin-app/core/network/src/main/java/dev/nativeclients/harbor/core/network/MarketFrameCoalescer.kt)
- 对应自动化单测：`SessionIsolationTest`、`NetworkHandoffRecoveryTest`、`BackpressureCoalescingTest`（均位于 `kotlin-app/core/network/src/test/`）

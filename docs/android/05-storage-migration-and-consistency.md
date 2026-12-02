# 05｜本地持久化、Schema 迁移与金融级幂等恢复

移动客户端的本地存储表面看只是“把数据存下来、下次打开还能读”，但真正到了生产环境，存储层往往是**升级闪退、多账号串库、凭据泄露、以及弱网重复扣款**四大高危事故的源头。

本文沿着 **本地四类存储选型与安全边界、Room 无损 Schema 迁移与回滚兼容、以及非幂等写请求的先落盘查单闭环** 三条主线，拆解 Android 持久化与一致性治理的核心工程实践。

> **前置基础回查**：理解“为什么主线程刷盘会引爆 ANR”与“为什么进程被杀后必须靠磁盘恢复未决事务”，可对照 [00-2 Android 平台底座](00-2-android-platform-fundamentals.md#3-主线程消息循环loopermessagequeuehandler-与同步屏障) 与 [02 并发与进程重建](02-concurrency-lifecycle-and-process-death.md#3-组件生命周期与进程被杀process-death恢复)。

![Android 本地持久化四类载体选型与安全边界总览](assets/05-overview-storage-layers.svg)

---

## 1. 本地四类存储的选型与安全边界

Android 生态提供了多种本地存储手段，架构治理的第一步是**让每种数据各归其位，绝不混用**：

### 1.1 为什么用 DataStore 取代 SharedPreferences？

传统 `SharedPreferences` 存在两个臭名昭著的线上隐患：
- **隐蔽的主线程阻塞与 ANR**：首次读取同步加载整个 XML 文件；更致命的是，调用 `apply()` 虽然异步落盘，但系统在 `Activity.onStop` / `Service` 销毁前会强制等待所有未完成的 `apply()` 刷盘（`QueuedWork.waitToFinish`），极易在页面切换或退后台时引爆 ANR；
- **缺乏类型安全与原子事务语义**。

`Preferences DataStore` 基于 Kotlin 协程与 `Flow`，所有读写默认在后台调度器原子执行，彻底消除主线程 I/O 风险，最适合存放**主题模式、语言/配色偏好、轻量开关标志**。

### 1.2 Room / SQLite：结构化缓存与多账号隔离

当数据具备关系结构、需要排序/索引或要求多表原子事务时，应使用基于 SQLite 的 Room。现代 Room 在 Android 9+ 默认开启 **WAL（Write-Ahead Logging，预写日志）模式**：写入操作先顺序追加到独立的 `-wal` 日志文件而不是直接改写主 `.db` 文件，因此**读事务与写事务可以并发执行、互不阻塞**（传统回滚日志模式在写入时会锁住所有读查询，极易拖慢首屏缓存读取）。在工程落地时还须守住两条边界：
- **多账号硬隔离**：所有与登录用户强绑定的表（用户配置快照、离线草稿、待确认事务表）必须显式携带 `userId` 列与索引，查询和删除严格带 `WHERE userId = :userId`，杜绝切账号后读到上一位用户的缓存。
- **单向真相源**：本地数据库不是独立账本，而是“服务端最新态的受控缓存”或“尚未确认结果的待查意图”；写回缓存时应比较版本号或时间戳，防止旧网络响应覆盖本地较新的已确认状态。

### 1.3 敏感凭据：Android Keystore + AES-GCM

访问令牌与刷新令牌绝不能明文写进 `SharedPreferences`、DataStore 或 Room，也不能硬编码一把静态 AES 密钥在代码里（反编译 APK 几分钟就能提出来）。

标准做法是将对称主密钥生成并托管在 **Android Keystore 系统安全硬件区**（密钥材料本身无法被应用进程直接导出），每次写入凭据时生成全新的随机 12 字节 IV，使用 `AES/GCM/NoPadding` 加密后落盘；并在 `AndroidManifest` / 备份规则中禁止凭据文件进入云端自动备份。同时必须考虑**系统 Keystore 异常或密文损坏的容错**：一旦解密抛出异常，应立即清理损坏文件并安全降级回未登录态，绝不能陷入冷启动必崩溃的死循环。

---

## 2. Room 无损 Schema 迁移与线上兼容演练

把数据分门别类落进本地存储只是第一版能跑；一旦 App 迭代到第二个、第三个版本，业务表必然要加字段、建索引或拆表。**如果本地数据库只考虑“全新安装”，而没设计好老用户覆盖升级的演进路径，发版当天就会演变成全量闪退或数据清空事故。**

### 2.1 为什么线上绝不能用 `fallbackToDestructiveMigration()`？

Room 在编译期会把当前所有 `@Entity` 的表名、列名、类型、非空约束和索引算出一份 SHA 哈希（`identity_hash`），并在建库时写进隐藏系统表 `room_master_table`。每次 App 冷启动打开数据库时，Room 都会把代码里的期望哈希与磁盘上的历史哈希比对——只要版本递增或表结构有丝毫差异，就会按以下两条路径处置：
1. **如果图省事开启了 `fallbackToDestructiveMigration()`**：看似永远不会因为改表结构崩溃，但老用户覆盖安装新版本后，只要表结构哪怕只多了一列，`fallback` 会直接 `DROP` 掉全部表重建——用户的离线草稿、本地未完成事务意图瞬间灰飞烟灭；
2. **如果既没写 `Migration` 又没开 `fallback`**：Room 在冷启动校验 `room_master_table` 失败后会直接抛出 `IllegalStateException`，老用户一打开 App 就闪退。

![Room 无损 Schema 迁移与自动化验证闭环](assets/05-room-migration-pipeline.svg)

### 2.2 工程级迁移的四步标准动作

1. **开启 `exportSchema = true` 并将每个版本的 `1.json`、`2.json` 纳入版本管理**：这份 JSON 精确记录了每个版本的建表 DDL、列类型、非空约束、主键与索引，是回归测试的唯一黄金基准。
2. **手写可审计的增量 `Migration(old, new)`**：尽量优先采用向后兼容的增量演进（如 `ALTER TABLE ... ADD COLUMN ... NOT NULL DEFAULT 0` 与 `CREATE INDEX IF NOT EXISTS ...`）；若涉及改列名、删列或改主键，SQLite 需按“建新表 → 拷贝老数据 → 删旧表 → 重命名新表 → 重建索引”在事务内原子完成。
3. **生产 SQL 与迁移测试共用同一份语句**：把迁移 SQL 抽成可复用常量，自动化测试直接读取真实的 `1.json` 在真实 SQLite 引擎里建旧库、灌入所有表的老数据、执行生产迁移 SQL，再逐表用 `PRAGMA table_info` 和 `PRAGMA index_list` 核对 `2.json`，同时断言老记录一条没丢、新列默认值合法。
4. **演练协议向前兼容与灰度回滚**：
   - **向前兼容**：网络与快照解析层只显式读取契约中已知字段，天然忽略服务端未来新增的未知字段，防止服务端先发版导致老客户端解析崩溃；
   - **回滚/老数据兼容**：新版本逻辑在面对从旧表迁移过来、新列为默认值（如 `0`）的历史记录时，仍能走通完整恢复路径，不强依赖新字段必须非零。

---

## 3. 非幂等写请求的「先落盘、后提交、异常先查单」闭环

前两节解决了“本地数据存得稳、升级不丢表”，但持久化在金融或交易类客户端里还有一项更关键的使命：**充当跨网络中断与跨进程被杀（Process Death）的事务状态锚点。**

在交易下单、支付扣款、审批提交这类**高代价非幂等写操作**中，客户端最可怕的状态不是“明确成功”或“明确失败”，而是**“结果不明（Uncertain）”**：请求已经发出去，服务端可能已经扣款受理了，但回执在半路遇到 `504 Gateway Timeout`、网络断连，或者用户在转圈时 App 进程被系统杀掉。

试想一下：如果客户端选择“先发 `POST`，等超时失败再落盘”，只要进程在“请求已到达服务端、但客户端还没收到超时回调”的那 2 秒里被杀掉，本地磁盘将没有任何记录，新进程重启后根本不知道刚刚发过一笔单，用户极可能再次下单造成重复扣款！因此**落盘必须发生在网络请求发出之前**。

![写请求 504 丢回执与跨进程幂等查单恢复状态机](assets/05-idempotent-write-recovery.svg)

金融级客户端解决这一难题的标准范式是 **Write-Ahead Intent（先落盘意图）+ 幂等键 + 先查后重**：

1. **发网络前先持久化未决意图**：用户在二次确认后点击提交，客户端先生成全局唯一的客户端幂等键（`clientOrderId`），连同业务快照 ID（`previewId`）、用户 ID、价格数量与过期时间戳**同步写入本地 Room 的 `pending_orders` 表**，然后才发出 `POST` 请求。
2. **同一幂等键串行加锁 + 条款冲突保护**：在内存对同一 `clientOrderId` 加单笔事务锁，防止用户连点或恢复任务与提交并发撞车；数据库层校验同一 `clientOrderId` 若再次写入，核心不可变条款必须完全一致，否则直接拒绝。
3. **三类返回结果严格分流**：
   - **明确成功（201）**：删除本地 `pending` 记录，更新内存态与列表；
   - **明确业务拒单（4xx，如余额不足、风控拦截）**：确认服务端未成单，安全删除本地 `pending` 记录并提示原因；
   - **结果不明（504 / 超时 / 断连 / 杀进程重启）**：**严禁删除本地 `pending` 记录，也严禁直接自动重发 `POST`！**
4. **恢复协调器永远“先查单、再决策”**：无论是用户手动点击恢复，还是进程重启后自动扫描当前用户的 `pending_orders`，第一步永远是调 `GET /by-client-id/{clientOrderId}` 向服务端查账：
   - **查到了**：说明上次其实已经受理（甚至可能已经部分成交或全部成交），直接对齐服务端最新状态并清理本地 `pending`，实现**零重复下单**；
   - **明确查无此单且仍在有效期内**：复用完全相同的 `(previewId, clientOrderId)` 安全幂等重试；
   - **查无此单且确认已过期**：清理本地 `pending` 记录，引导用户重新核对参数，避免按过时价格盲目成交。

---

## 4. 架构师自检追问

1. 为什么在 `SharedPreferences` 里调用异步的 `apply()` 依然可能在页面切换或退后台时引发主线程 ANR？`DataStore` 是如何从根源上规避这个问题的？
2. 当 Room 表结构从 `v1` 升级到 `v2` 新增了一个非空列时，为什么不能在生产代码里偷懒使用 `fallbackToDestructiveMigration()`？如果在迁移 SQL 里忘了写 `DEFAULT 0` 或漏建一个注解里声明的新索引，Room 启动时会发生什么？
3. 在 504 丢回执恢复闭环里，如果把顺序颠倒成“先发 `POST` 请求，超时失败后再把意图写入本地 Room”，会留下哪一个致命漏洞？
4. 为什么客户端把刷新令牌存入本地时，仅仅用 AES 加密还不够，还需要把主密钥托管在 Android Keystore 并且每次加密生成随机 IV？

---

### 本仓库工程参考锚点

- DataStore 与 Keystore AES-GCM 凭据存储：[AppPreferences.kt](../../kotlin-app/core/storage/src/main/java/dev/nativeclients/harbor/core/storage/AppPreferences.kt) · [EncryptedCredentialStore.kt](../../kotlin-app/core/storage/src/main/java/dev/nativeclients/harbor/core/storage/EncryptedCredentialStore.kt)
- Room `v1 → v2` 无损迁移与导出 Schema：[HarborDatabase.kt](../../kotlin-app/core/storage/src/main/java/dev/nativeclients/harbor/core/storage/HarborDatabase.kt) · [RoomLocalCacheStore.kt](../../kotlin-app/core/storage/src/main/java/dev/nativeclients/harbor/core/storage/RoomLocalCacheStore.kt) · [1.json](../../kotlin-app/core/storage/schemas/dev.nativeclients.harbor.core.storage.HarborDatabase/1.json) · [2.json](../../kotlin-app/core/storage/schemas/dev.nativeclients.harbor.core.storage.HarborDatabase/2.json)
- 写前落盘与 504 幂等查单恢复：[TradeManager.kt](../../kotlin-app/core/network/src/main/java/dev/nativeclients/harbor/core/network/TradeManager.kt)
- 对应自动化单测：`HarborDatabaseMigrationTest`、`SchemaCompatibilityTest`、`OrderRecoveryTest`

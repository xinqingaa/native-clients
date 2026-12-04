# 05｜本地持久化、Schema 迁移与金融级幂等恢复

移动客户端的本地存储表面看只是“把数据存下来、下次打开还能读”，但到了真实生产环境，存储层往往是**退后台 ANR、覆盖升级全量闪退、密钥失效锁死、多账号串库、以及弱网重复扣款**五大高危事故的集中爆发点。

本文的**全局核心矛盾**在于：**离线可读、长周期版本无损演进与强一致防重扣款的业务诉求，与主线程阻塞风险、老版本旧数据兼容、Android Keystore 硬件异常以及分布式提交结果不确定性之间的冲突**。评审持久化与一致性方案时，必须盯紧四个定量维度：

1. **主线程零阻塞率**（`StrictMode` 与偏好写盘不触碰生命周期 `QueuedWork` 阻塞）；
2. **Schema 覆盖升级零丢失率**（从旧导出 Schema 回放生产迁移 SQL，老数据与新索引 100% 校验通过）；
3. **跨 `504` / 进程被杀恢复下的重复成单率**（端云全链路严格为 `0`）；
4. **多账号隔离与 `-wal` 检查点健康度**（切号零串读，无长读事务阻塞 WAL 回写）。

![Android 本地持久化四类载体选型与安全边界总览](assets/05-overview-storage-layers.svg)

---

## 1. 本地四类存储载体选型与 SSOT 边界

### 1.1 四类载体的职责矩阵（先让每种数据各归其位）

| 存储载体 | 适合存放的数据 | 为什么选它 / 为什么淘汰替代品 | 必须守住的架构红线 |
| --- | --- | --- | --- |
| **`SharedPreferences`（淘汰）** | 仅存量老工程遗留迁移 | **淘汰根因**：首次读取同步阻塞加载 XML；异步 `apply()` 在 `onStop` / `Service` 销毁前会触发系统 **`QueuedWork.waitToFinish` 强制卡主线程等落盘**，极易在切页退后台时引爆 ANR | 严禁在新架构里继续引入，老数据一次性迁向 DataStore |
| **`Preferences DataStore`** | 主题模式、涨跌配色、轻量开关标志 | 基于协程与 `Flow` 异步原子事务落盘，彻底消除生命周期刷盘阻塞与并发读改写覆盖 | **全进程每文件严格唯一实例**（多实例并发必抛 `IllegalStateException`）；通过 `updateData` 原子变更 |
| **`Room`（SQLite WAL）** | 结构化快照、离线列表、分页缓存、**未决写操作意图** | 编译期 SQL 校验、多表原子事务、`Flow` 自动驱动界面刷新，且默认 WAL 支持读写并发 | 私有表必带 `userId` 索引隔离；它是**受控缓存与待查意图**，绝非独立账本 |
| **Android Keystore + `AES-GCM`** | 访问令牌（AT）、刷新令牌（RT）等高敏凭据 | 主密钥托管在系统安全硬件/隔离区，密钥材料不可被应用进程导出，防反编译提取 | 随机 12B IV 与密文原子替换、禁止云备份，并兜底系统密钥永久失效降级 |

### 1.2 `DataStore` 的三条容易踩错的边界

使用 `DataStore` 时最容易忽略三个生产细节：(1) 两个页面各自读出计数 7 再在内存加一写回依然只得到 8，并发修改必须放进同一次 `updateData { prefs -> ... }` 变换中保证原子性；(2) 协调文件访问的 `DataStore` 必须由 `AppContainer` 按文件持有唯一实例（多进程访问则须统一使用支持多进程的实现，严禁对同一文件混用单进程与多进程 DataStore）；(3) 配置 `ReplaceFileCorruptionHandler` 时，**必须把“首次安装文件不存在”、“格式确实截断损坏（`CorruptionException`）”、“磁盘满或临时 I/O 权限错误”严格区分开**——把 I/O 错吞掉覆写默认值会把本可恢复的文件变成永久丢数据，且绝不能拿“已同意隐私协议”或“清空待查单”当作损坏修复默认值。

### 1.3 `Room / SQLite WAL` 并发锁机制、大批量导入与 SSOT 定位

Room 在适用设备上默认开启 **WAL（Write-Ahead Logging，预写日志）模式**。与传统回滚日志模式（写事务开始即锁死全库所有读查询，极易卡慢首屏缓存加载）不同，WAL 把修改过的数据库页作为帧顺序追加到独立的 `-wal` 文件，提交后新读者立刻可见，而**早先已经开启的读事务仍然按自己起始时刻的帧位置读取旧快照**——从而实现“一写多读并发、互不阻塞”。

但看清底层机制后，必须警惕 WAL 带来的三条工程限制与代价：
1. **并发读 ≠ 多线程并发写**：SQLite 同一时刻依然**只有一个写者**，后台开十个 IO 协程同时写并不会把单库变成并行写引擎，反而增加写锁等待；
2. **长读事务导致 `-wal` 膨胀失控**：SQLite 会在达到检查点阈值（典型如 1000 页）时将 `-wal` 已提交页回写主库 `.db`。只要有任何一个活跃长读事务（如跨页面未关闭的游标，或在 `@Transaction` 里等网络回包/等用户弹窗确认）拽着旧快照不放，Checkpoint 就只能停在安全边界之前导致 `-wal` 越积越大。因此数据库接近限额或需要备份时，**绝不能只拷贝主 `.db` 或暴力删掉 `-wal`**（刚提交的行全在里面！），必须先结束长读事务做受控检查点，且严禁在数据库事务内夹带任何网络等待；
3. **批量导入的吞吐与版本切换策略**：对同一批快照的数百条 `INSERT`，外层必须包在单个 `@Transaction` / `withTransaction` 内——否则逐行隐式事务引发的高频刷盘同步（`fsync`）会让吞吐暴跌，更重要的是**对外保持原子可见性**（列表要么读到整批旧版本与旧游标，要么一起读到整批新版本）。如果导入极大、担心单事务占写锁过久，应当先把分页/JSON 解析放在事务外，然后分块写入**带 `generation` 的暂存区**，全部校验通过后用一次极短事务切换活动版本号并清理旧代，杜绝按行数切分导致页面看到“一半新一半旧”。

更重要的是架构定位：**客户端本地数据库永远不是权威账本（SSOT 最终真相源在服务端）**。所有私有表强制携带 `userId` 列与索引，并在所有读写删查严格带上 `WHERE userId = :userId` 与前文 `sessionId` 写回屏障，写回前核对版本号或服务端时间戳防旧覆新。

### 1.4 敏感凭据加密与 Keystore 密钥失效分级处置

访问令牌与刷新令牌绝不能明文落盘，也不能把静态 AES 密钥硬编码在代码里（反编译几分钟就能提取）。标准做法是在 **Android Keystore**（硬件安全芯片或 TEE 支撑程度因设备而异）生成不可导出的对称主密钥，每次加密都随机生成全新 12 字节 IV 走 `AES/GCM/NoPadding`（同时保障机密性与认证标签完整性防篡改——**同一密钥与同一 IV 绝不能重复使用**），将格式版本、密钥别名、IV 与密文作为一个记录整体原子替换落盘（若 IV 与密文分两次写盘遇到杀进程必永久解不开），并在清单备份规则中彻底排除。

真实生产环境的高频痛点是：**锁屏密码重设、移除安全锁、重新录入指纹（取决于密钥生成参数）或厂商 ROM 安全服务短暂忙，会导致磁盘密文还在，但 Keystore 密钥已变或暂不可用**。必须按异常语义分级处置，避免冷启动死循环崩溃：

| Keystore 异常类型 | 真实语义 | 标准处置策略 |
| --- | --- | --- |
| **`KeyStoreException`（服务忙/重启）** | 常见于特定 ROM 安全服务瞬态抖动 | 后台有限次退避重试；仍失败时提示重试，不急于误判销毁凭据 |
| **`UserNotAuthenticatedException`** | 密钥要求近期设备解锁/生物认证 | 引导完成系统设备认证后再解密，原凭据依然有效 |
| **`KeyPermanentlyInvalidatedException` / AEAD 标签损坏** | 主密钥已永久作废或密文已损坏 | 校验会话代次后清理该代损坏密文、按需重建新密钥并安全降级回游客态引导重登 |

*(一条极易遗漏的清理隔离铁律：凭据永久失效或退出登录只代表“当前无权访问私有接口”，**清理密文时绝不能顺手删掉 Room 里上一位用户的未决交易意图（`pending_orders`）**！同一账号重新认证登录后，仍需凭这笔隔离保存的待查记录去向服务端对账。)*

---

## 2. Room 无损 Schema 迁移与兼容演练闭环

应用迭代到第 2 版、第 3 版，数据表必然要加列、建索引或重构主键。本地库设计只顾“全新安装”，发版当天就会在老用户覆盖升级时演变成全量崩溃或数据清零灾难。

![Room 无损 Schema 迁移与自动化验证闭环](assets/05-room-migration-pipeline.svg)

### 2.1 为什么线上绝不能偷懒开 `fallbackToDestructiveMigration()`？

Room 编译期会根据当前所有 `@Entity` 的表名、列名、类型、非空约束和索引算出一份 SHA 哈希（`identity_hash`）写进隐藏表 `room_master_table`。每次冷启动开库时比对磁盘旧库与代码期望哈希——一旦版本号递增或结构差异有丝毫出入：
- 如果开着 `fallbackToDestructiveMigration()`：覆盖安装直接 `DROP` 掉全部旧表重建，老用户的本地草稿与**未确认交易意图瞬间蒸发**；
- 如果既没写 `Migration` 又没开 `fallback`：冷启动开库直接抛 `IllegalStateException` 闪退。

### 2.2 工程级迁移的四步标准闭环

1. **把每一版导出 Schema（`1.json`、`2.json`）纳入 Git 版本管理**：开启 `exportSchema = true`，这是精确记录建表 DDL、非空约束、主键与索引顺序的唯一黄金基线。
2. **手写可审计的增量 `Migration(old, new)` 与四步原子重构**：
   - 纯增量变更直接走向后兼容 SQL（`ALTER TABLE ... ADD COLUMN ... NOT NULL DEFAULT 0` + `CREATE INDEX IF NOT EXISTS ...`）；
   - 当遇到**改列名、改字段类型（如把文本金额改为整数分）、或重构复合主键（如从本地行号改为 `(userId, externalId)`）**时，绝不能赌所有旧版系统自带 SQLite 都支持直接改列，必须在 Room 管理的迁移事务内严格执行四步原子重构：
     1. **建临时目标表**：用未占用临时名显式定义目标列类型、默认值与复合主键（先盘点子表外键，严防 `DROP` 父表触发级联删除）；
     2. **显式映射拷贝与合法性转换**：用显式列名 `INSERT INTO ... SELECT` 搬运数据，**文本转整数分绝不能粗暴 `CAST`（非法串会静默变成 `0`）**，应精确校验十进制并按账号查冲突，绝不用 `INSERT OR REPLACE` 悄悄吞掉历史行；
     3. **校验对齐后原子替换**：核对新旧行数、主键集合与关键金额无损后，才删除旧表并将临时表重命名为正式表名；若任何约束或空间校验失败，整体事务回滚保留完整原库；
     4. **重建索引外键并验证**：按最终表名重建所有索引、触发器与视图并跑通 `foreign_key_check`。
3. **生产 SQL 与迁移测试共用同一份常量**：把 `MIGRATION_1_2` 里的 SQL 抽成可复用常量，在自动化单测中用真实 `sqlite-jdbc` 引擎加载 `1.json` 建出真实的 v1 旧库、灌入多账号旧行（含边界极值、重复键与待查单），跑一遍生产迁移 SQL，逐表核对 `table_info` / `index_list` 完全吻合 `2.json` 且老数据 0 丢失。
4. **分清发布回滚中的三个兼容性概念**：(a) **协议向前兼容**（解析层忽略服务端未来新增字段）；(b) **新代码读迁移老行**（历史记录在新列上只含默认值 `0` 时完整路径依然走得通）；(c) **降级安装物理现实**（把 APK 回退到旧版并不能把磁盘已经升版的 v2 数据库退回 v1，重大表变更必须充分灰度或备好兼容策略）。

---

## 3. 非幂等写请求「先落盘、后提交、异常先查单」闭环

在交易下单、支付扣款、审批提交等**高代价非幂等写操作**中，客户端最可怕的不是“明确成功”或“明确被拒”，而是**“结果不明（Uncertain）”**：请求发往服务端了，对端可能已经成交或扣款，但回执半路撞上 `504 Gateway Timeout`、断网，或者用户在转圈等待的 2 秒里 App 进程被系统杀掉。

![写请求 504 丢回执与跨进程幂等查单恢复状态机](assets/05-idempotent-write-recovery.svg)

### 3.1 为什么“先发 `POST` 超时失败再落盘”必然漏单重复扣款？

道理非常冷酷：如果把顺序写成“先发 `POST`、等超时异常再存本地表”，只要用户点击确认后在服务端已受理、客户端还没等到超时的那 1–2 秒窗口内进程被系统杀掉（或断电闪退），磁盘上将留下**一片空白**。新进程重启后没有任何痕迹知道刚刚发过单，用户极可能再次下单引发双重扣款！

因此金融级写操作必须死守 **Write-Ahead Intent（写前意图落盘）+ 全局幂等键 + 先查单再决策** 四步闭环：

```kotlin
// 关键顺序：生成幂等键 -> 同步落盘 Room pending_orders -> 单键加锁发送 POST -> 504/异常绝不删 pending
val intent = PendingOrderIntent(userId, clientOrderId, previewId, immutableTerms, expiresAt)
pendingStore.upsertStrict(intent) // 同键写入但核心条款不一致直接拒绝，保护条款不变性
when (val res = tradeMutex.withLock(clientOrderId) { api.submitOrder(intent) }) {
    is SubmitResult.Confirmed -> pendingStore.markConfirmedAndDelete(clientOrderId)
    is SubmitResult.BusinessRejected -> pendingStore.delete(clientOrderId) // 余额不足/风控明确未成单
    is SubmitResult.Uncertain -> Unit // 504/超时/断连：保留 pending，交由恢复协调器先查单！
}
```

### 3.2 双时间线分离、`409` 分类处置与五个进程死亡缝隙

实践中最容易混淆的两条时间线必须拆开：**客户端意图与 `clientOrderId` 只回答“那一次确认有没有送达受理”**，而**服务端 `serverOrderId` 与订单版本号才代表“受理后成交了多少、是否已被另一台设备撤单”**。查单拿到部分成交即可结束受理未知态，余量跟踪必须按服务端版本号合并（切忌仅按回调到达先后覆盖状态，把已撤订单倒退成可撤）。

同样，遇到 **`409 Conflict`** 绝不能按状态码区间粗暴统一删除 `pending`：

| `409` 冲突或死亡中断场景 | 本地与服务端真实状况 | 恢复协调器标准动作 |
| --- | --- | --- |
| **同幂等键条款冲突** | 客户端异常以同一 `clientOrderId` 携带了不同价格/数量 | 冻结提交，先按原键查单把已受理条款展示核对，**绝不偷偷换新键重发** |
| **撤单与成交竞态 / 预览过期** | 订单已终态或 `previewId` 明确失效且查无受理单 | 查单拉权威态对齐展示；仅当契约明确未受理且预览过期才删 `pending` 引导重核对 |
| **死亡缝隙 1：提交事务落盘前** | 进程在写盘前死掉，无意图也未发包 | 停留在核对/编辑态重新确认 |
| **死亡缝隙 2：落盘后、真发包前** | 磁盘有 `pending`，服务端查无此单 | 先 `GET /by-client-id/{id}` 查单；确认未成单且在有效期内复用原 `(previewId, clientOrderId)` 幂等重发 |
| **死亡缝隙 3/4：受理后、清意图前** | 服务端已成单，磁盘仍标待查 | 查单命中唯一订单，在一个短事务内幂等写入权威快照并删除 `pending`（**零重复扣款**） |
| **死亡缝隙 5：查单途中切账号** | 查单归属旧 `userId` | 代次与 `userId` 不匹配则拒写当前 UI，保留原账号命名空间记录待原主回来恢复 |

*(端云契约硬前提：客户端内存锁只能管住本进程并发重入，**服务端必须保证“幂等键去重记录”与“业务受理/扣款动作”在同一数据库原子事务内生效**，且重复带同一幂等键提交时返回原受理订单或可查记录，端云合围才能证明真正的“零重复”。)*

---

## 4. 排障思维与关键证据链

### 4.1 隔离与 WAL 膨胀诊断

在 Android Studio **App Inspection → Database Inspector** 中，通过真实执行 `SELECT ... WHERE userId = ?` 在账号切换前后现场核验私有表与 `pending_orders` 隔离（注意 Inspector 展示的是已提交快照，验证回滚原子性需通过受控约束失败测试配合独立读取方检验）。遇到本地库异常膨胀时，查看 `PRAGMA journal_mode` 与执行 `PRAGMA wal_checkpoint(PASSIVE)` 观察 `busy` 与未回写帧差——若连续写入停止后 `-wal` 体积依然很大但未回写帧差已归零，说明只是历史高水位预留复用；若未回写帧差持续拉大，则立刻追查哪处代码一直持有长读事务未关（排查完成后记得断开检查器再复测，因为检查器连接本身会影响事务现场）。

### 4.2 用 JVM 真实回放测试 + `504 + am kill` 验收一致性

- **迁移测试口径**：JVM 端跑通 `HarborDatabaseMigrationTest`（基于 `sqlite-jdbc` 从真实的 `1.json` 建旧表、灌多账号旧数据、跑与生产共用的 `MIGRATION_1_2` SQL、逐项对比 `2.json` 的 `table_info`/`index_list` 与旧字段无损）。同时清醒认识局限：**JVM 内存回放替代不了设备真实 RoomOpenHelper、OEM SQLite 与磁盘满现场**，发版前务必用保留数据的旧版 APK 覆盖安装新版实测开库与待查单恢复（绝不用手机上的当前新库临时逆生成“旧库”）。
- **504 + 杀进程端到端验真**：开启服务端一次性丢回执开关 `dropNextOrderCommitResponse` → 提交确认看到 504 待查卡片 → 退后台执行 `adb shell am kill` 确认 `pidof` 旧进程消失 → 从最近任务重建并触发查单恢复 → 同时核对客户端**仅一次有效查单 + 零二次 POST**，以及**服务端账本仅有一笔订单和一份冻结资金**。

---

## 5. 架构师压力复盘卡

**1. 为什么号称“异步提交”的 `SharedPreferences.apply()` 依然会在页面切换或退后台时引爆主线程 ANR？迁移到 `DataStore` 后又最容易踩哪个初始化与损坏恢复陷阱？**

<details>
<summary>展开口述要点</summary>

- **`apply()` 的隐形阻塞链**：`apply()` 只是先改了内存并把写盘任务排进后台队列，但 Android 系统在 `Activity.onStop()` 与 `Service` 销毁前会执行 `QueuedWork.waitToFinish()` 强制主线程死等所有未写完的磁盘队列刷盘，IO 慢时直接拖爆 ANR。
- **`DataStore` 的两个常见坑**：(1) 对同一文件创建了多个 `DataStore` 实例（如每进设置页 `new` 一个），直接抛 `IllegalStateException`——必须按文件由进程级单例持有；(2) 配置 `ReplaceFileCorruptionHandler` 时混淆了“磁盘满 I/O 错误”和“格式损坏”，或拿业务敏感默认值（如自动同意协议、清空待查单）粗暴覆写，导致本可重试恢复的数据永久丢失。

</details>

**2. 当 Room 从 v1 升级到 v2 给订单表新增一个非空字段时，为什么线上严禁使用 `fallbackToDestructiveMigration()`？如果只测试“清数据新装”而没做真实旧库迁移回放，往往会漏掉哪两类覆盖升级崩溃？**

<details>
<summary>展开口述要点</summary>

- **破坏性降级直接清零资产**：`fallbackToDestructiveMigration()` 一旦发现版本号或 `room_master_table` 哈希不匹配，会直接 `DROP` 全部表重建，用户未确认的交易意图和离线草稿瞬间销毁。
- **新装测不出的两类升级崩溃**：(1) 老表已经存有历史行，若 `ALTER TABLE ADD COLUMN` 忘了提供 `NOT NULL DEFAULT ...` 或类型转换未校验历史脏值，老用户覆盖启动时 SQL 直接报错或静默变零；(2) 新 `@Entity` 上注解了新索引或调整了主键/外键约束，迁移 SQL 漏建了一个索引，导致 Room 在开库校验 `identity_hash` 与期望结构比对时当场抛出 `IllegalStateException` 全量闪退。

</details>

**3. 在交易下单流程里，为什么说“哪怕服务端支持幂等键，客户端如果把顺序写成先发 `POST` 请求、收到 504 或超时异常后再写本地 Room `pending_orders`”，依然一定会发生重复扣款事故？**

<details>
<summary>展开口述要点</summary>

- **“发包后、超时前”的进程死亡盲区**：请求已经离开手机到达服务端并成功扣款成单，但客户端还在转圈等回执的那 1–2 秒里 App 被系统杀进程或用户强关。因为“超时失败后再落盘”的分支根本没机会执行，磁盘上没有任何该笔 `clientOrderId` 记录。
- **后果与唯一正确时序**：新进程重启后不知道刚刚发过单，用户重新点击生成了一个**全新的 `clientOrderId`**，就算服务端支持幂等键也拦不住这笔新键交易导致双重扣款！唯一安全顺序永远是：**点击确认 → 先将不可变条款与唯一 `clientOrderId` 落盘 `pending_orders` → 再发 `POST` → 一切结果不明状态（504/断连/杀进程）重启后永远先按原键查单对账，查不到且未过期才复用原键重试**。

</details>

---

### 本仓库工程参考锚点

- **`DataStore` 与 Android Keystore `AES-GCM` 凭据存储**：[AppPreferences.kt](../../kotlin-app/core/storage/src/main/java/dev/nativeclients/harbor/core/storage/AppPreferences.kt) · [EncryptedCredentialStore.kt](../../kotlin-app/core/storage/src/main/java/dev/nativeclients/harbor/core/storage/EncryptedCredentialStore.kt)
- **Room `v1 → v2` 无损迁移、导出 Schema 与多账号隔离**：[HarborDatabase.kt](../../kotlin-app/core/storage/src/main/java/dev/nativeclients/harbor/core/storage/HarborDatabase.kt) · [RoomLocalCacheStore.kt](../../kotlin-app/core/storage/src/main/java/dev/nativeclients/harbor/core/storage/RoomLocalCacheStore.kt) · [1.json](../../kotlin-app/core/storage/schemas/dev.nativeclients.harbor.core.storage.HarborDatabase/1.json) · [2.json](../../kotlin-app/core/storage/schemas/dev.nativeclients.harbor.core.storage.HarborDatabase/2.json)
- **写前意图落盘与 504 幂等查单恢复**：[TradeManager.kt](../../kotlin-app/core/network/src/main/java/dev/nativeclients/harbor/core/network/TradeManager.kt)
- **对应自动化单测**：`HarborDatabaseMigrationTest`、`SchemaCompatibilityTest`、`OrderRecoveryTest`

### 前置与延伸阅读

- 前置基础：[00-1 Android 系统底座、运行机制与构建交付链](00-1-android-fundamentals.md) · [00-2 Kotlin 语言体系、协程并发与响应式 Flow](00-2-kotlin-language-and-coroutines.md) · [00-3 Android 应用层开发骨架：组件、UI 体系、Jetpack 与现代架构](00-3-android-app-skeleton-and-architecture.md)
- 关联专题：[01 实时网络、长连接保活与弱网恢复](01-realtime-network-and-ws.md) · [02 并发调度、冷启动、组件生命周期与进程重建](02-concurrency-lifecycle-and-process-death.md)

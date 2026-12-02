# 00-2｜Android 平台底座、四大组件与主线程机制

很多具备前端或跨端经验的工程师转写 Android 时，最大的“发虚感”往往来自同一个地方：**业务代码明明没几行，却处处受制于系统规则**——为什么不能把大对象塞进 `Bundle`？为什么 `Fragment` 切走再回来会重复订阅？为什么主线程睡 5 秒 App 就被弹窗强杀？为什么图片稍微大一点就 OOM？

这些现象背后全部指向 Android 操作系统的四块底座：**进程与 Binder IPC、四大组件与双生命周期、主线程消息循环（Looper/Handler）、以及 ART 运行时内存模型**。本篇用最短的路径把这四块地基一次打牢。

---

## 1. 应用是如何诞生的：Zygote、`system_server` 与 Binder

和桌面程序双击直接执行二进制不同，Android 的每一个 App 都运行在独立的 Linux 进程与沙箱用户 ID（UID）里，由系统统一拉起与托管：

1. **Zygote 孵化进程**：开机时，系统先启动一个名为 `Zygote` 的母体进程，它预先加载好了 ART 虚拟机、系统核心类库和公共资源。每次你点击桌面图标，系统并不是从零启动虚拟机，而是让 `Zygote` 直接执行一次 Linux `fork()` 克隆出新进程（借助写时复制 Copy-on-Write，极大压缩冷启动耗时与内存占用），随后才加载你 App 自己的 DEX 代码并进入 `ActivityThread.main()`。
2. **中枢大管家 `system_server`**：系统里有一个常驻核心进程叫 `system_server`，里面跑着几十个系统服务，其中客户端打交道最多的是两个：
   - **AMS / ATMS（ActivityManagerService / ActivityTaskManagerService）**：掌管所有 App 进程的生死、四大组件的调度、返回栈（Task）管理以及 ANR 计时裁决；
   - **WMS（WindowManagerService）**：掌管屏幕上所有窗口的层级（Z-Order）、尺寸与输入事件派发。
3. **跨进程通信基石：Binder 与 1MB 红线**：你的 App 进程和 `system_server` 是彼此隔离的进程，双方不能直接互相调用内存对象，所有跳转页面、保存恢复状态、申请权限全部通过 **Binder IPC** 完成。
   - **为什么 Android 选 Binder 而不是管道/Socket？** 传统 IPC 需要“发送方用户态 → 内核态 → 接收方用户态”两次内存拷贝；Binder 利用 Linux `mmap` 内存映射，只需**一次数据拷贝**即可跨进程送达，同时内核天然携带调用方 UID/PID，安全高效。
   - **必须刻在脑子里的限制**：Binder 驱动分配给每个进程的事务内存映射区上限约为 **1MB（所有并发跨进程调用共享）**。这就是为什么第 02 篇反复强调：**`Intent` 传参和 `onSaveInstanceState` / `SavedStateHandle` 写入 `Bundle` 的数据必须控制在几十 KB 以内**——一旦把列表或图片塞进去，跨进程交给 AMS 时立刻触发 `TransactionTooLargeException` 崩溃。

---

## 2. 四大组件与最易踩坑的 Fragment 双生命周期

Android 把应用的能力拆成四个标准系统组件，它们都在 `AndroidManifest.xml` 中声明，**由 AMS 经 Binder 创建和驱动生命周期**（因此开发者绝不能自己 `new Activity()`）。

![Android 四大组件职责边界与 Fragment 双生命周期模型](assets/00-2-components-and-lifecycle.svg)

### 2.1 四大组件的真实职责与常见误区

- **`Activity`（交互窗口宿主）**：承载一个可交互的 `Window`（内部挂着根视图 `DecorView`）。它的核心生命周期沿着两对对称钩子推进：
  - **可见性周期**：`onStart()` ↔ `onStop()`（退到后台或被完全遮挡时进入 `onStop`，此时应释放长连接/播放器等重资源）；
  - **前台可交互周期**：`onResume()` ↔ `onPause()`（被半透明弹窗遮挡或分屏失焦时即进入 `onPause`）；
  - **配置变更与启动模式**：默认情况下，旋转屏幕或切换深浅色会触发整个 Activity 销毁重建（`onDestroy` → `onCreate`）；而 `standard` / `singleTop` / `singleTask` / `singleInstance` 四种启动模式决定了页面在系统任务栈（Task）里的复用与清栈行为。现代单 Activity + 多 Fragment 架构下，通常只保留一个 `singleTask` 主壳 Activity 承接深链与全局导航。
- **`Service`（无界面后台组件）**：**最大的初学者误区是以为 `Service` 自动在后台线程跑——错！`Service` 默认完完全全运行在主线程上**，里面做耗时操作一样会触发 ANR（前台服务 20 秒超时）。另外从 Android 8+ 起，系统对纯后台服务做了极严的省电限制，真正需要脱离页面存活的任务要么升格为带常驻通知的**前台服务（Foreground Service）**，要么交给系统统一调度的 **`WorkManager`**。
- **`BroadcastReceiver`（广播接收器）**：用来监听系统事件（如开机、电量、时区变化）或应用内广播。它的 `onReceive()` 同样运行在主线程且有严格超时限制（前台广播 10 秒），严禁在里面做网络或磁盘 I/O。现代开发中监听网络变化已由 `ConnectivityManager.NetworkCallback` 取代，不再靠广播。
- **`ContentProvider`（跨进程数据共享）**：以标准 `content://` URI 暴露数据（如系统通讯录、相册 `MediaStore`）。一个容易忽略的启动细节是：**App 进程冷启动时，所有声明的 `ContentProvider.onCreate()` 会早于 `Application.onCreate()` 执行**——很多第三方 SDK 会利用这一点搞“自动无侵入初始化”，不小心就会悄悄拖慢你的冷启动首帧。

### 2.2 `Fragment` 的双生命周期：为什么它是泄漏重灾区？

在单 Activity 架构里，绝大多数业务页面都是 `Fragment`。新手最容易栽跟头的地方在于：**`Fragment` 有两套寿命长度不同的生命周期**——

1. **Fragment 实例生命周期（`lifecycleScope`）**：从 `onCreate()` 到真正出栈的 `onDestroy()`。当用户从 A 页面跳转到 B 页面并把 A 压入返回栈（BackStack）时，**A 的 Fragment 实例本身并没有销毁，而是继续留在内存里**。
2. **Fragment 视图生命周期（`viewLifecycleOwner.lifecycleScope`）**：从 `onCreateView()` 到 `onDestroyView()`。A 被压入返回栈时，为了省内存，系统会回调 `onDestroyView()` 把 A 的整个 View 树销毁；等用户按返回键回到 A 时，再重新走一遍 `onCreateView()` 创建一套新视图。

这两条线一旦错位，立刻酿成两类经典 Bug：
- **视图泄漏**：在 Fragment 成员变量里持有了 `ViewBinding` 或 `Adapter`，却忘了在 `onDestroyView()` 置空——实例还在返回栈里活着，就死死拽着一整棵已经离屏的 View 树无法被 GC 回收；
- **重复订阅**：用 `lifecycleScope` 而不是 `viewLifecycleOwner.lifecycleScope` 去收集 `StateFlow`，每次从返回栈回来重新走 `onViewCreated()` 都会多叠一层收集器，后台越积越多！

---

## 3. 主线程消息循环：`Looper`、`MessageQueue`、`Handler` 与同步屏障

Android 进程启动后，在 `ActivityThread.main()` 的最后会调用 `Looper.prepareMainLooper()` 与 `Looper.loop()`，从此主线程进入一个永不退出的消息循环。**整个 Android UI 框架都是单线程事件驱动的——不仅点击事件、页面跳转回调是一条条 `Message`，连每一帧的绘制刷新、以及协程 `Dispatchers.Main` 的恢复，全都是往这条队列里塞消息。**

![Android 主线程 Handler / Looper / MessageQueue 与同步屏障机制](assets/00-2-handler-looper-barrier.svg)

### 3.1 三个高频底层问题一次讲清

1. **主线程 `Looper.loop()` 是个死循环，为什么不会把 CPU 跑满卡死手机？**
   - 当 `MessageQueue` 里没有到期消息时，`next()` 会调用底层的 `nativePollOnce()`，通过 Linux 的 **`epoll` 机制主动让出 CPU 进入内核休眠（0% CPU 占用）**。
   - 一旦有新事件（屏幕触摸、VSync 信号、后台线程调用 `handler.sendMessage()`），系统往对应的 `eventfd` 写入数据触发 `nativeWake()`，主线程瞬间被唤醒取出消息执行。
2. **为什么 Android 不允许在子线程直接更新 UI？**
   - UI 控件树结构庞大且极其高频地读写，如果给所有 View 属性加线程锁，性能和死锁风险都会失控。因此 Android 在 `ViewRootImpl.checkThread()` 中强制校验：只允许创建视图的主线程修改 UI，子线程必须通过 `Handler`（或协程 `Dispatchers.Main`）把更新投递回主线程串行执行。
3. **什么是同步屏障（SyncBarrier），它和掉帧/ANR 有什么关系？**
   - 屏幕每 16.6ms（60Hz）或 8.3ms（120Hz）发出一次 VSync 刷新信号。为了让渲染任务不被前面排队的普通业务消息耽误，`ViewRootImpl` 在请求下一帧时会往主线程队列插一个特殊的**同步屏障消息（`msg.target == null`）**，并把绘制消息标记为**异步消息（`isAsynchronous = true`）**。
   - `MessageQueue` 遇到屏障时，会暂时跳过后面所有普通同步消息，直接把异步绘制消息拎出来优先执行，绘完立刻撤掉屏障。
   - **但这有一个前提**：同步屏障只能跳过“还没开始执行的排队消息”，**打断不了“正在主线程上跑着的耗时代码”**。如果当前正在主线程同步读磁盘或算大循环花了 80ms，VSync 绘制信号就被生生堵在队列外，连续丢掉 5 帧（第 03 篇）；如果堵了超过 5 秒，AMS 的输入超时定时炸弹引爆，直接弹出 ANR（第 06 篇）。

---

## 4. ART 运行时与内存基础

Android 5.0 之后全面采用 **ART（Android Runtime）** 取代早期的 Dalvik 虚拟机，理解它的执行方式和 GC 边界，能帮你建立正确的性能与内存直觉：

- **解释 + JIT + AOT 混合编译**：App 刚安装完时，为了不让安装耗时过长，ART 先用解释器快速启动，同时在运行期通过 **JIT（即时编译）** 边跑边记录高频热点方法写入 Profile；等手机充电空闲时，系统后台跑 `dex2oat` 按 Profile 做 **AOT（提前编译）** 生成本地机器码，让后续启动和运行接近原生速度。
- **GC 与内存泄漏的本质**：ART 采用分代并发复制回收器（Concurrent Copying GC），从 **GC Roots**（如静态变量、活跃线程栈帧中的局部变量、JNI 全局引用、系统持有的回调监听）出发做可达性分析，不可达的对象会被自动回收。
  - 所谓**内存泄漏**，并不是“对象忘了手动 free”，而是**长寿命对象（如 `Application` 单例、静态变量、未取消的 `Handler`/回调、没释放的 `ViewBinding`）意外拽住了短寿命对象（如已关闭的 `Activity` 或大 `Bitmap`）的引用**，导致 GC 以为它还有用而收不掉。
  - 在 Android 上，每个 App 进程都有明确的堆内存上限（通常 256MB–512MB 不等），几张没做下采样的大图或几个泄漏的页面，很快就会把堆打满触发 `OutOfMemoryError`（第 04 篇）。

---

## 5. 自检速测

1. 为什么在 Android 中向 `Intent` 或 `SavedStateHandle`（`Bundle`）塞入几百条列表数据时，常常会直接抛出 `TransactionTooLargeException`？这和 Binder 的什么物理限制有关？
2. `Service` 是运行在后台线程还是主线程？在 `Fragment` 中为什么把 `ViewBinding` 设成成员变量却不在 `onDestroyView()` 置空会导致内存泄漏？
3. 既然主线程 `Looper` 支持 VSync 同步屏障插队，为什么在主线程里做一次 300ms 的同步文件读取依然会导致严重掉帧？
4. 打牢本篇与 [00-1 Kotlin 与协程底层](00-1-kotlin-and-coroutines-essentials.md) 后，即可顺畅衔接全部 6 篇高阶工程场景专题：[01 实时网络](01-realtime-network-and-ws.md) → [02 并发与进程重建](02-concurrency-lifecycle-and-process-death.md) → [03 渲染与混合栈](03-rendering-lists-and-compose-interop.md) → [04 图片与短视频](04-media-images-and-short-video.md) → [05 持久化与一致性](05-storage-migration-and-consistency.md) → [06 稳定性、R8 与 JNI](06-stability-build-r8-and-jni.md)。

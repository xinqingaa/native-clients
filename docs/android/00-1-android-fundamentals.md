# 00-1｜Android 平台底座、四大组件、构建工具链与现代生态

对于具备前端或跨端经验的工程师来说，初学 Android 时最容易产生“发虚感”的原因通常不在业务代码，而在于**对宿主操作系统和工程工具链缺少一张完整的全局地图**：为什么一个应用启动要经过 `Zygote` 和 `system_server`？`Binder` 到底是什么协议？四大组件分别解决什么问题、为什么 `Fragment` 会有双生命周期？主线程 `Looper` 和同步屏障怎么决定流畅度与 ANR？平时频繁碰到的 **JDK、Android SDK、Gradle、AGP、NDK、CMake、ABI、JNI** 之间到底谁调谁？

本篇不堆砌碎 API，而是按照**「系统底座与 Binder 协议 → 四大组件与协作规则 → 主线程消息循环 → 构建工具链与现代生态 → ART 与内存基础」**五条主线，把 Android 开发的底盘一次讲透，为后续 [00-2 Kotlin 语言体系与协程并发](00-2-kotlin-language-and-coroutines.md) 以及六篇高阶场景专题建立稳固地基。

---

## 1. Android 系统分层、进程启动与 Binder 底层机制

Android 本质上是一个运行在定制 **Linux 内核**之上的多进程移动操作系统。理解应用是如何被系统孵化、调度并与系统服务对话的，就能看懂后续几乎所有生命周期、权限与崩溃规则。

### 1.1 系统五层架构与多进程沙箱

从硬件到应用代码，Android 系统自底向上分为五层：

1. **Linux 内核层（Kernel）**：掌管进程调度、内存管理、文件系统、网络协议栈，以及 Android 专有驱动（最核心的是 **Binder IPC 驱动**、Ashmem 匿名共享内存与低内存杀手 LMKD）。
2. **硬件抽象层（HAL）**：将相机、音频、传感器、GPU、硬解编解码器（`MediaCodec` 底层）封装为标准接口，屏蔽不同芯片厂商（高通、联发科、自研芯片）的驱动差异。
3. **Native C/C++ 库与 ART 运行时**：提供底层高性能能力（如 Skia 2D 图形引擎、SQLite、OpenGL/Vulkan、Bionic C 库），以及负责执行应用 DEX 字节码的 **ART（Android Runtime）**。
4. **Java / Kotlin 应用框架层（Android Framework）**：向开发者暴露 `ActivityManager`、`WindowManager`、`PackageManager`、`View` 体系等高层 API；它们大多只是客户端代理，真正掌权的是运行在独立进程中的系统服务。
5. **应用层（Applications）**：每个 App 默认分配一个独立的 Linux UID（用户身份）和独立进程，彼此内存完全隔离——一个 App 崩溃不会拖垮系统，也无法直接偷读另一个 App 的私有目录。

### 1.2 应用进程是如何诞生的：`Zygote` 与 `system_server`

手机开机后，Linux 1 号进程 `init` 会拉起两个关键进程：

- **`Zygote`（孵化器母体进程）**：它在开机阶段就提前初始化好 ART 虚拟机、预加载数千个 Android Framework 公共类与系统资源，然后监听本地 Socket 静候指令。
- **`system_server`（系统大管家进程）**：由 `Zygote` 孵化的第一个核心系统进程，内部运行着数十个核心系统服务，客户端日常最常打交道的是四个：
  - **AMS / ATMS**（`ActivityManagerService` / `ActivityTaskManagerService`）：掌管所有 App 进程的创建与回收、四大组件生命周期调度、任务返回栈（Task）以及 ANR 超时裁决；
  - **WMS**（`WindowManagerService`）：掌管屏幕上所有窗口的层级（Z-Order）、尺寸测量与输入事件派发通道；
  - **PMS**（`PackageManagerService`）：负责解析 APK 的 `AndroidManifest.xml`、管理应用安装卸载与权限校验；
  - **InputManagerService / DisplayManagerService**：把触摸屏中断与 VSync 刷新脉冲精准送达目标窗口。

当你点击桌面上的某个 App 图标时，完整冷启动链路如下：
1. 桌面（Launcher）通过 Binder 通知 `system_server` 中的 ATMS 启动目标 `Activity`；
2. ATMS 发现目标进程尚不存在，通过 Socket 通知 `Zygote`；
3. **`Zygote` 直接执行一次 Linux `fork()` 克隆出新进程**——借助操作系统的**写时复制（Copy-on-Write）**，新进程瞬间共享已经加载好的 Framework 类与只读内存页，极大缩短启动时间；
4. 新进程进入 `ActivityThread.main()`，启动主线程 `Looper` 消息循环，再通过 Binder 向 AMS 报到（`attachApplication`）；
5. AMS 下发 `bindApplication`（依次初始化清单里的 `ContentProvider` → `Application.onCreate()`）与 `launchActivity`（创建首屏 `Activity` 并绘制第一帧）。

### 1.3 Binder IPC 底层协议：为什么是一次拷贝，1MB 上限从哪来？

既然你的 App 和 `system_server` 运行在彼此隔离的 Linux 进程中，跳转一个页面、读取剪贴板、保存 `onSaveInstanceState` 现场，全都是**跨进程通信（IPC）**。Android 没有采用传统的 Linux 管道（Pipe）或 Socket，而是自研了 **Binder 协议**，原因在于性能与安全：

- **传统 IPC（两次内存拷贝）**：发送进程把数据从用户空间拷贝到内核缓冲区（第 1 次），内核再把数据拷贝到接收进程的用户空间（第 2 次），在高频的 UI 与系统调用场景下开销过大。
- **Binder 机制（一次内存拷贝）**：接收进程启动时，通过 `mmap()` 系统调用在自己的虚拟地址空间中映射出一块与 Binder 驱动内核缓冲区**共享同一物理内存页**的区域。通信时，发送方只需把序列化后的 `Parcel` 数据从用户空间拷贝进内核缓冲区（唯一的 **1 次拷贝**），接收方立即可直接从映射区读到数据，无需二次拷贝。
- **身份安全与寻址**：Binder 驱动处于内核态，每次通信自动附加发送方的真实 `PID` 与 `UID`（无法伪造），权限校验极其可靠；同时系统通过 0 号句柄的 **`ServiceManager`** 充当“通讯录”，所有系统服务启动时向它实名注册，客户端按名字查询即可拿到对应的远程引用。
- **AIDL 代理/桩模型（Proxy / Stub）**：在代码层面，跨进程调用之所以看起来像调用普通本地方法，是因为编译期生成的 **`Proxy`**（客户端代理）会把参数压入 `Parcel` 并阻塞等待驱动返回，另一端的 **`Stub`** 运行在目标进程的 Binder 线程池里，解包执行真实逻辑后再把结果写回 `reply Parcel`。

> **必须刻进本能的物理红线——1MB 事务缓冲上限**：Binder 驱动为每个进程分配的 `mmap` 异步/同步事务映射区总大小上限约为 **1MB（确切为 `1MB - 8KB`，且被进程内所有正在并发进行的 Binder 调用共享）**。这就是为什么通过 `Intent` 传大对象、或者在 `onSaveInstanceState` / `SavedStateHandle` 里把一整页大列表塞进 `Bundle` 交给 AMS 时，会立刻抛出致命的 **`TransactionTooLargeException`**！跨进程与状态保存永远只传轻量 ID 和几十 KB 以内的草稿；大数据必须走本地数据库、文件或 `ContentProvider`（文件描述符传递）。

---

## 2. 四大组件全景与协作协议

Android 没有像传统桌面程序那样只提供一个 `main()` 入口，而是把应用的交互、后台执行、事件响应与数据共享抽象成**四大标准系统组件**。它们的共同点是：**必须在 `AndroidManifest.xml` 中注册（动态广播除外），全部由 `system_server`（AMS）经 Binder 实例化与驱动生命周期，开发者严禁自己 `new Activity()` 或 `new Service()`。**

![Android 四大组件职责边界与 Fragment 双生命周期模型](assets/00-1-components-and-lifecycle.svg)

### 2.1 `Activity`：窗口宿主、生命周期、启动模式与 `Intent`

`Activity` 是用户唯一能直接看到并触摸的交互壳子，每个 Activity 内部绑定一个 `Window`（实现类为 `PhoneWindow`）和一棵以 `DecorView` 为根的视图树。

1. **完整 7 步生命周期状态机**：
   - `onCreate()`（建实例、绑布局、恢复轻量 `savedInstanceState`）→ `onStart()`（窗口可见但尚不可交互）→ `onResume()`（位于栈顶、获得焦点，可接收点击与输入）；
   - 当上方弹出一个**半透明弹窗或分屏失焦**时，仅走到 `onPause()`（仍可见，适合暂停视频画面/轻量动画，严禁在此做耗时操作，否则会拖慢新页面启动！）；
   - 当页面被完全遮挡或用户按 Home 退到后台时，走到 `onStop()`（完全不可见，释放长连接订阅、停止定位/播放器，并随后触发 `onSaveInstanceState` 保存重建现场）；
   - 页面真正关闭或因配置变更重建时走到 `onDestroy()`；若只是退后台再切回，则走 `onRestart()` → `onStart()` → `onResume()`。
2. **配置变更的默认行为**：屏幕旋转、切换系统深浅色、修改系统字号时，Android 默认销毁并重建整个 `Activity`（`onDestroy` → `onCreate`），以便重新加载匹配新限定符的资源（如 `values-night` 或横屏布局）。只有配合 `ViewModel`（在同进程内借 `NonConfigurationInstances` 存活）才能无感保住页面逻辑状态。
3. **任务栈（Task）与 4 种启动模式（`launchMode`）**：
   - 系统把用户顺序打开的 Activity 压入一个后进先出的返回栈（Task）。
   - `standard`（默认）：每次启动都新建实例压栈；
   - `singleTop`（栈顶复用）：若目标已在栈顶，不新建而直接回调 `onNewIntent()`（适合通知栏点开当前聊天页）；
   - `singleTask`（栈内复用）：若目标已存在于栈中，把其上方所有页面一次性弹栈销毁，并回调 `onNewIntent()`（现代单 Activity 架构主壳的标准模式）；
   - `singleInstance`（独占任务栈）：全局单独开一个 Task 只放它一个实例（如系统来电界面）。
4. **`Intent` 与 `ActivityResult` 协议**：`Intent` 是组件间通信的信封。**显式 Intent** 直接指定目标类（应用内跳转，安全可控）；**隐式 Intent** 只声明 `action` / `category` / `data`（如打开网页、分享图片），由 PMS 匹配全机符合 `IntentFilter` 的组件。现代 Android 中，带返回值的跨页调用（如选相册、申请权限）已全面废弃老式 `startActivityForResult` + `requestCode`，统一改用类型安全且抗进程重建的 **`ActivityResultContracts`**。

### 2.2 `Fragment`：为什么它是现代单 Activity 架构的核心与泄漏重灾区？

早期多 Activity 架构页面切换重、共享顶部/底部栏繁琐，因此现代 Android 普遍采用 **“单 Activity（主壳）+ 多 Fragment（具体页面）”** 架构，由 `FragmentManager` 维护内部事务（`add` / `replace` / `hide` / `show`）与返回栈（BackStack）。

但 `Fragment` 有一个极其容易踩坑的平台设计——**双生命周期分离**：
- **Fragment 实例生命周期（`lifecycleScope`）**：`onCreate()` → 真正出栈时的 `onDestroy()`。
- **Fragment 视图生命周期（`viewLifecycleOwner.lifecycleScope`）**：`onCreateView()` → 压入返回栈时的 `onDestroyView()`。

当用户从页面 A 跳转到页面 B 并把 A 压入返回栈时，系统会调用 A 的 **`onDestroyView()` 销毁视图树省内存，但 A 的 Fragment 实例依然活在内存中**；用户按返回键回到 A 时，再重新走 `onCreateView()`。这直接立下两条铁律：
1. 在 Fragment 成员变量里保存的 `ViewBinding` 或 `RecyclerView.Adapter`，必须在 `onDestroyView()` 中置空，否则存活的 Fragment 实例会死拽着离屏 View 树造成内存泄漏；
2. 收集 `StateFlow` 驱动 UI 时，必须绑定 `viewLifecycleOwner.lifecycleScope`（并配合 `repeatOnLifecycle(STARTED)`），绝不能用 `lifecycleScope`，否则每次进出返回栈都会叠加重复订阅！

### 2.3 `Service`、`BroadcastReceiver` 与 `ContentProvider`

| 组件 | 核心定位 | 常见误区与现代演进 |
| --- | --- | --- |
| **`Service`** | 脱离具体页面运行的后台组件；`startService` 独立运行需手动停止，`bindService` 与调用方绑定同生共死 | **最大误区：以为 `Service` 自动在子线程跑——错！它默认完全运行在主线程**，耗时操作必须手动切线程，否则前台服务 20s 照样 ANR。Android 8+ 严限纯后台服务，长活任务（导航、音乐播放）须升格为带通知栏的**前台服务（Foreground Service）**；可延迟、要保证必达的后台同步（日志上传、离线同步）统一改用 Jetpack **`WorkManager`**。 |
| **`BroadcastReceiver`** | 跨组件或跨进程的事件发布/订阅入口（静态清单注册 vs 代码动态注册） | `onReceive()` 跑在主线程且限时约 **10 秒**，严禁耗时 I/O。Android 8+ 禁止清单静态注册大多数隐式系统广播（防止后台唤醒雪崩）；监听网络切换应改用 `ConnectivityManager.NetworkCallback`，应用内通信改用 `SharedFlow` / `StateFlow`。 |
| **`ContentProvider`** | 以统一 `content://` URI 与 CRUD 协议安全对外共享数据（如系统相册 `MediaStore`、通讯录） | 跨应用共享本地文件禁止直接暴露 `file://`（Android 7+ 抛 `FileUriExposedException`），必须通过 **`FileProvider`** 授予临时 `content://` 权限。**冷启动暗坑**：所有注册的 `ContentProvider.onCreate()` 会早于 `Application.onCreate()` 在主线程执行，很多三方 SDK 借此自动初始化，会无声拖慢冷启动首帧。 |

---

## 3. 主线程消息循环与事件分发底座

前面提到四大组件的回调、点击事件、视图绘制全部跑在主线程上，那么主线程是如何做到“既永不退出、又不空转烧 CPU，还能保证渲染不被普通回调卡住”的？答案就是 Android 最核心的运行机制：**`Looper` + `MessageQueue` + `Handler`**。

![Android 主线程 Handler / Looper / MessageQueue 与同步屏障机制](assets/00-1-handler-looper-barrier.svg)

### 3.1 核心四角色如何咬合运转

1. **`ThreadLocal<Looper>`**：确保每个线程最多只有一个独享的 `Looper`。主线程在进程入口 `ActivityThread.main()` 时已自动执行 `Looper.prepareMainLooper()` 与 `Looper.loop()`；普通子线程默认没有 Looper，若需要一条串行消息工作线程，可使用框架封装好的 **`HandlerThread`**。
2. **`MessageQueue`**：内部并非普通队列，而是一条**按触发时间戳 `when` 从小到大排列的单链表**。任意线程都可以通过 `Handler` 加锁往目标线程的 `MessageQueue` 插入一条 `Message`（或 `Runnable`）。
3. **`epoll` 休眠与唤醒（0% CPU 空转）**：`Looper.loop()` 看似是 `for (;;)` 死循环，但当链表为空或队头消息的 `when` 还没到点时，`MessageQueue.next()` 会调用底层的 `nativePollOnce()`，基于 Linux **`epoll_wait`** 让主线程挂起休眠、彻底让出 CPU；直到定时到期，或有其他线程插入更紧急消息触发 `nativeWake()` 写入 `eventfd`，主线程才会被瞬间唤醒。
4. **`Handler.dispatchMessage()`**：`Looper` 取出到期消息后，回调 `msg.target.dispatchMessage(msg)`（`target` 就是当初发消息的 `Handler`）。注意消息对象使用静态复用池 `Message.obtain()` 避免频繁 `new` 产生 GC 压力。

### 3.2 同步屏障（`SyncBarrier`）与 `IdleHandler`

- **同步屏障（为什么 VSync 渲染能“插队”）**：屏幕按 60Hz（16.6ms）或 120Hz（8.3ms）刷新。当页面需要重绘时，`ViewRootImpl` 会往主线程队列头部插一个特殊节点——**同步屏障（`msg.target == null`）**，同时把真正的绘制回调标为**异步消息（`isAsynchronous = true`）**。`MessageQueue` 碰到屏障时，会暂时跳过其后所有普通业务消息，直接把异步绘制消息拎出来优先执行，绘完立刻移除屏障。
  - **关键因果**：同步屏障只能跳过“还在排队的普通消息”，**打断不了“正在主线程执行中的同步耗时代码”**。这就是为什么主线程里哪怕一次 100ms 的同步文件读取就会连丢 6 帧，而阻塞超 5 秒就会让 `InputDispatcher` 引爆 ANR（详见 [03 渲染管线](03-rendering-lists-and-compose-interop.md) 与 [06 稳定性与 R8](06-stability-build-r8-and-jni.md)）。
- **`IdleHandler`（主线程空闲钩子）**：当 `MessageQueue` 暂时没有需要立刻执行的到期消息、即将进入休眠前，会依次回调注册的 `IdleHandler`。它非常适合承载**不急着首帧完成、又必须在主线程做的低优先级初始化**（如预热次级页面缓存、上报首帧完成后的诊断信息），实现天然的“错峰执行”。

---

## 4. 构建工具链全景（JDK / SDK / Gradle / AGP / NDK / CMake / ABI / JNI）与现代技术栈生态

刚进入原生 Android 工程时，最让人头晕的往往不是代码本身，而是一连串缩写：**JDK、SDK、Gradle、AGP、NDK、CMake、ABI、JNI**——它们各自装在哪里、谁调用谁、哪些只在编译电脑上起作用、哪些进了最终 APK 在手机上跑？下面一张图和一张表彻底讲透。

![Android 构建工具链与 Binder 系统分层总览](assets/00-1-toolchain-binder-overview.svg)

### 4.1 一张表彻底分清 8 个最易混淆的工具链概念

| 概念 | 生效阶段 | 它到底是什么（唯一职责） | 谁调用它 / 它产出什么 |
| --- | --- | --- | --- |
| **JDK** | 编译构建期 | Java 开发工具包（含 JVM、`javac` 等） | 既负责**运行 Gradle 构建进程本身**，也配合 Kotlin 编译器把 `.kt`/`.java` 编译成 `.class` 字节码 |
| **Android SDK** | 编译打包 & 调试期 | Android 平台开发包，核心含三部分：**Platforms**（各 API 版本的 `android.jar` 编译存根）、**Build-Tools**（`AAPT2` 资源编译、`apksigner` 签名）、**Platform-Tools**（`adb` 调试桥） | 被 AGP 调用编译 XML 资源、合并清单、生成 `resources.arsc` 并完成 APK/AAB 签名；`adb` 用于连真机安装和拉日志 |
| **Gradle** | 构建编排期 | 通用任务调度与依赖管理引擎（不仅用于 Android） | 读 `settings.gradle.kts` / `build.gradle.kts`，解析依赖、计算任务 DAG、开启并行与增量构建缓存 |
| **AGP**（Android Gradle Plugin） | 构建编排期 | Google 官方挂在 Gradle 上的 Android 插件 | **真正的总指挥**：把 JDK 编译、D8/R8 转 DEX 混淆、SDK AAPT2 资源编译、以及外部 CMake/NDK 原生构建全部串联并打包成最终 **APK / AAB** |
| **CMake** | Native 构建期 | 跨平台 C/C++ 构建脚本生成器（本身**不是编译器**） | AGP 读到 `externalNativeBuild` 后调用 CMake；CMake 解析 `CMakeLists.txt`（有哪些 `.cpp`、加什么 `-O3` 宏与头文件），生成 Ninja 构建脚本去驱动 NDK 编译器 |
| **NDK**（Native Dev Kit） | Native 编译期 | Android 的 C/C++ 原生工具包（内含 **Clang/LLVM 交叉编译器**、Android sysroot 头文件、Bionic C 库和 `ndk-stack`） | 被 CMake/Ninja 调用，在你的 Mac/Linux 电脑上把 C/C++ 源码**交叉编译**为能在手机 ARM CPU 上运行的原生动态库 `lib*.so` |
| **ABI**（Application Binary Interface） | 编译目标 & 运行期 | 目标 CPU 指令集与二进制调用约定（常见：`arm64-v8a` 现代 64 位主力、`armeabi-v7a` 老 32 位、`x86_64` 模拟器） | 决定 NDK 要编译几份 `.so`；每个配置的 ABI 都会在 APK 的 `lib/<abi>/` 下产出一份独立 `.so`（AAB 可按设备按需下发单一 ABI） |
| **JNI**（Java Native Interface） | **运行期协议** | JVM/ART 与 C/C++ 之间的**跨语言调用桥梁规范**（既不是编译器也不是打包工具） | 运行在手机上时，Kotlin 的 `external fun`（Java `native` 方法）通过 JNI 协议找到 `.so` 里对应的 C/C++ 函数，并借助 `JNIEnv` 在 ART 堆与 Native 内存间安全传递数组和对象 |

**用一句话串联全过程**：你在终端敲下 `./gradlew :app:assembleRelease` 时，运行在 **JDK** 上的 **Gradle** 启动 **AGP** 插件——AGP 一边调 `kotlinc`/`javac` 和 **D8/R8** 把 Kotlin 变成精简混淆的 `.dex`，一边调 **Android SDK** 里的 `AAPT2` 把 XML 编成 `resources.arsc`，如果工程包含原生 C++ 模块，AGP 还会调 **CMake** 读 `CMakeLists.txt` 去驱动 **NDK** 里的 Clang 按指定 **ABI** 编出 `lib*.so`；最终打包签名成 APK/AAB 装到手机上，运行期 Kotlin 代码通过 **JNI** 协议调用 `.so` 里的 C++ 函数。*(关于 R8 裁剪盲区、JNI 内存安全与包体权衡的深度工程实战，详见 [06 稳定性治理、构建 R8 与 JNI 边界](06-stability-build-r8-and-jni.md)。)*

### 4.2 资源限定符与清单合并

- **资源限定符（Resource Qualifiers）**：Android 通过目录后缀实现声明式多端适配——例如 `values/` 与 `values-night/` 自动切换深浅色，`values-zh/` 与 `values-en/` 切换多语言，`drawable-xhdpi/` / `xxhdpi/` 适配屏幕像素密度。系统在运行期按当前设备配置自动匹配最精确的资源条目。
- **清单合并（Manifest Merger）**：多模块工程里每个模块和三方库都可以有自己的 `AndroidManifest.xml`，AGP 在构建期将其合并为最终清单。发布前务必审计合并后的清单，确认没有被三方库偷偷注入多余权限或自启 `ContentProvider`。

### 4.3 Android 现代工程技术栈与生态全景

理解当前工业界主流 Android 工程如何拼装，可以按职责分为四层：

1. **官方 Jetpack 架构套件（现代 Android 的事实标准）**：
   - 生命周期与状态：`Lifecycle`、`ViewModel`、`SavedState`（跨旋转与 Process Death 状态管理）；
   - 本地持久化：`Room`（SQLite 编译期安全封装）、`DataStore`（协程异步替代 `SharedPreferences`）；
   - 导航与后台：`Fragment` / `Navigation`、`WorkManager`（可靠后台任务调度）；
   - 富媒体：`Media3 / ExoPlayer`（音视频播放与磁盘缓存标准引擎）。
2. **工业界主流三方基建**：
   - 网络与序列化：**OkHttp + Retrofit + `kotlinx.serialization`**（编译期生成序列化代码，对 R8 Full Mode 友好）；
   - 图片加载：**Coil**（Kotlin 协程原生）或 **Glide**（老牌成熟）；
   - 依赖注入（DI）：**Hilt / Dagger**（编译期生成图，适合大型多团队协作）vs **显式手动作用域容器**（如 `AppContainer` + `SessionContainer`，零注解魔法、极易追踪和 Review）。
3. **两大 UI 体系的定位与演进**：
   - **View / XML 体系**：命令式控件树，经过十余年打磨，在高频局部刷新 `RecyclerView`、复杂自定义 `Canvas` 图表、以及与传统 `SurfaceView` / `ViewPager2` 协作上掌控力极强；
   - **Jetpack Compose**：现代声明式 UI 框架，基于快照状态追踪与跳过重组，在动态联动表单、复杂弹窗、设置页与设计系统复用的开发效率上优势显著。
   - 生产级中大型应用普遍处于 **View + Compose 长期混合共存**的阶段，守住导航宿主、生命周期释放和主题 Token 三条边界即可兼得两者优势（详见 [03 渲染管线与混合栈](03-rendering-lists-and-compose-interop.md)）。

---

## 5. ART 运行时与内存模型基础

应用打包成 DEX 安装到手机后，最终由 **ART（Android Runtime）** 负责加载、执行与垃圾回收。建立对 ART 执行与内存的准确直觉，能帮你避开绝大多数性能与 OOM 陷阱。

### 5.1 从解释到 AOT：ART 的混合编译策略

Android 5.0 用 ART 取代了早期每次运行都边解释边 JIT 的 Dalvik，并在 Android 7.0 后演化为极其聪明的**「解释 + JIT + Profile 驱动 AOT」三阶段混合模式**：
1. **刚安装完成**：不做全量提前编译（否则装一个大 App 要卡半分钟），首次启动先用解释器快速跑起来，同时在运行期通过 **JIT（即时编译）**把高频热点方法编成机器码并记录到 Profile 文件；
2. **设备充电空闲时**：系统后台运行 `dex2oat`，读取 Profile 只对真正高频的核心路径做 **AOT（提前编译）**生成本地 `.oat` 机器码，兼顾启动速度、执行效率与存储空间；
3. **Baseline Profiles（基准配置文件）**：应用开发者可以把冷启动与核心滑动路径的热点方法预置在 APK 里，让用户**安装完第一次打开**就直接享受 AOT 加速，显著降低首次冷启动卡顿。

### 5.2 GC Roots 与 Android 四类高频内存泄漏

ART 采用低停顿的分代并发复制回收器（Concurrent Copying GC）。GC 定期从 **GC Roots**（静态变量、活跃线程栈中的局部变量、JNI 全局引用、系统服务注册的监听器）出发遍历对象引用图，不可达的对象即被回收。

Android 给每个 App 进程分配了严格的堆内存上限（按机型通常 256MB–512MB），一旦发生内存泄漏就会把可用堆一点点蚕食，引发高频 GC 掉帧直至 **`OutOfMemoryError`**。生产环境中 90% 的泄漏都逃不出以下四种模式：

| 泄漏模式 | 为什么 GC 收不掉？ | 根治手段 |
| --- | --- | --- |
| **单例 / 静态字段持有 `Activity` Context** | 静态变量是永久 GC Root，拽着已关闭的 `Activity` 及其整棵 View 树和 Bitmap 不放 | 单例只允许持有 `applicationContext`，严禁把 `Activity` 传进全局容器 |
| **长寿命异步回调 / 匿名 `Handler`** | 延时 `Message` 存在主线程 `MessageQueue` 里，`Message → Handler → 外部 Activity` 形成强引用链 | 优先用绑定生命周期的协程作用域；使用 `Handler` 时在 `onDestroy` 调用 `removeCallbacksAndMessages(null)` |
| **系统服务或全局总线未反注册监听器** | `ConnectivityManager`、`SensorManager`、全局回调列表长期持有页面监听对象 | 严格成对注册与反注册，或用 `callbackFlow` 随作用域取消自动清理 |
| **Fragment 未清空 `ViewBinding`** | Fragment 进返回栈后实例仍存活，成员变量死拽着已经 `onDestroyView` 的整棵旧视图树 | `onDestroyView()` 置空 `_binding = null`，并用 `viewLifecycleOwner` 收集状态流 |

---

## 6. 基础自检追问（含参考思路）

**1. 为什么在 Android 中向 `Intent` 或 `SavedStateHandle` 塞入几百条列表实体经常直接闪退？这和 `Binder` 的底层机制有什么关系？**

<details>
<summary>展开参考思路</summary>

- Activity 跳转传参（`Intent`）和进程被杀前的现场保存（`onSaveInstanceState` / `SavedStateHandle`）本质上都要序列化为 `Parcel`，经 Binder 驱动跨进程拷贝到 `system_server`（AMS）进程暂存。
- Binder 驱动虽靠 `mmap` 实现了一次拷贝，但分配给单个进程的事务映射缓冲区上限约为 **1MB（且由进程内所有并发 Binder 调用共享）**。
- 塞入大列表或 Bitmap 会瞬间打满该缓冲触发 `TransactionTooLargeException`；工程上应只传轻量业务 ID、筛选条件与草稿，完整实体从 Room/缓存或接口重新拉取。

</details>

**2. 如果一个同事问你：“Gradle、AGP、NDK、CMake、JNI 这五个词总混在一起，到底各自干什么？”你会如何用 30 秒讲清楚？**

<details>
<summary>展开参考思路</summary>

- **先分阶段**：前四个都在开发机**构建期**干活，只有 **JNI** 是手机**运行期**的跨语言调用协议。
- **再分角色**：**Gradle** 是通用构建调度器，**AGP** 是挂载在 Gradle 上懂 Android 打包的总指挥；当有 C/C++ 代码时，AGP 调用 **CMake**（读 `CMakeLists.txt` 的脚本生成器）去驱动 **NDK**（含 Clang 交叉编译器和 Bionic 库）按目标 **ABI** 编译出 `.so` 动态库。
- **最后落到手机上**：APK 安装运行后，ART 里的 Kotlin 代码通过 **JNI** 协议找到 `.so` 里的原生函数并安全传递数据。

</details>

**3. 为什么 `Service` 里直接做同步文件读写一样会触发 ANR？现代 Android 开发中什么场景该用前台 `Service`，什么场景该用 `WorkManager`？**

<details>
<summary>展开参考思路</summary>

- 四大组件默认全部回调在主线程（`ActivityThread` 的 `Looper`），`Service` 并没有自带后台线程；在 `onStartCommand` 里同步阻塞一样会堵死主线程，超过 20 秒即触发系统 ANR。
- **前台服务（Foreground Service）**：适合用户明确感知、需要立即且持续运行的任务（如音乐播放、实时导航、录屏），必须挂常驻通知栏并声明前台服务类型。
- **`WorkManager`**：适合可延迟、跨重启必须保证最终完成的后台任务（如离线日志上报、定时数据同步），由系统结合电量与网络条件统一调度。

</details>

**4. 既然主线程 `MessageQueue` 存在同步屏障（`SyncBarrier`）可以让 VSync 绘制消息插队优先执行，为什么主线程上一段 80ms 的 JSON 解析依然会导致明显掉帧？**

<details>
<summary>展开参考思路</summary>

- 同步屏障只作用于**队列中尚未开始执行的普通同步消息**（遇到屏障时先跳过它们，优先取异步渲染消息）。
- 但主线程只有一条执行流，`Looper` 正在同步执行那段 80ms 的 JSON 解析时，根本还没回到 `MessageQueue.next()` 去取下一条消息，同步屏障无法抢占打断正在运行的函数。
- 结果 VSync 回调被迫干等 80ms 才被取出，期间连续错失 4–5 个 16.6ms 渲染窗口，用户直接感知严重掉帧。

</details>

---

### 下一步衔接阅读

- 语言与并发底座：[00-2 Kotlin 语言体系与协程并发模型](00-2-kotlin-language-and-coroutines.md)
- 六大高阶工程专题：[01 实时网络](01-realtime-network-and-ws.md) → [02 并发与进程重建](02-concurrency-lifecycle-and-process-death.md) → [03 渲染与混合栈](03-rendering-lists-and-compose-interop.md) → [04 图片与短视频](04-media-images-and-short-video.md) → [05 持久化与一致性](05-storage-migration-and-consistency.md) → [06 稳定性、R8 与 JNI](06-stability-build-r8-and-jni.md)

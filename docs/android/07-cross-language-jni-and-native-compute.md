# 07｜跨语言 JNI 与端侧高性能计算权衡

在 Android 原生客户端的架构评审里，围绕 C/C++ 与 JNI 经常同时存在两种极端认知：一种把 Native 当成“万能加速按钮”，只要出现计算耗时就提议用 C++ 重写；另一种则对 NDK 生态心存畏惧，把跨语言边界当成绝对禁区。事实上，现代 ART 虚拟机凭借 Profile 驱动的 AOT 与 JIT 编译，对常规 Kotlin 数值循环的优化已经极其激进——引入 JNI 从来不是免费的算力午餐，而是一次必须在**CPU 缓存与算力收益、跨界内存搬运、多 ABI `.so` 不可裁剪包体，以及 `SIGSEGV` 稳定性运维账**之间反复权衡的系统级决策。

本文不再复述工具链常识，直接沿着纯 Android 原生运行机制切入跨语言架构权衡。全局核心矛盾在于：**端侧高频密集算力（或复用底层 C/C++/Rust 核心资产）的诉求，与跨语言数据搬运、R8 无法裁剪 `.so` 的包体膨胀以及 Native 不可捕获崩溃之间的冲突**。评估任何 Native 下沉方案时，必须同时锁定四个定量观测维度：

1. **四段拆分后的端到端真实耗时**（含数据打包、跨界传递、纯计算与解包，且区分冷态与 ART 热态）；
2. **数值精度一致率**（纯 Kotlin 与 C++ 对同批输入逐点比对，防止累加误差引起渲染漂移）；
3. **实际下发的 ABI 包体增量**（区分通用 APK 多 ABI 叠加与 AAB 按需分发）；
4. **Native 崩溃还原完备度**（`Build ID` 对齐的符号库归档与 `ndk-stack` 实测还原率）。

![Android 原生 ART 与 Native C++ 计算架构及隐性成本全景](assets/07-overview-native-jni-architecture.svg)

---

## 1. Android 原生视角：ART 运行时与 C/C++ 的真实差距在哪？

要判断一段逻辑到底值不值得下沉到 C/C++，不能靠“C++ 比虚拟机快”的模糊直觉，而必须先看清现代 ART 与 C/C++ 在 CPU、内存布局与编译器层面各自站在什么位置。

### 1.1 从 CPU、缓存与运行时看 ART Kotlin vs Native C++

早期的 Dalvik 虚拟机主要依赖解释执行，数值循环极慢，因此“性能热点必须下沉 C++”成了老一代 Android 开发的铁律。但在 Android 7.0 演进到 **「解释 + JIT + Profile 驱动 AOT」** 的现代 ART 后，高频热路径方法已经被 `dex2oat` 或运行期 JIT 编译为本地 ARM64 机器码，纯 Kotlin 原始数组循环的吞吐量早已今非昔比。

真正让 C/C++ 在特定场景下依然能拉开数量级差距的，是四个底层硬机理：

1. **内存布局紧凑带来的 CPU L1/L2 Cache 局部性**：ARM CPU 从主存读一次数据需要上百个时钟周期，而命中 L1 缓存只需几个周期。C/C++ 结构体与连续原生数组直接贴着物理连续地址排布，没有任何对象头（Object Header）和指针间接寻址，CPU 硬件预取器可以全速流水线吞吐；
2. **彻底脱离托管堆与 GC 干扰**：大块计算缓冲区放在 Native 堆上，不会抬高 ART 堆水位，也不会触发年轻代 GC 抢占线程时间；
3. **Clang `-O3` 自动向量化与 ARM NEON SIMD**：现代 NDK 搭载的 Clang 编译器能够针对 ARM64 架构自动生成 **NEON SIMD** 指令（单条指令同时对 4 个 32 位 `float` 并行做乘加运算），也可以手写 Intrinsics 压榨极致算力，这是受限于安全边界检查与托管语意的 ART 字节码编译器难以企及的；
4. **直接驱动成熟 Native 库与系统底层能力**：音视频编解码（FFmpeg）、图像像素滤波（libyuv/OpenCV）、游戏物理/图形内核（OpenGL/Vulkan）与金融加密库本身就是 C/C++/Rust 写成，跨界调用是接入这些成熟资产的唯一通道。

### 1.2 数据布局先决战：AoS vs SoA（为什么很多人还没跨 JNI 就输了）

在真实 Android 客户端里，90% 的“Kotlin 计算慢”其实根本不是语言本身的问题，而是**数据布局（Data Layout）**踩了坑。

业务层与 UI 状态流天然习惯使用面向对象集合——例如 `List<Candle>`，学术上称为 **AoS（Array of Structures，结构体数组）**。在 JVM/ART 堆上，`List<Candle>` 实际上是一串引用指针，每个 `Candle` 对象分散在堆的不同角落且各自带有一圈对象头开销。CPU 遍历计算收盘价均线时，每次取值都要顺着指针跳一次内存地址，造成大量 **CPU Cache Miss**；如果途中还伴随着可空装箱（`Float?` / `List<Float>`），GC 压力立刻成倍放大。

与之相对的是面向数值计算与硬件预取的 **SoA（Structure of Arrays，数组结构体）**：把同字段打平为各自连续的原始数组（`highs: FloatArray`、`lows: FloatArray`、`closes: FloatArray`、`volumes: LongArray`）。

这个区分直接导出一条极具价值的架构推论：**很多时候，只要把纯 Kotlin 实现从 AoS 对象列表重构成 SoA 原始数组，跑在 `Dispatchers.Default` 上就能获得数倍提速，根本不需要引入 JNI；而如果你坚持在业务层维持 AoS，哪怕下面接了最快的 C++ 算子，每次调用前也必须先在 Kotlin 侧分配临时原始数组把 `List<Candle>` 一条条拆包拷贝进 SoA、算完再重新装回对象——这笔数据重排与内存分配的成本，在常规规模下往往比 C++ 省下来的计算时间还要大。**

---

## 2. 穿过 JNI 边界到底发生了什么？运行时机制与四种内存通道

理解了算力差异的根源后，接下来必须把目光聚焦到跨界那一刻：**Kotlin 调用一句 `external fun` 进入 `.so`，ART 虚拟机和操作系统究竟付出了什么代价？数据又有哪几条路径可以越过托管堆与 Native 内存之间的高墙？**

### 2.1 一次 `external fun` 调用的底层真实开销

当 ART 上的 Kotlin 代码执行到 `external fun` 时，线程并不会像调用普通 Kotlin 函数那样直接 `BL` 指令跳过去，而是必须完成一次严格的运行时状态切换：

1. **线程状态切换与 GC 安全点（Safepoint）协调**：正在执行字节码的线程处于托管运行态（`kRunnable`），此时 ART 随时可能挂起它进行垃圾回收移动对象；进入 Native 函数前，ART 必须先把线程切换为原生态（`kNative`），登记 JNI 局部引用帧，并与 GC 安全点对齐，确保即便后续 C++ 跑很久也不会卡住整个进程的其他线程做 GC；
2. **栈帧桥接与 `JNIEnv*` 间接寻址**：JVM 栈切换到 Native C 调用栈，压入当前线程独有的 `JNIEnv*` 指针与参数（如果忘记静态/动态注册好或传入对象，还会增加查找或封送成本）；
3. **彻底丧失跨界优化机会**：对于纯 Kotlin 函数，ART 编译器可以把短方法直接**内联（Inlining）**进循环体、消除多余的数组越界检查甚至做栈上标量替换；但 **`external fun` 对 ART 是一道彻底的黑盒墙**，编译器既无法内联它，也不敢假设传入数组在里面没被修改。

这就是一条纯原生工程铁律的底层根源：**单次跨过 JNI 边界的固定开销并不高，但如果把跨界放在循环里高频往返（例如每渲染一根 K 线或每处理一个音频样本就调一次 JNI），累计的线程状态切换与无法内联的损失，会让它比纯 Kotlin 循环慢得多。**

### 2.2 四种跨界内存传递通道的深度对比与选型

基本类型（`Int`、`Long`、`Double`）可直接通过寄存器按值传递，几乎零成本。真正决定性能和安全上限的，是**大块数组或二进制缓冲区**怎样跨越 ART 堆与 C++ 指针之间的鸿沟。JNI 规范提供了四条截然不同的通道：

| 传递通道 | 底层内存行为与拷贝代价 | 对 ART GC 的影响 | 典型适用场景 | 必须守住的红线 |
| --- | --- | --- | --- | --- |
| **`GetPrimitiveArrayElements` / `Release`** | 由 ART 决定：**锁定内存不移动（Pinning）**，或者在堆上直接分配临时副本整块拷贝给 C++ | 仅针对该数组或拷贝期间短暂协调，安全度高 | **常规批处理算子**（数千至数万条数组，一次跨界进出） | 必须成对释放！只读输入释放模式必传 `JNI_ABORT` 省掉无意义回拷，输出数组传 `0` 写回 |
| **`Get/SetPrimitiveArrayRegion`** | **显式拷贝**：把数组指定切片拷进 C++ 栈或预先准备的缓冲区 | **零 GC 锁定**，ART 可自由移动托管数组 | 固定长度小切片、或只需读取大数组中局部窗口数据 | 若整块数组极大（数 MB），显式二次拷贝内存带宽浪费明显 |
| **`GetPrimitiveArrayCritical` / `ReleaseCritical`** | 试图直接暴露托管堆原始指针，极大概率零拷贝 | **高危：可能暂停或阻塞全进程 GC 线程** | 极短耗时、对毫秒级延迟极敏感的局部数组原地读写 | **绝对禁区**：临界区内严禁调用其他 JNI 函数、严禁分配 Java 对象、严禁做任何阻塞或系统锁等待，否则瞬间拖死全 App 触发 ANR |
| **`ByteBuffer.allocateDirect` + `GetDirectBufferAddress`** | **真正零拷贝共享内存**：缓冲区直接分配在 Native 堆外，Kotlin 与 C++ 拿同一物理起始地址直接读写 | **完全不受 ART 堆搬移影响** | **高频大吞吐持续管线**（音频 PCM、相机 YUV 帧、实时行情环形缓冲、顶点流） | 分配与回收较重、不受 JVM 堆上限监管易触发原生 OOM，必须池化复用并严控总量 |

看懂这张表，架构选择就一目了然：**一次性批量计算优先用原始数组 + `GetPrimitiveArrayElements`（配合 RAII 与 `JNI_ABORT`）；而需要每秒几十次反复灌入/读出大块二进制流的持续管道，应当在初始化阶段分配并复用 `DirectByteBuffer`，从根源上消灭每次跨越边界的拷贝。**

---

## 3. 架构选型矩阵、包体盲区与端到端基准评估

### 3.1 四类常见诉求的架构选型矩阵

| 架构方案 | 适用前提 | 核心收益 | 隐性代价与风险 | 失效边界 |
| --- | --- | --- | --- | --- |
| **方案 A：纯 Kotlin SoA 原始数组（`Dispatchers.Default`）** | 常规业务数值计算、几千点以内金融指标、高频单点增量更新 | 零包体增量、零跨界拷贝、享 ART 内联优化、异常可捕获、极易 JVM 单测 | 缺乏显式 SIMD 向量化控制；超大规模复杂计算吞吐不如 `-O3` C++ | 需要跨端复用既有 C++/Rust 算法库，或遇到单次万级以上高密度数学/DSP 计算 |
| **方案 B：JNI 原始数组一次性批处理** | 周期性/切换周期时的万级数据全量计算（如切换日 K/周 K 重算全套 13 条指标） | 一次性摊薄跨界开销，利用 `-O3`/NEON 加速且不占 ART 长期内存 | 存在 AoS→SoA 打平与 `GetArrayElements` 拷贝账；带来 `.so` 体积与 `SIGSEGV` 运维账 | 每秒 20 次仅更新最新 1 条增量——跨界搬运成本远大于计算本身 |
| **方案 C：JNI `DirectByteBuffer` 零拷贝持续管线** | 音视频帧处理、实时音频流、高频大块图形顶点/纹理传输 | 双方共享堆外同一块物理内存，彻底消除反复跨界拷贝与 GC 抖动 | 需手动管理堆外缓冲区生命周期与字节序对齐，超限易诱发进程 Native OOM | 临时小规模业务查询（分配 `DirectByteBuffer` 的开销比算一次还大） |
| **方案 D：复用跨端 C++ / Rust 核心内核** | Android/iOS/桌面端共用同一量化定价、风控加密或自研图形引擎 | 彻底消灭多端各自翻译导致的算法精度漂移与双倍维护人力 | 需搭建跨平台 CMake/Cargo 构建链与桥接层 | 仅单端存在的简单逻辑（为了“跨端洁癖”把简单逻辑包进 C++ 纯属负优化） |

### 3.2 算清两笔最容易被忽略的工程硬账

1. **包体架构盲区：R8 只裁剪 DEX，完全不会裁剪 `.so`**：这是工程落地中极隐蔽的体积陷阱。以本仓库 11 模块工程在同一源码基线下的 Release 实测拆包数据为例：开启 R8 全模式裁剪与资源瘦身后，纯 Kotlin 基线的 Release APK 从 `12.02 MB` 锐减至 `2.82 MB`（`-76.5%`）；随后引入仅包含单个指标算子的 C++ JNI 模块（配置 `arm64-v8a` + `armeabi-v7a` 双 ABI），即便 Release 默认开关走纯 Kotlin 路径、**R8 也已经通过可达性分析把未被引用的 Kotlin 桥接类从 DEX 里彻底删除**，`mergeReleaseNativeLibs` 任务依然会把两份 `.so` 共 **`535.5 KB`** 原封不动打进最终 APK，使包体回涨至 `3.35 MB`。
   - **交付治理结论**：引入 Native 代码后，正式发布应首选 **AAB（Android App Bundle）**，由应用商店按用户设备真实芯片架构下发单一 ABI；若因国内分发渠道必须提供通用 APK，须审慎评估 `abiFilters`（现代设备主力聚焦 `arm64-v8a`，是否保留老旧 32 位 `armeabi-v7a` 须对照活跃机型分布数据决定）。
2. **稳定性与构建运维账**：一旦跨入 Native，空指针、数组越界、释放后使用（UAF）引发的是系统级信号 `SIGSEGV` / `SIGABRT`，进程当场闪退且 Kotlin `try/catch` 无能为力；同时团队 CI 必须长期维护 NDK 版本锁定、多 ABI 编译耗时以及每轮发版的 `native-debug-symbols` 符号归档。

### 3.3 如何拆解四段耗时找准真实拐点（不作弊的基准测试）

决定是否让 JNI 替代 Kotlin 之前，必须把一次调用的端到端真实耗时拆成四段独立统计：

$$T_{\text{total}} = T_{\text{pack (AoS}\to\text{SoA)}} + T_{\text{jni\_bridge}} + T_{\text{compute}} + T_{\text{unpack}}$$

实践中绝不能只在 C++ 函数内部插 `std::chrono::steady_clock` 测 $T_{\text{compute}}$ 就宣称“提速 10 倍”——这种测法故意隐藏了 Kotlin 侧拆包对象、JNI 锁页/拷贝以及结果数组切片的开销。严谨的拐点验证必须满足四条口径：
1. **梯度样本测试**：在目标**中低端真机**（而非旗舰机或 Mac JVM）上按梯度数据规模（如 `200` / `2,000` / `10,000` / `50,000` 条）跑同一组指标，观察 $T_{\text{total}}$ 在哪个规模下出现 JNI 反超 Kotlin 的交叉拐点；
2. **区分冷热态**：ART JIT 需要热身；必须把前几次未触发 JIT 编译的冷态样本与预热后的稳态样本分开记录 P50 与 P95；
3. **验证常规负载区间**：如果业务 95% 的真实请求只有 300 根 K 线，而拐点直到 5,000 根才出现，架构师就应该果断否决 JNI 上线；
4. **数值等价断言**：拿同一组极端输入（含 0 成交量、NaN 起点、长序列）比对纯 Kotlin 与 C++ 输出，确保误差在容许阈值内。

### 3.4 视角校准：跨端（Flutter / Dart）高频计算思路与 Android 原生的差异

对于具备 Flutter / Dart 背景的工程师，最容易在这里把两条不同平台的逻辑线混在一起：
- 在 **Dart / Flutter** 里，UI 运行在单线程 Isolate 中；遇到高频 K 线计算或期权定价，走 Platform Channel 会撞上昂贵的消息编解码序列化和跨线程调度开销，另开后台 Isolate 同样面临跨 Isolate 内存拷贝成本——因此跨端高阶场景往往倾向用 **Dart FFI** 直接零序列化调用 C 动态库函数。
- 而在 **Android 原生**里，并不存在 Dart 与原生引擎之间那道“跨引擎序列化高墙”：Kotlin 跑在多线程共享内存的 ART 上，后台线程 `Dispatchers.Default` 配合 SoA 原始数组本身就是原生机器码级别的直算。因此 Android 原生决定是否引入 JNI，**不是为了逃离跨引擎通信开销，而是纯粹核算上述「SoA/NEON 算力净收益 vs JNI 搬运成本 + `.so` 包体膨胀 + `SIGSEGV` 稳定性代价」这笔账。**

---

## 4. 口述可闭环的五条 JNI 工程防线

一旦经过上述评估确认值得引入 JNI，决定线上质量与可维护性的关键就在以下五条边界防线。

![批量穿越 JNI 边界、RAII 释放守卫与引用/线程寿命工程闭环](assets/07-jni-boundary-lifecycle.svg)

### 防线 1｜批量连续跨界（SoA / `DirectByteBuffer`），严禁循环内往返

业务端把模型打包为列式原始数组，输出也预先分配一块扁平一维缓冲区，**一次调用完成整组指标计算**，绝不在循环里跨 JNI 取单个字段或逐点回写：

```kotlin
// 一次跨界批量计算 13 条指标；若需支持 32 位设备，入参前须校验 size * 13 * 4 不超过 Int.MAX_VALUE
private external fun computeNative(
    highs: FloatArray,
    lows: FloatArray,
    closes: FloatArray,
    volumes: LongArray,
    output: FloatArray,
): Long
```

### 防线 2｜C++ RAII 守住零泄漏红线

通过 `Get*ArrayElements` 拿到的指针必须用 C++ RAII 守卫对象托管生命周期。这样无论是正常算完返回，还是中途校验长度异常提前 `return`，析构函数都会保证严格成对释放；且只读输入数组传入 `JNI_ABORT` 避免无意义的回拷，只有输出数组传 `0` 写回托管层：

```cpp
struct FloatArrayGuard {
    JNIEnv* env; jfloatArray arr; jint mode; jfloat* ptr;
    FloatArrayGuard(JNIEnv* e, jfloatArray a, jint m)
        : env(e), arr(a), mode(m), ptr(e->GetFloatArrayElements(a, nullptr)) {}
    ~FloatArrayGuard() { if (ptr) env->ReleaseFloatArrayElements(arr, ptr, mode); }
};
```

### 防线 3｜三类 JNI 引用寿命与多线程 `JavaVM` 附着规则

在 C++ 里操作 JVM 对象时，如果管不住引用表与线程归属，极易引发隐蔽内存泄漏或直接 Crash：

1. **`LocalRef`（局部引用）**：每次调用 `FindClass`、`NewStringUTF` 等生成的引用默认绑定本次 native 调用栈帧，返回后才统一释放。如果在 C++ 长循环里批量创建几千个临时对象，必须每轮调 `DeleteLocalRef`，或者用成对的 `PushLocalFrame` / `PopLocalFrame` 批量回收，防止撑爆旧版 Android 中常见上限为 **512** 槽位的局部引用表（且成批创建前可用 `EnsureLocalCapacity` 预检）。
2. **`GlobalRef`（全局引用）与 `WeakGlobalRef`**：若 C++ 需要跨多次调用或跨线程长期持有某个 Kotlin 回调实例，必须显式升级为 `NewGlobalRef`（它相当于永久 GC Root，不用时必须成对 `DeleteGlobalRef` 否则整条对象链永久泄漏）；若只需观察不阻碍 GC，则用 `NewWeakGlobalRef` 并在使用前升级判空。
3. **跨线程唯一铁律：`JNIEnv*` 绝不能跨线程缓存**：`JNIEnv*` 是线程局部指针，全进程真正共享且长期有效的是 **`JavaVM*`**（通常在 `JNI_OnLoad` 中缓存）。如果 C++ 自己起了后台计算线程需要反向回调 Kotlin 方法，必须先通过 `vm->AttachCurrentThread(&env, nullptr)` 为该线程挂载临时的 `JNIEnv`，并在线程退出前严格调用 **`DetachCurrentThread()`**——漏调会导致线程泄漏并阻塞虚拟机退出。

### 防线 4｜未决异常边界与桥接契约防混淆

- **未决异常立即收口**：C++ 调用任何可能抛出 Java 异常的 JNI 方法后，第一件事是用 `env->ExceptionCheck()` 检测是否挂起了异常。一旦发现未决异常，**只能做释放指针/删除引用的纯清理工作并立即沿调用链返回**，由上层 JVM 接管抛出；如果带着未决异常继续调用其他 JNI 函数（例如再调一次回调日志或查找类），ART 会直接触发 `Abort` 杀掉进程！同样，C++ 内部异常也绝不允许跨越 `extern "C"` 边界抛出，必须在边界内 `catch` 并转换为错误码或 Java 异常。
- **静态导出 vs 动态注册与混淆保护**：静态导出按 `Java_包名_类名_方法名` 符号绑定，编写简单但改名错误延迟到运行期首次调用才暴露；动态注册只导出 `JNI_OnLoad`，内部通过 `RegisterNatives` 显式映射方法名、签名描述符与函数指针，能在加载阶段立刻检验签名并隐藏内部 C++ 符号，代价是注册表随签名同步维护。无论哪种方式，**Native 模块都必须自带 `consumer-rules.pro`** 锁死桥接类及反向被 C++ 回调的 Kotlin 方法：

```proguard
-keepnames class dev.nativeclients.harbor.core.chartnative.NativeChartBridge
-keepclassmembers class dev.nativeclients.harbor.core.chartnative.NativeChartBridge {
    native <methods>;
}
```

### 防线 5｜面向接口的纯 Kotlin 对照与降级开关

永远将 Native 引擎藏在统一接口之下，并在 `System.loadLibrary` 捕获 `UnsatisfiedLinkError` 或命中远端降级开关时无缝切换回纯 Kotlin 原始数组实现：

```kotlin
override fun compute(candles: List<Candle>): ChartIndicatorData =
    if (candles.isEmpty() || candles.size > MAX_NATIVE_CANDLES || !NativeChartBridge.isLoaded) {
        ChartIndicators.compute(candles) // 极端设备兜底 + JVM 单测与数值精度黄金基准
    } else {
        computeNativeBatch(candles)
    }
```

这个设计不仅让 JVM 单元测试无需任何 `.so` 即可跑通完整校验与精度对账，更在生产环境遇到冷门机型兼容异常时，提供了**下次启动一键绕过 Native 止损**的确定性出口。

---

## 5. 排障思维与关键证据链

### 5.1 `UnsatisfiedLinkError` 四因分层定位

线上或 Release 包抛出 `UnsatisfiedLinkError` 时，忌凭猜测乱改 ProGuard，先读完整异常描述与拆包产物对号归因：

| 报错特征 | 真实根因 | 首查证据与精准修法 |
| --- | --- | --- |
| `dlopen failed: library "libxxx.so" not found` | 设备当前 ABI 对应的 `.so` 未打包，或 AAB split 下发缺失 | 用 APK Analyzer 核对 `lib/<abi>/`；排查 `abiFilters` 与分包配置 |
| `dlopen failed: cannot locate symbol / needed library ...` | 依赖的 `libc++_shared.so` 未随包打出，或 NDK 平台版本高于设备 `minSdk` | 核对 `CMakeLists.txt` 链接策略（如静态 `c++_static` vs 打包 `c++_shared`）及 `minSdk` |
| `dlopen failed: "..." is 32-bit instead of 64-bit` | 进程以 64 位启动却试图加载残缺的 32 位库（混用老旧三方 SDK 高发） | 补齐所有依赖库的 `arm64-v8a` 版本，禁止只配单边 32 位架构 |
| `.so` 加载成功，调用方法时报 `No implementation found` | 桥接类/方法被 R8 改名裁剪，或 `RegisterNatives` 签名描述符写错 | 核查模块 `consumer-rules.pro` 是否随 AAR 合并，对照 `mapping.txt` 与最终 DEX 签名 |

### 5.2 `SIGSEGV` 线上崩溃还原闭环

当 Native 层崩出一段只带十六进制偏移的堆栈时，必须把 **tombstone 日志（含 `ABI`、相对 `PC` 与 `Build ID`）** 和 **同次发版归档的 `FULL` 级 `native-debug-symbols`** 对齐，通过 NDK 工具还原出确切文件名与源码行号：

```sh
"$ANDROID_NDK_HOME/ndk-stack" -sym "$UNSTRIPPED_ABI_DIR" -dump tombstone.txt
```

排障时记住三条铁律：(1) `SYMBOL_TABLE` 级符号只出函数名不出源码行号，生产构建务必归档 `FULL` 调试信息；(2) 若还原出的顶帧落在系统库 `memcpy` 或 `libc.so`，不要误以为系统出错，而应顺栈向下追调用它的业务 C++ 函数，重点查**传入缓冲区长度越界、RAII 生命周期提前结束或跨线程悬空指针**；(3) `SIGSEGV` 发生时进程已由内核直接终止，**绝对无法在当次运行里用 Kotlin `try/catch` 接住降级**——降级开关只负责让问题设备在下次冷启动时绕过 Native 路径止血。

---

## 6. 架构师压力复盘卡

**1. 业务团队提议“把所有图表技术指标和实时估值计算全用 C++ JNI 重写来提速”，你在架构评审上会如何拆解分析，并定出怎样的量化准入门槛？**

<details>
<summary>展开口述要点</summary>

- **先破除两条误区**：第一，Android ART 已有共享内存多线程与 AOT/JIT，许多计算慢的根因是 `List<Model>`（AoS）缓存不友好与装箱，先把纯 Kotlin 重构为 SoA 原始数组往往就能提速数倍；第二，不要把跨端框架（如 Dart Channel/Isolate）的通信痛点错套到原生上。
- **拆四段端到端口径找拐点**：要求在目标中低端真机上按梯度样本量（`200 / 2,000 / 10,000`）测量 $T_{\text{pack}} + T_{\text{jni\_bridge}} + T_{\text{compute}} + T_{\text{unpack}}$ 的端到端耗时，区分冷态与 ART JIT 热态；坚决拒绝只测 C++ 内部 `steady_clock` 循环的“伪基准”。
- **核定三项准入门槛**：(1) 常见业务样本量稳稳落在收益拐点右侧，或必须跨端共享复杂数学内核；(2) 算清多 ABI `.so` 不可被 R8 裁剪的包体增量并敲定 AAB/`abiFilters` 方案；(3) 具备纯 Kotlin 精度对账与可回退开关，以及 `FULL` 符号归档还原演练。

</details>

**2. 某版本 Release 构建里明明默认走了纯 Kotlin 路径，且核对 `mapping.txt` 确认 R8 已经把未引用的 JNI 桥接类全部树摇删除了，为什么 APK 依然比上个版本大了 500KB+？该如何治本？**

<details>
<summary>展开口述要点</summary>

- **指出架构盲区**：R8 只对 JVM/ART 字节码与资源引用链做可达性分析，完全看不到 `.so` 动态库与 Kotlin 源码之间的静态依赖。只要 Gradle 模块声明了对 Native 模块的依赖，`mergeReleaseNativeLibs` 就会把配置的所有 ABI `.so` 完整塞进最终包。
- **给出治理组合拳**：发版渠道首选 **AAB** 让商店按设备架构下发单一 ABI；若需分发通用 APK 则用 `abiFilters` 收敛架构集合（如聚焦 `arm64-v8a`）；对于尚未正式启用的实验性 Native 模块，应从 Release 依赖图剥离而不是指望 R8 自动裁剪。

</details>

**3. 在 C++ JNI 线程回调 Kotlin 更新进度时偶发崩溃或卡死，从 `JNIEnv` 线程规则、局部引用寿命与未决异常三条边界看，最常见哪三个致命写法？**

<details>
<summary>展开口述要点</summary>

- **跨线程缓存了 `JNIEnv*`**：`JNIEnv*` 绑定单一线程，全进程共享的是 `JavaVM*`。C++ 自建后台线程必须先 `vm->AttachCurrentThread` 获取当前线程自己的 `JNIEnv`，退出前严格 `DetachCurrentThread`。
- **循环内大量创建对象未清 `LocalRef`**：局部引用要等 native 方法返回才自动释放，长循环里反复创建字符串或回调对象会撑爆部分系统实现的局部引用上限，必须及时 `DeleteLocalRef` 或成块使用 `PushLocalFrame/PopLocalFrame`。
- **带着未决异常继续调 JNI**：调用 Kotlin 回调若已抛出异常，后续不先 `ExceptionCheck()` 直接返回，而是继续执行其他 JNI 函数，会立刻触发 ART `Abort` 闪退；正确做法是检测到异常后只做安全资源释放，立即退出边界把异常交回 JVM。

</details>

---

### 本仓库工程参考锚点

- **Kotlin 桥接、AoS→SoA 打包与纯 Kotlin 自动降级**：[NativeChartIndicators.kt](../../kotlin-app/core/chart-native/src/main/java/dev/nativeclients/harbor/core/chartnative/NativeChartIndicators.kt)
- **C++17 批量指标算子与 `ArrayElements` RAII 守卫**：[chart_indicators.cpp](../../kotlin-app/core/chart-native/src/main/cpp/chart_indicators.cpp) · [CMakeLists.txt](../../kotlin-app/core/chart-native/src/main/cpp/CMakeLists.txt)
- **模块自治的 JNI 防混淆契约**：[consumer-rules.pro](../../kotlin-app/core/chart-native/consumer-rules.pro)
- **纯 Kotlin 对照实现与同口径基准测试**：[ChartIndicators.kt](../../kotlin-app/core/model/src/main/kotlin/dev/nativeclients/harbor/core/model/ChartIndicators.kt) · [ChartIndicatorBenchmarkTest.kt](../../kotlin-app/core/chart-native/src/test/java/dev/nativeclients/harbor/core/chartnative/ChartIndicatorBenchmarkTest.kt)

### 前置与延伸阅读

- 前置基础：[00-1 Android 系统底座、运行机制与构建交付链](00-1-android-fundamentals.md) · [00-2 Kotlin 语言体系、协程并发与响应式 Flow](00-2-kotlin-language-and-coroutines.md)
- 关联专题：[06 稳定性治理与构建 R8 交付闭环](06-stability-and-r8-delivery.md)

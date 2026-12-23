# 开源项目拆解与二开调试手册

本手册规范第二阶段前半程的核心实战方式：**先深入拆解成熟开源项目，并在独立分支中植入调试与量化评测入口（二开），吃透真实引擎与成熟产品的工程细节，再动工建设自研个人多模态知识助手。**

- **主推理引擎（已锁定）**：`ggml-org/llama.cpp`
- **横向参考标杆**：`google-ai-edge/gallery`、`a-ghorbani/pocketpal-ai`、`k2-fsa/sherpa-onnx`
- **工程落地目录**：[edge-ai/](../../../edge-ai/README.md)

---

## 一、引擎、Demo 与成品 App 的三层区别及研究矩阵

在克隆任何仓库前，先彻底分清三类容易混淆的角色：

| 层次 | 本仓库对象 | 它是什么 / 怎么跑？ | 什么时候用？ |
| :--- | :--- | :--- | :--- |
| **底层推理引擎（C++ 源码，无 UI）** | **`llama.cpp`**（读 `.gguf`）<br>**`LiteRT-LM`**（读 `.litertlm`）<br>**`sherpa-onnx`**（读 `.onnx`） | 一堆 C++ 源码，**本身不是 App**；需在电脑用 `cmake` / NDK 编译出命令行工具（`llama-cli`/`llama-bench`）或 `.so` 动态库 | **`00-7` 起**克隆 `llama.cpp` 编桌面/真机命令行并精读源码；`04` 起引入 `sherpa-onnx` |
| **引擎自带极简 Demo** | **`llama.cpp/examples/llama.android`** | 引擎仓库自带的最小 Android 工程，需在电脑用 Android Studio / NDK 编译装机；代码极干净，最适合做可撤销二开 | **`03` 起**跑通原版后切 `exp/android-lab` 植入探针并导出 `.patch` |
| **成熟应用层成品 App（直接装手机）** | **`PocketPal AI`**（内核 = `llama.cpp`）<br>**`Google AI Edge Gallery`**（内核 = `LiteRT-LM`） | 现成安装包，**无需电脑编译**即可直接在手机体验：`PocketPal AI` 把 `llama.cpp` 的 `Context Size`/`mmap`/温度/线程数与 TTFT、tok/s 全暴露在界面上；`Gallery` 主打体验端侧多模态产品形态 | **`00-1` 起随时可用**（重点配合 `00-4/5/6/7/8` 做真机 3 分钟验真）；**`02`** 再克隆两家源码只读精读 |

为什么选择“**一家主深读二开 + 三家横向对照**”？深读一家能让断点、输入、补丁和性能基线一路贯通到自研助手，横向对照能防止把 `llama.cpp` 一家的实现习惯误当成行业唯一规律。每篇拆解导读都必须明确区分：**模型算法决定了什么、当前引擎版本怎样实现、其他引擎或后端有哪些替代路径**。

| 仓库 | 定位与优先级 | 核心拆解模块 | 二开调试 / 评测目标 | 对应专题 |
| --- | --- | --- | --- | --- |
| **`ggml-org/llama.cpp`** | **主站（必深读 + 重点二开）** | `gguf` 加载、`llama_model` / `llama_context` / `llama_batch`、`llama_decode`、KV-Cache 槽位与 **KV 量化 / Flash Attention / `llama_state_seq_save_file` 前缀持久化**、GBNF 语法约束；`examples/llama.android/`（`CMakeLists.txt`、`ai_chat.cpp`、Kotlin 封装） | 按 `03 → 07 → 10` 三次增量二开 `llama.android`：依次植入时钟/取消探针、GBNF 多工具开关、**CPU vs GPU（Vulkan/OpenCL）与 KV 量化/Prefix 持久化开关**及五维观测面板，并配合 `Perfetto`/`Simpleperf` 剖析 | `00-7` `01` `03` `07` `10` |
| **`google-ai-edge/gallery`** | **官方标杆 App（重点拆解架构，按需二开）** | `runtime/`（LiteRT-LM + AICore 双运行时）、`agent/`、`tools/`（Intent / Skill / MCP / **`SensitiveDataGuard` PII 脱敏守卫**）、`worker/`（`WorkManager` 弱网断点下载）、`model_allowlist.json` 与 `BenchmarkResultsSerializer.kt` | 对标桌面端本地 Agent 架构，提炼手机端极简多步状态机、工具动作桥、**端侧脱敏守卫**、热分发、设备白名单与压测序列化设计 | `02` `07` `09` `10` `12` |
| **`a-ghorbani/pocketpal-ai`** | **C 端碎片化实战标杆（精读规则层）** | `src/services/deviceRules/`、`src/store/generationLease.ts`、`src/store/RouterStore.ts`、`src/services/asr/`、`src/services/agent/AgentRunner.ts` | 提炼真实安卓碎片化机型的防 OOM 规则、生成互斥租约与路由判定逻辑，用于反哺自研助手架构 | `02` `08` `09` |
| **`k2-fsa/sherpa-onnx`** | **端侧离线语音标杆（能力对比实验）** | Android AAR 集成、Silero VAD、流式/非流式 SenseVoice 与 Zipformer ASR、说话人分离与时间戳输出 | 与 `whisper.cpp` 在同一段含改口的合成录音上对比中文准确率、流式实时率（RTF）与峰值内存 | `04` `08` |

---

<a id="schedule"></a>

## 二、三道实操台阶与推进总节奏（装成品 App / 克隆引擎 / 动手二开）

不要把“在手机上跑模型建体感”与“克隆源码、动手二开”混为一谈。整个过程分成**三道独立台阶**，严格跟着教材进度**按需克隆、按篇增量叠 Debug**：
1. **台阶 A｜成品 App 真机黑盒观察（零编译，从 `00-1` 起随时可用）**：手机直接装现成 `PocketPal AI`（+ 可选 `Gallery`），配合 `00-1` / `00-4` / `00-5` / `00-6` / `00-7` / `00-8` 做 3 分钟验真与 `adb dumpsys meminfo` 对账。
2. **台阶 B｜引擎源码隔离克隆与命令行/只读观测（从 `00-7` 起）**：首次只克隆 `llama.cpp` 锁定固定 Commit，先在桌面（及 `00-8` 可选 NDK 命令行推真机）验 `.gguf`、`mmap`、线程拐点，再在 `01` 只读追通纯 C++ 主调用链。
3. **台阶 C｜Android 源码二开与补丁沉淀（从 `03` 起）**：在同一个 `llama.cpp` 仓切独立分支 `exp/android-lab` 增量二开 `examples/llama.android`，并把最小 `.patch` 入 `edge-ai/labs/`。

| 学习进度 | 真机成品 App 观察（台阶 A） | 开源仓库克隆动作（台阶 B） | 二开与 Debug / 工程产出（台阶 C） |
| --- | --- | --- | --- |
| **`00-1` → `00-6`** | **从 `00-1` 装好 `PocketPal AI`（+ 可选 `Gallery`）**：`00-1/4/5/6` 各做 3 分钟真机验真（`00-2/3` 以交互动画为主） | **零 Clone** | **零编译、零二开**，动画建心智 + 成品 App 亲眼验证 TTFT、tok/s、KV 预留与量化断崖 |
| **`00-7` → `00-8` / `01`** | `00-7` 用 `PocketPal` + `adb dumpsys meminfo` 核对 `mmap`/PSS；`00-8` 测真机线程拐点与 `Perfetto` | **第 1 次 Clone：只拉 `llama.cpp`**（锁定 `3ea58b1`，加 1 个小 `.gguf` 到 `edge-ai/models/`） | **先不做 Android 二开**；通过 `./edge-ai/sync.sh` 构建桌面 `llama-cli` / `llama-bench`（`00-8` 可选 NDK 命令行推真机），看真实 `.gguf`、追通纯 C++ 主调用链 |
| **`02`** | 对照已装好的 `Gallery` / `PocketPal` 产品体验 | **第 2 次 Clone：`gallery` + `pocketpal-ai`**（仅只读对照） | **只读精读不二开**，提炼设备白名单、防 OOM 规则、互斥租约与 `WorkManager` 下载设计 |
| **`03`（首次二开）** | 转向自己编译的 `llama.android` 真机 APK | 复用 `llama.cpp`，进入 `examples/llama.android` 切分支 `exp/android-lab` | **Debug 探针 v1**：跑通原版 APK 后，植入 `requestId`、6 个阶段单调时钟埋点与取消排空验证，导出首个 `.patch` 到 `edge-ai/labs/llama-android-lab/` |
| **`04` → `06`** | 复用真机与合成样本验证 | **`04` 做第 3 次 Clone：`sherpa-onnx`**（或引 Android AAR） | 在 `edge-ai/labs/` 补轻量对照实验（语音改口对照、OCR vs VLM、SQLite FTS5 vs 向量拐点），不动主引擎 |
| **`07`** | 真机验证受控工具调用与取消 | 复用 `llama.cpp` 实验分支 | **Debug 探针 v2**：叠加 GBNF 约束解码开关与 10+ 工具全量注入 vs 动态召回对照 |
| **`08` → `10`** | 真机五维压测与 `Perfetto` 剖析 | 复用 `llama.cpp` 实验分支 | **Debug 探针 v3（完整五维面板 + `Perfetto`）**：补齐 PSS 内存、5 分钟热曲线、CPU vs GPU（Vulkan/OpenCL）开关、KV 量化与 Prefix 持久化开关，产出真机报告进 `edge-ai/benchmarks/` |
| **`10` 收尾 → `11` 前** | 评审交互原型 | 不再新拉上游 | **正式启动自研 App 前置门禁**：拿 `01–10` 实测约束联合评审产品/交互/架构，复核轻录 SnapNote 现有原型 [prototype/edge-ai/](../../../prototype/edge-ai/README.md) 并过 6 道门禁 |
| **`11`** | 真机飞行模式全链路验收 | 复用前面沉淀的补丁与验证结论 | **落地自研 App 离线版**：在 `edge-ai/assistant-app/` 从零建 Kotlin + Compose 助手（纯文本 → 录音转写 → 拍图 OCR/VLM → 混合检索有据问答 → 1–2 个 HITL 受控动作 + 隔离 Debug 面板） |
| **`12`** | 真机纯端/纯云/混合对照验收 | 不再新拉上游 | **独立端云实验**：以轻录 V1 为纯端基线，在实验环境验证端侧 PII 脱敏拦截（`SensitiveDataGuard`）、Hybrid Router 路由与断网降级，完成 **纯端 / 纯云 / 端云混合** 三方量化评测，并预留桌面 Agent 标准导出契约 |

---

## 三、源码隔离与二开补丁纪律（核心红线）

在 `native-clients` 仓库内做开源二开，严格遵守**“上游源码本机隔离、二开改动补丁入库、权重绝不提交”**：

1. **隔离克隆（受 `.gitignore` 保护）**：所有开源仓库一律克隆在 `edge-ai/upstream/<repo>/`，各自保留独立 `.git`，绝不把第三方整仓历史并入 `native-clients`。
2. **先锁版本、先跑原版**：每个仓库拉取后先检出固定 Tag 或 Commit，在不改任何业务代码的前提下完成首次编译与真机运行，在对应 `edge-ai/labs/<lab>/README.md` 记下上游地址、基础 Commit、构建命令与原版基线。
3. **独立二开分支**：基于固定 Commit 切出本地实验分支（命名约定 `exp/<topic>`，例如 `exp/android-telemetry`），所有调试面板、探针日志与压测入口都在实验分支内迭代，随时可用原版分支同条件对照。
4. **沉淀最小可复现补丁**：一轮实验收敛后，导出干净补丁沉淀进 `edge-ai/labs/`，确保换一台电脑或重新克隆后可一键重现：
   ```sh
   # 在 edge-ai/upstream/llama.cpp 二开分支执行（仅示例，执行前先确认状态）
   git diff <base-commit>..HEAD > ../../labs/llama-android-lab/patches/01-telemetry-and-cancel.patch
   ```
5. **模型资产与隐私零污染**：下载的 `.gguf` / `.onnx` / `.litertlm` 统一放在 `edge-ai/models/`（已被 `.gitignore` 忽略），只把公开元数据清单 [manifest.json](../../../edge-ai/models/manifest.json)（及示例模板 [manifest.example.json](../../../edge-ai/models/manifest.example.json)）入 Git 跟踪。严禁将私人录音、照片或真实凭据放入实验样本。
6. **换电脑一键 Git 同步恢复机制**：虽然 `edge-ai/upstream/*` 与 `*.gguf` 不入 Git，但上游锁定版本（[upstream.lock.json](../../../edge-ai/upstream.lock.json)）、公开模型清单（[manifest.json](../../../edge-ai/models/manifest.json)）、二开补丁与实验基线（`edge-ai/labs/`）以及幂等同步脚本（[sync.sh](../../../edge-ai/sync.sh)）**全部受 Git 跟踪**。换到新电脑后只需：
   ```sh
   ./edge-ai/sync.sh --status      # 对照 Git 锁定状态与本机磁盘状态
   ./edge-ai/sync.sh --upstream    # 自动克隆已启用上游、锁定 Commit 并重放补丁
   ./edge-ai/sync.sh --build-host  # 构建桌面 llama-cli / llama-bench
   ./edge-ai/sync.sh --models      # 按 manifest.json 下载并 SHA-256 校验模型
   ```

---

## 四、四条必追的源码与二开验证路径

带着具体问题追通四条短路径，不陷入漫无目的通读全部上游代码：

### 路径 1：从磁盘 `.gguf` 到内存驻留
- **要追清什么**：模型文件头和张量元数据在哪里解析？是否开启 `mmap`？加载完成后虚拟内存、物理常驻（RSS/PSS）和 KV-Cache 预分配各自占多少？临时工作区何时分配与复用？
- **二开观测点**：在加载前、加载完成、首次推理后、卸载后四个时刻采集进程内存快照，与 `00-5`/`00-7` 手算值对账；遇到难以确认的局部机制（如转置步长），抽成几十行独立 C++ 小实验验证后再回到原调用点。

### 路径 2：从 Kotlin 发送输入到首个可见字符与逐字吐出
- **要追清什么**：Kotlin 文本如何跨 JNI 进入 C++？Chat Template 和分词在哪做？`llama_decode` 首轮 Prefill 和后续 Decode 分别走哪条分支？C++ 回调如何安全切回 Kotlin `Flow`？
- **二开观测点**：为每次请求分配唯一 `requestId`，打通 `t_submit → t_tokenize → t_prefill_done → t_first_token → t_first_visible_char → t_done` 六个单调时钟锚点，标出线程切换与数据复制位置。

### 路径 3：在 Prefill 与 Decode 阶段中途停止并立即发起下一问
- **要追清什么**：UI 停止刷新、取消标志位生效、底层 `llama_decode` 真正返回、KV-Cache 清理、句柄允许下一个请求复用——这五个时刻各自发生在哪一行？
- **二开观测点**：在长 Prompt Prefill 和连续 Decode 中点击停止并立刻发新问题，验证旧请求回调不会污染新输出、底层线程确实退出、重复停止不崩溃。仅靠界面停刷绝不能证明底层已安全退出。

### 路径 4：硬件后端、KV 压缩/持久化、剖析与多工具约束解码单变量对照
- **要追清什么**：改变线程数（如 2 / 4 / 6 / 8）、切换量化（`Q4_0` vs `Q4_K_M` vs `Q8_0`）、启用 **GPU（Vulkan/OpenCL）或 NPU Delegate**、开启 **KV-Cache 量化（`q8_0`/`q4_0`）+ Flash Attention**、启用 **System Prompt KV 持久化存盘复用**，以及挂载 **GBNF 多工具 Function Calling** 时，底层执行路径、热点分布与耗时/质量如何变化？
- **二开观测点**：在二开面板固定同一批合成输入，结合 **`Perfetto` / `Simpleperf`** 采集调度轨与热点证据，输出五维对照数据（TTFT / tok/s / PSS / 5 分钟热降频 / 工具调用合法率）并存入 `edge-ai/benchmarks/`；缺少后端执行日志或 Profiler 证据时，只写“请求了该后端，实际执行未知”。

---

## 五、当前拆解与 Git 锁定状态表

> 下表记录 **Git 跟踪的锁定版本与实验沉淀状态**；每台电脑上的本地磁盘克隆、编译与模型在位情况，统一以运行 `./edge-ai/sync.sh --status` 的实时输出为准，绝不把另一台机器的本地状态当作当前机器已就绪。

| 仓库 | 本地隔离目录 | Git 锁定 Commit / 启用阶段 | 实验基线与补丁位置 | Git 跟踪状态 |
| --- | --- | --- | --- | --- |
| `ggml-org/llama.cpp` | `edge-ai/upstream/llama.cpp` | `3ea58b1`（`00-7` 起启用） | `edge-ai/labs/llama-desktop-lab/`（`00-7` 桌面基线）· `edge-ai/labs/llama-android-lab/`（`03` 起二开补丁） | 已写入 `upstream.lock.json` 并配齐 `sync.sh` 一键同步 |
| `google-ai-edge/gallery` | `edge-ai/upstream/gallery` | 待 `02` 启用并登记 | 待 `02` 建立只读对照笔记 | `enabled: false`（`00-1` 起可先手机装成品 App 体验） |
| `a-ghorbani/pocketpal-ai` | `edge-ai/upstream/pocketpal-ai` | 待 `02` 启用并登记 | 待 `02` 建立只读对照笔记 | `enabled: false`（`00-1` 起可先手机装成品 App 验真） |
| `k2-fsa/sherpa-onnx` | `edge-ai/upstream/sherpa-onnx` | 待 `04` 启用并登记 | `edge-ai/labs/multimodal-lab/` | `enabled: false`（待 `04` 语音专题启用） |

> 按仓库协作规范，克隆上游与下载权重均需获得用户明确授权后再执行；换机后通过 `./edge-ai/sync.sh --status` 核对本机真实状态。

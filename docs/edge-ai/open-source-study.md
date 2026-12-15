# 开源项目拆解与二开调试手册

本手册规范第二阶段前半程的核心实战方式：**先深入拆解成熟开源项目，并在独立分支中植入调试与量化评测入口（二开），吃透真实引擎与成熟产品的工程细节，再动工建设自研个人多模态知识助手。**

- **主推理引擎（已锁定）**：`ggml-org/llama.cpp`
- **横向参考标杆**：`google-ai-edge/gallery`、`a-ghorbani/pocketpal-ai`、`k2-fsa/sherpa-onnx`
- **工程落地目录**：[edge-ai/](../../edge-ai/README.md)

---

## 一、开源研究矩阵与分工

为什么选择“**一家主深读二开 + 三家横向对照**”？深读一家能让断点、输入、补丁和性能基线一路贯通到自研助手，横向对照能防止把 `llama.cpp` 一家的实现习惯误当成行业唯一规律。每篇拆解导读都必须明确区分：**模型算法决定了什么、当前引擎版本怎样实现、其他引擎或后端有哪些替代路径**。

| 仓库 | 定位与优先级 | 核心拆解模块 | 二开调试 / 评测目标 | 对应专题 |
| --- | --- | --- | --- | --- |
| **`ggml-org/llama.cpp`** | **主站（必深读 + 重点二开）** | `gguf` 加载、`llama_model` / `llama_context` / `llama_batch`、`llama_decode`、KV-Cache 槽位与 **KV 量化 / Flash Attention / `llama_state_seq_save_file` 前缀持久化**、GBNF 语法约束；`examples/llama.android/`（`CMakeLists.txt`、`ai_chat.cpp`、Kotlin 封装） | 为 `llama.android` 植入**五维观测探针**（TTFT / tok/s / PSS / Thermal / 取消排空耗时）、**CPU vs GPU（Vulkan/OpenCL）对照、KV 量化与 Prefix 持久化开关**、线程绑核与 GBNF 多工具 Function Calling 开关，并配合 `Perfetto`/`Simpleperf` 剖析 | `01` `03` `07` `10` |
| **`google-ai-edge/gallery`** | **官方标杆 App（重点拆解架构，按需二开）** | `runtime/`（LiteRT-LM + AICore 双运行时）、`agent/`、`tools/`（Intent / Skill / MCP / **`SensitiveDataGuard` PII 脱敏守卫**）、`worker/`（`WorkManager` 弱网断点下载）、`model_allowlist.json` 与 `BenchmarkResultsSerializer.kt` | 对标桌面端本地 Agent 架构，提炼手机端极简多步状态机、工具动作桥、**端侧脱敏守卫**、热分发、设备白名单与压测序列化设计 | `02` `07` `09` `10` `12` |
| **`a-ghorbani/pocketpal-ai`** | **C 端碎片化实战标杆（精读规则层）** | `src/services/deviceRules/`、`src/store/generationLease.ts`、`src/store/RouterStore.ts`、`src/services/asr/`、`src/services/agent/AgentRunner.ts` | 提炼真实安卓碎片化机型的防 OOM 规则、生成互斥租约与路由判定逻辑，用于反哺自研助手架构 | `02` `08` `09` |
| **`k2-fsa/sherpa-onnx`** | **端侧离线语音标杆（能力对比实验）** | Android AAR 集成、Silero VAD、流式/非流式 SenseVoice 与 Zipformer ASR、说话人分离与时间戳输出 | 与 `whisper.cpp` 在同一段含改口的合成录音上对比中文准确率、流式实时率（RTF）与峰值内存 | `04` `08` |

---

## 二、源码隔离与二开补丁纪律（核心红线）

在 `native-clients` 仓库内做开源二开，严格遵守**“上游源码本机隔离、二开改动补丁入库、权重绝不提交”**：

1. **隔离克隆（受 `.gitignore` 保护）**：所有开源仓库一律克隆在 `edge-ai/upstream/<repo>/`，各自保留独立 `.git`，绝不把第三方整仓历史并入 `native-clients`。
2. **先锁版本、先跑原版**：每个仓库拉取后先检出固定 Tag 或 Commit，在不改任何业务代码的前提下完成首次编译与真机运行，在对应 `edge-ai/labs/<lab>/README.md` 记下上游地址、基础 Commit、构建命令与原版基线。
3. **独立二开分支**：基于固定 Commit 切出本地实验分支（命名约定 `exp/<topic>`，例如 `exp/android-telemetry`），所有调试面板、探针日志与压测入口都在实验分支内迭代，随时可用原版分支同条件对照。
4. **沉淀最小可复现补丁**：一轮实验收敛后，导出干净补丁沉淀进 `edge-ai/labs/`，确保换一台电脑或重新克隆后可一键重现：
   ```sh
   # 在 edge-ai/upstream/llama.cpp 二开分支执行（仅示例，执行前先确认状态）
   git diff <base-commit>..HEAD > ../../labs/llama-android-lab/patches/01-telemetry-and-cancel.patch
   ```
5. **模型资产与隐私零污染**：下载的 `.gguf` / `.onnx` / `.litertlm` 统一放在 `edge-ai/models/`（已被 `.gitignore` 忽略），只在 [manifest.example.json](../../edge-ai/models/manifest.example.json) 或实验说明中记录公开来源、量化档位、字节数与 SHA-256。严禁将私人录音、照片或真实凭据放入实验样本。

---

## 三、四条必追的源码与二开验证路径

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

## 四、当前拆解状态表

| 仓库 | 本地克隆目录 | 固定基础 Commit / Tag | 二开补丁与实验位置 | 当前状态 |
| --- | --- | --- | --- | --- |
| `ggml-org/llama.cpp` | `edge-ai/upstream/llama.cpp` | 待拉取后登记 | `edge-ai/labs/llama-android-lab/` | 待授权克隆与首次构建 |
| `google-ai-edge/gallery` | `edge-ai/upstream/gallery` | 待拉取后登记 | 待按需建立对照笔记 | 待授权克隆与精读 |
| `a-ghorbani/pocketpal-ai` | `edge-ai/upstream/pocketpal-ai` | 待拉取后登记 | 待按需建立对照笔记 | 待授权克隆与精读 |
| `k2-fsa/sherpa-onnx` | `edge-ai/upstream/sherpa-onnx` | 待拉取后登记 | `edge-ai/labs/multimodal-lab/` | 待授权克隆与语音对照 |

> 按仓库协作规范，克隆上游与下载权重均需获得用户明确授权后再执行；当前表内全部如实标记为待启动，不虚构任何文件路径或实测数字。

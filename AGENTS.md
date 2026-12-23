# 仓库协作规范

这里是一套围绕真实工程与成熟开源项目建立的个人技术资料与实战仓库。协作成果必须同时经得起两种使用方式：今天打开一篇文章，能够循着因果连续读懂一个核心问题；间隔多次对话重新进入工程，也能**仅凭本仓库内的上游文档、补丁与基线记录（无需读取任何外部仓库）**复现判断、找到修改落点并验证结果。

先读 [项目入口](README.md) 确认方向与状态。执行顺序见 [工作流](WORKFLOW.md)，完成与证据标准见 [成果标准](SPEC.md)。本文件规定长期有效的协作原则，用户当前指令决定本次授权范围。

---

## 一、学习者背景基线（全仓自包含快照）

以下摘要直接沉淀学习者的既有工程能力，新对话无需查阅任何外部项目即可准确校准讲解深度与讨论起点：

- **复杂客户端架构**：具备资深 JavaScript、Dart 与 Flutter 复杂客户端开发经验，可直接讨论状态归属、单向数据流、并发取消、缓存、跨语言调用、渲染背压与工程交付取舍；但相似术语在目标平台（Android / Native C++）的真实语义仍须重新核对。
- **AI Agent 与桌面端本地 AI 实践**：已完整设计与落地过面向本地文件夹的桌面任务 Agent，熟悉以下工程机制（因此绝不按 AI 零基础敷衍，也不直接跳过方法论）：
  - **编排与上下文**：单循环状态账本、按需工具组注入、顺序守卫管线、服务端 **KV-Cache 左侧前缀锁死**与三级上下文泄压防线；
  - **本地混合检索与离线模型**：SQLite FTS5 + 嵌入式向量库 + ONNX Embedding + 本地 OCR 的混合 RAG（含发布水位线、RRF 融合、按模型指纹隔离与防覆盖乐观锁），以及 `whisper.cpp` 离线语音与受管模型暂存校验/原子切换；
  - **工程治理与评测**：取消安全本地事务、权限审计、以及“确定性硬校验 + 双盲人评 + 位置对调模型裁判”的物理隔离 A/B 量化评测平台。
- **本阶段真正的新学习任务**：模型推理数学与前向计算机制、量化压缩、推理引擎 C++ 内存与计算图调度、移动端 SoC 异构硬件（CPU 大小核/NEON、GPU、NPU），以及 **1B–4B 小模型 + 手机严苛 LMK/热节流约束下的端侧多模态架构**。
  - **基础篇红线**：不要假设读者懂线性代数、深度学习、C++ 内存模型或底层并行计算。引入任何符号前先让读者能在小数字例子里找到它代表的值；引入新组件前先说明原有路径卡在哪。
  - **场景篇红线**：涉及 RAG、Agent、评测与一致性时，按**通用工程方法论**写厚写透，重点剖开**云端强模型 / 桌面端本地 Agent vs 移动端 Android 端侧**为何必须采用不同架构。

---

## 二、技术领域、学习阶段与冻结边界

先按用户指定的领域查阅对应索引。学习阶段只决定默认主线，不能用来限制独立复盘。当前主线见[仓库首页](README.md)，篇目和学习断点以各领域 README 为准。

- **Flutter · 跨端客户端架构实战**：[Flutter 索引](docs/flutter/README.md)承接既有项目的技术经验。按需复盘或修订，保留场景约束、方案代价和验证依据。仓库不维护 Flutter 应用，不引入外部私有仓库依赖。

- **第一阶段 · 原生 Android（海港 Harbor）**：工程（`kotlin-app/`）与原理正文（`docs/android/`）已全部定稿，当前供精读消化。维护时保持 Kotlin、View/XML 为主、Compose 为辅的路线，遵守 [海港约束](docs/android/product/README.md)（编码前核对 `prototype/harbor/`、统一走 `shared/services`、显式作用域、UDF 与 Debug 隔离）。端侧 AI 遇到 JNI、协程取消、Room 或进程恢复等背景时按需回查，不以读完海港为入场条件，也不把 Android 复习、面试训练或职业规划写成端侧 AI 主线。
- **iOS 方向（彻底冻结）**：[swift-app/](swift-app/README.md) 与 [docs/ios/](docs/ios/README.md) **完全冻结归档，暂不推进、无重启计划**。不要在任何规划、大纲或任务中预留 iOS 排期。
- **第二阶段 · Android 端侧 AI（当前活跃主线）**：以均衡的投入产出比打穿推理黑盒并掌握端侧方法论。主引擎锁定 **`llama.cpp`**，前期优先拆解并二开成熟开源项目（`llama.cpp`、`google-ai-edge/gallery`、`pocketpal-ai`、`sherpa-onnx`），后期在完成原型评审后独立建设 **轻录 SnapNote V1 纯离线 Android 多模态助手（语音 + 识图 + 本地检索有据问答 + 1–2 个 HITL 受控工具动作）**，后续在 V1 之外独立验证 **端侧 PII 脱敏拦截 + Hybrid Router 端云混合三方量化评测**（外部桌面 Agent 继续保留标准导出与接力契约，不前置透支复杂度）。
- **学习节奏纪律**：先核对[端侧学习位置](docs/edge-ai/README.md#edge-study-status)，遵守暂停与恢复约定。顺序由 [20 篇大纲](docs/edge-ai/guide/curriculum.md) 中的问题与依赖决定。**不得自行编造学时、周计划或强制打卡**；学习者明确要求跳到某一主题时，只补齐该主题真正需要的前提即可。

---

## 三、协作分工与理解困难处理

- **AI 协作者**：负责查证事实、提出带代价和推翻条件的候选架构方案、完成授权范围内的实现/二开/测试、制作高质量图文与交互动画教材，并把阅读地图、修改落点与排障方法留在工程内。
- **学习者**：通过评审架构取舍、拆解核心链路、设计二开观测点、提出变更、预测实验结果与独立真机排障建立真实掌控力，无需逐行通读全部生成代码。每次代码交付必须提供**精简 Review 导览**（动了哪几个核心文件、关键状态流怎么走、最危险的 2–3 个边界及动手验证点）。
- **处理理解困难**：先核查原文、算例或动画是否存在跳步或错误，有误则直接修正来源；再定位最早理解断点，能用一个小例子补齐的缺口，绝不扩成冗长支线。
- **严格区分三类进展**：上游/教材完成、工程跑通、学习者掌握各有依据。代码存在不代表跑通，运行通过不代表已掌握；无学习者本人作答或动手反馈时保持未知，绝不代为填写掌握度。

---

## 四、文档归属与查阅顺序

篇目增删与学习记录归领域索引，跨领域问题导航归 [docs/README.md](docs/README.md)，产品评审状态见对应原型说明，环境与实测结论归工程。只在入口或职责变化时同步上层导航。

仓库严格区分**外层上游文档**（规范、大纲、产品、交互、架构、通用原理）与**工程内文档**（怎么跑、怎么读码、怎么改、怎么调、实测证据），禁止平行多套规范。`docs/<domain>/` 目录组织统一遵循以下规则：

- **领域正文平铺**：各技术领域目录（`docs/<domain>/`）下的知识正文原则上直接**平铺**在领域根目录，减少多余层级。
- **有真实工程的产品上游归 `product/`**：当某领域在本仓拥有对应的真实工程时（如 `android` 对应 `kotlin-app/`、`edge-ai` 对应 `edge-ai/`），其产品方案、交互设计、工程架构与协作约束等产品上游文档统一平铺在 `docs/<domain>/product/` 目录下（例如 `docs/android/product/` 与 `docs/edge-ai/product/`）。
- **无独立工程的领域不建 `product/`**：仅沉淀知识体系与实战方法论、本仓不维护独立代码工程的领域（如 `docs/flutter/`），不建 `product/` 子目录，全部文档直接平铺。

| 任务类型 | 动工前必读 | 产出与修改归属 |
| --- | --- | --- |
| 维护或复盘 Flutter | [Flutter 索引](docs/flutter/README.md) | 正文与案例归 `docs/flutter/`，按索引中的纯 Markdown 约定写作 |
| 维护 Android 原理 | [Android 索引](docs/android/README.md) · [制图与写作规范](.agents/skills/tech-article-and-svg/SKILL.md) | 正文平铺在 `docs/android/`，配图归 `assets/` |
| 维护或复盘海港 | [海港协作](docs/android/product/README.md) · [海港架构](docs/android/product/architecture.md) · [海港原型](prototype/harbor/README.md) | 产品上游归 `docs/android/product/`，实操与调试归 `kotlin-app/docs/` |
| 调整端侧 AI 方向与知识深度 | [学习指南](docs/edge-ai/README.md) · [20 篇大纲](docs/edge-ai/guide/curriculum.md) | 体系、顺序与能力边界归大纲；工程路线归 [工程架构](docs/edge-ai/product/architecture.md) |
| 制作端侧 AI 教材与动画 | [教学方法](docs/edge-ai/guide/pedagogy.md) · [端侧 AI Skill](.agents/skills/edge-ai-learning/SKILL.md) | 正文、SVG 与交互组件统一入 `docs/edge-ai/`（编号 `00-1`–`00-8` / `01`–`12`）；阅读器引擎归 `tools/reader/`，HTML 产物入 `dist/` 不入 Git |
| 开源拆解与二开实验 | [开源拆解手册](docs/edge-ai/guide/open-source-study.md) · [工程架构](docs/edge-ai/product/architecture.md) | 上游源码本地克隆于 `edge-ai/upstream/`（Git 忽略）；补丁与复现脚本入 `edge-ai/labs/`；评测报告入 `edge-ai/benchmarks/` |
| 评审或开发自研助手 | [产品方案](docs/edge-ai/product/product.md) · [交互设计](docs/edge-ai/product/design.md) · [助手原型](prototype/edge-ai/README.md) · [工程架构](docs/edge-ai/product/architecture.md) | 编码前先定原型；正式工程入 `edge-ai/assistant-app/` 并同步维护工程内 `docs/` |
| 新增或调整阅读器书架 | [阅读器书架 Skill](.agents/skills/reader-bookshelf/SKILL.md) · [阅读器说明](tools/reader/README.md) | 统一编辑单一注册表 [tools/reader/shelves.mjs](tools/reader/shelves.mjs)，不修改引擎代码与样式，完成后执行 `./read.sh check` 校验 |

---

## 五、工程纪律、开源二开红线与工作区安全

1. **先定架构与原型，再写业务代码**：跨模块边界、状态与资源所有权、取消与失败回收策略必须在架构文档钉死；页面编码前必须核对对应产品的交互原型（海港对照 `prototype/harbor/`，端侧助手对照 `prototype/edge-ai/`）。
2. **开源二开必须“源码隔离、补丁入库”**：
   - `edge-ai/upstream/` 下的开源仓库由 `.gitignore` 忽略，各自保留独立 Git 历史，在本地专用二开分支（如 `exp/android-bench`）中植入调试与评测入口。
   - **严禁将第三方整仓代码、大体积模型权重（`.gguf`/`.onnx`/`.litertlm`/`.pte`/`.tflite`/`.safetensors`）提交进 `native-clients`**。
   - 经验证的二开改动必须以固定上游 Commit + 最小 `.patch` 补丁 + 复现命令沉淀至 `edge-ai/labs/`；模型只把公开元数据与校验清单（`manifest.example.json`）入库。
3. **证据与验证底线**：严格区分理论估算/教学动画、固定版本源码、单元测试与真机实测。性能结论（TTFT、tok/s、PSS、热节流）必须有同条件基线、重复采样与失败样本，绝不以单机结果外推全生态。**绝不可通过放宽测试、跳过失败或静默清理不明文件来制造“通过”假象**。
4. **隐私、凭据与授权红线**：
   - 只使用合成或明确授权的测试样本；**严禁将密钥、登录凭据、私人录音、私人照片、个人知识正文或可识别信息写入样例、日志与提交**。
   - 动工前检查 `git status` 保留用户已有改动；纯讨论、调研或上游文档任务不自动授权克隆上游、下载权重、安装环境或修改业务代码；环境准备默认给用途、命令与校验方法，获授权后再代为执行。
   - 未经明确要求，不自动 `git commit`、`git push` 或发布；获准提交时核对暂存范围，不捎带无关改动。

# 从跨端开发到原生 Android 与端侧 AI

本仓库记录一名具备资深 JavaScript / Dart / Flutter 客户端架构经验与本地桌面端 AI Agent 工程实践的工程师，如何先系统构建原生 Android 客户端架构能力，再向 **Android 端侧 AI 推理、多模态与端侧应用工程** 纵深拓展。仓库完全自包含，不依赖读取任何外部项目即可独立阅读、评审与接续。

- **第一阶段 · 原生 Android（海港 Harbor）**：港股模拟交易与金融社区应用，覆盖实时行情、幂等下单、混合渲染、多媒体治理与 JNI 基准。**工程（11 模块 · S1–S14）与 10 篇原理正文、29 张矢量配图均已定稿**，当前进入个人精读与消化阶段。
- **iOS 方向（彻底冻结）**：[swift-app/](swift-app/README.md) 与 [docs/ios/](docs/ios/README.md) **完全冻结归档，无推进与重启计划**。
- **第二阶段 · Android 端侧 AI（当前主线）**：以平衡的投入产出比掌握端侧 AI 与端云混合 Agent 核心方法论和足够透彻的底层机制——不做盲调黑盒的“API 侠”，也不陷入长达数月无产出的纯底层算子泥潭。主引擎锁定 **`llama.cpp`**，前期深入拆解并二开成熟开源项目（重点拉满 **CPU/GPU + `Perfetto` + KV 量化/持久化** 硬件底盘），后期独立落地 **Android 离线优先多模态知识与轻执行 Agent（语音 + 识图 + 本地检索问答 + HITL 受控工具动作）**，并以 **端侧 PII 脱敏 + Hybrid Router 三方量化评测** 完成端云混合 Agent 收口（外部桌面 Agent 协作继续保留标准导出契约）。

## 当前真实进度

| 方向 | 当前状态 | 直接入口 |
| --- | --- | --- |
| **原生 Android（海港）** | 工程与 10 篇原理正文 + 29 张 SVG **已全部完结**，原样保留供精读消化 | [Android 原理索引](docs/android/README.md) · [Android 工程](kotlin-app/README.md) · [海港原型](prototype/harbor/README.md) |
| **Flutter 体系与实战** | 3 篇基础底座 + 7 篇问题导向架构实战（纯 Markdown）**已完整整合沉淀** | [Flutter 原理与实战索引](docs/flutter/README.md) |
| **iOS** | **完全冻结归档**（无推进计划） | [Swift 归档文档](swift-app/README.md) · [iOS 归档正文](docs/ios/README.md) |
| **端侧 AI 上游规范与目录** | **已完成定版重构**：20 篇体系大纲（8 基础 + 12 场景）、教学与写作 Skill、开源拆解二开手册、助手产品/交互/架构规范与 `edge-ai/` 目录骨架已落位 | [端侧 AI 学习指南](docs/edge-ai/README.md) · [20 篇知识大纲](docs/edge-ai/guide/curriculum.md) · [工程总入口](edge-ai/README.md) |
| **全仓 HTML 增强阅读器** | **已统一封板**：零依赖通用引擎 [tools/reader/](tools/reader/README.md) + 一键入口 `./read.sh`，同屏阅读「项目架构（含 Mermaid）｜原生 Android 10 篇（29 张 SVG）｜Flutter 10 篇（纯 Markdown）｜端侧 AI 20 篇（**基础篇 `00-1`–`00-8` 已全部落盘**，场景篇 `01`–`12` 待按序推进）」；Git 只存 `docs/` 标准 MD + SVG | 运行 `./read.sh` 或 `./read.sh build` · [Flutter 索引](docs/flutter/README.md) · [首篇 00-1](docs/edge-ai/00-1-phone-ai.md) · [基础收官 00-8](docs/edge-ai/00-8-hardware-execution.md) |
| **开源拆解与自研助手** | 已建立 Git 跟踪的跨机同步机制（`edge-ai/upstream.lock.json` + `edge-ai/models/manifest.json` + `edge-ai/sync.sh`），`00-7` 锁定 `llama.cpp@3ea58b1` 桌面基线（本机状态以 `./edge-ai/sync.sh --status` 为准）；尚未进入 `03` Android 二开，[助手原型](prototype/edge-ai/README.md) 已可打开，助手原生代码尚未启动 | [开源拆解与二开手册](docs/edge-ai/guide/open-source-study.md) · [工程总入口](edge-ai/README.md) · [助手架构](docs/edge-ai/product/architecture.md) |

---

## 第二阶段：端侧 AI 怎么学、怎么落地

### 知识体系：8 篇基础底座 + 12 篇核心场景方法论（共 20 篇）

沿用第一阶段 Android 文档跑通的两层结构，既把抽象的推理/量化/硬件机制拆细讲透，又把语音、视觉、RAG、小模型约束解码、多模型治理、评测与端云协同讲成可迁移的通用方法论（重点剖析**云端强模型 / 桌面端本地 Agent vs 移动端 Android 端侧**的架构分野）：

| 层次 | 篇目范围 | 核心产出与目标 |
| --- | --- | --- |
| **基础底座（8 篇）** | `00-1`–`00-8`（[查看大纲](docs/edge-ai/guide/curriculum.md#foundations)） | 不假设深度学习、线代或 C++ 背景，每篇解开一个直观困惑：能力光谱、分词与前向直觉、注意力机制、Prefill/Decode 瓶颈、KV-Cache 内存账、量化原理、`GGUF`/`mmap` 与最小 C++、CPU/GPU/NPU 真实加速与回退 |
| **开源拆解（2 篇）** | `01`–`02`（[查看大纲](docs/edge-ai/guide/curriculum.md#open-source)） | 精读并二开主引擎 **`llama.cpp`**；横向对比 `LiteRT-LM` / `MNN` / `ONNX Runtime` / AICore，拆解标杆 App **`google-ai-edge/gallery`** 与 **`pocketpal-ai`** |
| **多模态与核心能力（5 篇）** | `03`–`07`（[查看大纲](docs/edge-ai/guide/curriculum.md#capabilities)） | JNI 桥接与安全取消、端侧语音（VAD + `sherpa-onnx` vs `whisper.cpp`）、端侧视觉（OCR vs VLM 识图）、RAG 通用方法论与云/桌/端分野、1B–4B 小模型真 Agent（多工具动态召回 + GBNF 强约束 Function Calling + 多步状态机 + HITL 确认回滚） |
| **生存治理与 Agent 落地（5 篇）** | `08`–`12`（[查看大纲](docs/edge-ai/guide/curriculum.md#engineering)） | 多模型内存防线与 LMK、GB 级模型热分发与设备分级、硬件剖析（`Perfetto` / CPU vs GPU / KV 量化与持久化）与五维热节流评测、自研多模态知识与轻执行 Agent、端云混合 Agent（PII 脱敏拦截 + Hybrid Router + 纯端/纯云/混合三方评测与桌面 Agent 留口） |

### 工程推进：基础打底 → 按篇开源拆解与增量二开 → 定原型建自研 App → 端云混合收口

1. **阶段 1｜基础底座（`00-1–00-8`）**：**`00-1` 起即可在手机直接装现成成品 App（`PocketPal AI` / `Gallery`）做 3 分钟真机验真**（`00-2`–`00-3` 以动画为主，`00-1`–`00-6` 无需克隆编译）；进入 `00-7–00-8` 时首次通过 `./edge-ai/sync.sh` 只克隆 `llama.cpp`（锁定固定 Commit），双轨验证电脑 `.gguf` 命令行与手机 `dumpsys meminfo` / `Perfetto`，暂不做 Android 源码二开。
2. **阶段 2｜开源拆解与增量二开（`01–10`）**：`01` 追通 `llama.cpp` 纯 C++ 调用链、`02` 只读克隆并拆解 `gallery` 与 `pocketpal-ai`；从 **`03`** 正式开启 `llama.android` 首次 Android 二开与 Debug 探针 v1；`04` 按需拉取 `sherpa-onnx` 做语音对照；`07–10` 逐步叠加 GBNF 多工具开关、CPU/GPU、KV 量化/持久化与 `Perfetto` 五维真机剖析，把最小 `.patch` 与报告沉淀至 `edge-ai/labs/` 与 `edge-ai/benchmarks/`。
3. **阶段 3｜自研 App 落地与端云混合收口（定原型 → `11` → `12`）**：拿完 `01–10` 实测约束后先在 [prototype/edge-ai/](prototype/edge-ai/README.md) 完成交互原型并过门禁；**`11`** 在 `edge-ai/assistant-app/` 落地离线版 Kotlin + Compose 多模态知识与轻执行 Agent（含隔离 Debug 面板）；**`12`** 在离线版上补齐端侧 PII 脱敏拦截（`SensitiveDataGuard`）、Hybrid Router 分层路由与断网降级，完成 **纯端 / 纯云 / 端云混合** 三方量化评测，并保留外部桌面 Agent 标准导出契约。

---

## 第一阶段：海港（原生 Android）速查入口

海港工程与正文保持定稿状态，可随时独立精读与实操复盘；端侧 AI 遇到 JNI、协程取消、Room 一致性或进程恢复等 Android 机制时按需回查：

| 想弄清的事 | 阅读入口 |
| --- | --- |
| 产品规则、视觉设计与高保真交互原型 | [产品方案](docs/android/product/product.md) · [设计语言](docs/android/product/design.md) · [海港原型](prototype/harbor/README.md) |
| 10 核心模块架构、ADR 与 14 项高阶场景 | [海港架构](docs/android/product/architecture.md) · [海港协作规范](docs/android/product/README.md) · [九大原生能力域](docs/native.md) |
| 3 篇基础底座 + 7 篇高级场景原理正文 | [Android 原理索引](docs/android/README.md) |
| 读码、Review、修改落点与故障复现调试 | [Android 工程入口](kotlin-app/README.md) · [生态对照](kotlin-app/docs/ecosystem-for-flutter-devs.md) · [Review 指南](kotlin-app/docs/code-reading-and-review.md) · [修改与调试](kotlin-app/docs/modify-and-debug.md) |
| 共享 Mock 服务与可控故障注入契约 | [共享服务](shared/services/README.md) · [接口契约](shared/services/docs/api.md) |

---

## 仓库目录全景

```text
native-clients/
├── README.md                  # 总入口与现状
├── AGENTS.md                  # 长期协作规范、学习者自包含背景与边界
├── WORKFLOW.md                # 任务执行闭环（制课 / 开源二开 / 自研应用）
├── SPEC.md                    # 成果质量底线、开工五项约定与分层证据标准
├── read.sh                    # 一键阅读入口（./read.sh 实时看全仓多书架；./read.sh build 导离线包至 dist/）
├── docs/
│   ├── README.md              # 按问题速查总索引
│   ├── native.md              # 原生客户端九大能力域
│   ├── android/               # 第一阶段：Android 10 篇原理正文平铺（00-1..07）+ 29 张 SVG + product/（海港产品上游规范）
│   ├── flutter/               # 跨端客户端：Flutter 3 篇基础底座 + 7 篇问题导向架构实战（全部平铺，纯 Markdown）
│   ├── ios/                   # 【彻底冻结归档】
│   └── edge-ai/               # 第二阶段：端侧 AI 20 篇原理正文平铺（00-1..00-8, 01..12）+ SVG/widgets + guide/（大纲/教法/开源手册）+ product/（助手产品上游规范）
├── prototype/
│   ├── README.md              # 双产品交互原型总索引
│   ├── harbor/                # 第一阶段：海港原型（v2 已定稿）
│   └── edge-ai/               # 第二阶段：个人多模态知识助手原型（编码前必做）
├── tools/reader/              # 零依赖通用“MD 加强器”阅读引擎（纯工具代码，支持 Android + Flutter + 端侧 AI + 项目架构）
├── dist/                      # （Git 忽略）./read.sh build 生成的本地离线静态 HTML 书架
├── edge-ai/                   # 第二阶段：端侧 AI 独立工程总根目录
│   ├── upstream/              # （Git 忽略）本机克隆的开源上游，各自保留独立分支二开
│   ├── labs/                  # （Git 跟踪）二开补丁、独立小实验与复现命令
│   ├── benchmarks/            # （Git 跟踪）合成测试集与五维真机评测报告
│   ├── models/                # （Git 忽略权重）本机模型存放与入库清单 manifest.example.json
│   └── assistant-app/         # （后期自研）独立 Android 个人多模态知识助手工程
├── kotlin-app/                # 第一阶段：海港 Android 工程（已定稿）
├── shared/                    # 第一阶段：海港共享 mock 服务与通用配置
└── swift-app/                 # 【彻底冻结归档】
```

协作纪律见 [AGENTS.md](AGENTS.md)，执行步骤见 [WORKFLOW.md](WORKFLOW.md)，验收标准见 [SPEC.md](SPEC.md)。

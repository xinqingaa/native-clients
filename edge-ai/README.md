# 端侧 AI 工程与实验总入口

本目录承接第二阶段（Android 端侧 AI）的全部工程代码、开源拆解二开工作区、独立对照实验、量化评测记录与自研助手应用，与第一阶段海港工程（`kotlin-app/`、`shared/`）物理隔离。

- **上游规范与路线**：[学习指南](../docs/edge-ai/README.md) · [20 篇知识大纲](../docs/edge-ai/curriculum.md) · [开源拆解与二开手册](../docs/edge-ai/open-source-study.md) · [工程架构](../docs/edge-ai/architecture.md)
- **自研助手设计**：[产品方案](../docs/edge-ai/product.md) · [交互设计](../docs/edge-ai/design.md) · [交互原型](../prototype/edge-ai/README.md)

## 目录分工与 Git 边界

| 子目录 | Git 跟踪策略 | 职责说明 |
| --- | --- | --- |
| [upstream/](upstream/) | **`.gitignore` 忽略源码**（仅留 `.gitkeep`） | 本机按需 `git clone` 开源上游（主站 `llama.cpp`，辅以 `gallery`、`pocketpal-ai`、`sherpa-onnx`），各自保留独立 `.git` 并切本地二开分支调试/加评测入口，不污染本仓库提交历史 |
| [labs/](labs/README.md) | **入 Git 跟踪** | 开源二开的可复现资产：固定上游 Commit、可重放的 `.patch` 补丁、最小独立实验模块与复现命令 |
| [benchmarks/](benchmarks/README.md) | **入 Git 跟踪** | 合成测试夹具生成脚本、真机五维量化评测报告（不含模型权重和私人素材） |
| [models/](models/manifest.example.json) | **`.gitignore` 忽略权重**（仅清单入库） | 本机存放 `.gguf` / `.onnx` / `.litertlm` 模型文件，只把 `manifest.example.json`（来源/量化档位/SHA-256）入库 |
| [assistant-app/](assistant-app/README.md) | **入 Git 跟踪** | 后期自研独立 Android 个人多模态知识助手（Kotlin + Compose + `llama.cpp` + `sherpa-onnx` + 视觉/检索），配齐工程内读码、修改与调试手册 |

## 当前状态

- 目录骨架与上游架构规范已定版。
- **尚未克隆任何开源上游，尚未下载模型权重，尚未启动自研助手编码**。
- 下一轮启动工程实践前，请先按 [开源拆解与二开手册](../docs/edge-ai/open-source-study.md) 确认目标设备、版本与授权操作。

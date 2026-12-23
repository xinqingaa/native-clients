# 端侧 AI 工程与实验总入口

本目录承接第二阶段（Android 端侧 AI）的全部工程代码、开源拆解二开工作区、独立对照实验、量化评测记录与自研助手应用，与第一阶段海港工程（`kotlin-app/`、`shared/`）物理隔离。

- **上游规范与路线**：[学习指南](../docs/edge-ai/README.md) · [20 篇知识大纲](../docs/edge-ai/guide/curriculum.md) · [开源拆解与二开手册](../docs/edge-ai/guide/open-source-study.md) · [工程架构](../docs/edge-ai/product/architecture.md)
- **自研助手设计**：[产品方案](../docs/edge-ai/product/product.md) · [交互设计](../docs/edge-ai/product/design.md) · [交互原型](../prototype/edge-ai/README.md)

## 目录分工与 Git 边界

| 子目录 / 文件 | Git 跟踪策略 | 职责说明 |
| --- | --- | --- |
| [upstream.lock.json](upstream.lock.json) · [sync.sh](sync.sh) | **入 Git 跟踪** | 声明式锁定已启用的开源上游 Commit、构建目标与二开补丁清单；换电脑后运行 `./edge-ai/sync.sh` 一键核对并恢复本机环境 |
| [upstream/](upstream/) | **`.gitignore` 忽略源码**（仅留 `.gitkeep`） | 本机按需 `git clone` 开源上游（主站 `llama.cpp`，辅以 `gallery`、`pocketpal-ai`、`sherpa-onnx`），各自保留独立 `.git` 并切本地二开分支调试/加评测入口，不污染本仓库提交历史 |
| [labs/](labs/README.md) | **入 Git 跟踪** | 开源拆解与二开的可复现资产：固定上游 Commit、桌面/真机实验基线、可重放的 `.patch` 补丁、最小独立实验模块与复现命令 |
| [benchmarks/](benchmarks/README.md) | **入 Git 跟踪** | 合成测试夹具生成脚本、真机五维量化评测报告（不含模型权重和私人素材） |
| [models/](models/manifest.json) | **`.gitignore` 忽略权重**（清单入库） | 本机存放 `.gguf` / `.onnx` / `.litertlm` 模型文件，仅把公开元数据清单 [manifest.json](models/manifest.json) 与示例模板 [manifest.example.json](models/manifest.example.json) 入 Git 跟踪 |
| [assistant-app/](assistant-app/README.md) | **入 Git 跟踪** | 轻录 SnapNote V1 纯离线 Android 助手（Kotlin + Compose + `llama.cpp` + `sherpa-onnx` + 视觉/检索），配齐工程内读码、修改与调试手册 |

## 换电脑一键同步

```sh
./edge-ai/sync.sh --status      # 检查本机源码、构建产物与模型是否与 Git 锁定状态一致
./edge-ai/sync.sh --upstream    # 拉取已启用上游至锁定 Commit（含二开补丁重放）
./edge-ai/sync.sh --build-host  # 构建桌面 llama-cli / llama-bench
./edge-ai/sync.sh --models      # 按 models/manifest.json 下载并校验 SHA-256
```

## 当前状态

- 目录骨架、上游架构规范与 Git 跟踪同步机制（`upstream.lock.json`、`models/manifest.json`、`sync.sh`）已就绪。
- `00-7` 阶段已启用 `llama.cpp@3ea58b1` 桌面观测基线（详见 `labs/llama-desktop-lab/README.md`）；本机是否已完成克隆、编译与下载请直接运行 `./edge-ai/sync.sh --status` 核验。
- 尚未进入 `03` Android 二开。轻录 SnapNote 已有[可点击原型](../prototype/edge-ai/index.html)，待评审，尚未启动原生编码。`12` 的端云评测独立于 V1。

# 开源二开补丁与独立实验目录

本目录沉淀面向 `edge-ai/upstream/` 开源项目的**可复现二开资产**与**最小对照实验**。所有文件均受 Git 跟踪，**严禁提交第三方整仓源码、二进制模型权重或私人录音/图片**。

## 规划实验清单

| 实验目录（按需建立） | 对应上游与专题 | 核心验证目标 |
| --- | --- | --- |
| [`llama-desktop-lab/`](llama-desktop-lab/README.md) | `llama.cpp`（`00-7` / `00-8` / `01`） | 锁定 `llama.cpp@3ea58b1` 桌面命令行基线：`gguf_dump.py` 元数据/偏移验真、`llama-cli` `mmap` 日志对照与 `llama-bench` 线程拐点记录（换电脑可由 `edge-ai/sync.sh` 一键复现） |
| `llama-android-lab/` | `llama.cpp`（`03` / `07` / `10`） | 为 `llama.android` 二开注入五维观测探针（TTFT / tok/s / RSS / 热状态 / Cancel 退出确认）、GBNF 约束解码对照与线程/量化基准 |
| `multimodal-lab/` | `sherpa-onnx` / OCR / VLM（`04` / `05`） | 离线语音（`sherpa-onnx` vs `whisper.cpp` 中文实时率与断句）与视觉（OCR vs 端侧 VLM Token 膨胀与耗时）对照 |
| `rag-mobile-lab/` | 本地检索基线（`06`） | 移动端 SQLite FTS5、精确向量扫描与 `sqlite-vec` 在不同语料规模下的内存、召回与延迟拐点 |

## 单个实验目录必备内容

每个落地的实验子目录至少包含：
1. `README.md`：固定上游仓库地址、基础 Commit/Tag、设备与模型条件、应用补丁/运行/回退命令。
2. `patches/*.patch`（若为二开改造）：从 `edge-ai/upstream/<repo>` 二开分支导出的最小干净补丁。
3. 预期现象与实际观测记录（含失败样本与待测项）。

> 当前已完成 `llama-desktop-lab`（`00-7` 桌面基线）；Android 端二开与多模态/RAG 实验按专题顺序逐步启动。操作步骤与纪律见 [开源拆解与二开手册](../../docs/edge-ai/guide/open-source-study.md)。

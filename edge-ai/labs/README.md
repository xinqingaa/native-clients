# 开源二开补丁与独立实验目录

本目录沉淀面向 `edge-ai/upstream/` 开源项目的**可复现二开资产**与**最小对照实验**。所有文件均受 Git 跟踪，**严禁提交第三方整仓源码、二进制模型权重或私人录音/图片**。

## 规划实验清单

| 实验目录（按需建立） | 对应上游与专题 | 核心验证目标 |
| --- | --- | --- |
| `llama-android-lab/` | `llama.cpp`（S01 / S03 / S07 / S10） | 为 `llama.android` 二开注入五维观测探针（TTFT / tok/s / RSS / 热状态 / Cancel 退出确认）、GBNF 约束解码对照与线程/量化基准 |
| `multimodal-lab/` | `sherpa-onnx` / OCR / VLM（S04 / S05） | 离线语音（`sherpa-onnx` vs `whisper.cpp` 中文实时率与断句）与视觉（OCR vs 端侧 VLM Token 膨胀与耗时）对照 |
| `rag-mobile-lab/` | 本地检索基线（S06） | 移动端 SQLite FTS5、精确向量扫描与 `sqlite-vec` 在不同语料规模下的内存、召回与延迟拐点 |

## 单个实验目录必备内容

每个落地的实验子目录至少包含：
1. `README.md`：固定上游仓库地址、基础 Commit/Tag、设备与模型条件、应用补丁/运行/回退命令。
2. `patches/*.patch`（若为二开改造）：从 `edge-ai/upstream/<repo>` 二开分支导出的最小干净补丁。
3. 预期现象与实际观测记录（含失败样本与待测项）。

> 当前尚无已执行实验。操作步骤与纪律见 [开源拆解与二开手册](../../docs/edge-ai/open-source-study.md)。

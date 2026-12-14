# 全仓知识与资料速查索引

从 [项目入口](../README.md) 了解两段学习的目标与当前进度。本页按“你现在遇到了什么问题”直接定位上游规范、原理专题与实战入口。

---

## 一、端侧 AI（当前活跃主线）

从 [学习指南](edge-ai/README.md) 与 [20 篇大纲](edge-ai/curriculum.md) 进入，工程与实验从 [edge-ai/](../edge-ai/README.md) 进入。评审自研个人多模态知识助手时，依次核对 [产品方案](edge-ai/product.md) → [交互设计](edge-ai/design.md) → [交互原型](../prototype/edge-ai/README.md) → [工程架构](edge-ai/architecture.md)。

| 你现在想弄清什么问题 | 先读上游与专题 | 对应动手与工程入口 |
| --- | --- | --- |
| 不清楚端侧模型能干什么、文字怎么算、为何首字慢/吐字慢 | [基础底座 F01–F04](edge-ai/curriculum.md#foundations) | 真机体验标杆 App，观察 1B/3B 模型体感 |
| 对话越长内存怎么算？量化 `Q4_K_M` 怎么压缩、为何有时变笨？ | [基础底座 F05–F06](edge-ai/curriculum.md#foundations) · [F05 互动示例篇](../courses/edge-ai/lessons/f05.html) | 手算权重与 KV-Cache 内存账，在沙盒对照不同模型与量化档位 |
| `.gguf` 如何 `mmap` 加载？为什么 CPU 线程拉满反而变慢、NPU 会回退？ | [基础底座 F07–F08](edge-ai/curriculum.md#foundations) | 结合引擎对象和设备负载定位硬件瓶颈 |
| 想拆解 `llama.cpp` 源码、对比主流引擎并学 `gallery`/`pocketpal` 怎么设计 | [开源拆解 S01–S02](edge-ai/curriculum.md#open-source) · [开源拆解手册](edge-ai/open-source-study.md) | `edge-ai/upstream/` 独立分支二开 + `edge-ai/labs/` 补丁沉淀 |
| 怎样写 Android JNI 桥接、安全取消推理，以及接通端侧语音和视觉（OCR/VLM）？ | [能力方法论 S03–S05](edge-ai/curriculum.md#capabilities) | `llama-android-lab` 与 `multimodal-lab` 对照实验 |
| RAG 在云端、桌面端和移动端怎么选型？1B–4B 小模型怎么稳出 JSON 和引用？ | [能力方法论 S06–S07](edge-ai/curriculum.md#capabilities) | `rag-mobile-lab` 拐点实验 + `llama.cpp` GBNF 约束解码 |
| 多模型共存防 OOM、模型热分发、热节流五维评测、助手架构与端云路由怎么做？ | [治理与落地 S08–S12](edge-ai/curriculum.md#engineering) · [工程架构](edge-ai/architecture.md) | `edge-ai/benchmarks/` 五维真机评测与 `edge-ai/assistant-app/` |

---

## 二、原生 Android 与海港（已定稿，按需精读与回查）

[九大原生能力域](native.md) 提供横向知识框架，[Android 原理正文](android/README.md) 按 **3 篇基础底座 + 7 篇高级场景专题**（含 29 张 SVG）组织，全部已完成定稿。

| 遇到什么问题 | 原理专题 | 对应海港工程入口 |
| --- | --- | --- |
| 系统启动、Binder、Looper、Kotlin 协程取消与页面重建 | [00-1 系统底座](android/00-1-android-fundamentals.md) · [00-2 Kotlin 与协程](android/00-2-kotlin-language-and-coroutines.md) · [02 并发与进程重建](android/02-concurrency-lifecycle-and-process-death.md) | [海港架构](harbor/architecture.md) · [Review 指南](../kotlin-app/docs/code-reading-and-review.md) |
| 弱网重连、WebSocket 状态机、Room 迁移与下单幂等恢复 | [01 实时网络](android/01-realtime-network-and-ws.md) · [05 持久化与幂等](android/05-storage-migration-and-consistency.md) | [共享服务契约](../shared/services/docs/api.md) |
| 列表掉帧、自定义 K 线、Compose 互操作与大图/短视频治理 | [00-3 应用骨架](android/00-3-android-app-skeleton-and-architecture.md) · [03 渲染与互操作](android/03-rendering-lists-and-compose-interop.md) · [04 多媒体性能](android/04-media-images-and-short-video.md) | [社区多媒体手册](../kotlin-app/docs/community-media.md) · [海港原型](../prototype/harbor/README.md) |
| ANR/StrictMode、R8 瘦身、Kotlin/C++ JNI 边界与原生计算 | [06 稳定性与 R8](android/06-stability-and-r8-delivery.md) · [07 JNI 与原生计算](android/07-cross-language-jni-and-native-compute.md) | [修改与调试手册](../kotlin-app/docs/modify-and-debug.md) |

---

## 三、已彻底冻结归档

- [iOS 知识正文](ios/README.md) 与 [Swift App 文档](../swift-app/README.md)：**已完全冻结，无推进与重启计划**，仅保留历史只读参考。

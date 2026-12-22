# 全仓知识与资料速查索引

从 [项目入口](../README.md) 了解两段学习的目标与当前进度。本页按“你现在遇到了什么问题”直接定位上游规范、原理专题与实战入口。

---

## 一、端侧 AI（当前活跃主线）

从 [学习指南](edge-ai/README.md) 与 [20 篇大纲](edge-ai/guide/curriculum.md) 进入，工程与实验从 [edge-ai/](../edge-ai/README.md) 进入。评审自研个人多模态知识助手时，依次核对 [产品方案](edge-ai/product/product.md) → [交互设计](edge-ai/product/design.md) → [交互原型](../prototype/edge-ai/README.md) → [工程架构](edge-ai/product/architecture.md)。

| 你现在想弄清什么问题 | 先读上游与专题 | 对应动手与工程入口 |
| --- | --- | --- |
| 不清楚端侧模型能干什么、文字怎么算、为何首字慢/吐字慢 | [基础底座 00-1–00-4](edge-ai/guide/curriculum.md#foundations) | 真机体验标杆 App，观察 1B/3B 模型体感 |
| 对话越长内存怎么算？量化 `Q4_K_M` 怎么压缩、为何有时变笨？ | [基础底座 00-5–00-6](edge-ai/guide/curriculum.md#foundations) · [00-5 满配示例篇](edge-ai/00-5-kv-cache.md) | 运行 `./read.sh` 体验动画与内存沙盒，手算内存账 |
| `.gguf` 如何 `mmap` 加载？为什么 CPU 线程拉满反而变慢、NPU 会回退？ | [基础底座 00-7–00-8](edge-ai/guide/curriculum.md#foundations) | 结合引擎对象和设备负载定位硬件瓶颈 |
| 想拆解 `llama.cpp` 源码、对比主流引擎并学 `gallery`/`pocketpal` 怎么设计 | [开源拆解 01–02](edge-ai/guide/curriculum.md#open-source) · [开源拆解手册](edge-ai/guide/open-source-study.md) | `edge-ai/upstream/` 独立分支二开 + `edge-ai/labs/` 补丁沉淀 |
| 怎样写 Android JNI 桥接、安全取消推理，以及接通端侧语音和视觉（OCR/VLM）？ | [能力方法论 03–05](edge-ai/guide/curriculum.md#capabilities) | `llama-android-lab` 与 `multimodal-lab` 对照实验 |
| RAG 在云端、桌面端和移动端怎么选型？1B–4B 小模型怎么稳出 JSON 和引用？ | [能力方法论 06–07](edge-ai/guide/curriculum.md#capabilities) | `rag-mobile-lab` 拐点实验 + `llama.cpp` GBNF 约束解码 |
| 多模型共存防 OOM、模型热分发、热节流五维评测、助手架构与端云路由怎么做？ | [治理与落地 08–12](edge-ai/guide/curriculum.md#engineering) · [工程架构](edge-ai/product/architecture.md) | `edge-ai/benchmarks/` 五维真机评测与 `edge-ai/assistant-app/` |

---

## 二、原生 Android 与海港（已定稿，按需精读与回查）

[九大原生能力域](native.md) 提供横向知识框架，[Android 原理正文](android/README.md) 按 **3 篇基础底座 + 7 篇高级场景专题**（含 29 张 SVG）组织，全部已完成定稿。

| 遇到什么问题 | 原理专题 | 对应海港工程入口 |
| --- | --- | --- |
| 系统启动、Binder、Looper、Kotlin 协程取消与页面重建 | [00-1 系统底座](android/00-1-android-fundamentals.md) · [00-2 Kotlin 与协程](android/00-2-kotlin-language-and-coroutines.md) · [02 并发与进程重建](android/02-concurrency-lifecycle-and-process-death.md) | [海港架构](android/product/architecture.md) · [Review 指南](../kotlin-app/docs/code-reading-and-review.md) |
| 弱网重连、WebSocket 状态机、Room 迁移与下单幂等恢复 | [01 实时网络](android/01-realtime-network-and-ws.md) · [05 持久化与幂等](android/05-storage-migration-and-consistency.md) | [共享服务契约](../shared/services/docs/api.md) |
| 列表掉帧、自定义 K 线、Compose 互操作与大图/短视频治理 | [00-3 应用骨架](android/00-3-android-app-skeleton-and-architecture.md) · [03 渲染与互操作](android/03-rendering-lists-and-compose-interop.md) · [04 多媒体性能](android/04-media-images-and-short-video.md) | [社区多媒体手册](../kotlin-app/docs/community-media.md) · [海港原型](../prototype/harbor/README.md) |
| ANR/StrictMode、R8 瘦身、Kotlin/C++ JNI 边界与原生计算 | [06 稳定性与 R8](android/06-stability-and-r8-delivery.md) · [07 JNI 与原生计算](android/07-cross-language-jni-and-native-compute.md) | [修改与调试手册](../kotlin-app/docs/modify-and-debug.md) |

---

## 三、Flutter 知识体系与架构实战（已定稿，纯 Markdown 沉淀）

[Flutter 原理与实战索引](flutter/README.md) 按 **3 篇基础底座 + 7 篇问题导向架构实战** 组织，整合 Dart/Flutter 底层机理与 YouFi、Flutter Monitor、ProtoBridge 核心场景方法论。正文可直接用 `./read.sh` 在 HTML 阅读器的 Flutter 书架精读。

| 遇到什么问题 | 阅读入口 |
| --- | --- |
| Dart 闭包/GC/事件循环/`Isolate`、三棵树/`RelayoutBoundary`/`saveLayer`、四大状态框架生产坑与工程底座 | [00-1 Dart 与并发底层](flutter/00-1-dart-language-and-concurrency.md) · [00-2 引擎与渲染交互底层](flutter/00-2-flutter-framework-rendering-ui.md) · [00-3 状态机制与工程底座](flutter/00-3-state-management-and-engineering.md) |
| 页面实时性怎么保证（Cache-First 首屏、回页静默 `HTTP`、防倒退合并、长连接引用计数与背压） | [01 页面实时性怎么保证？](flutter/01-realtime-data-cache-and-consistency.md) |
| 长连接和原生层通信怎么做（`Channel`/`Isolate`/`FFI`/`JSBridge` 成本选型、双方向 FFI、生物识别与 `CMake` 16 KB/ABI） | [02 长连接和原生层通信怎么做？](flutter/02-native-interop-and-compute-scheduling.md) |
| 高频图表与长列表防卡顿（K 线视口绘制与期权链批量裁剪定位）与页面保活/交易安全/弹层返回栈 | [03 高频图表与长列表防卡顿](flutter/03-high-freq-rendering-and-lists.md) · [04 页面保活与复杂交易交互](flutter/04-trading-flow-security-and-popups.md) |
| 冷启动依赖与 `LazyBox` 自愈/包体发布、端侧会话监控排障、AI 原型证据与 Flutter 五维高还原交付 | [05 启动、缓存与包体治理](flutter/05-startup-storage-and-delivery.md) · [06 端侧监控与线上排障](flutter/06-client-observability-and-diagnosis.md) · [07 AI Coding 高还原交付](flutter/07-ai-prototype-evidence-and-delivery.md) |

---

## 四、已彻底冻结归档

- [iOS 知识正文](ios/README.md) 与 [Swift App 文档](../swift-app/README.md)：**已完全冻结，无推进与重启计划**，仅保留历史只读参考。

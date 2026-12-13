# 学习资料索引

从[项目入口](../README.md)了解两段学习的目标和当前进展。这里按遇到的问题寻找资料。原理内容讲机制和取舍，工程手册帮助定位具体实现、断点与实验。

## 端侧 AI

从[学习指南](edge-ai/README.md)进入，日常学习直接打开[离线课程](../courses/edge-ai/index.html)。评审未来助手时，先确认[产品行为](edge-ai/product.md)，再沿[页面交互](edge-ai/design.md)检查中断和恢复，最后到[架构方案](edge-ai/architecture.md)追踪每项保证由谁负责。

| 遇到的问题 | 先读哪里 | 再动手做什么 |
| --- | --- | --- |
| 对模型、权重和会话没有直觉 | [学习指南](edge-ai/README.md) · [模型推理基础](edge-ai/curriculum.md#inference) | 对照保留历史和清空历史的两次输入 |
| 已经理解生成过程，想知道怎样减少重复计算 | [KV Cache 互动样章](../courses/edge-ai/lessons/a10.html) | 逐步比较新建和复用的数据，改变长度重算容量 |
| 想读引擎源码，不知道该从哪进入 | [引擎学习顺序](edge-ai/curriculum.md#runtime) · [源码研究方案](edge-ai/architecture.md) | 选择加载、生成或停止路径，沿一个对象追踪 |
| 助手给出的内容和原文不一致 | [语音与知识](edge-ai/curriculum.md#assistant) | 逐次替换转写稿、候选和生成输入 |
| 更换模型后变快了，怎样判断值不值得 | [性能与效果](edge-ai/curriculum.md#delivery) | 固定材料和设备，同看耗时与失败样本 |

[课程地图](../courses/edge-ai/index.html)标明可读篇目和计划实验。以上实践按课程进展开展，具体工程的可用性见[工程现状](edge-ai/architecture.md#status)。

<a id="九篇核心正文大纲"></a>

## 原生 Android 与海港

[九个能力域](native.md)按语言、运行时、系统、数据、工程化等方向横向回查。[Android 正文](android/README.md)按学习顺序组织成三篇基础和七篇专题。第一次阅读从基础开始，排障时可以直接按问题找对应材料。

| 问题 | 原理 | 对照工程 |
| --- | --- | --- |
| 协程何时取消，页面重建后状态归谁 | [Kotlin 与协程](android/00-2-kotlin-language-and-coroutines.md) · [生命周期与恢复](android/02-concurrency-lifecycle-and-process-death.md) | [海港模块和作用域](harbor/architecture.md) |
| 网络断开后怎样恢复交易和行情 | [实时网络](android/01-realtime-network-and-ws.md) · [本地一致性](android/05-storage-migration-and-consistency.md) | [业务契约与故障注入](../shared/services/docs/api.md) |
| 列表和视频怎样争用资源 | [渲染与列表](android/03-rendering-lists-and-compose-interop.md) · [多媒体](android/04-media-images-and-short-video.md) | [社区工程手册](../kotlin-app/docs/community-media.md) |
| Kotlin 调用 C++ 的成本在哪里 | [JNI 与 Native 计算](android/07-cross-language-jni-and-native-compute.md) | [修改与调试](../kotlin-app/docs/modify-and-debug.md) |

[iOS 原理](ios/README.md)和[Swift 工程资料](../swift-app/README.md)保留归档。

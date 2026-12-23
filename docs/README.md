# 客户端与端侧 AI 知识地图

[仓库首页](../README.md) · [Flutter](flutter/README.md) · [Android](android/README.md) · [端侧 AI](edge-ai/README.md)

按领域精读时，从上方索引进入完整篇目。遇到具体问题时，横向看同一行，先确认每个平台由谁持有状态、谁能停止任务、在哪里观察结果。

## 按问题跨领域回查

端侧 AI 栏中标有“大纲”的链接指向规划范围，现有正文与学习位置见[篇目与进度](edge-ai/README.md#edge-study-status)。

| 想弄清的问题 | Flutter | Android | 端侧 AI |
| --- | --- | --- | --- |
| 页面离开以后，晚到的结果还能更新界面吗？ | [异步任务与 Isolate](flutter/00-1-dart-language-and-concurrency.md) | [协程与生命周期](android/00-2-kotlin-language-and-coroutines.md) · [进程重建](android/02-concurrency-lifecycle-and-process-death.md) | [C++ 对象寿命](edge-ai/00-7-file-to-process.md) · [JNI 取消大纲](edge-ai/guide/curriculum.md#capabilities) |
| 内存增长时，哪些资源还能释放？ | [渲染与列表复用](flutter/03-high-freq-rendering-and-lists.md) | [图片与播放器资源](android/04-media-images-and-short-video.md) | [KV 缓存](edge-ai/00-5-kv-cache.md) · [权重量化](edge-ai/00-6-quantization.md) |
| 计算跨过语言边界，数据和句柄归谁？ | [Channel 与 FFI](flutter/02-native-interop-and-compute-scheduling.md) | [JNI 与原生计算](android/07-cross-language-jni-and-native-compute.md) | [模型文件与进程](edge-ai/00-7-file-to-process.md) · [引擎拆解大纲](edge-ai/guide/curriculum.md#open-source) |
| 新旧数据交错时，哪份结果可信？ | [缓存与实时行情](flutter/01-realtime-data-cache-and-consistency.md) | [实时网络](android/01-realtime-network-and-ws.md) · [持久化与幂等](android/05-storage-migration-and-consistency.md) | [本地检索大纲](edge-ai/guide/curriculum.md#capabilities) · [资料失效设计](edge-ai/product/architecture.md#ownership) |
| 等待或掉帧发生在哪一段？ | [UI 与 Raster](flutter/00-2-flutter-framework-rendering-ui.md) · [链路诊断](flutter/06-client-observability-and-diagnosis.md) | [渲染与互操作](android/03-rendering-lists-and-compose-interop.md) · [ANR 排查](android/06-stability-and-r8-delivery.md) | [首字与生成速度](edge-ai/00-4-sampling-and-generation.md) · [硬件执行与 Perfetto](edge-ai/00-8-hardware-execution.md) |

## 从知识到工程

- **Flutter**　从[案例全景](flutter/README.md#项目全景导览)了解 YouFi、Flutter Monitor 和 ProtoBridge 的背景，按[问题索引](flutter/README.md#按问题速查)回查。案例已写入本仓文档，无需访问外部项目。
- **Android**　从[九大原生能力域](native.md)定位平台机制。复盘海港时可对照[产品与架构](android/product/README.md)、[原型](../prototype/harbor/README.md)、[读码指南](../kotlin-app/docs/code-reading-and-review.md)、[共享服务契约](../shared/services/docs/api.md)与[调试手册](../kotlin-app/docs/modify-and-debug.md)。
- **端侧 AI**　查学习依赖看[大纲](edge-ai/guide/curriculum.md)，查版本和复现步骤看[工程入口](../edge-ai/README.md)与[实验目录](../edge-ai/labs/README.md)。评审轻录时依次核对[产品方案](edge-ai/product/product.md)、[交互设计](edge-ai/product/design.md)、[原型说明](../prototype/edge-ai/README.md)与[工程架构](edge-ai/product/architecture.md)。

## 目录怎么读

每个领域从 `docs/<领域>/README.md` 进入。编号正文直接平铺，`00-x` 讲基础机制，`01` 起按工程问题组织。各领域独立编号，相同编号没有跨领域对应关系。

| 位置 | 放什么 | 例子 |
| --- | --- | --- |
| `assets/`、`widgets/` | 正文引用的静态图与交互组件，按需设置 | [Android 配图](android/assets/) · [端侧 AI 交互组件](edge-ai/widgets/) |
| `guide/` | 领域特有的学习路线、教法与拆解方法 | [教学方法](edge-ai/guide/pedagogy.md) · [开源拆解手册](edge-ai/guide/open-source-study.md) |
| `product/` | 本仓独立工程的产品、交互与架构约定 | [海港](android/product/) · [轻录](edge-ai/product/) |
| 仓库根目录下的 `prototype/` 和工程目录 | 可点击原型、工程源码、运行与调试手册、实测记录 | [原型索引](../prototype/README.md) · [海港](../kotlin-app/README.md) · [端侧实验](../edge-ai/README.md) |

维护时按[文档归属规则](../AGENTS.md#四文档归属与查阅顺序)选择位置。新增篇目先更新所属领域索引，只有出现新的跨领域问题或入口变化时才需要调整本页。

[iOS 知识正文](ios/README.md)与[Swift 工程](../swift-app/README.md)完全冻结，仅供归档查阅。

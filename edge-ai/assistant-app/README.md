# 自研 Android 个人多模态知识助手（待立项编码）

本目录规划用于存放第二阶段自研应用：**离线优先的 Android 个人多模态知识助手**（Kotlin + Jetpack Compose，主推理引擎锁定 `llama.cpp`，集成离线语音与视觉能力及移动端轻量检索，内置物理隔离的 Debug 五维压测面板，并预留面向外部桌面 Agent 的标准导出与协作契约）。

## 启动编码的前置门槛

在往本目录写入正式应用代码之前，需依次完成：

1. 完成 [开源拆解与二开手册](../../docs/edge-ai/guide/open-source-study.md) 中的核心链路验证（`llama.cpp` JNI 推理与取消、离线语音/视觉对照、移动端检索拐点实测）。
2. 基于实测约束评审并定版 [产品方案](../../docs/edge-ai/product/product.md)、[交互设计](../../docs/edge-ai/product/design.md) 与 [架构方案](../../docs/edge-ai/product/architecture.md) 中的关键 ADR。
3. 在 [prototype/edge-ai/](../../prototype/edge-ai/README.md) 完成可点击交互原型并通过 6 项门禁核验。

## 工程内文档约定（沿用海港高标准）

启动编码后，本目录将同步建立 `docs/` 工程内手册，确保学习者始终具备**可 Review、可定位修改落点、可断点/真机排障**的掌控力：
- 模块地图与核心链路阅读入口
- 功能修改落点指南
- Native/JNI 调试、故障注入与五维压测复现手册

# 原生客户端架构与工程实践

面向已有资深 JavaScript / Dart / Flutter 复杂客户端经验的工程师，以港股模拟交易应用**海港（Harbor）**为真实载体，系统建立对标**高级客户端开发 / 客户端架构师**的原生平台机制理解与工程判断力。

> **当前阶段策略**
>
> **现阶段彻底聚焦 Android（Kotlin，View/XML 为主、Jetpack Compose 为辅）**，先将 Android 架构骨架、核心业务闭环与 12 项高阶工程场景彻底吃透。**iOS 阶段当前暂停**，既有文档保留归档，待 Android 完成后再启动。

## 协作与学习方式

- **先架构与契约，再代码落地**：先在上游定死硬性架构决策（模块拓扑、作用域、启动编排、持久化、弱网状态机、渲染背压与治理基线），再用统一架构审视并演进代码。
- **AI 编码 + 掌控级 Review**：AI 承担代码实现与自动化测试，学习者通过“理解原理与取舍 → Review 关键链路 → 掌控修改落点 → 独立断点/工具排障”建立真实掌控力，不以逐行手写或逐行通读全部代码为前提。
- **两层文档体系**：外层文档只讲规范、产品、架构决策与底层原理；工程内文档（`kotlin-app/docs/`）专注讲清楚**怎么读代码、怎么 Review、怎么改功能、怎么调 Bug**。

## 文档导航

### 第一类：外层文档（规范、产品、架构与原理）

| 入口 | 定位与职责 |
| --- | --- |
| [架构方案](docs/architecture.md) | **核心上游文档**：Android 10 核心模块拓扑、显式作用域容器、6 大底座骨架、4 条主链路、14 项高阶工程场景与 ADR 决策 |
| [产品方案](docs/product.md) | 海港产品范围、游客态/登录态边界、离线可见性、交易与异常恢复规则 |
| [设计语言](docs/design.md) | 视觉与交互原则、设计 Token 与组件归类 |
| [接口与可控测试床契约](shared/services/docs/api.md) | 共享 Node mock 的 HTTP / WebSocket 业务契约与可控故障/压测控制设计 |
| [Android 原理正文索引](docs/android/README.md) | 3 篇基础底座 + 7 篇架构场景专题与 29 张矢量配图（正文与全部配图均已完成定稿与视觉核验） |
| [知识总索引](docs/README.md) | 九个能力域全景与双端对照大纲 |
| [协作规范](AGENTS.md) · [成果底线](SPEC.md) · [工作流](WORKFLOW.md) | 仓库规则、可 Review 交付底线与执行闭环 |

### 第二类：Android 工程内文档（读码、Review、修改与调试）

| 入口 | 定位与职责 |
| --- | --- |
| [Android 工程入口](kotlin-app/README.md) | 一键构建运行、调试命令、当前实现进度与真机验证记录 |
| [Flutter 视角读 Android 生态](kotlin-app/docs/ecosystem-for-flutter-devs.md) | 本工程核心库与 Android 机制的白话翻译地图（含与 Dart/Flutter 的真实差异） |
| [代码阅读与 Review 指南](kotlin-app/docs/code-reading-and-review.md) | 模块地图、核心链路入口、PR Review 红线清单 |
| [功能修改与调试排障手册](kotlin-app/docs/modify-and-debug.md) | 改字段/改规则/加页面/改渲染的落点，以及断点、Logcat、Profiler 与故障复现方法 |
| [DI 选型与 Hilt 对照](kotlin-app/docs/di-and-hilt-guide.md) | 显式 `AppContainer`/`SessionContainer` 的设计与 Hilt 的机制对照 |
| [Android 环境配置](kotlin-app/docs/codex-setup.md) | Android Studio、SDK、JDK 与工具准备 |

### 参照与暂停目录

- [HTML 交互原型](prototype/README.md)：产品与视觉参照实现，静态可打开，不约束原生架构。
- [共享 Mock 服务](shared/services/README.md)：本地单进程 Node 业务服务与测试入口。
- [Swift App 文档](swift-app/README.md) 与 [iOS 知识正文](docs/ios/README.md)：**当前暂停归档**，待 Android 阶段完成后重启。

## 当前真实状态

- **上游规范与目标架构**：已按 Android 高级客户端架构师目标完成定版（支持游客态、10 核心模块拓扑、显式作用域容器、社区多媒体一等模块、首期随行开发者面板、14 项高阶工程场景与两层文档体系）。
- **共享 Mock 服务**：已实现首版港股业务接口、社区多媒体与本地 JPEG/MP4 托管（支持 HTTP Range 与限速，15 项服务端测试通过）及默认关闭的 `/api/v1/dev/faults` 可控故障/压测开关。
- **Android 工程（`kotlin-app/`）**：**Phase 1–6（11 个一等模块 · S1–S14 全部场景）已全部落地并通过离线构建、49 项 JVM 单测、真机验证与 Release 零残留审计**——已完成显式 `AppContainer` + `SessionContainer` / `SessionManager` 切号硬隔离与 401 单飞刷新（**S2**）、Room `2.8.0`（`1.json → 2.json` 无损 `MIGRATION_1_2`，**S12**）+ DataStore `1.1.7` + Android Keystore AES-GCM 加密凭据、Wi-Fi ↔ 蜂窝网络句柄切换与 WS 私有认证恢复（**S5**）、冷启动自选首屏隔离（**S1**）、Jetpack Compose 与 View/Fragment 混合架构（**S8**）、纯整数分 `MoneyMath` 与完整交易台/`SavedStateHandle` 进程重建恢复（**S3**）、`TradeManager` 提交前 `pending_orders` 落盘与 `504` 丢回执查单恢复（**S4**）、`MarketFrameCoalescer` 160ms 高频背压合批 + 位掩码 Payload + 零分配 Sparkline + `FrameMetrics` 观测（**S6**）、纯 Kotlin `ChartIndicators` + `ChartViewport` 历史视口锁定 + 无冲突手势与零分配 `CandleChartView.onDraw`（**S7**）、社区图文多图与 Media3 短视频预取池（**S13–S14**）、`StrictMode` + 150ms 心跳看门狗（**S9**）、`:core:chart-native` C++17 JNI 基准模块（**S10**）、R8 全模式瘦身与 `Retrace` 还原（`12.02 MB → 2.82 MB`，**S11**），以及 `debugImplementation` 物理隔离的 `:feature:devtools`。
- **知识体系（`docs/android/`）**：已完成 **3 篇基础底座 + 7 篇高级客户端架构专题**全部正文重构定稿，并完成全套 **29 张矢量 SVG 配图**（2 张全局全景图 + 27 张单篇配图）制作与 `xmllint` / 高清 PNG 视觉验收。

## 仓库目录

```text
native-clients/
├── README.md                  # 总入口与现状
├── AGENTS.md                  # 长期协作规范
├── SPEC.md                    # 交付标准与四项硬底线
├── WORKFLOW.md                # 执行闭环
├── docs/
│   ├── product.md             # 产品范围、游客态/登录态与恢复规则
│   ├── design.md              # 视觉交互原则与 Token
│   ├── architecture.md        # 核心架构方案、ADR 与 12 项高阶场景
│   ├── README.md              # 九个能力域知识总索引
│   ├── android/               # Android 底层原理正文（当前活跃）
│   └── ios/                   # iOS 原理正文（当前暂停归档）
├── kotlin-app/                # Android 主工程与工程内阅读/Review/调试手册
├── shared/
│   ├── docs/                  # 共用工具配置
│   └── services/              # 共享 Node mock 与可控故障/压测测试床
├── prototype/                 # HTML 视觉交互参照原型
└── swift-app/                 # iOS 工程准备文档（当前暂停归档）
```

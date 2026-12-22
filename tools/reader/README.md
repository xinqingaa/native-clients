# Native Clients 多书架统一阅读器（`tools/reader/`）

本工具是全仓统一的零依赖 Node.js「MD 加强器」阅读器：Git 中**只保留一份标准 Markdown + 矢量 SVG（及少量轻量交互组件）真相源**，不提交任何重复 HTML 副本；阅读时通过 `./read.sh` 实时渲染或在需要离线归档时导出至已被 `.gitignore` 忽略的 `dist/reader/`。

## 书架配置（单一真相源）

所有书架统一声明在 [shelves.mjs](shelves.mjs) 中（数组顺序即首页与导航顺序，封面配色、图案预设、数据源模式全部配置驱动）。新增或调整书架请直接按 [reader-bookshelf Skill](../../.agents/skills/reader-bookshelf/SKILL.md) 操作——通常只需在 `shelves.mjs` 追加一条配置并执行 `./read.sh check`，无需改动引擎代码、CSS 或模板。

当前已注册书架：

| 书架 | 真相源路径 | 数据源模式 | 内容说明 |
| --- | --- | --- | --- |
| **项目架构** | `docs/android/product/` + `docs/edge-ai/` + `docs/edge-ai/guide/` + `docs/edge-ai/product/` + 助手原型清单 | `manifest` | 12 篇上游产品、交互与工程架构规范，Mermaid 离线编译为矢量 SVG |
| **原生 Android** | `docs/android/` | `readme-dir` | 10 篇原理正文（`00-1–00-3` + `01–07`）+ 2 张全景图 + 27 张单篇矢量 SVG |
| **Flutter** | `docs/flutter/` | `readme-dir` | 10 篇纯 Markdown 正文（`00-1–00-3` 基础底座 + `01–07` 架构实战） |
| **端侧 AI** | `docs/edge-ai/guide/curriculum.md` + `docs/edge-ai/` | `curriculum` | 20 篇大纲地图（`00-1–00-8` + `01–12`）+ 已成篇交互教材（SVG + `widgets/` 动画） |

## 续读与调试

首页展示上次打开的章节，最近六篇可一键清除。偏好与位置只存在浏览器本地。需要可靠的跨页续读时建议用本地服务，部分浏览器会隔离不同 file:// 页的存储。阅读器仅将已导出的文档转为链接，其余仓库引用保留文字和悬浮路径。新增或调整书目统一编辑 [shelves.mjs](shelves.mjs)，样式与控件遵循 [设计规范](design.md)。

文章定位问题先查 assets/app.js 的 readPosition 与 syncScroll，步进问题查 bindStepper 和文章 widgets.js，主题问题对照 applyWarmth 与 assets/app.css。验证时改字号、开关目录再重载，检查是否回到原段落。用同一图解放大拖动再切图，验证比例复位。

## 日常命令

```bash
# 1. 日常阅读：启动本地实时服务并自动打开浏览器（修改 MD / SVG 刷新即生效）
./read.sh

# 2. 离线导出：生成完整静态 HTML 到 dist/reader/ 并打开
./read.sh build

# 3. 质量校验：内存编译全量校验（零重复 ID、零未替换占位符、JS 语法无错、零未渲染粗体）
./read.sh check
```

## 目录结构

- [shelves.mjs](shelves.mjs)：全仓书架单一配置真相源（书架顺序、封面配色/图案、数据源声明）。
- [lib/mermaid-svg.mjs](lib/mermaid-svg.mjs)：零依赖离线 Mermaid → SVG 编译器（支持 `flowchart TD/TB/LR`、`subgraph`、`sequenceDiagram`、`stateDiagram-v2`）。
- [lib/markdown.mjs](lib/markdown.mjs)：零依赖 Markdown 编译器（嵌套列表、Callout、代码高亮、离线 SVG 资源、交互组件槽位、平滑折叠卡片与跨文档 `.md → .html` 自动链接重写）。
- [lib/site.mjs](lib/site.mjs)：配置驱动的多书架目录解析、跨文档路由映射与页面组装引擎（`build.mjs` 与 `serve.mjs` 共用）。
- [reader.html](reader.html) / [map.html](map.html)：单篇阅读页与书架地图页模板（三栏阅读、右侧滚动跟踪大纲、点击放大 Lightbox 翻页、深浅色切换、专注模式）。
- [build.mjs](build.mjs) / [serve.mjs](serve.mjs)：静态构建校验与本地实时服务入口。

# Native Clients 三书架统一阅读器（`tools/reader/`）

本工具是全仓统一的零依赖 Node.js「MD 加强器」阅读器：Git 中**只保留一份标准 Markdown + 矢量 SVG（及少量轻量交互组件）真相源**，不提交任何重复 HTML 副本；阅读时通过 `./read.sh` 实时渲染或在需要离线归档时导出至已被 `.gitignore` 忽略的 `dist/reader/`。

## 三个书架

| 书架 | 真相源路径 | 内容说明 |
| --- | --- | --- |
| **原生 Android** | `docs/android/` | 10 篇原理正文（`00-1–00-3` + `01–07`）+ 2 张顶部鸟瞰全景图 + 27 张单篇矢量 SVG（零改动原 MD） |
| **端侧 AI** | `docs/edge-ai/curriculum.md` + `docs/edge-ai/articles/` | 20 篇大纲地图（`00-1–00-8` + `01–12`）+ 已成篇交互教材（SVG + `widgets/` 动画） |
| **项目架构** | `docs/harbor/` + `docs/edge-ai/` | 11 篇上游产品、交互与工程架构规范，所有 Mermaid 流程图/时序图/状态机均离线编译为可放大矢量 SVG |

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

- [lib/mermaid-svg.mjs](lib/mermaid-svg.mjs)：零依赖离线 Mermaid → SVG 编译器（支持 `flowchart TD/TB/LR`、`subgraph`、`sequenceDiagram`、`stateDiagram-v2`）。
- [lib/markdown.mjs](lib/markdown.mjs)：零依赖 Markdown 编译器（嵌套列表、Callout、代码高亮、Base64 隔离 SVG、交互组件槽位、平滑折叠卡片与跨文档 `.md → .html` 自动链接重写）。
- [lib/site.mjs](lib/site.mjs)：三书架目录解析、跨文档路由映射与页面组装引擎（`build.mjs` 与 `serve.mjs` 共用）。
- [reader.html](reader.html) / [map.html](map.html)：单篇阅读页与书架地图页模板（三栏阅读、右侧滚动跟踪大纲、点击放大 Lightbox 翻页、深浅色切换、专注模式）。
- [build.mjs](build.mjs) / [serve.mjs](serve.mjs)：静态构建校验与本地实时服务入口。

# HTML 增强阅读器（MD 加强器）制作说明

本工具基于纯 Node.js 标准库（零第三方依赖），将 Markdown 正文、内联矢量 SVG 图解与可选交互动画组件构建为**可断网本地直开的单文件 HTML 教材**（左课程目录 + 右本篇大纲 + 深浅色切换 + 字号/沉浸模式 + 代码一键复制 + 图解点击放大灯箱）。

- **阅读产物**：直接打开 [20 篇课程地图](../../courses/edge-ai/index.html) 或示例篇 [F05](../../courses/edge-ai/lessons/f05.html)。
- **构建与检查命令**（在仓库根目录执行）：

```sh
node tools/course-reader/build.mjs
node tools/course-reader/build.mjs --check
```

## 单篇源目录结构（参考 `content/edge-ai/F05/`）

```text
tools/course-reader/content/edge-ai/<ID>/
├── article.md            # 纯 Markdown 正文（含 frontmatter、Callout、表格、代码块、math 块、<details> 折叠题）
├── assets/               # （可选）静态矢量 SVG 配图，Markdown 中用 ![图题](assets/xxx.svg) 引用，构建期自动内联
└── widgets/              # （可选）内嵌交互动画/沙盒，Markdown 中用 :::widget name | 大纲标题 ::: 挂载
    ├── <name>.html
    ├── widgets.css
    └── widgets.js
```

纯 Markdown + SVG 的文章（包括未来迁移第一阶段 `docs/android/` 正文）无需创建 `widgets/` 目录，复用同一套 `lib/markdown.mjs` 与 `reader.html` 即可渲染。完整写作、图解与视觉回归校验契约已沉淀至 [edge-ai-learning Skill](../../.agents/skills/edge-ai-learning/SKILL.md)。

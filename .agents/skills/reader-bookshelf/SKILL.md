---
name: reader-bookshelf
description: >-
  Fast workflow and single-source-of-truth contract for adding, removing, reordering,
  or configuring bookshelves in the Native Clients unified HTML reader (tools/reader/).
  Use whenever adding a new docs/<domain>/ shelf to the bookshelf, changing shelf order,
  cover palette/bookplate, README table mapping, or verifying reader builds.
---

# 阅读器与书架管理规范（`tools/reader/`）

本仓库的 HTML「MD 加强器」阅读器采用**配置驱动的多书架架构**。新增、删除、调整顺序或更换封面配色时，**只改单一注册表 [tools/reader/shelves.mjs](../../../tools/reader/shelves.mjs)**，不再触碰引擎代码、CSS、模板或四处替换“X书架”文案。

---

## 一、文件边界（改什么 / 不要动什么）

| 文件 | 职责 | 增删/调整书架时是否修改 |
| --- | --- | --- |
| [tools/reader/shelves.mjs](../../../tools/reader/shelves.mjs) | **唯一书架注册表**：数组顺序 = 首页与服务展示顺序，声明名称、摘要、封面配色/图案与数据源 | **是（核心改动点）** |
| `docs/<domain>/` | 该书架的 Markdown / SVG / 可选 `widgets/` 真相源 | 按需（若尚无正文） |
| [README.md](../../../README.md) · [docs/README.md](../../../docs/README.md) · `docs/<domain>/README.md` | 仓库级与领域级导航入口（仅同步实际存在的书架说明，禁止写死“X书架”总数） | 按需 |
| `tools/reader/lib/site.mjs` | 通用站点组装器（支持 `readme-dir` / `curriculum` / `manifest` 三种数据源） | **否**（除非新增第四种数据源类型） |
| `tools/reader/assets/app.css` | 首页网格已按 `data-count` 自适应（1→单列，2/4→2 列，3/5+→3 列）；封面色由 inline CSS 变量注入 | **否** |
| `tools/reader/home.html` / `serve.mjs` / `build.mjs` | 副标题、启动日志、404 链接与完整性校验均动态遍历 `SHELVES` | **否** |
| `tools/reader/design.md` / `edge-ai-learning/SKILL.md` | 通用设计规范与端侧 AI 制课规范（已去数量硬编码） | **否** |

---

## 二、新增一个书架的 4 步 SOP

1. **确认文档目录符合仓库约定**：
   - 正文平铺在 `docs/<id>/`（按 `00-1-...md` / `01-...md` 命名便于自动排序与按前缀分组；仅当本仓有对应独立工程时才建 `docs/<id>/product/`）。
   - 若目录下有 `README.md` 索引表，确保文章链接列为 `[标题](文件名.md)`，后续列用 `|` 分隔（通用解析器自动兼容 2/3/4/5+ 列，单元格内分点用 `；` 或 `;` 隔开）。
2. **在 [tools/reader/shelves.mjs](../../../tools/reader/shelves.mjs) 的 `SHELVES` 数组追加一条配置**：
   - `id` 只允许小写字母、数字和连字符（如 `rust`、`backend`、`flutter`），将生成 `/<id>/index.html` 与 `/<id>/<slug>.html`。
   - 从下面三种数据源模板中选一种直接复制填写（绝大多数新领域用 `readme-dir`）。
3. **按需更新仓级入口**：
   - 仅在用户需要同步仓库总览时，在 [README.md](../../../README.md)、[docs/README.md](../../../docs/README.md) 和 `docs/<id>/README.md` 补上入口说明；**不要**在注释或文档中写死“五书架 / 六书架”。
4. **运行一键校验**：
   - 执行 `./read.sh check`（验证 `shelves.mjs` 无重名 ID、无 0 篇空书架、无未替换占位符、无重复 DOM ID、无未渲染 `**`、JS 语法无误、无缺失图片/组件）。
   - 如涉及新增视觉封面、新模板或跨文档链接，追加 `./read.sh build` 生成到 `dist/reader/`（Git 忽略）并抽查首页、书架总览页与单篇页。

---

## 三、三种数据源配置契约

### 1. `readme-dir`（最常用：标准领域目录，如 Android / Flutter / 未来新领域）

```js
{
  id: 'my-domain',
  name: '领域名称',
  homeSummary: '一句话概括首页卡片副标题',
  cover: { bg: '#2c3e50', ink: '#b8e1ff', plate: 'waves', layers: 3 },
  eyebrow: '状态说明（直接编译自 docs/my-domain/）',
  heading: '领域完整大标题',
  desc: '书架地图页顶部导语。',
  // widgetsDir: 'docs/my-domain/widgets', // 可选：仅含 :::widget 组件时填写
  source: {
    kind: 'readme-dir',
    dir: 'docs/my-domain',
    readme: 'docs/my-domain/README.md', // 可选：省略或文件不存在时自动退回读取每篇 MD 的 H1 与首段导语
    // badgeCell: 2,                    // 可选：把 README 表格中链接列后的第 N 列（0 起）作为卡片右上角徽章
    defaultBadge: '已定稿',
    // panoramas: [{ title: '全景图标题', file: 'docs/my-domain/assets/overview.svg' }], // 可选
    // categories 可完全省略（默认合并为“全部文章”单分组）
    categories: [
      {
        id: 'my-domain-foundations',
        matchPrefix: '00-', // 按编号或文件名前缀命中；也可使用 matchRegex
        title: '一、基础底座',
        categoryName: '基础底座',
        subtitle: '副标题说明',
        detailHeadings: ['核心机制', '解决什么认知断层'], // 依次对应 README 表格链接列后的第 0、1... 列
      },
      {
        id: 'my-domain-scenarios', // 最后一个无 match 的分组自动兜底其余文章
        title: '二、架构实战',
        categoryName: '架构实战',
        subtitle: '副标题说明',
        detailHeadings: ['核心问题', '机制与边界'],
      },
    ],
  },
}
```

### 2. `curriculum`（大纲驱动，支持“已成篇 + 待写”混合目录，如端侧 AI）

- 必填字段：`curriculumFile`、`articlesDir`、`sections`（每项含 `id`、`headingMatch`、`title`、`categoryName`、`subtitle`、`descMode` (`'full' | 'first-clause'`)、`detailColumns`），可选 `stopHeadingMatch`。
- 表格行按 `| **编号｜标题** | 列0 | 列1 | ... |` 解析，已存在的 `articlesDir/<编号>-*.md` 自动标记为 `已成篇` 并可跳转。

### 3. `manifest`（显式文件清单分组，如项目架构）

- 必填字段：`baseFile`（解析卡片相对链接的基准路径）、`categories`（每组含 `id`、`title`、`categoryName`、`subtitle`、`items: [{ num, slug, file, desc, badge? }]`）。
- 含 ```` ```mermaid ```` 代码块的文档默认徽章为 `含架构图`，否则为 `规范文档`。

---

## 四、封面配色与预设图案（`cover`）

- 已有书架配色参考（避免撞色）：
  - `architecture`：`bg: '#874824'`, `ink: '#ffdc98'`, `plate: 'blueprint'`（棕橙蓝图）
  - `android`：`bg: '#243e65'`, `ink: '#a8d4ff'`, `plate: 'layers'`, `layers: 5`（靛蓝叠层）
  - `flutter`：`bg: '#0d4f86'`, `ink: '#9fd4ff'`, `plate: 'tree'`, `layers: 4`（天蓝组件树）
  - `edge-ai`：`bg: '#103f40'`, `ink: '#9ee6cd'`, `plate: 'chip'`, `layers: 3`（深青芯片）
- 额外内置图案预设（直接填 `cover.plate` 即可，无需改代码）：
  - `'waves'`：同心波纹/信号环（适合网络、音视频、内核/系统）
  - `'rings'`：网状节点拓扑（适合分布式、服务端、算法/数据结构）
  - 推荐备选深底浅线配色：深紫 `#3f2d63` / `#d6c2ff`、深墨绿 `#264935` / `#b4ecc8`、酒红 `#6b2838` / `#ffc4cf`、铁灰 `#374151` / `#cbd5e1`。

---

## 五、验收与排障速查

```bash
./read.sh check   # 内存编译全仓所有书架并做 6 项完整性校验（必跑）
./read.sh build   # 导出压缩离线站点至 dist/reader/（不入 Git）
./read.sh         # 启动本地实时服务（自动打印所有已注册书架 URL）
```

- **书架总览页卡片缺少“查看机制范围与检验标准”折叠区**：检查 `docs/<id>/README.md` 表格行是否严格以 `|` 开头和结尾、链接列是否是 `[标题](文件名.md)`（允许外层 `**...**` 加粗），以及 `detailHeadings` 是否已配置。
- **修改 `shelves.mjs` 后本地服务未更新**：`./read.sh` 运行中修改 `docs/` 下的 Markdown/SVG 刷新即生效，但修改 `tools/reader/shelves.mjs` 需 `Ctrl+C` 重启 `./read.sh` 后生效。
- **跨文档链接没有变成可点击链接**：阅读器只把已注册到 `routeBySource` 的 Markdown 文件转为 `.html` 路由，未入书架的文件保持纯文本 + 悬浮路径，属预期行为。
- **单篇内文章定位 / 抽屉 / 主题行为异常**：见 [tools/reader/README.md](../../../tools/reader/README.md) 与 [tools/reader/design.md](../../../tools/reader/design.md)。

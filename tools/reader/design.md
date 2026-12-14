# 阅读器交互与视觉硬契约（`tools/reader/design.md`）

本文件锁定已验收的统一阅读器外壳、护眼色板与构建压缩契约；后续仅在唯一共享壳（`assets/app.css`、`assets/app.js`、`home.html`、`map.html`、`reader.html`）上增量演进，**禁止推倒重写或变更核心交互图标**。

1. **单一真相源与极致压缩构建**：
   - Git 仅保存 `docs/` 下标准 Markdown、矢量 SVG 及端侧 AI 轻量 `widgets/`。
   - `build.mjs` 将全部 HTML、共享 `assets/app.css`、`assets/app.js` 与去重 `assets/svg/*.svg` 极致压缩输出至 `.gitignore` 忽略的 `dist/reader/`，同一份相对路径产物在 `file://` 与 `http://127.0.0.1:4173` 行为完全一致。
2. **引导首页 + 三书架统一顶栏**：
   - 根路径 `index.html` 为总入口引导首页，展示两阶段路线、三大书架入口卡与操作提示；所有页面左上角 Brand Logo 均可一键返回引导首页，中部三书架切换胶囊（`原生 Android` / `端侧 AI` / `项目架构`）保持一致。
3. **可调护眼纸张浅色 & 低蓝光深色主题**：
   - 浅色模式提供顶栏眼睛图标滑块（`0%–100%` 连续无级调节 + `清爽 0%` / `柔和 35%` 默认 / `暖纸 75%` 快捷档），从清爽纯白（`#ffffff`）到深度羊皮纸（`#f6efdf`）实时平滑插值，并经 `localStorage('edge-ai-warmth')` 跨页同步；正文配图舞台随浓度轻度柔和融合；深色模式下拖动滑块仅保存浅色偏好，严格保持深色不自动切回浅色。
   - 深色模式采用低蓝光暖炭黑（`#121311` / `#191b18`），通过 `localStorage('edge-ai-theme')` 跨页持久同步。
4. **锁定核心交互控件（100% 统一）**：
   - **左右抽屉按钮**：固定使用分栏侧边图标（左竖线框 `left` / 右竖线框 `right`），配悬浮自定义 tooltip（`#tip`），展开/收起状态经 `localStorage('edge-ai-drawers')` 跨页记忆，桌面端收起/展开保持阅读锚点不跑偏。
   - **字号调节（`Aa` 浮层）**：顶栏点击 `Aa` 弹出 `A− ｜ 17px ｜ A+` 气泡，按 `em` 等比同步缩放正文区**全部元素**（段落、列表、H1–H4、导语、表格、代码块、公式、Callout、折叠问答卡与图注），左右侧栏与顶栏保持稳定紧凑，字号经 `localStorage('edge-ai-fontsize')` 持久化。
   - **真全屏阅读（保留抽屉）**：点击全屏图标调用浏览器 Fullscreen API 铺满整个屏幕，**始终保留顶栏与左右抽屉**，由用户自行控制抽屉显隐，按 `Esc` 或再次点击退出全屏。
   - **矢量图放大与翻页**：正文 SVG、全景图与离线 Mermaid 架构图均以隔离 `<img>` 渲染，右上角 `28×28px` 缩放角标（`14×14px` 图标），点击大图即开 Lightbox 支持 `< 1 / N > ×` 与 `← / → / Esc`。
5. **本地服务秒退**：`serve.mjs` 在 `SIGINT` / `SIGTERM` 时立即调用 `closeIdleConnections()` + `closeAllConnections()` 断开浏览器 Keep-Alive 长连接，确保单次 `Ctrl+C` 毫秒级退出。

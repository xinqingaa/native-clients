/**
 * Single source of truth for all reader bookshelves.
 *
 * Adding / reordering / removing a shelf only requires editing SHELVES below.
 * Array order determines the home desk grid, 404 links, and server startup list.
 *
 * Supported source kinds:
 * - "readme-dir": scans a docs/<domain>/ directory + optional README.md markdown tables
 * - "curriculum": parses a curriculum markdown file (published + planned items)
 * - "manifest":   explicit list of files grouped into categories
 *
 * Supported cover.plate presets:
 * - "blueprint" | "layers" | "tree" | "chip" | "waves" | "rings"
 */

export const HOME_CONFIG = {
  title: 'Native Clients · 我的书架',
  // Leave empty to auto-generate from SHELVES names.
  subtitle: '',
};

export const SHELVES = [
  {
    id: 'architecture',
    name: '项目架构',
    homeSummary: '产品、交互、架构 ADR 与离线 Mermaid 图',
    cover: { bg: '#874824', ink: '#ffdc98', plate: 'blueprint', layers: 3 },
    eyebrow: '上游产品、交互、架构与协作规范（支持离线 Mermaid 矢量渲染）',
    heading: '项目上游规范与架构文档',
    desc: '汇总第一阶段「海港 · 原生 Android」与第二阶段「端侧 AI」全部上游产品、交互与工程架构文档。可按项目回查原型、接口边界与技术决策。',
    source: {
      kind: 'manifest',
      baseFile: 'docs/README.md',
      categories: [
        {
          id: 'arch-harbor',
          title: '一、海港 · 原生 Android',
          categoryName: '海港 · 原生 Android',
          subtitle: 'docs/android/product/ · 产品、交互与客户端工程架构',
          items: [
            { num: 'H1', slug: 'harbor-readme', file: 'docs/android/product/README.md', desc: '海港项目定位、核心协作约束与设计-架构-代码核对顺序。' },
            { num: 'H2', slug: 'harbor-product', file: 'docs/android/product/product.md', desc: '海港 5-Tab 金融行情/资讯/交易产品需求与 S1–S14 核心场景。' },
            { num: 'H3', slug: 'harbor-design', file: 'docs/android/product/design.md', desc: '视觉规范、组件状态、交互反馈与容错兜底设计契约。' },
            { num: 'H4', slug: 'harbor-architecture', file: 'docs/android/product/architecture.md', desc: '模块依赖、三层作用域、WS 状态机、冷启动 DAG 与 4 张离线渲染架构图。' },
          ],
        },
        {
          id: 'arch-edge',
          title: '二、端侧 AI · 上游规范',
          categoryName: '端侧 AI · 上游规范',
          subtitle: 'docs/edge-ai/、docs/edge-ai/guide/ 与 docs/edge-ai/product/ · 大纲、教法、开源拆解、产品与架构 ADR',
          items: [
            { num: 'E1', slug: 'edge-ai-readme', file: 'docs/edge-ai/README.md', desc: '端侧 AI 目标定位、三步联动学法与高 ROI 三阶段路线。' },
            { num: 'E2', slug: 'edge-ai-curriculum', file: 'docs/edge-ai/guide/curriculum.md', desc: '20 篇大纲（8 篇基础底座 + 12 篇场景方法论）完整范围与判断标准。' },
            { num: 'E3', slug: 'edge-ai-pedagogy', file: 'docs/edge-ai/guide/pedagogy.md', desc: '去术语墙教学方法、单篇结构规范、动画契约与卡点补学闭环。' },
            { num: 'E4', slug: 'edge-ai-open-source-study', file: 'docs/edge-ai/guide/open-source-study.md', desc: 'llama.cpp、gallery、pocketpal-ai、sherpa-onnx 四仓拆解与补丁隔离机制。' },
            { num: 'E5', slug: 'edge-ai-product', file: 'docs/edge-ai/product/product.md', desc: '离线个人多模态知识助手（语音 + 识图 + 本地问答）产品方案与拒答红线。' },
            { num: 'E6', slug: 'edge-ai-design', file: 'docs/edge-ai/product/design.md', desc: '助手信息架构、信息流转图、采集安全与出处回溯交互规范。' },
            { num: 'E7', slug: 'edge-ai-architecture', file: 'docs/edge-ai/product/architecture.md', desc: '8 条 ADR、模块依赖、问答时序、取消状态机与 4 张离线渲染架构图。' },
            { num: 'E8', slug: 'edge-ai-prototype', file: 'prototype/edge-ai/README.md', desc: '助手原型制作清单与评审条件。' },
          ],
        },
      ],
    },
  },
  {
    id: 'android',
    name: '原生 Android',
    homeSummary: '系统底座到七大架构专题 · 含 29 张矢量图',
    cover: { bg: '#243e65', ink: '#a8d4ff', plate: 'layers', layers: 5, offsetY: 25 },
    eyebrow: '第一阶段 · 已全部定稿（直接编译自 docs/android/）',
    heading: '原生 Android 架构与原理体系（10 篇 · 29 张矢量图）',
    desc: '按「先筑底闭环、再场景攻坚」两层组织：3 篇平台/语言/应用层基础底座 + 7 篇高级客户端架构专题。从进程、语言和应用骨架进入，在场景中回查机制。',
    source: {
      kind: 'readme-dir',
      dir: 'docs/android',
      readme: 'docs/android/README.md',
      badgeCell: 2,
      defaultBadge: '已定稿',
      panoramas: [
        {
          title: 'Android 开发全栈生态与架构分层全景图',
          file: 'docs/android/assets/00-panorama-android-ecosystem.svg',
        },
        {
          title: '高级 Android 客户端七大核心场景与联动全景图',
          file: 'docs/android/assets/00-panorama-seven-scenarios.svg',
        },
      ],
      categories: [
        {
          id: 'android-foundations',
          matchPrefix: '00-',
          title: '一、基础底座',
          categoryName: '基础底座',
          subtitle: '系统与工具链 → Kotlin 与协程 → 应用层开发骨架',
          detailHeadings: ['核心体系与机制', '解决什么认知断层', '配图与验证状态'],
        },
        {
          id: 'android-scenarios',
          title: '二、高级架构场景',
          categoryName: '高级架构场景',
          subtitle: '核心矛盾、成本模型、选型权衡与口述闭环排障',
          detailHeadings: ['核心体系与机制', '覆盖能力域', '配图与验证状态'],
        },
      ],
    },
  },
  {
    id: 'flutter',
    name: 'Flutter',
    homeSummary: 'Dart / 引擎底座到七大架构实战 · 纯 Markdown',
    cover: { bg: '#0d4f86', ink: '#9fd4ff', plate: 'tree', layers: 4 },
    eyebrow: '跨端客户端 · 已完整沉淀（直接编译自 docs/flutter/）',
    heading: 'Flutter 知识体系与架构实战（10 篇 · 纯 Markdown）',
    desc: '按「3 篇基础底座 + 7 篇问题导向架构实战」组织：先打穿 Dart 运行时与并发、Flutter 引擎与渲染交互、状态管理与工程交付，再围绕实时行情、跨语言通信、高频渲染、交易交互、启动包体、端侧监控与 AI 原型交付讲透成本拐点与排障闭环。',
    source: {
      kind: 'readme-dir',
      dir: 'docs/flutter',
      readme: 'docs/flutter/README.md',
      defaultBadge: '已定稿',
      categories: [
        {
          id: 'flutter-foundations',
          matchPrefix: '00-',
          title: '一、基础底座',
          categoryName: '基础底座',
          subtitle: 'Dart 语言与并发 → 引擎与渲染交互 → 状态管理与工程底座',
          detailHeadings: ['核心底层机理', '解决什么认知断层'],
        },
        {
          id: 'flutter-scenarios',
          title: '二、架构实战',
          categoryName: '架构实战',
          subtitle: '实时性、跨语言、渲染、交易、交付、监控与 AI 原型',
          detailHeadings: ['核心工程问题', '核心机制、边界与排障重心'],
        },
      ],
    },
  },
  {
    id: 'edge-ai',
    name: '端侧 AI',
    homeSummary: '推理基础底座、开源二开与端侧方法论',
    cover: { bg: '#103f40', ink: '#9ee6cd', plate: 'chip', layers: 3 },
    eyebrow: '第二阶段 · 当前活跃主线（8 篇基础底座 + 12 篇核心场景方法论）',
    heading: 'Android 端侧 AI 体系与交互教材（20 篇）',
    desc: '围绕 llama.cpp 主引擎、成熟开源项目拆解与 Android 离线多模态知识助手落地，先用小数字与交互动画打穿推理黑盒，再用 12 篇场景方法论建立端侧真机工程掌控力。',
    widgetsDir: 'docs/edge-ai/widgets',
    source: {
      kind: 'curriculum',
      curriculumFile: 'docs/edge-ai/guide/curriculum.md',
      articlesDir: 'docs/edge-ai',
      stopHeadingMatch: /^##\s+五、/,
      sections: [
        {
          id: 'edge-foundations',
          headingMatch: /^##\s+三、/,
          title: '一、基础底座',
          categoryName: '基础底座',
          subtitle: '00-1 至 00-8 · 去术语墙，小数字与动画打通推理黑盒',
          descMode: 'full',
          detailColumns: [
            { cell: 1, heading: '必须讲透的底层机制' },
            { cell: 2, heading: '动手观察与小实验' },
            { cell: 3, heading: '读完后能独立判断' },
          ],
        },
        {
          id: 'edge-scenarios',
          headingMatch: /^##\s+四、/,
          title: '二、核心场景方法论',
          categoryName: '核心场景方法论',
          subtitle: '01 至 12 · 开源拆解、多模态与检索、生存治理与端云协同',
          descMode: 'first-clause',
          detailColumns: [
            { cell: 0, heading: '核心方法论与架构分野' },
            { cell: 1, heading: '开源二开与动手验证' },
            { cell: 2, heading: '读完后能独立做到' },
          ],
        },
      ],
    },
  },
];

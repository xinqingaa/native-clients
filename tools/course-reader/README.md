# 课程制作接口

阅读直接打开[地图](../../courses/edge-ai/index.html)，无服务器或运行时依赖。制作使用 Node.js 标准库，从仓库根目录执行以下命令。

```sh
node tools/course-reader/build.mjs
node tools/course-reader/build.mjs --check
```

第一条按内容差异写入产物，第二条只检查。提交时源和产物一起核对。生成器拒绝缺失前置、错误顺序、未登记目录和孤立产物。不会自动删除文件。锚点是稳定标识，调整阅读顺序时保留原链接。

## 新增专题

1. 读取[大纲](../../docs/edge-ai/curriculum.md)中的阶段、问题及四列表格。阶段标题使用中文序数和顿号，三级标题写学习问题，表格依次为专题链接、机制、观察和判断。每阶段用加粗的“阶段实践”收尾。地图与抽屉从此处生成。专题链接指向地图锚点，例如 `../../courses/edge-ai/index.html#A01`。字母代表所属阶段，数字只用于唯一定位。直接依赖在[前置关系](source/prerequisites.json)中登记，须指向大纲中更早的专题。
2. 在 tools/course-reader/source/专题标识 下维护下表四个文件，参考 [A10](source/A10)。试制内容增加 sample 标记，通过审核后移除。没有源目录时只显示大纲。正式产物写入 `courses/edge-ai/lessons/`。
3. 运行生成与检查。用浏览器直接打开地图和新篇，按[制作清单](../../.agents/skills/edge-ai-learning/SKILL.md)复验。公共改动只修改 reader.html 或 map.html。单篇带走可以离线学习，跨篇导航需保留地图和 lessons 的相对位置。

| 源 | 约定 |
| --- | --- |
| read.html | 正文片段。首个结构节点 id 为 intro。标题使用 {{title}}。结构节点必须同时给唯一 id 和 data-name |
| lab.html | 实验片段。与正文共享文档，ID 不重复。figure 和 .box 作为次级结构 |
| lesson.css | 专属图解和窄屏规则。复用模板变量和通用组件，避免覆盖导航 |
| lesson.js | 只放章节计算、绑定和 const quiz。每题依次为短名、提问、三个选项、正确下标、解释、对应三条提示、回看节点 ID |

通用函数 bindSteps(总步数, 初始步, 绘制函数) 使用从 1 开始的步数，回调收到当前步、是否过渡，返回可暂停并跳到指定步的函数。控件使用 prev、next、play、step、stepNo、reset。bindInputs(控件 ID 数组, 默认值数组, 计算函数) 按顺序传入数值，defaults 按钮恢复原值。两者按需使用。自定义播放接入 pauseLesson，切页和后台自动暂停。脚本仅用于仓库内可信教学源，禁用远程运行依赖。

# 开发、拆解与学习工作流

开始任何任务前，先检查工作区与 Git 状态，确认已有改动、用户实际诉求与本次授权边界，并按 [SPEC.md](SPEC.md#一单次任务开工前五项明确防范围漂移) 明确开工五项。长期原则见 [AGENTS.md](AGENTS.md)。

---

## 一、从一次新对话接续

先读[仓库首页](README.md)，按本次请求选择领域。用户只说“继续”时，优先接续对话中已明确的任务，再看领域索引的断点。明确暂停的任务等用户指定恢复，不能根据教材篇数推断学习位置。

| 任务类型 | 第一步做什么 |
| --- | --- |
| **维护 Flutter 正文或复盘案例** | 从 [Flutter 按问题速查](docs/flutter/README.md#按问题速查)找到相关篇目，区分框架机制与项目选择 |
| **维护 Android 原理** | 从 [Android 索引](docs/android/README.md)定位正文、配图与相关平台机制 |
| **继续学习端侧 AI** | 先看[学习指南的当前进度](docs/edge-ai/README.md#edge-study-status)，尊重明确记录的暂停安排。恢复后从上次独立完成的步骤或记录的断点接起；无记录时从指定主题或 `00-1` 切入，不强制从头考试；学习者要求跳题时只补齐该题真正需要的前提 |
| **制作或修订端侧 AI 教材** | 核对 [20 篇大纲](docs/edge-ai/guide/curriculum.md) 目标篇目与相邻衔接，遵循 [教学方法](docs/edge-ai/guide/pedagogy.md) 与 [端侧 AI Skill](.agents/skills/edge-ai-learning/SKILL.md) |
| **开源项目拆解与二开实验** | 核对 [开源拆解手册](docs/edge-ai/guide/open-source-study.md) 中的目标仓库、固定 Commit 与待验证现象；克隆/拉取/下载模型前先确认授权 |
| **设计或开发自研助手** | 先核对前置开源实验结论，再评审 [产品](docs/edge-ai/product/product.md)、[交互](docs/edge-ai/product/design.md)、[原型](prototype/edge-ai/README.md) 与 [架构](docs/edge-ai/product/architecture.md) 中的关键 ADR |
| **复盘或维护海港（Android）** | 直接进入 [海港协作流程](docs/android/product/README.md) 与 [Android 原理索引](docs/android/README.md)，无需联动端侧 AI |

---

## 二、通用文档维护

1. 从[知识地图](docs/README.md)确定内容归属，先核对原文与引用依据。只改链接或目录时，保留已定稿正文和既有读码入口。
2. 篇目变化先更新领域索引。跨领域查询路径变化再改知识地图，仓库定位或入口变化再改首页。工程操作与实测数据写回对应工程。
3. 检查受影响的链接与锚点，涉及阅读器内容时运行 `./read.sh check`。变更书架注册时按 [AGENTS.md](AGENTS.md) 的书架流程处理。

## 三、Flutter 体系维护与案例复盘

从一个可观察问题出发，例如回到行情页后旧数据覆盖新报价。先找出异步返回顺序与状态写入点，再解释项目采用的方案、成本和失效条件。涉及具体案例时标清适用前提，区分已有证据与建议的验证步骤。按[领域写作约定](docs/flutter/README.md)检查术语、正文格式及文末回查链接。

## 四、Android 原理与海港工程维护

- **平台原理**　核对机制成立的版本与生命周期条件，检查正文、图中时序与文末回查入口是否一致。需要改图时遵循[写作与制图规范](.agents/skills/tech-article-and-svg/SKILL.md)。
- **海港工程**　按[协作流程](docs/android/product/README.md)核对产品、架构和原型。通过[读码指南](kotlin-app/docs/code-reading-and-review.md)定位状态与资源所有者，按[调试手册](kotlin-app/docs/modify-and-debug.md)复现、修改并回归，记录实际验证范围。

---

## 五、制作或修订一篇端侧 AI 教材

1. **锚定困惑与边界**：通读 [20 篇大纲](docs/edge-ai/guide/curriculum.md) 目标篇目及相邻篇目，明确读者读完要改变哪一个判断、本篇接住上篇哪个问题、哪些细节留给后篇。
2. **正文先行（Text-First）**：先完成可连续读通、满足「口述可闭环」尺度的正文与算例——基础篇（`00-1`–`00-8`）按 6 步备课闭环先立现象与小数字手算，场景篇（`01`–`12`）按动态「总-分-总」写透核心矛盾、云/桌/端架构分野与排障证据链。正文保持沉浸零内联软链，回查与源码锚点沉底。
3. **视觉与动画后置（Visual-Last）**：正文定稿后再制作静态图解与交互动画，保证数据同源、独立复算、可控可逆与舞台零抖动。
4. **强制校验与补学闭环**：按 [端侧 AI Skill](.agents/skills/edge-ai-learning/SKILL.md) 完成数值复算、源码/实测核对、离线多视口截图目检与断链检查。学习者反馈卡点时，按 [补学流程](docs/edge-ai/guide/pedagogy.md#理解困难时) 定位最早断点并换条件复验。

---

## 六、开源项目拆解与二开调试流程

面向 `llama.cpp`（主站）及 `gallery` / `pocketpal-ai` / `sherpa-onnx` 的学习与二开，严格按四步推进：

1. **固定起点与原版基线**：获授权后克隆至 `edge-ai/upstream/<repo>`，锁定 Commit/Tag，先在不改代码的情况下构建并跑通原版，在 `edge-ai/labs/<lab>/README.md` 记录仓库地址、Commit、构建命令、机型、模型清单与基线现象。
2. **独立分支植入调试与评测入口**：切出本地二开分支（如 `exp/android-bench`），沿一条具体调用链（加载、推理、KV 复用、取消排空或内存/热状态监控）植入最小观测与故障注入入口，先用请求标记区分不同成因，再做改动。
3. **单变量对照验证**：固定机型、构建、输入与冷热定义，每次只改变一个变量（如 `Q4_0` vs `Q4_K_M`、线程数、CPU vs GPU、开/关 GBNF 约束解码），保留重复观测、分位数与失败样本。
4. **补丁化沉淀**：将二开改动导出为干净 `.patch` 与复现命令存入 `edge-ai/labs/<lab>/`，脱敏真机报告存入 `edge-ai/benchmarks/`，并更新 [开源拆解手册](docs/edge-ai/guide/open-source-study.md) 的真实源码锚点与结论。

---

## 七、轻录 SnapNote 评审与工程建设

1. **前置架构拍板与原型过关**：凡影响全局的决策（进程边界、多模型内存驻留、检索拐点、OCR/VLM 策略、跨端协作契约），先输出可比较方案、代价与推翻条件由学习者拍板；页面编码前必须在 [prototype/edge-ai/](prototype/edge-ai/README.md) 复核已有可点击原型并过 6 项评审门禁。
2. **最小垂直切片推进**：优先打通最小离线可观测闭环（模型加载 → 可取消推理 → 录音或拍图 → 轻量检索与有据问答 → 物理隔离 Debug 五维面板），再逐项加固中断恢复、删除传播、模型原子切换与热节流治理。
3. **同步工程内导读（可 Review 闭环）**：每次代码改动同步更新 `edge-ai/assistant-app/README.md` 与 `docs/` 的模块地图、修改落点、Native/JNI 调试与压测复现手册，并在交付说明提供精简 Review 导览。

---

## 八、收尾与交接

每次收口前统一核对：
- 改动限定在本次授权范围，未夹带上游源码、模型权重、私人素材或无关改动；
- 所有相对路径链接与 `#anchor` 有效，无外部私有仓库绝对路径，状态标注诚实；
- 按 [SPEC.md](SPEC.md) 分三维度汇报任务交付、工程验证（含未测缺口）与学习者掌控度。未经明确要求不自动提交或推送。

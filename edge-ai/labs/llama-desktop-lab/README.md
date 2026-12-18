# `llama-desktop-lab`｜`00-7` 桌面命令行基线与跨机复现实验

本目录沉淀 `00-7`（以及后续 `00-8` / `01`）面向 **`ggml-org/llama.cpp`** 的桌面基线观测记录、零依赖 `.gguf` 检查脚本与复现命令。所有第三方源码（`edge-ai/upstream/`）与模型权重（`edge-ai/models/*.gguf`）均不入 Git；换到新电脑后只需通过仓库根目录一键脚本即可恢复完全一致的环境。

---

## 一、固定版本与环境快照

| 项目 | 固定取值（受 Git 跟踪） |
| :--- | :--- |
| **上游仓库** | `https://github.com/ggml-org/llama.cpp.git` |
| **锁定 Commit** | `3ea58b1`（完整前缀 `3ea58b123`，build `b13448`） |
| **锁定配置位置** | [edge-ai/upstream.lock.json](../../upstream.lock.json) |
| **测试模型（公开元数据）** | `qwen2.5-0.5b-instruct-q4_k_m.gguf`（`491,400,032 B` / `468.64 MiB`，Apache-2.0，SHA-256 见 [manifest.json](../../models/manifest.json)） |
| **首次实测环境** | macOS arm64（Apple M4），`AppleClang 21.0.0`，CMake Release 构建 `llama-cli` + `llama-bench` |
| **是否涉及二开** | **否**（`00-7` / `00-8` / `01` 仅跑原版锁定 Commit 与只读源码拆解；Android 二开与 `.patch` 从 `03` 起沉淀至 `edge-ai/labs/llama-android-lab/`） |

---

## 二、换电脑一键复现命令

在新机器 `git pull` 后，在仓库根目录执行：

```sh
# 1. 先核对当前机器与 Git 锁定状态的差异（只读）
./edge-ai/sync.sh --status

# 2. 按 upstream.lock.json 隔离克隆 llama.cpp@3ea58b1 并编译桌面 llama-cli / llama-bench
./edge-ai/sync.sh --upstream --build-host

# 3. 按 models/manifest.json 下载测试模型并强校验字节数与 SHA-256（可用 HF_ENDPOINT 覆盖镜像）
./edge-ai/sync.sh --models

# 4. 复核全绿且主仓 Git 零污染
./edge-ai/sync.sh --status
```

---

## 三、`00-7` 实测基线数据（本机真实运行记录）

### 1. 零依赖扫描 `.gguf` 四段布局（[inspect_gguf.py](inspect_gguf.py)）

`llama.cpp` 自带的 `gguf-py/gguf/scripts/gguf_dump.py` 依赖 `numpy`；为保证任何一台新电脑无需安装第三方 Python 包即可验真，本目录提供零外部依赖脚本 `inspect_gguf.py`（若本机已装 `numpy`，也可直接运行 `PYTHONPATH=edge-ai/upstream/llama.cpp/gguf-py python3 edge-ai/upstream/llama.cpp/gguf-py/gguf/scripts/gguf_dump.py ...`）：

```sh
python3 edge-ai/labs/llama-desktop-lab/inspect_gguf.py edge-ai/models/qwen2.5-0.5b-instruct-q4_k_m.gguf 10
```

**实测关键输出摘录**：
- **① 文件头**：`magic = b'GGUF'`、`version = 3`、`n_tensors = 291`、`n_kv = 26`、`file_size = 491,400,032 B (468.64 MiB)`
- **② 核心结构元数据**：
  - `general.architecture = 'qwen2'`、`general.size_label = '630M'`
  - `qwen2.block_count = 24`（层数 `L`）、`qwen2.embedding_length = 896`（隐藏维 `D`）
  - `qwen2.attention.head_count = 14`（Q 头数，每头维度 `896 ÷ 14 = 64`）、`qwen2.attention.head_count_kv = 2`（KV 头数，**7:1 GQA**）
  - `tokenizer.ggml.tokens = <array[151936]>`
- **③→④ 对齐与数据区起点**：
  - 目录结束偏移 `5,947,741 B (5.67 MiB)` → 按 `alignment = 32 B` 补零 **`3 B`** → 数据区起点 **`5,947,744 B`**（前 3 段仅占 **1.21%**，第 ④ 段权重数据占 **98.79%**）。
- **③ 张量目录与维度验证**：
  - `blk.0.attn_q.weight`：`shape=(896, 896)`，`type=Q5_0`
  - `blk.0.attn_k.weight`：`shape=(896, 128)`（`2 KV头 × 64 = 128`），`type=Q5_0`，`data_off=247,810,816 B`
  - `blk.0.attn_v.weight`：`shape=(896, 128)`，`type=Q8_0`，`data_off=248,997,632 B`
  - `output.weight`（`Q8_0`，~144.6 MB）+ `token_embd.weight`（`Q5_0`，~93.6 MB）合计 ~238.2 MB，解释了小参数模型 `Q4_K_M` 实测平均位宽偏高（`6.16 BPW`）的原因。

### 2. `llama-cli` 启动加载、`mmap` 与 KV-Cache 对账（CPU 模式）

```sh
./edge-ai/upstream/llama.cpp/build/bin/llama-cli \
  -m edge-ai/models/qwen2.5-0.5b-instruct-q4_k_m.gguf \
  -ngl 0 -c 2048 -p "你好" -n 8 --single-turn -v
```

**实测关键日志与 `00-5` 公式精确对账**：
- `print_info: file format = GGUF V3 (latest)` / `file type = Q4_K - Medium` / `file size = 462.96 MiB (6.16 BPW)`
- `load_tensors: loading model tensors... (load_mode = mmap)` → 权重通过 `mmap` 映射（其中部分适配 CPU 指令集的权重经 `CPU_REPACK` 重排为 `208.30 MiB`，其余保持 `CPU_Mapped`）
- `llama_kv_cache: CPU KV buffer size = 24.00 MiB` → 与 `00-5` 公式完全吻合：
  `2 (K&V) × 24 层 × 2 KV头 × 64 头维 × 2 字节 (FP16) × 2,048 Token = 25,165,824 B = 24.00 MiB`
- `sched_reserve: CPU compute buffer size = 39.27 MiB`（临时计算工作区）
- `llama_context: CPU output buffer size = 0.58 MiB`（Logits 缓冲）

### 3. `llama-bench` 桌面冒烟验证（Apple M4，`-ngl 0 -p 64 -n 16 -r 1`）

```sh
./edge-ai/upstream/llama.cpp/build/bin/llama-bench \
  -m edge-ai/models/qwen2.5-0.5b-instruct-q4_k_m.gguf \
  -ngl 0 -p 64 -n 16 -r 1 -t 1,2,4,8
```

| 线程数 | `pp64`（Prefill, t/s） | `tg16`（Decode, t/s） | 观察提示 |
| :---: | :---: | :---: | :--- |
| 1 | `401.33` | `79.90` | 单核基线 |
| 2 | `632.76` | `120.97` | 近似线性扩展 |
| 4 | `756.11` | `159.76` | 性能核（P-core）吃满拐点 |
| 8 | `381.03` | `184.88` | **线程翻倍后 `pp64` 反而腰斩**（跨核调度与同步开销压倒算力收益——`00-8` 将在 Android 真机大小核上深入拆解） |

> 以上为 Apple M4 桌面冒烟数据（单次采样 `-r 1`），仅用于验证构建产物可用与观察现象方向，绝不代表 Android 手机实测性能。

---

## 四、`00-7` 个人实操核对清单

- [ ] 运行 `./edge-ai/sync.sh --status` 确认本机环境全绿且主仓 Git 干净
- [ ] 运行 `inspect_gguf.py`，亲眼指认 `GGUF` 魔数、32B 对齐补零与 `blk.0.attn_k.weight` 偏移
- [ ] 运行 `llama-cli -ngl 0 -c 2048 ... -v`，把 `CPU KV buffer size = 24.00 MiB` 与 `00-5` 手算值对上
- [ ] 在本地 `edge-ai/upstream/llama.cpp` 按关键词点读 `gguf.h`、`llama-cpp.h`、`ggml.h`
- [ ] 在手机 `PocketPal AI` 上验证 `mmap` 开关与 `adb shell dumpsys meminfo` 真实内存行

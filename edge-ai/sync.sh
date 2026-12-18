#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"
LOCK_FILE="${SCRIPT_DIR}/upstream.lock.json"
MANIFEST_FILE="${SCRIPT_DIR}/models/manifest.json"
UPSTREAM_DIR="${SCRIPT_DIR}/upstream"
MODELS_DIR="${SCRIPT_DIR}/models"

usage() {
  cat <<'EOF'
用法: ./edge-ai/sync.sh [选项...]

将受 Git 跟踪的锁定配置（upstream.lock.json + models/manifest.json）同步到本机磁盘。
换电脑后先 git pull，再运行本脚本即可一键核对或恢复一致的本地源码、编译产物与测试模型。

选项:
  --status       对照 Git 锁定状态与本机磁盘真实状态（默认动作，只读不改文件）
  --upstream     按 upstream.lock.json 克隆已启用上游、锁定 Commit 并重放补丁
  --build-host   按 upstream.lock.json 编译桌面命令行目标（如 llama-cli / llama-bench）
  --models       按 models/manifest.json 下载已启用模型并强校验 SHA-256（支持断点续传）
  --all          依次执行 --upstream、--build-host、--models 与 --status
  -h, --help     显示帮助

环境变量:
  HF_ENDPOINT    可选覆盖 HuggingFace 域名（例如 HF_ENDPOINT=https://hf-mirror.com）
EOF
}

sha256_file() {
  local file="$1"
  if command -v shasum >/dev/null 2>&1; then
    shasum -a 256 "$file" | awk '{print $1}'
  elif command -v sha256sum >/dev/null 2>&1; then
    sha256sum "$file" | awk '{print $1}'
  else
    python3 -c 'import hashlib, sys; h=hashlib.sha256(); f=open(sys.argv[1],"rb"); [h.update(c) for c in iter(lambda: f.read(1048576), b"")]; print(h.hexdigest())' "$file"
  fi
}

file_size_bytes() {
  local file="$1"
  python3 -c 'import os, sys; print(os.path.getsize(sys.argv[1]))' "$file"
}

cpu_jobs() {
  if command -v nproc >/dev/null 2>&1; then
    nproc
  elif command -v sysctl >/dev/null 2>&1; then
    sysctl -n hw.ncpu
  else
    echo 4
  fi
}

do_status() {
  python3 - "$REPO_ROOT" "$LOCK_FILE" "$MANIFEST_FILE" <<'PY'
import hashlib, json, os, subprocess, sys

repo_root, lock_path, manifest_path = sys.argv[1:4]
edge_dir = os.path.join(repo_root, "edge-ai")
upstream_dir = os.path.join(edge_dir, "upstream")
models_dir = os.path.join(edge_dir, "models")

def run_git(cwd, *args):
    r = subprocess.run(["git", "-C", cwd, *args], capture_output=True, text=True)
    return r.returncode, r.stdout.strip(), r.stderr.strip()

def sha256_of(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()

print("=== 1. 上游仓库状态（edge-ai/upstream.lock.json vs 本机磁盘）===")
with open(lock_path, "r", encoding="utf-8") as f:
    lock = json.load(f)

missing_any = False
for repo in lock.get("repos", []):
    name = repo["name"]
    enabled = repo.get("enabled", False)
    stage = repo.get("stage", "-")
    pinned = repo.get("pinnedCommit", "")
    rdir = os.path.join(upstream_dir, name)
    if not enabled:
        print(f"  [未启用] {name:14s} (计划阶段: {stage})")
        continue
    if not os.path.isdir(os.path.join(rdir, ".git")):
        print(f"  [缺失]   {name:14s} 期望@{pinned} (阶段 {stage}) -> 运行 ./edge-ai/sync.sh --upstream")
        missing_any = True
        continue
    rc, head, _ = run_git(rdir, "rev-parse", "--short", "HEAD")
    _, full_head, _ = run_git(rdir, "rev-parse", "HEAD")
    _, dirty, _ = run_git(rdir, "status", "--porcelain")
    commit_ok = (rc == 0 and (head == pinned or full_head.startswith(pinned)))
    patches = repo.get("patches") or []
    dirty_tag = "工作区有未提交改动" if dirty else "工作区干净"
    if commit_ok and not dirty:
        print(f"  [就绪]   {name:14s} HEAD={head} == 锁定@{pinned} ({dirty_tag})")
    elif patches and not dirty:
        print(f"  [分支]   {name:14s} HEAD={head} (基线@{pinned}, 含 {len(patches)} 个补丁, {dirty_tag})")
    else:
        print(f"  [偏差]   {name:14s} HEAD={head} != 锁定@{pinned} ({dirty_tag})")
        missing_any = True

    targets = repo.get("hostBuildTargets") or []
    if targets:
        missing_bins = []
        for t in targets:
            bin_path = os.path.join(rdir, "build", "bin", t)
            if not (os.path.isfile(bin_path) and os.access(bin_path, os.X_OK)):
                missing_bins.append(t)
        if not missing_bins:
            print(f"           └─ 桌面产物: [就绪] {', '.join(targets)}")
        else:
            print(f"           └─ 桌面产物: [缺失] {', '.join(missing_bins)} -> 运行 ./edge-ai/sync.sh --build-host")
            missing_any = True

print("\n=== 2. 测试模型状态（edge-ai/models/manifest.json vs 本机磁盘）===")
with open(manifest_path, "r", encoding="utf-8") as f:
    manifest = json.load(f)

for m in manifest.get("models", []):
    mid = m["id"]
    if not m.get("enabled", True):
        print(f"  [未启用] {mid}")
        continue
    fname = m["filename"]
    fpath = os.path.join(models_dir, fname)
    expected_size = m.get("sizeBytes", 0)
    expected_sha = m.get("sha256", "")
    if not os.path.isfile(fpath):
        print(f"  [缺失]   {fname} ({expected_size / (1024*1024):.1f} MiB) -> 运行 ./edge-ai/sync.sh --models")
        missing_any = True
        continue
    actual_size = os.path.getsize(fpath)
    actual_sha = sha256_of(fpath)
    if (not expected_size or actual_size == expected_size) and (not expected_sha or actual_sha == expected_sha):
        print(f"  [就绪]   {fname} ({actual_size / (1024*1024):.1f} MiB, SHA-256 校验通过)")
    else:
        print(f"  [损坏]   {fname} size={actual_size} (期望 {expected_size}), sha256={actual_sha[:12]}... (期望 {expected_sha[:12]}...)")
        missing_any = True

print("\n=== 3. 主仓 Git 隔离卫生检查 ===")
rc, out, _ = run_git(repo_root, "status", "--porcelain", "--", "edge-ai/upstream", "edge-ai/models")
leaks = [line for line in out.splitlines() if line and not line.endswith("manifest.json") and not line.endswith("manifest.example.json") and not line.endswith(".gitkeep")]
if not leaks:
    print("  [干净]   上游源码与模型权重均未泄漏至主仓 Git")
else:
    print("  [警告]   检测到疑似未忽略文件:")
    for l in leaks:
        print(f"           {l}")
    missing_any = True

sys.exit(0 if not missing_any else 0)
PY
}

do_upstream() {
  python3 - "$LOCK_FILE" <<'PY' | while IFS=$'\t' read -r name url commit branch patches_csv; do
import json, sys
with open(sys.argv[1], "r", encoding="utf-8") as f:
    lock = json.load(f)
for r in lock.get("repos", []):
    if not r.get("enabled", False):
        continue
    patches = ",".join(r.get("patches") or [])
    print(f"{r['name']}\t{r['url']}\t{r.get('pinnedCommit','')}\t{r.get('branch','')}\t{patches}")
PY
    local rdir="${UPSTREAM_DIR}/${name}"
    if [[ ! -d "${rdir}/.git" ]]; then
      echo "[upstream] 隔离克隆（按需拉取大对象）${name} -> ${rdir}"
      git clone --filter=blob:none "${url}" "${rdir}"
    else
      echo "[upstream] 已存在 ${rdir}"
    fi

    if [[ -n "$(git -C "${rdir}" status --porcelain)" ]]; then
      echo "[错误] ${rdir} 工作区存在未提交改动，已中止自动切换以防覆盖；请先导出 .patch 或清理后再执行。" >&2
      exit 1
    fi

    if [[ -n "${commit}" ]]; then
      if ! git -C "${rdir}" cat-file -e "${commit}^{commit}" 2>/dev/null; then
        echo "[upstream] 本地缺少提交 ${commit}，执行 git fetch origin..."
        git -C "${rdir}" fetch origin
      fi

      if [[ -n "${patches_csv}" ]]; then
        local target_branch="${branch:-exp/local-replay}"
        echo "[upstream] 基于 ${commit} 创建/重置分支 ${target_branch} 并重放补丁..."
        git -C "${rdir}" checkout -B "${target_branch}" "${commit}"
        IFS=',' read -r -a patch_arr <<< "${patches_csv}"
        for p in "${patch_arr[@]}"; do
          [[ -z "${p}" ]] && continue
          local pfile="${REPO_ROOT}/${p}"
          echo "[upstream] 应用补丁: ${p}"
          git -C "${rdir}" apply "${pfile}"
        done
      else
        echo "[upstream] 锁定检出 ${name}@${commit}"
        git -C "${rdir}" checkout --detach "${commit}"
      fi
    fi
  done
}

do_build_host() {
  local jobs
  jobs="$(cpu_jobs)"
  python3 - "$LOCK_FILE" <<'PY' | while IFS=$'\t' read -r name targets_space; do
import json, sys
with open(sys.argv[1], "r", encoding="utf-8") as f:
    lock = json.load(f)
for r in lock.get("repos", []):
    if not r.get("enabled", False):
        continue
    targets = r.get("hostBuildTargets") or []
    if targets:
        print(f"{r['name']}\t{' '.join(targets)}")
PY
    local rdir="${UPSTREAM_DIR}/${name}"
    if [[ ! -d "${rdir}/.git" ]]; then
      echo "[错误] 缺少上游目录 ${rdir}，请先执行 ./edge-ai/sync.sh --upstream" >&2
      exit 1
    fi
    echo "[build-host] 配置并编译 ${name} 目标: ${targets_space} (jobs=${jobs})"
    cmake -S "${rdir}" -B "${rdir}/build" -DCMAKE_BUILD_TYPE=Release
    # shellcheck disable=SC2086
    cmake --build "${rdir}/build" --config Release --target ${targets_space} -j "${jobs}"
    echo "[build-host] 完成: ${rdir}/build/bin/"
  done
}

do_models() {
  mkdir -p "${MODELS_DIR}"
  python3 - "$MANIFEST_FILE" <<'PY' | while IFS=$'\t' read -r mid fname url size_bytes sha256; do
import json, sys
with open(sys.argv[1], "r", encoding="utf-8") as f:
    m = json.load(f)
for item in m.get("models", []):
    if not item.get("enabled", True):
        continue
    print(f"{item['id']}\t{item['filename']}\t{item['sourceUrl']}\t{item.get('sizeBytes', 0)}\t{item.get('sha256', '')}")
PY
    local dest="${MODELS_DIR}/${fname}"
    local part="${dest}.part"

    if [[ -f "${dest}" ]]; then
      local cur_sha
      cur_sha="$(sha256_file "${dest}")"
      if [[ -z "${sha256}" || "${cur_sha}" == "${sha256}" ]]; then
        echo "[models] [已就绪] ${fname} (SHA-256 校验通过)"
        continue
      else
        echo "[models] 本地文件校验不匹配，移除损坏文件后重下: ${fname}"
        rm -f "${dest}"
      fi
    fi

    local dl_url="${url}"
    if [[ -n "${HF_ENDPOINT:-}" ]]; then
      dl_url="${url/https:\/\/huggingface.co/${HF_ENDPOINT%/}}"
    fi

    echo "[models] 下载 ${mid} -> ${part}"
    echo "         来源: ${dl_url}"
    curl -fL --retry 3 --retry-delay 2 --continue-at - -o "${part}" "${dl_url}"

    local actual_size actual_sha
    actual_size="$(file_size_bytes "${part}")"
    if [[ "${size_bytes}" != "0" && "${actual_size}" != "${size_bytes}" ]]; then
      echo "[错误] 体积不匹配: 实际 ${actual_size} B != 期望 ${size_bytes} B（保留 ${part} 以便排查）" >&2
      exit 1
    fi

    actual_sha="$(sha256_file "${part}")"
    if [[ -n "${sha256}" && "${actual_sha}" != "${sha256}" ]]; then
      echo "[错误] SHA-256 校验失败: 实际 ${actual_sha} != 期望 ${sha256}（已删除损坏暂存包）" >&2
      rm -f "${part}"
      exit 1
    fi

    mv "${part}" "${dest}"
    echo "[models] [原子切换完成] ${fname} (${actual_size} B, SHA-256=${actual_sha:0:12}...)"
  done
}

if [[ $# -eq 0 ]]; then
  do_status
  exit 0
fi

RUN_STATUS=0
RUN_UPSTREAM=0
RUN_BUILD_HOST=0
RUN_MODELS=0

for arg in "$@"; do
  case "$arg" in
    --status) RUN_STATUS=1 ;;
    --upstream) RUN_UPSTREAM=1 ;;
    --build-host) RUN_BUILD_HOST=1 ;;
    --models) RUN_MODELS=1 ;;
    --all)
      RUN_UPSTREAM=1
      RUN_BUILD_HOST=1
      RUN_MODELS=1
      RUN_STATUS=1
      ;;
    -h|--help)
      usage
      exit 0
      ;;
    *)
      echo "未知选项: $arg" >&2
      usage >&2
      exit 1
      ;;
  esac
done

if [[ "${RUN_UPSTREAM}" -eq 1 ]]; then do_upstream; fi
if [[ "${RUN_BUILD_HOST}" -eq 1 ]]; then do_build_host; fi
if [[ "${RUN_MODELS}" -eq 1 ]]; then do_models; fi
if [[ "${RUN_STATUS}" -eq 1 ]]; then do_status; fi

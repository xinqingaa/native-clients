#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PORT="${READER_PORT:-4173}"
CMD="${1:-serve}"

open_url() {
  local target="$1"
  if command -v open >/dev/null 2>&1; then
    open "$target" >/dev/null 2>&1 || true
  elif command -v xdg-open >/dev/null 2>&1; then
    xdg-open "$target" >/dev/null 2>&1 || true
  fi
}

case "$CMD" in
  serve|"")
    URL="http://127.0.0.1:${PORT}/"
    if command -v lsof >/dev/null 2>&1 && lsof -iTCP:"${PORT}" -sTCP:LISTEN -P -n >/dev/null 2>&1; then
      echo "[read.sh] 检测到 127.0.0.1:${PORT} 已有服务在运行，直接打开：${URL}"
      open_url "$URL"
      exit 0
    fi
    (
      sleep 0.45
      open_url "$URL"
    ) </dev/null >/dev/null 2>&1 &
    exec node "${ROOT_DIR}/tools/reader/serve.mjs"
    ;;
  build)
    node "${ROOT_DIR}/tools/reader/build.mjs"
    OUT="${ROOT_DIR}/dist/reader/index.html"
    echo "[read.sh] 已导出极致压缩离线版：${OUT}"
    open_url "$OUT"
    ;;
  check)
    exec node "${ROOT_DIR}/tools/reader/build.mjs" --check
    ;;
  -h|--help|help)
    cat <<'EOF'
用法：
  ./read.sh          启动本地实时阅读器 (http://127.0.0.1:4173/) 并打开引导首页（按 Ctrl+C 立即退出）
  ./read.sh build    构建极致压缩的离线静态 HTML 至 dist/reader/（已被 Git 忽略）并打开引导首页
  ./read.sh check    全量编译与语法校验（零占位符、零重复 ID、JS 语法校验、零未渲染粗体）

可选环境变量：
  READER_PORT=4174 ./read.sh    自定义本地端口（默认 4173）
EOF
    ;;
  *)
    echo "[read.sh] 未知命令: $CMD（运行 ./read.sh --help 查看用法）" >&2
    exit 1
    ;;
esac

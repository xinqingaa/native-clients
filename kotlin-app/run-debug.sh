#!/usr/bin/env bash
set -euo pipefail

app_dir=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
app_id=dev.nativeclients.harbor.debug
activity="$app_id/dev.nativeclients.harbor.ui.MainActivity"
mode=run
wait_for_debugger=false
serial=
port=4317

usage() {
    printf '%s\n' '用法：run-debug.sh [--prepare | --restart | --stop | --logs]' \
        '                   [--wait-for-debugger] [--serial <设备序列号>]' \
        '默认准备 mock 和 ADB 转发，构建、安装并打开海港 Debug 版。' \
        '--prepare  只准备 mock 和 ADB 转发，之后可从 Android Studio 点 Run 或 Debug。' \
        '--restart  重启已安装的 Debug 版，跳过构建和安装。' \
        '--stop     停止设备上的 Debug App。' \
        '--logs     持续查看当前 App 进程的 Logcat，Ctrl+C 退出。' \
        '--wait-for-debugger  启动或重启时，等待 JDWP 调试器附加。'
}

fail() { printf '%s\n' "$*" >&2; exit 1; }

while (( $# )); do
    case "$1" in
        --prepare|--restart|--stop|--logs)
            [[ "$mode" == run ]] || fail '一次只能选择一种运行操作。'
            mode=${1#--}
            shift
            ;;
        --wait-for-debugger) wait_for_debugger=true; shift ;;
        --serial)
            (( $# >= 2 )) && [[ -n "$2" && "$2" != -* ]] || fail '--serial 需要设备序列号。'
            serial=$2
            shift 2
            ;;
        -h|--help) usage; exit 0 ;;
        *) usage >&2; fail "未知参数：$1" ;;
    esac
done

if [[ "$wait_for_debugger" == true && "$mode" != run && "$mode" != restart ]]; then
    fail '--wait-for-debugger 只能和默认启动或 --restart 一起使用。'
fi

sdk_dir=
for candidate in "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}" "$HOME/Library/Android/sdk"; do
    if [[ -x "$candidate/platform-tools/adb" ]]; then
        sdk_dir=$candidate
        break
    fi
done
if [[ -n "$sdk_dir" ]]; then
    adb_bin="$sdk_dir/platform-tools/adb"
else
    adb_bin=$(command -v adb) || fail '找不到 adb。请设置 ANDROID_HOME，或把 platform-tools 加到 PATH。'
fi

if [[ -z "$serial" ]]; then
    serial=${ANDROID_SERIAL:-}
fi
if [[ -z "$serial" ]]; then
    devices=$("$adb_bin" devices)
    serial=$(printf '%s\n' "$devices" | awk '$2 == "device" { if (++n == 1) serial = $1 } END { if (n == 1) print serial }')
    if [[ -z "$serial" ]]; then
        printf '%s\n' "$devices" >&2
        fail '请连接并授权一台设备，或用 --serial 指定要运行的设备。'
    fi
fi
adb=("$adb_bin" -s "$serial")
[[ $("${adb[@]}" get-state 2>/dev/null) == device ]] || fail "设备 $serial 当前不可用。"

start_app() {
    if [[ "$wait_for_debugger" == true ]]; then
        "${adb[@]}" shell am start -S -D -n "$activity"
        printf '%s\n' 'App 正在等待调试器附加。'
    elif [[ "$mode" == restart ]]; then
        "${adb[@]}" shell am start -S -W -n "$activity"
    else
        "${adb[@]}" shell am start -W -n "$activity"
    fi
}

case "$mode" in
    restart)
        if ! installed=$("${adb[@]}" shell pm path "$app_id") || [[ "$installed" != package:* ]]; then
            fail '设备上还没有海港 Debug 版，请先运行一次默认启动。'
        fi
        start_app
        exit 0
        ;;
    stop)
        "${adb[@]}" shell am force-stop --user current "$app_id"
        printf '%s\n' '海港 Debug App 已停止。'
        exit 0
        ;;
    logs)
        app_pid=$("${adb[@]}" shell pidof -s "$app_id" | tr -d '\r') ||
            fail '海港 Debug App 未运行，请先启动。'
        [[ "$app_pid" =~ ^[0-9]+$ ]] || fail '没有找到海港 Debug 进程。'
        exec "${adb[@]}" logcat "--pid=$app_pid"
        ;;
esac

command -v node >/dev/null || fail '找不到 Node.js。共享 mock 需要 Node.js 22 或更新版本。'
node -e 'process.exit(Number(process.versions.node.split(".")[0]) < 22 ? 1 : 0)' ||
    fail '共享 mock 需要 Node.js 22 或更新版本。'
service_dir=$(CDPATH= cd -- "$app_dir/../shared/services" && pwd -P) ||
    fail '找不到本仓库的 shared/services。'

mock_ready() {
    local origin="http://127.0.0.1:$port"
    local feed
    curl --noproxy '*' -fsS --max-time 1 "$origin/api/v1/health" 2>/dev/null |
        node -e 'try { if (JSON.parse(require("node:fs").readFileSync(0, "utf8")).data.status !== "ok") process.exitCode = 1 } catch { process.exitCode = 1 }' &&
    curl --noproxy '*' -fsS --max-time 1 "$origin/api/v1/watchlist/example" 2>/dev/null |
        node -e 'try { if (!Array.isArray(JSON.parse(require("node:fs").readFileSync(0, "utf8")).data.instrumentIds)) process.exitCode = 1 } catch { process.exitCode = 1 }' ||
        return 1
    for feed in posts videos; do
        curl --noproxy '*' -fsS --max-time 1 "$origin/api/v1/community/$feed?limit=1" 2>/dev/null |
            node -e 'try { if (!Array.isArray(JSON.parse(require("node:fs").readFileSync(0, "utf8")).data.items)) process.exitCode = 1 } catch { process.exitCode = 1 }' ||
            return 1
    done
}

mock_listener_pids() {
    # Include the socket name so listeners bound to other interfaces are skipped.
    lsof -nP "-iTCP:$port" -sTCP:LISTEN -Fpn |
        awk -v port="$port" '
            /^p[0-9]+$/ { pid = substr($0, 2) }
            $0 == "n127.0.0.1:" port || $0 == "n*:" port ||
            $0 == "n[::]:" port || $0 == "n[::ffff:127.0.0.1]:" port {
                if (pid && !seen[pid]++) print pid
            }
        ' || true
}

stop_stale_mock() {
    command -v lsof >/dev/null || fail "找不到 lsof，无法确认端口 $port 的监听进程。"
    local pids pid cwd executable args deadline
    pids=$(mock_listener_pids)
    [[ -n "$pids" ]] || return 0

    # Verify every listener before sending any signal.
    for pid in $pids; do
        cwd=$(lsof -a -p "$pid" -d cwd -Fn 2>/dev/null) || cwd=
        executable=$(ps -p "$pid" -o comm= 2>/dev/null) || executable=
        args=$(ps -p "$pid" -o command= 2>/dev/null) || args=
        if [[ $'\n'"$cwd"$'\n' != *$'\n'"n$service_dir"$'\n'* ||
            "${executable##*/}" != node ||
            ! "$args" =~ (^|[[:space:]])([^[:space:]]*/)?src/server\.js([[:space:]]|$) ]]; then
            fail "端口 $port 的监听进程（PID $pid）无法确认为本仓库的 shared/services，请检查端口占用。"
        fi
    done
    printf '停止未通过探活的本仓库 mock（端口 %s）。\n' "$port"
    for pid in $pids; do
        kill -TERM "$pid" || fail "无法停止旧 mock（PID $pid）。"
    done

    deadline=$((SECONDS + 3))
    while [[ -n $(mock_listener_pids) ]]; do
        (( SECONDS < deadline )) || fail "旧 mock 收到 SIGTERM 后，端口 $port 未在 3 秒内释放。"
        sleep 0.1
    done
}

if mock_ready; then
    printf '复用已运行的 mock（端口 %s）。\n' "$port"
else
    stop_stale_mock
    if ! (cd "$service_dir" && node --input-type=module -e 'await import("ws")' 2>/dev/null); then
        (cd "$service_dir" && npm ci)
    fi
    mkdir -p "$service_dir/.data"
    log_file="$service_dir/.data/harbor-mock.log"
    node --input-type=module - "$service_dir" "$port" "$log_file" <<'JS'
import { spawn } from 'node:child_process';
import { closeSync, openSync } from 'node:fs';

const [cwd, port, logFile] = process.argv.slice(2);
const log = openSync(logFile, 'a');
try {
  const child = spawn(process.execPath, ['src/server.js'], {
    cwd,
    env: { ...process.env, STOCK_HOST: '127.0.0.1', STOCK_PORT: port },
    detached: true,
    stdio: ['ignore', log, log],
  });
  child.on('error', error => {
    console.error(error.message);
    process.exitCode = 1;
  });
  child.unref();
} finally {
  closeSync(log);
}
JS
    for (( attempt=0; attempt<24; attempt++ )); do
        if mock_ready; then break; fi
        sleep 0.25
    done
    mock_ready || fail "mock 未能就绪，请查看 ${log_file}。"
    printf 'mock 已启动（端口 %s）。\n' "$port"
fi

mapping=$("${adb[@]}" reverse --list | awk -v port="tcp:$port" 'NF >= 2 && $(NF-1) == port {print $NF}')
if [[ -z "$mapping" ]]; then
    "${adb[@]}" reverse --no-rebind "tcp:$port" "tcp:$port" >/dev/null
elif [[ "$mapping" != "tcp:$port" ]]; then
    fail "设备 $serial 的 tcp:$port 已转发到 ${mapping}。请先检查该转发。"
fi
printf '设备 %s 的 ADB 转发已就绪。\n' "$serial"

if [[ "$mode" == prepare ]]; then
    printf '%s\n' '现在可以在 Android Studio 中运行 Debug 版。'
    exit 0
fi

if [[ -n "$sdk_dir" && -z "${ANDROID_HOME:-}" ]]; then
    export ANDROID_HOME="$sdk_dir"
fi
if [[ -z "${JAVA_HOME:-}" ]] && ! java -version >/dev/null 2>&1; then
    studio_jdk='/Applications/Android Studio.app/Contents/jbr/Contents/Home'
    [[ -x "$studio_jdk/bin/java" ]] || fail '请把 JAVA_HOME 指向可用的 JDK 或 Android Studio 随附的 JBR。'
    export JAVA_HOME="$studio_jdk"
fi
"$app_dir/gradlew" --project-dir "$app_dir" :app:assembleDebug -PharborMockUrl="http://127.0.0.1:$port"
"${adb[@]}" install -r "$app_dir/app/build/outputs/apk/debug/app-debug.apk"
start_app

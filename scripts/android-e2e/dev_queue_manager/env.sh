#!/usr/bin/env bash
# Shared setup for dev_queue_manager e2e scenarios: starts the local API
# double (scripts/android-e2e/dev_queue_manager/backend.py, in-memory,
# never touches the production queue) and seeds it via /__seed.
#
# The double requires the synthetic e2e viewer key (the same value the
# app bakes in at build time), so a passing scenario proves the app sends
# the correct key. Scenarios run sequentially, the port is fixed because
# the e2e build bakes http://10.0.2.2:8791 into the APK.
#
# Scenario helpers: DQ_SEED "<json-file-or-heredoc>"  (seeds and returns 0)
#                   DQ_STATE                          (dumps current api/state)
set -euo pipefail

DQ_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
DQ_PORT=8791
DQ_BASE="http://127.0.0.1:${DQ_PORT}"
DQ_LOG="$E2E_OUT/backend.log"

dq_backend_up() {
    [ -n "${DQ_BACKEND_PID:-}" ] && kill -0 "$DQ_BACKEND_PID" 2>/dev/null
}

dq_start_backend() {
    if curl -s --max-time 1 "$DQ_BASE/__health" | grep -q ok; then
        echo "e2e: port $DQ_PORT already serving, another backend or a stale" \
             "run holds it (scenarios are sequential; find and kill it)" >&2
        return 1
    fi
    python3 "$DQ_DIR/backend.py" >"$DQ_LOG" 2>&1 &
    DQ_BACKEND_PID=$!
    for _ in $(seq 1 20); do
        curl -s --max-time 1 "$DQ_BASE/__health" 2>/dev/null | grep -q ok && return 0
        sleep 0.5
    done
    echo "e2e: backend did not come up; log:" >&2
    cat "$DQ_LOG" >&2
    return 1
}

dq_kill_backend() {
    [ -n "${DQ_BACKEND_PID:-}" ] && kill "$DQ_BACKEND_PID" 2>/dev/null || true
    wait "${DQ_BACKEND_PID:-}" 2>/dev/null || true
    DQ_BACKEND_PID=""
}
trap dq_kill_backend EXIT

# DQ_SEED '{"key": ..., "sessions": [...], ...}', seed backend state.
# The key is always the synthetic e2e key the app is configured with.
DQ_SEED() {
    local key payload
    key="e2e-viewer-key"
    payload=$(python3 - "$key" "$1" <<'PY'
import json, sys
key = sys.argv[1]
seed = json.loads(sys.argv[2])
seed.setdefault("key", key)
print(json.dumps(seed))
PY
)
    local code
    code=$(curl -s -o /dev/null -w '%{http_code}' -X POST \
        "$DQ_BASE/__seed" -H 'Content-Type: application/json' -d "$payload")
    [ "$code" = "200" ] || { echo "e2e: seed failed ($code)" >&2; return 1; }
}

# DQ_STATE, GET /__state (api/state + raw sessions) on stdout.
DQ_STATE() {
    curl -s "$DQ_BASE/__state"
}

# DQ_SESSION <id>, raw session doc ("" when absent).
DQ_SESSION() {
    DQ_STATE | python3 -c "
import json, sys
data = json.load(sys.stdin)
sid = sys.argv[1]
for s in data['sessions']:
    if s['id'] == sid:
        print(json.dumps(s))
        break
" "$1"
}

# DQ_SEED_QUOTA '<full quota-monitor response json>', seeds the Z.ai
# quota double (queue state untouched). The zai key comes from the build-time secret store, the
# same value the app bakes in, so a passing scenario proves the app sends
# the correct key RAW (the double rejects Bearer-prefixed headers).
DQ_SEED_QUOTA() {
    local zkey payload
    zkey="e2e-quota-key"
    payload=$(python3 - "$zkey" "$1" <<'PY'
import json, sys
print(json.dumps({"zai_key": sys.argv[1], "quota": json.loads(sys.argv[2])}))
PY
)
    local code
    code=$(curl -s -o /dev/null -w '%{http_code}' -X POST \
        "$DQ_BASE/__seed" -H 'Content-Type: application/json' -d "$payload")
    [ "$code" = "200" ] || { echo "e2e: quota seed failed ($code)" >&2; return 1; }
}

# DQ_THEME dark|light, AVD system theme. Pooled AVDs boot pristine, so
# night mode must be set by the scenario on every run (it does NOT persist).
DQ_THEME() { # dark|light -> cmd uimode night yes|no
    case "$1" in
        dark)  adb_e shell cmd uimode night yes >/dev/null ;;
        light) adb_e shell cmd uimode night no  >/dev/null ;;
        *) echo "e2e: DQ_THEME takes dark|light, got '$1'" >&2; return 1 ;;
    esac
    sleep 2
}

# DQ_LAUNCH, cold launch with one retry: a transient host-network failure
# leaves the app on its Failed screen; tap the Retry button it offers.
DQ_LAUNCH() {
    # Pre-grant POST_NOTIFICATIONS (reminders convention): the app
    # asks on first open, and on a pristine AVD the system prompt
    # would cover the UI every scenario waits on.
    adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
    e2e_launch "$PKG/.MainActivity"
    if ! e2e_text_on_screen "Dev session queue"; then
        sleep 3
        if e2e_text_on_screen "Retry"; then
            echo "e2e: launch hit a network failure; tapping Retry" >&2
            e2e_tap_text "Retry"
        fi
    fi
    e2e_wait_text "Dev session queue" 30
}

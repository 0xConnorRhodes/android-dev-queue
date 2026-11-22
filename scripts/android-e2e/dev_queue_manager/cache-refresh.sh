#!/usr/bin/env bash
# dev_queue_manager cache-first + refresh-on-foreground. Both legs prove the
# behaviour against CHANGED BACKEND STATE via the local API double, not by
# code inspection:
#
#   leg 1 (cache-first launch): load queue A, force-stop, bring the backend
#   DOWN, relaunch, the app must render cached A instantly (nothing else
#   could serve A), and still show A seconds later while the refresh fails.
#
#   leg 2 (foreground refresh): with the process warm on cached A, bring the
#   backend back seeded with queue B, HOME, relaunch via the launcher (warm
#   start, same pid). The foreground-triggered fetch must replace A with B
#   without any manual refresh tap.
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"
. "$(dirname "${BASH_SOURCE[0]}")/env.sh"

PKG="${E2E_PKG:?}"
RUN_ID=$(date +%s)
A_TAG="CacheLegA"
B_TAG="CacheLegB"

dq_seed_tagged() { # TAG -> seeds one queued session titled "E2E <tag> <run>"
    local seed
    seed=$(python3 - "$1" "$RUN_ID" <<'PY'
import json, sys
tag, run = sys.argv[1], sys.argv[2]
print(json.dumps({
    "target": 1, "enabled": True, "token_reset": None,
    "sessions": [dict(id=f"{tag.lower()}-{run}", title=f"E2E {tag} Probe {run}",
                      env="host-c", state="queued", paused=False, position=10,
                      branch="", scopes=[], external=False,
                      display_section="queued", display_label="",
                      finished_at=None, reviewed_at=None)],
}))
PY
)
    DQ_SEED "$seed"
}

A_TITLE="E2E $A_TAG Probe $RUN_ID"
B_TITLE="E2E $B_TAG Probe $RUN_ID"

adb_e shell am force-stop "$PKG"
adb_e shell wm size reset >/dev/null 2>&1 || true
adb_e shell wm density reset >/dev/null 2>&1 || true

# --- leg 1: cache-first cold launch with backend then DOWN --------------------
dq_start_backend
dq_seed_tagged "$A_TAG"
DQ_LAUNCH
e2e_wait_text "$A_TITLE" 15
e2e_screenshot 01-loaded-A
e2e_assert_status_bar_legible "$E2E_OUT/01-loaded-A.png" loaded-A

adb_e shell am force-stop "$PKG"
sleep 1
dq_kill_backend          # nothing can serve the API now
DQ_LAUNCH
e2e_wait_text "$A_TITLE" 15   # from the on-disk cache, instantly
sleep 4                       # refresh attempt comes back failed...
e2e_assert_text "$A_TITLE"    # ...cached content still on screen
e2e_screenshot 02-cached-A-backend-down
e2e_assert_status_bar_legible "$E2E_OUT/02-cached-A-backend-down.png" cached-A

# --- leg 2: warm relaunch with changed backend state refreshes ---------------
dq_start_backend
dq_seed_tagged "$B_TAG"

PID1=$(adb_e shell pidof "$PKG" | tr -d '[:space:]')
[ -n "$PID1" ] || { echo "e2e: app not running before warm relaunch" >&2; exit 1; }
adb_e shell input keyevent KEYCODE_HOME
sleep 2
# Warm relaunch via the launcher: existing process, foreground transition.
e2e_launch "$PKG"
sleep 2
PID2=$(adb_e shell pidof "$PKG" | tr -d '[:space:]')
if [ -z "$PID2" ] || [ "$PID1" != "$PID2" ]; then
    echo "e2e: process restarted ($PID1 -> $PID2); not a warm relaunch" >&2
    exit 1
fi

# No manual refresh: the foreground-triggered fetch must surface B.
e2e_wait_text "$B_TITLE" 20
if e2e_text_on_screen "$A_TITLE"; then
    echo "e2e: stale A still on screen after foreground refresh" >&2
    exit 1
fi
e2e_screenshot 03-foreground-refresh-B
e2e_assert_status_bar_legible "$E2E_OUT/03-foreground-refresh-B.png" refresh-B

echo "e2e: PASS, cache-first launch + refresh on every foregrounding"

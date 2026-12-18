#!/usr/bin/env bash
# dev_queue_manager GLM quota display, against the LOCAL quota double (the
# real api.z.ai endpoint is never called from e2e):
#
#   leg 1: seeded 35% used -> "GLM tokens: 35% used" in the pinned bar.
#   leg 2: seeded 100% used with nextResetTime -> "100% used" plus the reset
#          time rendered in America/Chicago, server format.
#   leg 3: missing 5-hour row (weekly only) -> raw error in the token area,
#          cached figure kept on screen, queue sections untouched.
#
# Legs 2-3 reseed while the app is backgrounded and foreground it warm, so
# they double as quota-refresh-on-foregrounding proofs. Dark theme covered
# by the final leg (screenshots + status bar in both themes).
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"
. "$(dirname "${BASH_SOURCE[0]}")/env.sh"

PKG="${E2E_PKG:?}"
RUN_ID=$(date +%s)

dq_start_backend

dq_quota_seed() { # PCT EXTRA_JSON_FIELDS ($2)
    local seed
    local extra="${2:-}"
    seed=$(python3 - "$1" "$extra" <<'PY'
import json, sys
pct, extra = sys.argv[1], sys.argv[2]
row = f'{{"type":"TOKENS_LIMIT","unit":3,"number":5,"percentage":{pct},' \
      f'"usage":{pct},"currentValue":{pct},"remaining":{100 - int(float(pct))}{extra}}}'
print(json.dumps({"data": {"level": "max", "limits": [json.loads(row)]}}))
PY
)
    DQ_SEED_QUOTA "$seed"
}

adb_e shell am force-stop "$PKG"
adb_e shell wm size reset >/dev/null 2>&1 || true
adb_e shell wm density reset >/dev/null 2>&1 || true

# --- seed queue (so sections render) + quota 35% used -------------------------
SEED=$(python3 - "$RUN_ID" <<'PY'
import json, sys
run = sys.argv[1]
def s(id, **kw):
    base = dict(id=id, title="", env="host-c", state="queued", paused=False,
                position=0, branch="", scopes=[], external=False,
                display_section="queued", display_label="",
                finished_at=None, reviewed_at=None)
    base.update(kw)
    return base
print(json.dumps({
    "target": 3, "enabled": True, "token_reset": None,
    "sessions": [
        s(f"q1-{run}", title=f"E2E Quota Queue {run}", position=10),
        s(f"r1-{run}", title=f"E2E Quota Running {run}", state="running",
          display_section="running", display_label="working"),
    ],
}))
PY
)
DQ_SEED "$SEED"
dq_quota_seed 35 ',"nextResetTime":1795378440000'

DQ_LAUNCH
e2e_wait_text "E2E Quota Queue $RUN_ID" 15
# Pinned header, visible without scrolling.
e2e_assert_text "GLM tokens: 35% used"
e2e_screenshot 20-quota-light
e2e_assert_status_bar_legible "$E2E_OUT/20-quota-light.png" quota-light

# --- leg 2: 100% used + reset time, via warm foregrounding --------------------
dq_quota_seed 100 ',"nextResetTime":1795378440000'   # 2026-11-22T20:14:00Z
PID1=$(adb_e shell pidof "$PKG" | tr -d '[:space:]')
adb_e shell input keyevent KEYCODE_HOME; sleep 2
e2e_launch "$PKG"; sleep 3
PID2=$(adb_e shell pidof "$PKG" | tr -d '[:space:]')
[ -n "$PID2" ] && [ "$PID1" = "$PID2" ] || { echo "e2e: warm relaunch check failed ($PID1 -> $PID2)" >&2; exit 1; }
e2e_wait_text "GLM tokens: 100% used" 20
e2e_wait_text "Tokens reset at Sun Nov 22, 2:14 PM CST" 20
e2e_screenshot 21-quota-zero
e2e_assert_status_bar_legible "$E2E_OUT/21-quota-zero.png" quota-zero

# --- leg 3: missing 5-hour row -> raw error, cached figure kept ---------------
WEEKLY_ONLY=$(python3 - <<'PY'
import json
row = {"type": "TOKENS_LIMIT", "unit": 6, "number": 1, "percentage": 10.0,
       "usage": 10, "currentValue": 10, "remaining": 90,
       "nextResetTime": 1796000000000}
print(json.dumps({"data": {"level": "max", "limits": [row]}}))
PY
)
DQ_SEED_QUOTA "$WEEKLY_ONLY"
adb_e shell input keyevent KEYCODE_HOME; sleep 2
e2e_launch "$PKG"; sleep 3
e2e_wait_text "no 5-hour TOKENS_LIMIT row in quota response (unit 3, number 5)" 20
e2e_assert_text "GLM tokens: 100% used"             # cached figure kept
e2e_assert_text "Running"                            # queue untouched
e2e_scroll_to_text "E2E Quota Running $RUN_ID" 12    # below the fold
e2e_assert_text "E2E Quota Running $RUN_ID"
e2e_screenshot 22-quota-error
e2e_assert_status_bar_legible "$E2E_OUT/22-quota-error.png" quota-error

# --- leg 4: controls scroll away; the token bar stays pinned -------------------
# (added sessions make the list scrollable; scrolling deep must take the
# reset banner and target/daemon controls off the dump while the slim
# GLM token bar stays pinned at the top; scrolling back returns the
# controls and Refresh still fires.)
DQ_SEED "$(python3 - "$RUN_ID" <<PY
import json, sys
run = sys.argv[1]
def s(id, title, pos, **kw):
    base = dict(id=id, title=title, env="host-c", state="queued", paused=False,
                position=pos, branch="", scopes=[], external=False,
                display_section="queued", display_label="",
                finished_at=None, reviewed_at=None)
    base.update(kw)
    return base
rows = [s(f"qq1-{run}", f"E2E Quota Queue {run}", 10)]
for i in range(2, 10):   # enough fillers that the list MUST scroll
    rows.append(s(f"qf{i}-{run}", f"E2E Quota Fill {i} {run}", i * 10))
rows.append(s(f"rf1-{run}", f"E2E Quota Running {run}", 0, state="running",
              display_section="running", display_label="working"))
rows.append(s(f"ff1-{run}", f"E2E Quota Done {run}", 0, state="closed",
              display_section="finished", finished_at="2026-11-24T10:00:00Z"))
print(json.dumps({"target": 3, "enabled": True, "token_reset": None,
                  "sessions": rows}))
PY
)"
# Foreground refresh picks up the reseeded queue (HOME + warm relaunch).
PID1=$(adb_e shell pidof "$PKG" | tr -d '[:space:]')
adb_e shell input keyevent KEYCODE_HOME; sleep 2
e2e_launch "$PKG"; sleep 3
PID2=$(adb_e shell pidof "$PKG" | tr -d '[:space:]')
[ -n "$PID2" ] && [ "$PID1" = "$PID2" ] || { echo "e2e: warm relaunch check failed ($PID1 -> $PID2)" >&2; exit 1; }
# Scroll deep: the reset banner and controls must leave the dump entirely
# (they scroll away with the content) while the slim pinned token bar
# stays at the top.
e2e_scroll_to_text "E2E Quota Fill 8 $RUN_ID" 15
e2e_assert_text "E2E Quota Fill 8 $RUN_ID"
for gone in "Target active sessions:" "Daemon:"; do
    if e2e_text_on_screen "$gone"; then
        echo "e2e: '$gone' still visible after scrolling down, controls did not scroll away" >&2
        exit 1
    fi
done
e2e_assert_text "GLM tokens: 100% used"
e2e_screenshot 24-bar-pinned-list-scrolled
e2e_assert_status_bar_legible "$E2E_OUT/24-bar-pinned-list-scrolled.png" bar-pinned
# Scroll back: the controls return; the pinned bar was there throughout.
for attempt in 1 2 3; do
    for i in 1 2 3 4; do
        e2e_text_on_screen "Target active sessions:" && break 2
        adb_e shell input swipe 540 600 540 1500 250
        sleep 0.6
    done
    sleep 1
done
e2e_wait_text "Target active sessions:" 15
e2e_assert_text "Daemon:"
e2e_tap_text "Refresh"
sleep 3
e2e_wait_text "GLM tokens: 100% used" 20
e2e_screenshot 25-header-back
e2e_assert_status_bar_legible "$E2E_OUT/25-header-back.png" header-back
e2e_assert_text "Daemon:"
e2e_tap_text "Refresh"
sleep 3
e2e_wait_text "GLM tokens: 100% used" 20
e2e_screenshot 25-header-back
e2e_assert_status_bar_legible "$E2E_OUT/25-header-back.png" header-back

# --- leg 5: dark theme renders the same, status bar follows -------------------
DQ_THEME dark
sleep 2
e2e_assert_text "GLM tokens: 100% used"
e2e_assert_text "no 5-hour TOKENS_LIMIT row in quota response (unit 3, number 5)"
e2e_screenshot 23-quota-dark
e2e_assert_status_bar_legible "$E2E_OUT/23-quota-dark.png" quota-dark
DQ_THEME light

echo "e2e: PASS, quota display (figure, 0%+reset, error isolation, dark)"

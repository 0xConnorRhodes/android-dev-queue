#!/usr/bin/env bash
# dev_queue_manager smoke: full render parity with the web page + posture
# checks. Runs against the LOCAL API double (env.sh/backend.py, in-memory,
# never the production queue), seeded with a rich queue:
#   3 queued (one paused + external + scopes), 1 running waiting for the
#   token reset, 1 finished, 1 reviewed, token banner, target 3, enabled.
# Asserts every section, badges, the completed line, the reviewed fold,
# and (second leg) the empty states + disabled daemon on a bare state.
# Themes: a dark-theme leg relaunches the app in system dark (screenshots +
# status bar + fold cycles there too), then restores light for the remaining
# legs. Postures: screenshots + status-bar legibility in folded AND unfolded
# states, with fold/unfold cycles, on fold AVDs (guarded).
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"
. "$(dirname "${BASH_SOURCE[0]}")/env.sh"

PKG="${E2E_PKG:?}"
RUN_ID=$(date +%s)

# dq_quota_seed PCT EXTRA, seed the token gauge double (queue untouched).
dq_quota_seed() {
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

dq_start_backend

reset_size() {
    adb_e shell wm size reset >/dev/null 2>&1 || true
    adb_e shell wm density reset >/dev/null 2>&1 || true
}
adb_e shell am force-stop "$PKG"
reset_size

# --- seed a rich queue and cold-launch --------------------------------------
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
    "target": 3, "enabled": True,
    "token_reset": "Tokens reset at Tue Nov 24, 9:00 AM CST",
    "sessions": [
        s(f"q1-{run}", title=f"E2E Queue One {run}", position=10,
          branch="t3/queue-one", scopes=["app"]),
        s(f"q2-{run}", title=f"E2E Queue Two {run}", position=20),
        s(f"q3-{run}", title=f"E2E Paused Probe {run}", position=30,
          paused=True, external=True, branch="t3/paused",
          scopes=["web"]),
        s(f"r1-{run}", title=f"E2E Running Probe {run}", state="running",
          display_section="running", display_label="waiting for token reset"),
        s(f"f1-{run}", title=f"E2E Finished Probe {run}", state="closed",
          display_section="finished", finished_at="2026-11-24T10:00:00Z"),
        s(f"v1-{run}", title=f"E2E Reviewed Probe {run}", state="closed",
          display_section="finished", finished_at="2026-11-23T09:00:00Z",
          reviewed_at="2026-11-24T11:00:00Z"),
    ],
}))
PY
)
DQ_SEED "$SEED"
# Seed the token gauge too: in-suite, the app's quota cache may hold a
# figure from an earlier scenario, so smoke pins its own for determinism.
dq_quota_seed 40 ',"nextResetTime":1795378440000'

DQ_LAUNCH
e2e_wait_text "E2E Queue One $RUN_ID" 15

e2e_assert_text "Target active sessions:"
e2e_assert_text "Daemon:"
e2e_assert_text "enabled"
e2e_assert_text "Tokens reset at Tue Nov 24, 9:00 AM CST"
e2e_assert_text "E2E Queue One $RUN_ID"
e2e_scroll_to_text "E2E Queue Two $RUN_ID" 12
if e2e_text_on_screen "Queue is empty."; then
    echo "e2e: queued empty state shown on a full queue" >&2
    exit 1
fi

# Lower sections are below the fold: scroll_to doubles as the assert (it
# polls the dump until the node has on-screen bounds).
e2e_scroll_to_text "E2E Paused Probe $RUN_ID" 12
e2e_scroll_to_text "external" 12
e2e_assert_text "paused"
e2e_scroll_to_text "waiting for token reset" 12
e2e_assert_text "E2E Running Probe $RUN_ID"
e2e_scroll_to_text "E2E Finished Probe $RUN_ID" 12
e2e_scroll_to_text "completed 2026-11-24T10:00:00Z" 12
e2e_scroll_to_text "Mark reviewed" 12
e2e_scroll_to_text "Reviewed" 12
e2e_assert_text "(1)"
# Reviewed starts collapsed on a cold start, unlike every other section:
# its heading is present but its probe is not on screen.
if e2e_text_on_screen "E2E Reviewed Probe $RUN_ID"; then
    echo "e2e: Reviewed probe visible on cold start, expected collapsed" >&2
    exit 1
fi
e2e_screenshot 01-full-queue
e2e_assert_status_bar_legible "$E2E_OUT/01-full-queue.png" full-queue
# Expand Reviewed from its heading: its probe becomes reachable.
e2e_tap_text "Reviewed"
e2e_scroll_to_text "E2E Reviewed Probe $RUN_ID" 12
e2e_scroll_to_text "Unreview" 12

# --- fold reviewed from its heading, unfold again ----------------------------
e2e_scroll_to_text "Reviewed" 12
e2e_tap_text "Reviewed"
e2e_wait_gone "E2E Reviewed Probe $RUN_ID" 10
e2e_assert_text "Reviewed"
e2e_tap_text "Reviewed"
e2e_scroll_to_text "E2E Reviewed Probe $RUN_ID" 15
e2e_scroll_to_text "Unreview" 12
e2e_scroll_to_text "E2E Reviewed Probe $RUN_ID" 8
e2e_screenshot 02-reviewed-expanded
e2e_assert_status_bar_legible "$E2E_OUT/02-reviewed-expanded.png" reviewed

# --- posture legs on fold AVDs ------------------------------------------------
# Fold cycles need a REAL foldable (two displays): on the flat phone AVD
# `emu fold` is a visual no-op and the cycle legs only add flake. Posture
# coverage runs for real in the --device-class fold suite.
FOLD_DISPLAYS=$(adb_e shell dumpsys SurfaceFlinger --display-id 2>/dev/null | grep -c "^Display ")
STATE=$(adb_e shell cmd device_state print-state 2>/dev/null | tr -dc '0-9')
if [ -n "$STATE" ] && [ "${FOLD_DISPLAYS:-0}" -ge 2 ]; then
    e2e_tap_text "Reviewed"   # collapse again for the top screenshot
    sleep 1
    for cycle in 1 2 3 4; do
        if [ $((cycle % 2)) -eq 1 ]; then adb_e emu fold; else adb_e emu unfold; fi
        sleep 5
        e2e_scroll_up_to_text "Dev session queue" 6
        e2e_wait_text "E2E Queue One $RUN_ID" 15
        e2e_assert_below_status_bar "Dev session queue"
        e2e_screenshot_matching_display "0${cycle}-posture-cycle$cycle"
        e2e_assert_status_bar_legible "$E2E_OUT/0${cycle}-posture-cycle$cycle.png" "cycle$cycle"
    done
    adb_e emu unfold; sleep 4
    reset_size
fi

# --- dark theme leg: recreation in system dark -------------------------------
DQ_THEME dark
adb_e shell am force-stop "$PKG"
DQ_LAUNCH
e2e_wait_text "E2E Queue One $RUN_ID" 15
# Pinned header renders in dark; no quota seeded -> em-dash figure.
e2e_assert_text "GLM tokens: 40% used"
e2e_assert_text "Tokens reset at Tue Nov 24, 9:00 AM CST"
e2e_screenshot 05-dark-full-queue
e2e_assert_status_bar_legible "$E2E_OUT/05-dark-full-queue.png" dark
STATE=$(adb_e shell cmd device_state print-state 2>/dev/null | tr -dc '0-9')
if [ -n "$STATE" ] && [ "${FOLD_DISPLAYS:-0}" -ge 2 ]; then
    adb_e emu fold; sleep 5
    e2e_scroll_up_to_text "Dev session queue" 10
    e2e_wait_text "E2E Queue One $RUN_ID" 15
    e2e_screenshot_matching_display 06-dark-folded
    e2e_assert_status_bar_legible "$E2E_OUT/06-dark-folded.png" dark-folded
    adb_e emu unfold; sleep 4
    reset_size
fi
DQ_THEME light
adb_e shell am force-stop "$PKG"

# --- leg 2: bare state -> empty states + disabled daemon -----------------------
adb_e shell am force-stop "$PKG"
SEED_EMPTY=$(python3 - <<'PY'
import json
print(json.dumps({"target": 2, "enabled": False, "token_reset": None,
                  "sessions": []}))
PY
)
DQ_SEED "$SEED_EMPTY"
DQ_LAUNCH
e2e_wait_text "Queue is empty." 15
e2e_assert_text "Nothing running."
# No Failed section at all when failed is empty: no heading, no
# placeholder. The header note mentions the word Failed, so probe
# the heading's chevron content-desc like Reviewed below.
if e2e_text_on_screen "Collapse Failed" || e2e_text_on_screen "Expand Failed" || e2e_text_on_screen "Nothing failed."; then
    echo "e2e: failed section rendered while empty" >&2
    exit 1
fi
# On tall-phone AVDs the finished empty state sits below the fold;
# scroll_to doubles as the assert, and the daemon toggle scrolls back
# up with the header block.
e2e_scroll_to_text "Nothing finished." 12
e2e_scroll_up_to_text "disabled" 12
e2e_assert_text "disabled"
# The header note mentions the word Reviewed, so probe the heading's
# chevron content-desc instead of the title text.
if e2e_text_on_screen "Collapse Reviewed" || e2e_text_on_screen "Expand Reviewed"; then
    echo "e2e: reviewed section rendered while empty (web hides it)" >&2
    exit 1
fi
e2e_screenshot 03-empty-state
e2e_assert_status_bar_legible "$E2E_OUT/03-empty-state.png" empty

echo "e2e: PASS, smoke (sections, badges, reviewed fold, empty states, postures)"

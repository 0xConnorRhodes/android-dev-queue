#!/usr/bin/env bash
# dev_queue_manager collapsible: every section heading folds/unfolds its
# section with one tap on the heading itself.
#
# - Tap Queued heading: its sessions hide, heading + count stay. Tap
#   again: they return. Same for Running.
# - Navigate away (Home, another app) and back with no cold start: the
#   fold states are kept as left.
# - Kill and relaunch (cold start): Queued/Running/Finished are expanded
#   again and Failed/Reviewed are collapsed again. Fold state is never
#   persisted to storage.
# - On a fold AVD the fold/unfold taps also run in the folded posture,
#   with screenshots + status-bar legibility in both postures.
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"
. "$(dirname "${BASH_SOURCE[0]}")/env.sh"

PKG="${E2E_PKG:?}"
RUN_ID=$(date +%s)

dq_start_backend
adb_e shell am force-stop "$PKG"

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
        s(f"q1-{run}", title=f"E2E Fold Queue One {run}", position=10),
        s(f"q2-{run}", title=f"E2E Fold Queue Two {run}", position=20),
        s(f"r1-{run}", title=f"E2E Fold Running {run}", state="running",
          display_section="running"),
        s(f"x1-{run}", title=f"E2E Fold Failed {run}", state="failed",
          display_section="failed", finished_at="2026-11-24T08:00:00Z"),
        s(f"f1-{run}", title=f"E2E Fold Finished {run}", state="closed",
          display_section="finished", finished_at="2026-11-24T10:00:00Z"),
        s(f"v1-{run}", title=f"E2E Fold Reviewed {run}", state="closed",
          display_section="finished", finished_at="2026-11-23T09:00:00Z",
          reviewed_at="2026-11-24T11:00:00Z"),
    ],
}))
PY
)
DQ_SEED "$SEED"
DQ_LAUNCH
e2e_wait_text "E2E Fold Queue One $RUN_ID" 15

# --- Queued folds and unfolds from its heading -------------------------------
e2e_scroll_up_to_text "Queued" 6
e2e_tap_text "Queued"
e2e_wait_gone "E2E Fold Queue One $RUN_ID" 10
e2e_wait_gone "E2E Fold Queue Two $RUN_ID" 10
e2e_assert_text "Queued"
e2e_assert_text "(2)"
e2e_screenshot 01-queued-folded
e2e_assert_status_bar_legible "$E2E_OUT/01-queued-folded.png" queued-folded
e2e_tap_text "Queued"
e2e_wait_text "E2E Fold Queue One $RUN_ID" 10
e2e_wait_text "E2E Fold Queue Two $RUN_ID" 10

# --- Running folds and unfolds from its heading ------------------------------
e2e_scroll_to_text "E2E Fold Running $RUN_ID" 12
e2e_scroll_to_text "Running" 6
e2e_tap_text "Running"
e2e_wait_gone "E2E Fold Running $RUN_ID" 10
e2e_assert_text "Running"
e2e_assert_text "(1)"
e2e_screenshot 02-running-folded
e2e_assert_status_bar_legible "$E2E_OUT/02-running-folded.png" running-folded
e2e_tap_text "Running"
e2e_scroll_to_text "E2E Fold Running $RUN_ID" 12

# --- navigate away and back (no cold start): fold state kept ------------------
e2e_scroll_up_to_text "Queued" 8
e2e_tap_text "Queued"
e2e_wait_gone "E2E Fold Queue One $RUN_ID" 10
adb_e shell input keyevent 3   # HOME: leave the app, process stays alive
sleep 2
adb_e shell am start -a android.settings.SETTINGS >/dev/null 2>&1 || true
sleep 2
e2e_launch "$PKG/.MainActivity"   # warm return to the existing task
e2e_wait_text "Queued" 15
sleep 1
if e2e_text_on_screen "E2E Fold Queue One $RUN_ID"; then
    echo "e2e: Queued unfolded after navigate away/back (no cold start)" >&2
    exit 1
fi
e2e_assert_text "Queued"
e2e_assert_text "(2)"
e2e_screenshot 03-away-back-still-folded
e2e_assert_status_bar_legible "$E2E_OUT/03-away-back-still-folded.png" away-back

# --- cold start: other sections expanded, Failed/Reviewed collapsed ---------
adb_e shell am force-stop "$PKG"
DQ_LAUNCH
e2e_wait_text "E2E Fold Queue One $RUN_ID" 15
e2e_wait_text "E2E Fold Queue Two $RUN_ID" 10
e2e_scroll_to_text "E2E Fold Running $RUN_ID" 12
e2e_scroll_to_text "Failed" 12
e2e_assert_text "Failed"
if e2e_text_on_screen "E2E Fold Failed $RUN_ID"; then
    echo "e2e: Failed expanded on cold start, expected collapsed" >&2
    exit 1
fi
e2e_tap_text "Failed"
e2e_scroll_to_text "E2E Fold Failed $RUN_ID" 12
e2e_scroll_to_text "E2E Fold Finished $RUN_ID" 12
e2e_scroll_to_text "Reviewed" 12
e2e_assert_text "Reviewed"
if e2e_text_on_screen "E2E Fold Reviewed $RUN_ID"; then
    echo "e2e: Reviewed expanded on cold start, expected collapsed" >&2
    exit 1
fi
e2e_screenshot 04-cold-start-expanded
e2e_assert_status_bar_legible "$E2E_OUT/04-cold-start-expanded.png" cold-start
# Expand Reviewed from its heading: its session becomes reachable.
e2e_tap_text "Reviewed"
e2e_scroll_to_text "E2E Fold Reviewed $RUN_ID" 12

# --- posture legs on fold AVDs --------------------------------------------------
FOLD_DISPLAYS=$(adb_e shell dumpsys SurfaceFlinger --display-id 2>/dev/null | grep -c "^Display ")
STATE=$(adb_e shell cmd device_state print-state 2>/dev/null | tr -dc '0-9')
if [ -n "$STATE" ] && [ "${FOLD_DISPLAYS:-0}" -ge 2 ]; then
    adb_e emu fold; sleep 5
    e2e_scroll_up_to_text "Queued" 8
    e2e_tap_text "Queued"
    e2e_wait_gone "E2E Fold Queue One $RUN_ID" 10
    e2e_assert_text "Queued"
    e2e_screenshot_matching_display 05-folded-posture-queued-folded
    e2e_assert_status_bar_legible "$E2E_OUT/05-folded-posture-queued-folded.png" folded-posture
    e2e_tap_text "Queued"
    e2e_wait_text "E2E Fold Queue One $RUN_ID" 10
    adb_e emu unfold; sleep 4
    e2e_scroll_up_to_text "Dev session queue" 6
    e2e_wait_text "E2E Fold Queue One $RUN_ID" 15
    e2e_screenshot_matching_display 06-unfolded-posture-expanded
    e2e_assert_status_bar_legible "$E2E_OUT/06-unfolded-posture-expanded.png" unfolded-posture
fi

echo "e2e: PASS, collapsible (Queued/Running fold+unfold, away/back kept, cold start other sections expanded and Failed/Reviewed collapsed)"

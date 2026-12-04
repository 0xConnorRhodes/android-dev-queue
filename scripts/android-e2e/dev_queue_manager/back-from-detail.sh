#!/usr/bin/env bash
# dev_queue_manager back flow: open a session's full detail from the
# list, press the system back button, and verify the session list is
# shown again with the app still in the foreground. Before the fix,
# the detail was a content swap inside the single activity with no
# back handling, so the press finished the activity and landed on
# the home screen. A second back press from the list itself must
# keep the platform behavior and leave the app.
# Runs against the LOCAL API double (env.sh/backend.py, in-memory,
# never the production queue).
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"
. "$(dirname "${BASH_SOURCE[0]}")/env.sh"

PKG="${E2E_PKG:?}"
RUN_ID=$(date +%s)
TITLE="E2E Back Probe $RUN_ID"

dq_start_backend
adb_e shell am force-stop "$PKG"

SEED=$(python3 - "$RUN_ID" <<'PY'
import json, sys
run = sys.argv[1]
print(json.dumps({
    "target": 3, "enabled": True, "token_reset": None,
    "sessions": [
        dict(id=f"f1-{run}", title=f"E2E Back Probe {run}", env="host-c",
             state="closed", parked=False, position=0, branch="t3/back-probe",
             scopes=["app"], external=False,
             display_section="finished", display_label="",
             finished_at="2026-11-24T10:00:00Z", reviewed_at=None),
    ],
}))
PY
)
DQ_SEED "$SEED"
DQ_LAUNCH
e2e_wait_text "$TITLE" 15
e2e_scroll_to_text "Full detail" 12
e2e_tap_text "Full detail"
# Detail markers: the state line and the in-detail Back button only
# exist on the detail screen.
e2e_wait_text "State:" 15
e2e_assert_text "Back"
e2e_screenshot 01-detail

# System back: must return to the list, not leave the app.
adb_e shell input keyevent 4
e2e_wait_gone "State:" 15
e2e_wait_text "$TITLE" 15
e2e_wait_text "Full detail" 15
# The app must still be the resumed activity. (Probe via
# topResumedActivity: the mCurrentFocus line of dumpsys window
# windows sits at the tail of a very large dump and intermittently
# never arrives over the adb channel on the pool AVDs, while the
# activities dump is small and names the resumed activity up
# front.)
focus=""
for _ in $(seq 1 10); do
    focus=$(adb_e shell dumpsys activity activities 2>/dev/null \
        | grep -a "topResumedActivity" | head -1 || true)
    case "$focus" in *"$PKG"*) break ;; *) sleep 1 ;; esac
done
case "$focus" in
    *"$PKG"*) ;;
    *) echo "e2e: app not in foreground after back from detail: $focus" >&2
       exit 1 ;;
esac
e2e_screenshot 02-back-to-list

# Back from the list itself keeps the platform behavior: the app
# leaves the foreground (the fix must not swallow back at the top
# level).
adb_e shell input keyevent 4
left=0
for _ in $(seq 1 10); do
    focus=$(adb_e shell dumpsys activity activities 2>/dev/null \
        | grep -a "topResumedActivity" | head -1 || true)
    case "$focus" in *"$PKG"*) sleep 1 ;; *) left=1; break ;; esac
done
[ "$left" = "1" ] || {
    echo "e2e: back from the list did not leave the app: $focus" >&2
    exit 1
}

echo "e2e: PASS, back-from-detail (detail back returns to list, list back exits)"

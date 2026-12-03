#!/usr/bin/env bash
# dev_queue_manager native sessions: engine badges, the detail screen
# (brief, worker status, needs input, review log, run log), posture
# screenshots, and the watcher notifications with their deep link.
# Runs against the LOCAL API double (env.sh/backend.py, in-memory,
# never the production queue).
#
# Notification leg: session events are detected by the queue
# daemon and delivered by UnifiedPush (the app no longer polls).
# A distributor delivery cannot be simulated from adb, so the
# leg drives the app's debug-only PushTestReceiver with the
# daemon's payload shape: a finished event, a needs-input
# question, an escalation. Each must post exactly its
# notification, and tapping the finished notification must open
# that session's detail.
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"
. "$(dirname "${BASH_SOURCE[0]}")/env.sh"

PKG="${E2E_PKG:?}"
RUN_ID=$(date +%s)
N1="n1-$RUN_ID"

dq_start_backend
adb_e shell am force-stop "$PKG"
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true

seed_native() {
    # $1 = state, $2 = display_section, $3 = needs_input question ("" = none),
    # $4 = escalated_at ("" = none), $5 = finished_at ("" = null)
    local seed
    seed=$(python3 - "$N1" "$1" "$2" "$3" "$4" "$5" <<'PY'
import json, sys
nid, state, section, question, escalated, finished = sys.argv[1:7]
def s(id, **kw):
    base = dict(id=id, title="", env="host-c", state="queued", parked=False,
                position=0, branch="", scopes=[], external=False,
                display_section="queued", display_label="",
                finished_at=None, reviewed_at=None)
    base.update(kw)
    return base
native = s(nid, title=f"E2E Native Probe {nid}", env="host-a",
           state=state, branch="native/probe",
           scopes=["the queue daemon"], display_section=section,
           display_label="working" if section == "running" else "",
           engine="muse-native", model="muse/muse-coding",
           model_label="Muse", brief="Build the native thing",
           worker_status={"summary": "half done",
                          "updated_at": "2026-12-02T10:00:00Z"},
           status_log=[{"summary": "started the native thing",
                        "at": "2026-12-02T09:00:00Z"},
                       {"summary": "half done",
                        "at": "2026-12-02T10:00:00Z"}],
           review_rounds=1,
           review_log=[{"round": 1, "at": "2026-12-02T11:00:00Z",
                        "result": "defects", "defects": ["bug A"],
                        "note": "fix it"}],
           run_log=[{"at": "2026-12-02T10:30:00Z", "command": "pytest -q",
                     "rc": 0, "output_tail": "78 passed"}],
           needs_input=({"question": question,
                         "at": "2026-12-02T12:30:00Z"} if question else None),
           escalated_at=escalated or None,
           finished_at=finished or None)
print(json.dumps({"target": 3, "enabled": True, "token_reset": None,
                  "sessions": [native]}))
PY
)
    DQ_SEED "$seed"
}

wait_notification() {
    # $1 = title text to find in the notification record
    for _ in $(seq 1 40); do
        if adb_e shell dumpsys notification --noredact 2>/dev/null | grep -q "$1"; then
            return 0
        fi
        sleep 3
    done
    echo "e2e: notification '$1' never posted" >&2
    return 1
}

# --- leg 1: badges + detail + postures --------------------------------------
seed_native running running "" "" ""
DQ_LAUNCH
e2e_wait_text "E2E Native Probe $N1" 15
e2e_scroll_to_text "E2E Native Probe $N1" 12
# No engine badge on a Muse record: an exact "Native" node would
# be the badge (the title is "E2E Native Probe ...", a different
# exact string), and the Muse model chip must be there instead.
if e2e_node_bounds "Native" >/dev/null 2>&1; then
    echo "e2e: a Native engine badge is showing on a Muse record" >&2
    exit 1
fi
e2e_node_bounds "Muse" >/dev/null 2>&1 || {
    echo "e2e: Muse badge missing on the native card" >&2
    exit 1
}
# No Full detail button anymore: the card's description (the meta
# line) is the tap target for the detail view.
if e2e_node_bounds "Full detail" >/dev/null 2>&1; then
    echo "e2e: a Full detail button is still showing on the card" >&2
    exit 1
fi
e2e_tap_text_substring "native/probe"
# Latest activity leads the detail: the newest status is visible
# without scrolling, the feed under it runs newest first, and the
# brief stays collapsed until its Show toggle is tapped.
e2e_wait_text "half done" 15
e2e_assert_text "LATEST ACTIVITY"
e2e_scroll_to_text "started the native thing" 6
HALF_Y=$(e2e_node_bounds_substring "half done" | awk '{print $2}')
OLD_Y=$(e2e_node_bounds_substring "started the native thing" | awk '{print $2}')
if [ -z "$HALF_Y" ] || [ -z "$OLD_Y" ] || [ "$HALF_Y" -ge "$OLD_Y" ]; then
    echo "e2e: activity feed is not newest-first (half done y=$HALF_Y, started y=$OLD_Y)" >&2
    exit 1
fi
e2e_screenshot 01-native-detail
e2e_assert_status_bar_legible "$E2E_OUT/01-native-detail.png" native-detail
e2e_tap_text "Show"
e2e_wait_text "Build the native thing" 15
e2e_assert_text "Rounds: 1"
e2e_assert_text "bug A"
e2e_scroll_to_text "78 passed" 6
e2e_scroll_up_to_text "Back" 6
e2e_tap_text "Back"
e2e_wait_text "E2E Native Probe $N1" 15

# Pi badge leg: a record with no engine field renders as Pi.
PI_SEED=$(python3 - "$N1" <<'PY'
import json, sys
run = sys.argv[1]
print(json.dumps({"target": 3, "enabled": True, "token_reset": None,
  "sessions": [dict(id=f"p1-{run}", title=f"E2E Pi Probe {run}", env="host-c",
    state="queued", parked=False, position=10, branch="t3/pi-probe",
    scopes=[], external=False, display_section="queued", display_label="",
    finished_at=None, reviewed_at=None)]}))
PY
)
DQ_SEED "$PI_SEED"
adb_e shell am force-stop "$PKG"
DQ_LAUNCH
e2e_wait_text "E2E Pi Probe $N1" 15
e2e_assert_text "Pi"
# Restore the native seed for the posture and notification legs.
seed_native running running "" "" ""
adb_e shell am force-stop "$PKG"
DQ_LAUNCH
e2e_wait_text "E2E Native Probe $N1" 15

FOLD_DISPLAYS=$(adb_e shell dumpsys SurfaceFlinger --display-id 2>/dev/null | grep -c "^Display ")
STATE=$(adb_e shell cmd device_state print-state 2>/dev/null | tr -dc '0-9')
if [ -n "$STATE" ] && [ "${FOLD_DISPLAYS:-0}" -ge 2 ]; then
    adb_e emu fold; sleep 5
    e2e_scroll_up_to_text "Dev session queue" 6
    e2e_wait_text "E2E Native Probe $N1" 15
    e2e_screenshot_matching_display 02-list-folded
    e2e_assert_status_bar_legible "$E2E_OUT/02-list-folded.png" list-folded
    adb_e emu unfold; sleep 5
    e2e_wait_text "E2E Native Probe $N1" 15
    e2e_screenshot_matching_display 03-list-unfolded
    e2e_assert_status_bar_legible "$E2E_OUT/03-list-unfolded.png" list-unfolded
fi

# --- leg 2: push notifications + deep link -----------------------------------
# The daemon detects the events server-side; here the payloads
# are delivered through the debug receiver (see the header).
# Go home so the app is backgrounded (foreground changes are
# not notified).
adb_e shell input keyevent 3
sleep 4

adb_e shell am broadcast -p "$PKG" -a com.connor.devqueuemanager.PUSH_TEST \
    --es kind finished --es session_id "$N1" \
    --es title "'E2E Native Probe $N1'" >/dev/null
wait_notification "Session finished"
# Tap the notification: it must open n1's detail screen.
adb_e shell cmd statusbar expand-notifications
sleep 2
e2e_tap_text "Session finished"
e2e_wait_text "half done" 20
e2e_tap_text "Show"
e2e_wait_text "Build the native thing" 20
e2e_screenshot 04-notification-deep-link
adb_e shell input keyevent 3
sleep 4

adb_e shell am broadcast -p "$PKG" -a com.connor.devqueuemanager.PUSH_TEST \
    --es kind needs_input --es session_id "$N1" \
    --es title "'E2E Native Probe $N1'" --es question "'Which host?'" >/dev/null
# Needs-input push copy is the session title + the question's
# first line, so the question text is what the dump carries.
wait_notification "Which host?"
adb_e shell input keyevent 3
sleep 2

adb_e shell am broadcast -p "$PKG" -a com.connor.devqueuemanager.PUSH_TEST \
    --es kind escalated --es session_id "$N1" \
    --es title "'E2E Native Probe $N1'" >/dev/null
wait_notification "Session escalated"

echo "e2e: PASS, native (badges, detail, postures, notifications, deep link)"

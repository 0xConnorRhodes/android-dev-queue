#!/usr/bin/env bash
# push-notifications.sh, session-event notifications arrive by
# UnifiedPush, with no foreground service and no persistent
# notification.
#
# The app used to poll the queue from a specialUse foreground
# service, which forced the persistent "Dev session queue watch"
# notification. Now the queue daemon detects the events and POSTs
# them to the device's UnifiedPush endpoint; the ntfy distributor
# holds the connection. A real distributor delivery cannot be
# simulated from adb (the distributor binds to the app process),
# so the push legs drive the app's debug-only PushTestReceiver,
# which assembles the daemon's exact payload and runs it through
# the same handler QueuePushService uses.
#
# Checks: after launch + backgrounding, the package runs no
# foreground service and no "Dev session queue watch" notification
# exists; a delivered finished push posts the "Session finished"
# notification carrying the session title; a needs-input push
# posts the title + question; tapping the finished notification
# opens the session detail (the deep link is preserved).
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"
. "$(dirname "${BASH_SOURCE[0]}")/env.sh"

PKG="${E2E_PKG:?}"
RUN_ID=$(date +%s)
SID="p1-$RUN_ID"
TITLE="E2E Push Probe $RUN_ID"
QUESTION="Which host should this run on?"

seed_push() {
    local seed
    seed=$(python3 - "$SID" "$TITLE" <<'PY'
import json, sys
sid, title = sys.argv[1:3]
doc = dict(id=sid, title=title, env="host-a", state="running",
           parked=False, position=0, branch="native/push-probe",
           scopes=["the queue daemon"], external=False,
           display_section="running", display_label="working",
           engine="muse-native", brief="Push probe brief",
           worker_status={"summary": "working on it",
                          "updated_at": "2026-12-03T10:00:00Z"},
           review_rounds=0, review_log=[], run_log=[],
           needs_input=None, input_history=[],
           escalated_at=None, finished_at=None, reviewed_at=None)
print(json.dumps({"target": 3, "enabled": True, "token_reset": None,
                  "sessions": [doc]}))
PY
)
    DQ_SEED "$seed"
}

dump_push_diagnostics() {
    echo "--- logcat (push/app) ---" >&2
    adb_e shell logcat -d 2>/dev/null | grep -a -i -e QueuePush -e devqueuemanager -e AndroidRuntime | tail -40 >&2 || true
    echo "--- broadcast history ---" >&2
    adb_e shell dumpsys activity broadcasts 2>/dev/null | grep -a -A 3 PUSH_TEST | head -30 >&2 || true
}

wait_notification_text() { # SUBSTRING, poll the notification dump
    # Grep a FILE, never a pipe: env.sh sets pipefail, and grep -q
    # exiting on an early match SIGPIPEs the printf writer, which
    # pipefail turns into a false no-match.
    local i
    for i in $(seq 1 20); do
        adb_e shell dumpsys notification --noredact \
            > "$E2E_OUT/notifications.txt" 2>/dev/null || true
        if grep -q "$1" "$E2E_OUT/notifications.txt"; then
            return 0
        fi
        sleep 1
    done
    return 1
}

dq_start_backend
adb_e shell am force-stop "$PKG"
seed_push
DQ_LAUNCH
e2e_wait_text "$TITLE" 15

# Background the app: pushes post only while the app is not in
# foreground (the on-screen queue already shows the state). Poll
# until the focus has actually left the app (plus a beat for the
# lifecycle stop to land): on a loaded emulator a fixed sleep
# races the stop, and a push that lands while the app is still
# foregrounding is suppressed by design.
adb_e shell input keyevent 3
for _ in $(seq 1 20); do
    focus=$(adb_e shell dumpsys window windows 2>/dev/null \
        | grep -a "mCurrentFocus" | head -1 || true)
    case "$focus" in *"$PKG"*) sleep 1 ;; *) break ;; esac
done
sleep 2

# --- no foreground service, no persistent notification -----------------------
adb_e shell dumpsys activity services "$PKG" \
    > "$E2E_OUT/services.txt" 2>/dev/null || true
if grep -q "SessionWatchService" "$E2E_OUT/services.txt"; then
    echo "e2e: SessionWatchService is still running" >&2
    exit 1
fi
if grep -q "isForeground=true" "$E2E_OUT/services.txt"; then
    echo "e2e: the package still runs a foreground service" >&2
    cat "$E2E_OUT/services.txt" >&2
    exit 1
fi
adb_e shell dumpsys notification --noredact \
    > "$E2E_OUT/notifications-before.txt" 2>/dev/null || true
if grep -q "Dev session queue watch" "$E2E_OUT/notifications-before.txt"; then
    echo "e2e: the persistent queue-watch notification is still posted" >&2
    exit 1
fi

# --- a delivered finished push posts the session notification ----------------
adb_e shell am broadcast -p "$PKG" -a com.connor.devqueuemanager.PUSH_TEST \
    --es kind finished --es session_id "$SID" --es title "'$TITLE'"
if ! wait_notification_text "Session finished"; then
    echo "e2e: the finished push produced no notification" >&2
    dump_push_diagnostics
    exit 1
fi
if ! grep -q "$TITLE is ready for your review" "$E2E_OUT/notifications.txt"; then
    echo "e2e: the finished notification body lacks the session title" >&2
    exit 1
fi

# --- a needs-input push posts the title + the question ------------------------
adb_e shell am broadcast -p "$PKG" -a com.connor.devqueuemanager.PUSH_TEST \
    --es kind needs_input --es session_id "$SID" --es title "'$TITLE'" \
    --es question "'$QUESTION'"
if ! wait_notification_text "$QUESTION"; then
    echo "e2e: the needs-input push produced no notification with the question" >&2
    dump_push_diagnostics
    exit 1
fi

# --- tapping the finished notification opens the session detail ---------------
adb_e shell cmd statusbar expand-notifications >/dev/null 2>&1
sleep 2
e2e_screenshot 01-push-shade
e2e_tap_text "Session finished"
e2e_wait_text "Back" 15
e2e_assert_text "$TITLE"
adb_e shell cmd statusbar collapse >/dev/null 2>&1 || true

echo "e2e: PASS, push-notifications (no foreground service or persistent notification, delivered pushes notify, tap opens the session detail)"

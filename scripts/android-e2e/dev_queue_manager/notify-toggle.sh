#!/usr/bin/env bash
# notify-toggle.sh, the session-notifications toggle (Settings form).
#
# The toggle is a full registration switch, not a mute, and it is
# OFF by default (a fresh install registers no UnifiedPush endpoint
# and the server is never told about one until it goes on):
#
#   OFF (default) - the app ships no endpoint on launch, the
#       backend double's device map stays empty, and a delivered
#       push payload posts NO notification: the handler gate means
#       nothing notification-only runs while off, so even the
#       debug PUSH_TEST broadcast is a no-op.
#   ON  - the saved endpoint ships to the server (api/push/register)
#       and the same payload posts the "Session finished"
#       notification: alerts restored.
#   OFF again - api/push/unregister loses the device server-side,
#       the saved endpoint is dropped locally, pushes post nothing.
#
# A real distributor delivery cannot be simulated from adb (the
# distributor binds to the app process), so the push legs drive the
# app's debug-only PushTestReceiver, the same handler
# QueuePushService uses. The AVD has no distributor, so the ON
# leg's re-ship is driven through the saved endpoint the scenario
# seeds (the same file the app's registration writes).
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"
. "$(dirname "${BASH_SOURCE[0]}")/env.sh"

PKG="${E2E_PKG:?}"
RUN_ID=$(date +%s)
SID="p1-$RUN_ID"
TITLE="E2E Notify Toggle $RUN_ID"
DEV_ID="e2e-device-$RUN_ID"
ENDPOINT="https://ntfy.example/t/$RUN_ID"

seed_push() {
    local seed
    seed=$(python3 - "$SID" "$TITLE" "$DEV_ID" "$ENDPOINT" <<'PY'
import json, sys
sid, title, dev, endpoint = sys.argv[1:5]
doc = dict(id=sid, title=title, env="host-a", state="running",
           parked=False, position=0, branch="native/notify-toggle",
           scopes=["the notifications toggle"], external=False,
           display_section="running", display_label="working",
           engine="muse-native", brief="Toggle probe brief",
           worker_status={"summary": "working on it",
                          "updated_at": "2026-12-20T10:00:00Z"},
           review_rounds=0, review_log=[], run_log=[],
           needs_input=None, input_history=[],
           escalated_at=None, finished_at=None, reviewed_at=None)
print(json.dumps({"target": 3, "enabled": True, "token_reset": None,
                  "sessions": [doc],
                  "push_devices": {}}))
PY
)
    DQ_SEED "$seed"
}

# The app's own push prefs file (the exact keys deviceId() and
# savedEndpoint() read), written run-as while the app is stopped.
dq_seed_push_prefs() {
    local xml
    xml=$(python3 - "$PKG" "$DEV_ID" "$ENDPOINT" <<'PY'
import sys
pkg, dev, endpoint = sys.argv[1:4]
esc = lambda v: v.replace("&", "&amp;").replace("<", "&lt;")
print('<?xml version=\'1.0\' encoding=\'utf-8\' standalone=\'yes\' ?>')
print("<map>")
print("    <string name='device_id'>%s</string>" % esc(dev))
print("    <string name='endpoint'>%s</string>" % esc(endpoint))
print("</map>")
PY
)
    printf '%s\n' "$xml" | adb_e shell "run-as $PKG sh -c 'mkdir -p shared_prefs && cat > shared_prefs/queue_push.xml'"
}

endpoint_in_prefs() { # -> 0 when the saved endpoint is present
    adb_e shell "run-as $PKG cat shared_prefs/queue_push.xml" 2>/dev/null \
        | grep -q "ntfy.example"
}

wait_notification_text() { # SUBSTRING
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

wait_no_notification_text() { # SUBSTRING SECONDS -> 0 when it never appears
    local i seconds="$2"
    for i in $(seq 1 "$seconds"); do
        adb_e shell dumpsys notification --noredact \
            > "$E2E_OUT/notifications.txt" 2>/dev/null || true
        if grep -q "$1" "$E2E_OUT/notifications.txt"; then
            return 1
        fi
        sleep 1
    done
    return 0
}

wait_push_device() { # present|absent, poll the backend's device map
    local want="$1" i state
    for i in $(seq 1 15); do
        state=$(DQ_STATE | python3 -c "
import json, sys
print('present' if '$DEV_ID' in json.load(sys.stdin).get('push_devices', {}) else 'absent')
" 2>/dev/null || echo "?")
        [ "$state" = "$want" ] && return 0
        sleep 1
    done
    return 1
}

switch_checked() { # -> "true"/"false"/"" for the form's switch node
    # (Compose's Switch surfaces to uiautomator as a plain checkable
    # View, not an android.widget.Switch node.)
    e2e_dump | python3 -c "
import re, sys
xml = sys.stdin.read()
nodes = [n for n in re.findall(r'<node[^>]*>', xml)
         if 'checkable=\"true\"' in n]
m = re.search(r'checked=\"(\w+)\"', nodes[-1]) if nodes else None
print(m.group(1) if m else '')
"
}

background_app() {
    adb_e shell input keyevent 3
    local focus
    for _ in $(seq 1 20); do
        focus=$(adb_e shell dumpsys window windows 2>/dev/null \
            | grep -a "mCurrentFocus" | head -1 || true)
        case "$focus" in *"$PKG"*) sleep 1 ;; *) break ;; esac
    done
    sleep 2
}

open_settings_toggle() { # launch, open the form, scroll to the toggle
    adb_e shell am force-stop "$PKG" >/dev/null 2>&1 || true
    e2e_launch "$PKG/.MainActivity"
    e2e_wait_text "Dev session queue" 30
    e2e_tap_text "Settings"
    e2e_wait_text "Queue server URL" 15
    e2e_scroll_to_text "Session events" 15
}

dq_start_backend
seed_push
DQ_LAUNCH

# Seed the push identity the app's own registration path would have
# written, restart, and prove the default OFF state ships nothing:
# a launch with the toggle off must not reach api/push/register.
adb_e shell am force-stop "$PKG" >/dev/null 2>&1 || true
dq_seed_push_prefs
adb_e shell am force-stop "$PKG" >/dev/null 2>&1 || true
e2e_launch "$PKG/.MainActivity"
e2e_wait_text "Dev session queue" 30
if ! wait_push_device absent; then
    echo "e2e: the app shipped a push endpoint while notifications are OFF by default" >&2
    DQ_STATE | python3 -m json.tool >&2 || true
    exit 1
fi

# --- Default OFF, then ON: alerts resume --------------------------------------
open_settings_toggle
checked=$(switch_checked)
if [ "$checked" != "false" ]; then
    echo "e2e: the notifications switch is not OFF by default (checked=$checked)" >&2
    e2e_screenshot 10-toggle-default
    exit 1
fi

e2e_tap_text "Session events"
sleep 1
checked=$(switch_checked)
if [ "$checked" != "true" ]; then
    echo "e2e: tapping the toggle did not switch it on (checked=$checked)" >&2
    e2e_screenshot 11-toggle-on
    exit 1
fi

# The ON leg re-ships the saved endpoint: the server's map gains the
# device (the server upsert is idempotent).
if ! wait_push_device present; then
    echo "e2e: toggling ON never shipped the endpoint to the server" >&2
    DQ_STATE | python3 -m json.tool >&2 || true
    exit 1
fi

background_app
adb_e shell am broadcast -p "$PKG" -a com.connor.devqueuemanager.PUSH_TEST \
    --es kind finished --es session_id "$SID" --es title "'$TITLE'"
if ! wait_notification_text "Session finished"; then
    echo "e2e: with the toggle ON the push produced no notification" >&2
    exit 1
fi
if ! grep -q "$TITLE is ready for your review" "$E2E_OUT/notifications.txt"; then
    echo "e2e: the restored notification body lacks the session title" >&2
    exit 1
fi

# --- OFF again: full registration teardown --------------------------------------
open_settings_toggle
checked=$(switch_checked)
if [ "$checked" != "true" ]; then
    echo "e2e: the toggle did not persist on across a relaunch (checked=$checked)" >&2
    e2e_screenshot 12-toggle-persist
    exit 1
fi
e2e_tap_text "Session events"
sleep 1
checked=$(switch_checked)
if [ "$checked" != "false" ]; then
    echo "e2e: tapping the toggle did not switch it off (checked=$checked)" >&2
    e2e_screenshot 13-toggle-off
    exit 1
fi

# The server was told: the backend's device map loses the device.
if ! wait_push_device absent; then
    echo "e2e: api/push/unregister never reached the server" >&2
    DQ_STATE | python3 -m json.tool >&2 || true
    exit 1
fi
# The saved endpoint is dropped locally (nothing can re-ship it).
sleep 1
if endpoint_in_prefs; then
    echo "e2e: the saved endpoint survived the toggle-off" >&2
    exit 1
fi

# A delivered push posts NOTHING while off (the handler gate:
# no notification-only code runs, so no wake can surface anything).
background_app
adb_e shell am broadcast -p "$PKG" -a com.connor.devqueuemanager.PUSH_TEST \
    --es kind finished --es session_id "$SID" --es title "'$TITLE'"
if ! wait_no_notification_text "Session finished" 8; then
    echo "e2e: a push posted a notification while the toggle was OFF" >&2
    adb_e shell dumpsys notification --noredact > "$E2E_OUT/notifications-off.txt" 2>/dev/null || true
    exit 1
fi

echo "e2e: PASS, notify-toggle (default off ships nothing; on: endpoint shipped and alerts restored; off: endpoint unregistered server-side and locally, pushes post nothing)"

#!/usr/bin/env bash
# dev_queue_manager native target control: the queue screen's
# controls card shows "Muse sessions: <running native> / <limit>",
# the limit can be changed in the app, and the change lands in the
# backend state (the double's config, standing in for the queue
# config doc). Posture screenshots folded and unfolded.
# Runs against the LOCAL API double (env.sh/backend.py, in-memory,
# never the production queue).
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"
. "$(dirname "${BASH_SOURCE[0]}")/env.sh"

PKG="${E2E_PKG:?}"
RUN_ID=$(date +%s)
N1="nt-n-$RUN_ID"
P1="nt-p-$RUN_ID"

dq_start_backend
adb_e shell am force-stop "$PKG"

SEED=$(python3 - "$N1" "$P1" <<'PY'
import json, sys
nid, pid = sys.argv[1:3]
def s(id, **kw):
    base = dict(id=id, title="", env="host-c", state="queued", parked=False,
                position=0, branch="", scopes=[], external=False,
                display_section="queued", display_label="",
                finished_at=None, reviewed_at=None)
    base.update(kw)
    return base
native = s(nid, title=f"E2E Native Running {nid}", env="host-a",
           state="running", branch="native/x",
           scopes=["the queue daemon"], display_section="running",
           display_label="working", engine="muse-native")
pi = s(pid, title=f"E2E Pi Running {pid}", env="host-a",
       state="running", branch="t3/pi-x", scopes=["the queue daemon"],
       display_section="running", display_label="working")
print(json.dumps({"target": 3, "native_target": 10, "enabled": True,
                  "token_reset": None, "sessions": [native, pi]}))
PY
)
DQ_SEED "$SEED"
DQ_LAUNCH
e2e_wait_text "E2E Native Running $N1" 15

# --- leg 1: the count line renders with the seeded values ------------------
e2e_scroll_to_text "Muse sessions: 1 / 10" 12
e2e_assert_text "Muse sessions: 1 / 10"
e2e_assert_text "Native target changes take effect on the daemon's next cycle."
e2e_screenshot 01-native-target
e2e_assert_status_bar_legible "$E2E_OUT/01-native-target.png" native-target

# --- leg 2: change the limit in the app; it lands in the backend state -----
close_ime() {
    local i out
    for i in 1 2 3 4 5 6; do
        out=$(adb_e shell dumpsys input_method 2>/dev/null | grep -m1 "mInputShown")
        case "$out" in
            *mInputShown=true*)
                adb_e shell input keyevent 4
                sleep 1
                return 0
                ;;
        esac
        sleep 0.5
    done
}

e2e_tap_text "Native target input"
sleep 1
adb_e shell input keyevent 123        # move to end of the prefilled "10"
adb_e shell input keyevent 67 67      # delete both digits
adb_e shell input text "7"
sleep 1
close_ime
e2e_tap_text "Set native target"
e2e_wait_text "Muse sessions: 1 / 7" 20
DQ_STATE | python3 -c '
import json, sys
v = json.load(sys.stdin)["state"]["native_target"]
assert v == 7, f"native_target in backend state is {v}, expected 7"
print("e2e: backend native_target is 7 after the in-app change")
'

# --- leg 3: postures --------------------------------------------------------
FOLD_DISPLAYS=$(adb_e shell dumpsys SurfaceFlinger --display-id 2>/dev/null | grep -c "^Display ")
STATE=$(adb_e shell cmd device_state print-state 2>/dev/null | tr -dc '0-9')
if [ -n "$STATE" ] && [ "${FOLD_DISPLAYS:-0}" -ge 2 ]; then
    adb_e emu fold; sleep 5
    e2e_scroll_to_text "Muse sessions: 1 / 7" 12
    e2e_screenshot_matching_display 02-native-target-folded
    e2e_assert_status_bar_legible "$E2E_OUT/02-native-target-folded.png" native-target-folded
    adb_e emu unfold; sleep 5
    e2e_scroll_to_text "Muse sessions: 1 / 7" 12
    e2e_screenshot_matching_display 03-native-target-unfolded
    e2e_assert_status_bar_legible "$E2E_OUT/03-native-target-unfolded.png" native-target-unfolded
fi

echo "e2e: PASS, native-target (count line, in-app change lands, postures)"

#!/usr/bin/env bash
# dev_queue_manager clear-failed: long-pressing the Failed header
# opens a confirmation dialog; Cancel leaves every failed record
# untouched, Clear settles and closes them all (looping the
# per-record close route on the LOCAL API double, never the
# production queue) so the Failed section disappears, while other
# sections stay put. One failed record has no thread id at all:
# a thread already gone still closes.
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
        s(f"x1-{run}", title=f"E2E Clear One {run}", state="failed",
          env="host-b", branch="t3/clear-one",
          display_section="failed", display_label="failed",
          model="muse/muse-coding", model_label="Muse Coding",
          fail_reason="session run failed: boom one", thread_id=f"t-clear-{run}",
          finished_at="2026-11-29T07:00:00Z"),
        s(f"x2-{run}", title=f"E2E Clear Two {run}", state="failed",
          env="host-b", branch="t3/clear-two",
          display_section="failed", display_label="failed",
          model="muse/muse-coding", model_label="Muse Coding",
          fail_reason="session run failed: boom two", thread_id=None,
          finished_at="2026-11-29T08:00:00Z"),
        s(f"f1-{run}", title=f"E2E Clear Finished {run}", state="closed",
          display_section="finished", finished_at="2026-11-24T10:00:00Z"),
    ],
}))
PY
)
DQ_SEED "$SEED"
DQ_LAUNCH

long_press_text() { # TEXT
    local center x y
    e2e_scroll_to_text "$1" 12
    center=$(e2e_node_center "$1")
    read -r x y <<< "$center"
    adb_e shell input swipe "$x" "$y" "$x" "$y" 1000
    sleep 1
}

assert_failed_count() { # N
    DQ_STATE | python3 -c "
import json, sys
data = json.load(sys.stdin)
assert len(data['state']['failed']) == $1, data['state']['failed']
print('e2e: ok - failed count == $1')
"
}

# Long-press the Failed header: the confirmation dialog names the
# count and what clearing does.
long_press_text "Failed"
e2e_wait_text "Clear failed sessions?" 10
e2e_assert_text "Clear 2 failed sessions?"
e2e_assert_text "settles their dev sessions"
e2e_screenshot 00-clear-failed-dialog
e2e_assert_status_bar_legible "$E2E_OUT/00-clear-failed-dialog.png" clear-dialog

# Cancel: dialog closes, records untouched in the backend and the
# Failed section still shows its count.
e2e_tap_text "Cancel"
e2e_wait_gone "Clear failed sessions?" 10
assert_failed_count 2
e2e_scroll_to_text "Failed" 12
e2e_assert_text "(2)"

# Long-press on a different header (Finished) opens no dialog.
long_press_text "Finished"
if e2e_text_on_screen "Clear failed sessions?"; then
    echo "e2e: long-press on Finished opened the clear dialog" >&2
    exit 1
fi

# Confirm: both failed records close and settle, Failed section is
# gone, the finished record is untouched.
long_press_text "Failed"
e2e_wait_text "Clear failed sessions?" 10
e2e_tap_text "Clear"
e2e_wait_gone "E2E Clear One $RUN_ID" 15
assert_failed_count 0
DQ_STATE > "$E2E_OUT/state-after-clear.json"
python3 - "$RUN_ID" "$E2E_OUT/state-after-clear.json" <<'PY'
import json, sys
data = json.load(open(sys.argv[2]))
run = sys.argv[1]
by_id = {s["id"]: s for s in data["sessions"]}
for sid in (f"x1-{run}", f"x2-{run}"):
    assert by_id[sid]["state"] == "closed", by_id[sid]
    assert by_id[sid]["display_section"] == "hidden", by_id[sid]
assert by_id[f"f1-{run}"]["display_section"] == "finished"
assert data["settled_threads"] == [f"t-clear-{run}"], data["settled_threads"]
print("e2e: ok - both failed closed, thread settled, finished untouched")
PY
e2e_wait_gone "E2E Clear Two $RUN_ID" 10
# Relaunch to a known scroll position (top), then the finished
# record is reachable by scrolling down.
adb_e shell am force-stop "$PKG"
DQ_LAUNCH
e2e_scroll_to_text "E2E Clear Finished $RUN_ID" 12
e2e_screenshot 01-after-clear
e2e_assert_status_bar_legible "$E2E_OUT/01-after-clear.png" after-clear

# --- posture legs on fold AVDs ------------------------------------------------
FOLD_DISPLAYS=$(adb_e shell dumpsys SurfaceFlinger --display-id 2>/dev/null | grep -c "^Display ")
STATE=$(adb_e shell cmd device_state print-state 2>/dev/null | tr -dc '0-9')
if [ -n "$STATE" ] && [ "${FOLD_DISPLAYS:-0}" -ge 2 ]; then
    # Reseed in the folded posture and run the whole flow there.
    DQ_SEED "$SEED"
    adb_e emu fold; sleep 5
    adb_e shell am force-stop "$PKG"
    DQ_LAUNCH
    long_press_text "Failed"
    e2e_wait_text "Clear failed sessions?" 10
    e2e_screenshot_matching_display 02-clear-failed-dialog-folded
    e2e_assert_status_bar_legible "$E2E_OUT/02-clear-failed-dialog-folded.png" clear-dialog-folded
    e2e_tap_text "Cancel"
    e2e_wait_gone "Clear failed sessions?" 10
    assert_failed_count 2
    long_press_text "Failed"
    e2e_wait_text "Clear 2 failed sessions?" 10
    e2e_tap_text "Clear"
    e2e_wait_gone "E2E Clear One $RUN_ID" 15
    assert_failed_count 0
    e2e_screenshot_matching_display 03-after-clear-folded
    e2e_assert_status_bar_legible "$E2E_OUT/03-after-clear-folded.png" after-clear-folded
    adb_e emu unfold; sleep 4
fi

echo "e2e: PASS - clear-failed (long-press Failed header, cancel untouched, confirm settles + removes all failed, other headers unaffected)"

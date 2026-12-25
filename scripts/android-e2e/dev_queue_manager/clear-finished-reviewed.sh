#!/usr/bin/env bash
# dev_queue_manager clear-finished-reviewed: long-pressing the Finished
# or Reviewed header opens the confirmation dialog for that section;
# Cancel leaves every record untouched, Clear settles and hides them
# (looping the per-record close route on the LOCAL API double, never
# the production queue) so the section empties, while the other
# sections stay put. Covers both record shapes the daemon's close
# now accepts: finished plain / reviewed in state finished, and
# reviewed already closed by the reviewed close (reviewed_closeout_done
# set). One record carries no thread id: a thread already gone still
# closes.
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
        s(f"q1-{run}", title=f"E2E Stay Queued {run}",
          env="host-b", branch="t3/stay"),
        s(f"f1-{run}", title=f"E2E Fin Threaded {run}", state="closed",
          display_section="finished", finished_at="2026-12-24T10:00:00Z",
          thread_id=f"t-fin-{run}"),
        s(f"f2-{run}", title=f"E2E Fin Threadless {run}", state="finished",
          display_section="finished", finished_at="2026-12-24T11:00:00Z"),
        s(f"v1-{run}", title=f"E2E Rev Closed {run}", state="closed",
          display_section="finished", finished_at="2026-12-24T12:00:00Z",
          reviewed_at="2026-12-24T13:00:00Z",
          reviewed_closeout_done=True, closed_at="2026-12-24T13:00:00Z"),
        s(f"v2-{run}", title=f"E2E Rev Open {run}", state="finished",
          display_section="finished", finished_at="2026-12-24T14:00:00Z",
          reviewed_at="2026-12-24T15:00:00Z"),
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

assert_count() { # LIST_FIELD N
    DQ_STATE | python3 -c "
import json, sys
data = json.load(sys.stdin)
got = len(data['state']['$1'])
assert got == $2, {'$1': data['state']['$1']}
print('e2e: ok - $1 count == $2')
"
}

# Long-press the Finished header: the dialog names the count and what
# clearing does.
long_press_text "Finished"
e2e_wait_text "Clear finished sessions?" 10
e2e_assert_text "Clear 2 finished sessions? Clearing settles their dev sessions and removes the records from the list."
e2e_screenshot 00-clear-finished-dialog
e2e_assert_status_bar_legible "$E2E_OUT/00-clear-finished-dialog.png" clear-finished-dialog

# Cancel: nothing changes in the backend or on screen.
e2e_tap_text "Cancel"
e2e_wait_gone "Clear finished sessions?" 10
assert_count finished 2
assert_count reviewed 2
e2e_scroll_to_text "Finished" 12
e2e_assert_text "(2)"

# Clear: both finished records close and settle, the Finished section
# empties, the reviewed records are untouched.
long_press_text "Finished"
e2e_wait_text "Clear finished sessions?" 10
e2e_tap_text "Clear"
e2e_wait_gone "E2E Fin Threaded $RUN_ID" 15
assert_count finished 0
assert_count reviewed 2
DQ_STATE > "$E2E_OUT/state-after-finished.json"
python3 - "$RUN_ID" "$E2E_OUT/state-after-finished.json" <<'PY'
import json, sys
run = sys.argv[1]
data = json.load(open(sys.argv[2]))
by_id = {s["id"]: s for s in data["sessions"]}
for sid in (f"f1-{run}", f"f2-{run}"):
    assert by_id[sid]["state"] == "closed", by_id[sid]
    assert by_id[sid]["display_section"] == "hidden", by_id[sid]
    assert by_id[sid].get("thread_settled") is True, by_id[sid]
for sid in (f"v1-{run}", f"v2-{run}"):
    assert by_id[sid]["display_section"] == "finished", by_id[sid]
assert by_id[f"q1-{run}"]["display_section"] == "queued", by_id[f"q1-{run}"]
assert data["settled_threads"] == [f"t-fin-{run}"], data["settled_threads"]
print("e2e: ok - finished closed + settled, reviewed/queued untouched")
PY

# Long-press the Reviewed header (starts collapsed): the dialog names
# the count and what clearing does.
long_press_text "Reviewed"
e2e_wait_text "Clear reviewed sessions?" 10
e2e_assert_text "Clear 2 reviewed sessions? Clearing settles their dev sessions and removes the records from the list."
e2e_screenshot 01-clear-reviewed-dialog
e2e_assert_status_bar_legible "$E2E_OUT/01-clear-reviewed-dialog.png" clear-reviewed-dialog

# Cancel, then confirm through the same flow.
e2e_tap_text "Cancel"
e2e_wait_gone "Clear reviewed sessions?" 10
assert_count reviewed 2
long_press_text "Reviewed"
e2e_wait_text "Clear reviewed sessions?" 10
e2e_tap_text "Clear"
e2e_wait_gone "E2E Rev Closed $RUN_ID" 15
assert_count reviewed 0
DQ_STATE > "$E2E_OUT/state-after-reviewed.json"
python3 - "$RUN_ID" "$E2E_OUT/state-after-reviewed.json" <<'PY'
import json, sys
run = sys.argv[1]
data = json.load(open(sys.argv[2]))
by_id = {s["id"]: s for s in data["sessions"]}
for sid in (f"v1-{run}", f"v2-{run}"):
    assert by_id[sid]["state"] == "closed", by_id[sid]
    assert by_id[sid]["display_section"] == "hidden", by_id[sid]
    assert by_id[sid].get("thread_settled") is True, by_id[sid]
for sid in (f"f1-{run}", f"f2-{run}"):
    assert by_id[sid]["display_section"] == "hidden", by_id[sid]
assert by_id[f"q1-{run}"]["display_section"] == "queued", by_id[f"q1-{run}"]
print("e2e: ok - reviewed closed + settled, finished stays hidden, queued untouched")
PY

# --- folded-posture leg on the fold AVD ---------------------------------------
FOLD_DISPLAYS=$(adb_e shell dumpsys SurfaceFlinger --display-id 2>/dev/null | grep -c "^Display ")
STATE=$(adb_e shell cmd device_state print-state 2>/dev/null | tr -dc '0-9')
if [ -n "$STATE" ] && [ "${FOLD_DISPLAYS:-0}" -ge 2 ]; then
    DQ_SEED "$SEED"
    adb_e emu fold; sleep 5
    adb_e shell am force-stop "$PKG"
    DQ_LAUNCH
    long_press_text "Finished"
    e2e_wait_text "Clear finished sessions?" 10
    e2e_screenshot_matching_display 02-clear-finished-dialog-folded
    e2e_assert_status_bar_legible "$E2E_OUT/02-clear-finished-dialog-folded.png" clear-finished-dialog-folded
    e2e_tap_text "Cancel"
    e2e_wait_gone "Clear finished sessions?" 10
    assert_count finished 2
    long_press_text "Finished"
    e2e_wait_text "Clear 2 finished sessions?" 10
    e2e_tap_text "Clear"
    e2e_wait_gone "E2E Fin Threaded $RUN_ID" 15
    assert_count finished 0
    e2e_screenshot_matching_display 03-after-clear-finished-folded
    e2e_assert_status_bar_legible "$E2E_OUT/03-after-clear-finished-folded.png" after-clear-finished-folded
    adb_e emu unfold; sleep 4
fi

echo "e2e: PASS - clear-finished-reviewed (long-press Finished/Reviewed headers, cancel untouched, confirm settles + removes each section's records, other sections unaffected)"

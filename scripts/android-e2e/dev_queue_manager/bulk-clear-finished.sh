#!/usr/bin/env bash
# dev_queue_manager bulk-clear-finished: production shape. A Finished
# section of ~300 records mixing the four real shapes — finished
# (threadless and threaded), native ready-for-review, already closed
# with an unfinished closeout (closeout_unarranged), plus a closed
# record that is the sole tracker of a live thread (displays as
# running, never in the section). One long-press → Clear must send
# EXACTLY ONE bulk POST api/sessions/clear on the LOCAL API double
# (never the production queue), empty the Finished section in the
# refreshed state, and leave the live-thread tracker, Failed,
# Reviewed, and Queued records untouched. This is the test that
# would have caught the v59/v60 bug: the per-record close loop
# (one POST api/sessions/<id>/close per record) fails the one-clear-
# request assertion, and a section still populated after the call
# fails the empty-section assertion.
#
# A second leg clears the single Failed record afterward and asserts
# the outcome snackbar ("closed 1") on screen: the outcome display is
# checked on a small list, where each dump completes inside the
# snackbar's on-screen window (the ~300-record leg cannot).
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

sessions = []
# The four finished-section shapes the daemon's close accepts,
# interleaved like a real backlog (292 plain + 4 ready-for-review).
for i in range(292):
    if i % 3 == 0:
        # Plain finished, threadless: the work is done, the thread is
        # long gone from the live list.
        sessions.append(s(
            f"f{i}-{run}", title=f"E2E Bulk Fin {run} {i:03d}",
            state="finished", display_section="finished",
            branch=f"t3/bulk-{i:03d}", thread_id=None,
            finished_at="2026-12-24T10:00:00Z"))
    elif i % 3 == 1:
        # Finished with a thread: the close settles it.
        sessions.append(s(
            f"f{i}-{run}", title=f"E2E Bulk Fin {run} {i:03d}",
            state="finished", display_section="finished",
            branch=f"t3/bulk-{i:03d}", thread_id=f"t-bulk-{run}-{i:03d}",
            finished_at="2026-12-24T11:00:00Z"))
    else:
        # Already closed by a thinner write, closeout never arranged
        # (closeout_unarranged): the guard's repair case closes it again.
        sessions.append(s(
            f"f{i}-{run}", title=f"E2E Bulk Fin {run} {i:03d}",
            state="closed", display_section="finished",
            branch=f"t3/bulk-{i:03d}", thread_id=f"t-bulk-{run}-{i:03d}",
            finished_at="2026-12-24T12:00:00Z"))
# Native ready-for-review: finished work waiting on the manager's
# mark-done, shown under Finished with its own sublabel.
for i in range(4):
    sessions.append(s(
        f"r{i}-{run}", title=f"E2E Bulk RFR {run} {i:03d}",
        state="ready_for_review", display_section="finished",
        display_label="ready for review", engine="muse-native",
        branch=f"native/bulk-rfr-{i:03d}",
        finished_at="2026-12-24T13:00:00Z"))
# Closed record that is the SOLE tracker of a live thread: the display
# rules show it as running (until an open record adopts the thread its
# mirror is the only truth about that work), so it is not in the
# Finished section and the bulk clear must not touch it.
sessions.append(s(
    f"lt-{run}", title=f"E2E Bulk Live Tracker {run}",
    state="closed", display_section="running", display_label="working",
    branch="t3/bulk-live", thread_id=f"t-bulk-live-{run}",
    finished_at="2026-12-24T09:00:00Z"))
# The other sections must come through untouched.
sessions.append(s(
    f"x1-{run}", title=f"E2E Bulk Failed {run}", state="failed",
    display_section="failed", display_label="failed",
    fail_reason="session run failed: boom", thread_id=f"t-bulk-fail-{run}",
    finished_at="2026-12-24T08:00:00Z"))
sessions.append(s(
    f"v1-{run}", title=f"E2E Bulk Reviewed {run}", state="closed",
    display_section="finished", finished_at="2026-12-24T07:00:00Z",
    reviewed_at="2026-12-24T07:30:00Z",
    reviewed_closeout_done=True))
sessions.append(s(
    f"q1-{run}", title=f"E2E Bulk Queued {run}",
    env="host-b", branch="t3/bulk-queued"))

print(json.dumps({
    "target": 3, "enabled": True, "token_reset": None,
    "sessions": sessions,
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

wait_count_zero() { # wait until the dump carries a "(0)" section count
    for _ in $(seq 1 30); do
        if e2e_text_on_screen "(0)"; then return 0; fi
        sleep 1
    done
    echo "e2e: Finished header never showed (0)" >&2
    return 1
}

# 296 records the display rules show in Finished (292 mixed + 4 RFR).
FINISHED_COUNT=296

# The section renders at production size before anything is tapped:
# the Finished header shows its count.
e2e_scroll_to_text "Finished" 20
e2e_assert_text "($FINISHED_COUNT)"
e2e_screenshot 00-finished-populated
e2e_assert_status_bar_legible "$E2E_OUT/00-finished-populated.png" finished-populated

# Long-press: the dialog names the full count.
long_press_text "Finished"
e2e_wait_text "Clear finished sessions?" 15
e2e_assert_text "Clear $FINISHED_COUNT finished sessions? Clearing settles their dev sessions and removes the records from the list."
e2e_screenshot 01-clear-dialog
e2e_assert_status_bar_legible "$E2E_OUT/01-clear-dialog.png" clear-dialog

# Confirm: ONE bulk call, then ONE refresh, and the header count is
# zero in the refreshed state.
e2e_tap_text "Clear"
wait_count_zero
e2e_screenshot 02-after-clear
e2e_assert_status_bar_legible "$E2E_OUT/02-after-clear.png" after-clear

# The live-thread tracker still shows (running), near the top.
e2e_scroll_to_text "E2E Bulk Live Tracker $RUN_ID" 20
e2e_screenshot 03-tracker-still-running
e2e_assert_status_bar_legible "$E2E_OUT/03-tracker-still-running.png" tracker-still-running

# Second leg: clear the single Failed record, and catch the outcome
# snackbar (the closed count, plain) on the now-small tree.
long_press_text "Failed"
e2e_wait_text "Clear failed sessions?" 15
e2e_assert_text "Clear 1 failed session? Clearing settles their dev sessions and removes the records from the list."
e2e_tap_text "Clear"
e2e_wait_text "clear failed: closed 1" 20 \
    || { echo "e2e: outcome snackbar missing" >&2; exit 1; }
e2e_screenshot 04-outcome-snackbar
e2e_assert_status_bar_legible "$E2E_OUT/04-outcome-snackbar.png" outcome-snackbar

# Double-side: exactly TWO clear requests reached the endpoint, one
# per section, and ZERO per-record close calls (the old per-record
# loop would have sent 297 closes and no clear request at all). The
# sections emptied: every finished-section record is hidden except
# the live-thread tracker, the failed record is hidden too, and
# Reviewed/Queued are untouched.
DQ_STATE > "$E2E_OUT/state-after-clear.json"
python3 - "$RUN_ID" "$FINISHED_COUNT" "$E2E_OUT/state-after-clear.json" <<'PY'
import json, sys
run = sys.argv[1]
want_count = int(sys.argv[2])
data = json.load(open(sys.argv[3]))

assert data["clear_requests"] == [
    {"section": "finished"}, {"section": "failed"},
], data["clear_requests"]
print("e2e: ok - exactly one bulk clear request per section, no others")
assert data["close_count"] == 0, data["close_count"]
print("e2e: ok - zero per-record close calls")

state = data["state"]
assert len(state["finished"]) == 0, len(state["finished"])
assert len(state["failed"]) == 0, len(state["failed"])
print("e2e: ok - Finished and Failed sections empty in refreshed state")

by_id = {s["id"]: s for s in data["sessions"]}
closed = 0
for sid, doc in by_id.items():
    if sid.startswith(("f", "r")) and f"-{run}" in sid:
        assert doc["state"] == "closed", (sid, doc["state"])
        assert doc["display_section"] == "hidden", (sid, doc["display_section"])
        assert doc.get("thread_settled") is True, (sid, doc.get("thread_settled"))
        closed += 1
assert closed == want_count, (closed, want_count)
print(f"e2e: ok - all {want_count} finished-section records closed + hidden")
assert by_id[f"x1-{run}"]["display_section"] == "hidden", by_id[f"x1-{run}"]
assert f"t-bulk-fail-{run}" in data["settled_threads"], data["settled_threads"]

tracker = by_id[f"lt-{run}"]
assert tracker["display_section"] == "running", tracker["display_section"]
assert tracker["state"] == "closed", tracker["state"]
assert f"t-bulk-live-{run}" not in data["settled_threads"], data["settled_threads"]
assert len(state["running"]) == 1 and state["running"][0]["id"] == f"lt-{run}"
print("e2e: ok - live-thread tracker untouched, still displays as running")

assert by_id[f"v1-{run}"]["display_section"] == "finished", by_id[f"v1-{run}"]
assert len(state["reviewed"]) == 1
assert by_id[f"q1-{run}"]["display_section"] == "queued", by_id[f"q1-{run}"]
assert len(state["queued"]) == 1
print("e2e: ok - reviewed/queued sections untouched")
PY

echo "e2e: PASS - bulk-clear-finished (one bulk call per section empties a ~300-record Finished section, per-record loop and leftover records would fail it)"

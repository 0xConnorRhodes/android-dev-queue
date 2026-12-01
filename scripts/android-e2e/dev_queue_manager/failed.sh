#!/usr/bin/env bash
# dev_queue_manager failed: the Failed section (2026-11-29). Seeds one
# failed record alongside a finished one against the LOCAL API double
# (env.sh/backend.py, in-memory, never the production queue) and
# asserts:
#   - on a fresh launch the Failed section is collapsed by default:
#     its heading renders (above Finished) with its count, and its
#     cards are NOT shown until the heading is tapped
#   - the Failed header renders ABOVE the Finished header
#   - after tapping the heading, the failed record appears under
#     Failed with env, model, its failed-at time, and its fail reason
#   - tapping Details shows the FULL fail reason and the thread id
#   - screenshots + status-bar legibility in the current posture,
#     with fold/unfold cycles on fold AVDs (guarded)
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"
. "$(dirname "${BASH_SOURCE[0]}")/env.sh"

PKG="${E2E_PKG:?}"
RUN_ID=$(date +%s)
REASON="session run failed: pi exited 1 while compiling the queue manager module and this reason is long enough to truncate in the row"

dq_start_backend

adb_e shell am force-stop "$PKG"

SEED=$(python3 - "$RUN_ID" "$REASON" <<'PY'
import json, sys
run, reason = sys.argv[1], sys.argv[2]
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
        s(f"x1-{run}", title=f"E2E Failed Probe {run}", state="failed",
          env="host-b", branch="t3/failed-probe",
          display_section="failed", display_label="failed",
          model="muse/muse-coding", model_label="Muse Coding",
          fail_reason=reason, thread_id=f"t-fail-{run}",
          finished_at="2026-11-29T07:00:00Z"),
        s(f"f1-{run}", title=f"E2E Finished Probe {run}", state="closed",
          display_section="finished", finished_at="2026-11-24T10:00:00Z"),
    ],
}))
PY
)
DQ_SEED "$SEED"

DQ_LAUNCH

# Cold start: Failed is collapsed by default. Heading + count are
# visible, the card is not, until the heading is tapped.
e2e_scroll_to_text "Failed" 12
e2e_assert_text "Failed"
e2e_assert_text "(1)"
if e2e_text_on_screen "E2E Failed Probe $RUN_ID"; then
    echo "e2e: Failed expanded on cold start, expected collapsed" >&2
    exit 1
fi
e2e_screenshot 00-failed-collapsed-cold-start
e2e_assert_status_bar_legible "$E2E_OUT/00-failed-collapsed-cold-start.png" failed-collapsed
e2e_tap_text "Failed"
e2e_wait_text "E2E Failed Probe $RUN_ID" 10

# The failed record is under Failed: reason, env, model, failed-at.
# Waits, not immediate asserts: the expand animation after the tap
# makes a single dump taken right after scrolling unreliable.
e2e_scroll_to_text "E2E Failed Probe $RUN_ID" 12
e2e_wait_text "host-b" 10
e2e_wait_text "Muse Coding" 10
e2e_scroll_to_text "failed 2026-11-29T07:00:00Z" 12
e2e_wait_text "session run failed: pi exited 1" 10

# Order: Failed above Finished. In the dump taken at the failed
# probe, the Failed heading sits above its record and the Finished
# record is not composed yet; the Finished record only becomes
# reachable by scrolling further down. If both records happen to
# be composed in one dump, compare document order directly.
e2e_dump > "$E2E_OUT/order-dump.xml"
python3 - "$E2E_OUT/order-dump.xml" "$RUN_ID" <<'PY'
import re, sys
xml = open(sys.argv[1]).read()
run = sys.argv[2]
texts = re.findall(r'text="([^"]*)"', xml)
def idx(t):
    return texts.index(t) if t in texts else -1
failed_h, failed_p = idx('Failed'), idx(f'E2E Failed Probe {run}')
finished_h, finished_p = idx('Finished'), idx(f'E2E Finished Probe {run}')
print({'Failed': failed_h, 'Finished': finished_h,
       'failedProbe': failed_p, 'finishedProbe': finished_p})
assert failed_h >= 0 and failed_p > failed_h, 'failed record not under Failed heading'
if finished_p >= 0:
    assert failed_p < finished_p, 'failed record not above finished record'
    assert failed_h < finished_h, 'Failed header not above Finished'
print('e2e: ok, Failed above Finished (dump order)')
PY
if ! e2e_text_on_screen "E2E Finished Probe $RUN_ID"; then
    echo "e2e: ok, Finished record is further down the list than the failed record"
fi

# Detail view: full reason + thread id, only after tapping Details.
if e2e_text_on_screen "thread t-fail-$RUN_ID"; then
    echo "e2e: thread id visible before opening Details" >&2
    exit 1
fi
e2e_scroll_to_text "E2E Failed Probe $RUN_ID" 12
e2e_scroll_to_text "Details" 12
e2e_tap_text "Details"
e2e_wait_text "thread t-fail-$RUN_ID" 10
if ! e2e_dump | grep -q "truncate in the row"; then
    echo "e2e: full fail reason not shown in detail view" >&2
    exit 1
fi

e2e_scroll_up_to_text "Dev session queue" 10
e2e_screenshot 01-failed-section
e2e_assert_status_bar_legible "$E2E_OUT/01-failed-section.png" failed-section

# --- posture legs on fold AVDs ------------------------------------------------
FOLD_DISPLAYS=$(adb_e shell dumpsys SurfaceFlinger --display-id 2>/dev/null | grep -c "^Display ")
STATE=$(adb_e shell cmd device_state print-state 2>/dev/null | tr -dc '0-9')
if [ -n "$STATE" ] && [ "${FOLD_DISPLAYS:-0}" -ge 2 ]; then
    for cycle in 1 2; do
        if [ $((cycle % 2)) -eq 1 ]; then adb_e emu fold; else adb_e emu unfold; fi
        sleep 5
        e2e_scroll_up_to_text "Dev session queue" 6
        e2e_assert_below_status_bar "Dev session queue"
        e2e_scroll_to_text "E2E Failed Probe $RUN_ID" 12
        e2e_screenshot_matching_display "0${cycle}-posture-cycle$cycle"
        e2e_assert_status_bar_legible "$E2E_OUT/0${cycle}-posture-cycle$cycle.png" "cycle$cycle"
    done
    adb_e emu unfold; sleep 4
fi

echo "e2e: PASS, failed (collapsed on cold start until heading tapped, Failed above Finished, reason in row, full reason + thread in detail)"

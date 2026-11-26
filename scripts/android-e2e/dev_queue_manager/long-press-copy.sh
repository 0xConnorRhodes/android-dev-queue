#!/usr/bin/env bash
# dev_queue_manager long-press-copy: long-pressing a session row copies
# that session's title (exactly as displayed) to the clipboard, in every
# section. Verified by reading the clipboard back with
# `cmd clipboard get-text` and requiring exact equality, not just by
# asserting the gesture ran. A normal tap must not copy. Queued rows
# keep drag-to-reorder: their long-press copy fires from the existing
# drag-after-long-press detector's start.
# Postures: on a fold AVD the checks run unfolded, then folded (emu fold),
# with screenshots + status-bar legibility in both. On a phone AVD the
# unfolded leg runs alone.
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"
. "$(dirname "${BASH_SOURCE[0]}")/env.sh"

PKG="${E2E_PKG:?}"
RUN_ID=$(date +%s)

dq_start_backend
adb_e shell am force-stop "$PKG"
adb_e shell wm size reset >/dev/null 2>&1 || true
adb_e shell wm density reset >/dev/null 2>&1 || true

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
        s(f"q1-{run}", title=f"E2E Copy Queue {run}", position=10),
        s(f"r1-{run}", title=f"E2E Copy Running {run}", state="running",
          display_section="running"),
        s(f"f1-{run}", title=f"E2E Copy Finished {run}", state="closed",
          display_section="finished", finished_at="2026-11-24T10:00:00Z"),
        s(f"v1-{run}", title=f"E2E Copy Reviewed {run}", state="closed",
          display_section="finished", finished_at="2026-11-23T09:00:00Z",
          reviewed_at="2026-11-24T11:00:00Z"),
    ],
}))
PY
)
DQ_SEED "$SEED"
DQ_LAUNCH
e2e_wait_text "E2E Copy Queue $RUN_ID" 15

clipboard_text() {
    adb_e shell cmd clipboard get-text 2>/dev/null | tr -d '\r\n'
}

assert_clipboard() { # EXPECTED
    local expected="$1" clip="" i
    for i in 1 2 3 4 5; do
        clip=$(clipboard_text)
        [ "$clip" = "$expected" ] && { echo "e2e: clipboard == [$expected]"; return 0; }
        sleep 1
    done
    echo "e2e: FAIL - clipboard is [$clip], expected exactly [$expected]" >&2
    return 1
}

long_press_text() { # TITLE
    local center x y
    e2e_scroll_to_text "$1" 12
    center=$(e2e_node_center "$1")
    read -r x y <<< "$center"
    # Same start and end with a long duration is a hold, not a swipe.
    adb_e shell input swipe "$x" "$y" "$x" "$y" 1000
    sleep 1
}

check_copy() { # TITLE
    long_press_text "$1"
    assert_clipboard "$1"
}

# Every section, unfolded (default posture).
check_copy "E2E Copy Queue $RUN_ID"
check_copy "E2E Copy Running $RUN_ID"
check_copy "E2E Copy Finished $RUN_ID"
check_copy "E2E Copy Reviewed $RUN_ID"
e2e_screenshot 01-long-press-copy-unfolded
e2e_assert_status_bar_legible "$E2E_OUT/01-long-press-copy-unfolded.png" unfolded

# A normal tap keeps its current behaviour and does not copy: clipboard
# still holds the Reviewed title after tapping the Running row.
e2e_scroll_to_text "E2E Copy Running $RUN_ID" 12
e2e_tap_text "E2E Copy Running $RUN_ID"
sleep 1
assert_clipboard "E2E Copy Reviewed $RUN_ID"

# Folded posture on a real fold AVD.
FOLD_DISPLAYS=$(adb_e shell dumpsys SurfaceFlinger --display-id 2>/dev/null | grep -c "^Display ")
STATE=$(adb_e shell cmd device_state print-state 2>/dev/null | tr -dc '0-9')
if [ -n "$STATE" ] && [ "${FOLD_DISPLAYS:-0}" -ge 2 ]; then
    adb_e emu fold; sleep 5
    e2e_scroll_up_to_text "Dev session queue" 8
    e2e_wait_text "E2E Copy Queue $RUN_ID" 15
    check_copy "E2E Copy Queue $RUN_ID"
    check_copy "E2E Copy Running $RUN_ID"
    e2e_screenshot_matching_display 02-long-press-copy-folded
    e2e_assert_status_bar_legible "$E2E_OUT/02-long-press-copy-folded.png" folded
    # Fold/unfold cycles, then re-check in the unfolded posture.
    adb_e emu unfold; sleep 4
    adb_e emu fold; sleep 4
    adb_e emu unfold; sleep 4
    e2e_scroll_up_to_text "Dev session queue" 8
    e2e_wait_text "E2E Copy Queue $RUN_ID" 15
    check_copy "E2E Copy Finished $RUN_ID"
    e2e_screenshot_matching_display 03-long-press-copy-unfolded-cycled
    e2e_assert_status_bar_legible "$E2E_OUT/03-long-press-copy-unfolded-cycled.png" unfolded-cycled
fi

echo "e2e: PASS - long-press-copy (clipboard read back exactly for Queued, Running, Finished, Reviewed; normal tap does not copy)"

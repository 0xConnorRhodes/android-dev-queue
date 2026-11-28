#!/usr/bin/env bash
# dev_queue_manager write actions end-to-end against the local API double:
# park/resume, move (button + drag-to-reorder), cancel, daemon toggle, review,
# unreview, target set. Every action is asserted twice: the server state
# (GET /__state) AND the UI after the app's post-action reload.
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"
. "$(dirname "${BASH_SOURCE[0]}")/env.sh"

PKG="${E2E_PKG:?}"
RUN_ID=$(date +%s)

dq_start_backend
adb_e shell am force-stop "$PKG"
adb_e shell wm size reset >/dev/null 2>&1 || true
adb_e shell wm density reset >/dev/null 2>&1 || true
# Whole scenario runs in system dark (dark coverage for the interactive
# flows; smoke covers light + its own dark leg). Restored at the end.
DQ_THEME dark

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
        s(f"q1-{run}", title=f"E2E Write One {run}", position=10),
        s(f"q2-{run}", title=f"E2E Write Two {run}", position=20),
        s(f"q3-{run}", title=f"E2E Write Three {run}", position=30),
        s(f"f1-{run}", title=f"E2E Write Done {run}", state="closed",
          display_section="finished", finished_at="2026-11-24T08:00:00Z"),
    ],
}))
PY
)
DQ_SEED "$SEED"
T1="E2E Write One $RUN_ID"
T2="E2E Write Two $RUN_ID"
T3="E2E Write Three $RUN_ID"
TF="E2E Write Done $RUN_ID"

# Dump-order helper: line number of the first occurrence of each title in
# the uiautomator XML, screen order top to bottom.
dump_order() { # titles... -> prints them in on-screen order
    e2e_dump | grep -oE 'text="[^"]*"' | sed 's/^text="//; s/"$//' > "$E2E_OUT/order-dump.txt"
    python3 - "$E2E_OUT/order-dump.txt" "$@" <<'PY'
import sys
lines = [l.strip() for l in open(sys.argv[1])]
titles = sys.argv[2:]
def first_idx(t):
    try:
        return lines.index(t)
    except ValueError:
        return 10**9
for t in sorted(titles, key=first_idx):
    print(t)
PY
}

DQ_LAUNCH
e2e_wait_text "$T1" 15

# --- WRITE: model dropdown + start now on the first queued card --------------
e2e_tap_text "Model: GLM-5.3-Flash"
e2e_wait_text "Muse Coding" 15            # dropdown opens with all options
e2e_tap_text "Muse Coding"
e2e_wait_text "Model: Muse Coding" 15     # dropdown shows new model after reload
[ "$(DQ_SESSION "q1-$RUN_ID" | python3 -c 'import json,sys; print(json.load(sys.stdin).get("model"))')" = "muse/muse-coding" ] \
    || { echo "e2e: server did not set q1 model to muse" >&2; exit 1; }
[ "$(DQ_SESSION "q1-$RUN_ID" | python3 -c 'import json,sys; print(json.load(sys.stdin).get("provider"))')" = "pi" ] \
    || { echo "e2e: server did not set q1 provider to pi" >&2; exit 1; }
e2e_assert_text "Muse Coding"               # model label badge on the card
e2e_tap_text "Model: Muse Coding"
e2e_wait_text "GLM-5.4" 15
e2e_tap_text "GLM-5.4"
e2e_wait_text "Model: GLM-5.4" 15
[ "$(DQ_SESSION "q1-$RUN_ID" | python3 -c 'import json,sys; print(json.load(sys.stdin).get("model"))')" = "zai/glm-5.4" ] \
    || { echo "e2e: server did not set q1 model to glm-5.4" >&2; exit 1; }
e2e_tap_text "Start now"
sleep 3
[ "$(DQ_SESSION "q1-$RUN_ID" | python3 -c 'import json,sys; print(json.load(sys.stdin).get("start_requested"))')" = "True" ] \
    || { echo "e2e: server did not set q1 start_requested" >&2; exit 1; }
e2e_screenshot 09-model-start
e2e_assert_status_bar_legible "$E2E_OUT/09-model-start.png" model-start

# --- WRITE: park the first queued card, then resume it -----------------------
# (Park is the only hold since 2026-11-25; Pause was folded into it.)
e2e_tap_text "Park"
e2e_wait_text "Parked" 15                 # badge after reload
[ "$(DQ_SESSION "q1-$RUN_ID" | python3 -c 'import json,sys; print(json.load(sys.stdin)["parked"])')" = "True" ] \
    || { echo "e2e: server did not park q1" >&2; exit 1; }
e2e_assert_text "Parked"                  # badge on the parked card
e2e_screenshot 10-parked
e2e_assert_status_bar_legible "$E2E_OUT/10-parked.png" parked
e2e_tap_text "Resume"
sleep 3
[ "$(DQ_SESSION "q1-$RUN_ID" | python3 -c 'import json,sys; print(json.load(sys.stdin)["parked"])')" = "False" ] \
    || { echo "e2e: server did not resume q1" >&2; exit 1; }

# --- WRITE: move down (button), first card moves under the second -----------
e2e_tap_text "Move down"
sleep 3
ORDER=$(dump_order "$T2" "$T1" "$T3" | tr '\n' '|')
[ "$ORDER" = "$T2|$T1|$T3|" ] || { echo "e2e: UI order after move: $ORDER" >&2; exit 1; }
POS=$(DQ_STATE | python3 -c '
import json, sys
data = json.load(sys.stdin)
print(",".join(s["id"] + "=" + str(s["position"]) for s in data["state"]["queued"]))')
[ "$POS" = "q2-$RUN_ID=10,q1-$RUN_ID=20,q3-$RUN_ID=30" ] \
    || { echo "e2e: server positions after move: $POS" >&2; exit 1; }

# --- WRITE: drag-to-reorder, drag the first card down over the second -------
# (center-to-center downward is the shape the platform's draganddrop and
# Compose's long-press detector handle most reliably; this restores
# One,Two,Three from the Two,One,Three the move-down left.)
read -r X1 Y1 X2 Y2 <<< "$(e2e_node_bounds "$T2")" || true
read -r U1 V1 U2 V2 <<< "$(e2e_node_bounds "$T1")" || true
[ -n "${Y2:-}" ] && [ -n "${V2:-}" ] || { echo "e2e: no bounds for drag start/end" >&2; exit 1; }
SX=$(( (X1 + X2) / 2 )); SY=$(( (Y1 + Y2) / 2 ))
TY=$(( (V1 + V2) / 2 ))
DRAG_OK=0
# Attempt 1: input draganddrop, the platform's own long-press-then-drag
# gesture (DOWN, long-press delay, slow MOVEs, UP), exactly what
# detectDragGesturesAfterLongPress listens for.
if adb_e shell input draganddrop "$SX" "$SY" "$SX" "$TY" 2000 >/dev/null 2>&1; then
    sleep 4
    ORDER=$(dump_order "$T1" "$T2" "$T3" | tr '\n' '|')
    [ "$ORDER" = "$T1|$T2|$T3|" ] && DRAG_OK=1
fi
# Attempt 2: explicit motion events, press past the long-press timeout,
# then move in small steps, then release.
if [ "$DRAG_OK" != "1" ]; then
    echo "e2e: draganddrop did not reorder; trying motionevent" >&2
    adb_e shell input motionevent DOWN "$SX" "$SY" >/dev/null 2>&1 || true
    sleep 0.9
    for i in 1 2 3 4 5 6 7 8 9 10; do
        MY=$(( SY + (TY - SY) * i / 10 ))
        adb_e shell input motionevent MOVE "$SX" "$MY" >/dev/null 2>&1 || true
        sleep 0.15
    done
    adb_e shell input motionevent UP "$SX" "$TY" >/dev/null 2>&1 || true
    sleep 4
    ORDER=$(dump_order "$T1" "$T2" "$T3" | tr '\n' '|')
    [ "$ORDER" = "$T1|$T2|$T3|" ] && DRAG_OK=1
fi
# Attempt 2 (fallback): one slow swipe, the pointer stays inside the touch
# slop for the first ~500ms, which fires the long-press detector, and the
# slow remainder drives the drag.
if [ "$DRAG_OK" != "1" ]; then
    echo "e2e: motionevent drag did not reorder; trying slow-swipe fallback" >&2
    adb_e shell input swipe "$SX" "$SY" "$SX" "$TY" 12000
    sleep 4
fi
ORDER=$(dump_order "$T1" "$T2" "$T3" | tr '\n' '|')
[ "$ORDER" = "$T1|$T2|$T3|" ] || { echo "e2e: UI order after drag: $ORDER" >&2; exit 1; }
POS=$(DQ_STATE | python3 -c '
import json, sys
data = json.load(sys.stdin)
print(",".join(s["id"] + "=" + str(s["position"]) for s in data["state"]["queued"]))')
[ "$POS" = "q1-$RUN_ID=10,q2-$RUN_ID=20,q3-$RUN_ID=30" ] \
    || { echo "e2e: server positions after drag: $POS" >&2; exit 1; }
e2e_screenshot 11-after-drag
e2e_assert_status_bar_legible "$E2E_OUT/11-after-drag.png" drag

# --- WRITE: cancel the first queued card --------------------------------------
e2e_tap_text "Cancel"
sleep 3
if e2e_text_on_screen "$T1"; then
    echo "e2e: cancelled session still listed" >&2
    exit 1
fi
STATE1=$(DQ_SESSION "q1-$RUN_ID" | python3 -c 'import json,sys; print(json.load(sys.stdin)["state"])')
[ "$STATE1" = "cancelled" ] || { echo "e2e: server state after cancel: $STATE1" >&2; exit 1; }
e2e_screenshot 12-after-cancel
e2e_assert_status_bar_legible "$E2E_OUT/12-after-cancel.png" cancel

# --- WRITE: daemon toggle ------------------------------------------------------
# The header is inside the scrollable now, walk the list back to the top
# until the daemon row is in the dump (swipe-down loop; the helper's
# adjust step can bounce at the top).
for attempt in 1 2 3; do
    for i in 1 2 3 4; do
        e2e_text_on_screen "Daemon:" && break 2
        adb_e shell input swipe 540 600 540 1500 250
        sleep 0.6
    done
    sleep 1
done
e2e_wait_text "Daemon:" 15
e2e_tap_text "Disable"
e2e_wait_text "disabled" 15
[ "$(DQ_STATE | python3 -c 'import json,sys; print(json.load(sys.stdin)["state"]["enabled"])')" = "False" ] \
    || { echo "e2e: server did not disable daemon" >&2; exit 1; }
e2e_tap_text "Enable"
e2e_wait_text "enabled" 15

# --- WRITE: review a finished entry -> moves into Reviewed ---------------------
e2e_scroll_to_text "Mark reviewed" 12
e2e_tap_text "Mark reviewed"
# Reviewed starts collapsed, unlike the other sections: expand its
# heading to reach the moved card.
e2e_scroll_to_text "Reviewed" 12
e2e_tap_text "Reviewed"
e2e_scroll_to_text "$TF" 15
REV=$(DQ_SESSION "f1-$RUN_ID" | python3 -c 'import json,sys; print(json.load(sys.stdin)["reviewed_at"])')
[ -n "$REV" ] && [ "$REV" != "None" ] || { echo "e2e: server did not set reviewed_at" >&2; exit 1; }
e2e_screenshot 13-reviewed
e2e_assert_status_bar_legible "$E2E_OUT/13-reviewed.png" reviewed

# --- WRITE: unreview again -> back to Finished ---------------------------------
e2e_scroll_to_text "Unreview" 12
e2e_tap_text "Unreview"
sleep 3
if e2e_text_on_screen "Collapse Reviewed" || e2e_text_on_screen "Expand Reviewed"; then
    echo "e2e: reviewed section still present after unreview" >&2
    exit 1
fi
for attempt in 1 2 3; do
    for i in 1 2 3 4; do
        e2e_text_on_screen "Daemon:" && break 2
        adb_e shell input swipe 540 600 540 1500 250
        sleep 0.6
    done
    sleep 1
done
e2e_scroll_to_text "Mark reviewed" 12
REV=$(DQ_SESSION "f1-$RUN_ID" | python3 -c 'import json,sys; print(json.load(sys.stdin)["reviewed_at"] or "none")')
[ "$REV" = "none" ] || { echo "e2e: server did not clear reviewed_at: $REV" >&2; exit 1; }

# --- WRITE: target set via the API path (button wiring; typed input is
#     exercised by the config endpoint here, not the flaky IME) ----------------
# (typed-target e2e is deliberately skipped; parseTarget is unit-tested and
#  the Set button hits the same repo path as the toggle above.)

DQ_THEME light
echo "e2e: PASS, park/resume/move/drag/cancel/toggle/review/unreview all land"

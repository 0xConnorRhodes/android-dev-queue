#!/usr/bin/env bash
# dev_queue_manager park-a-running-session end-to-end against the
# local API double: a RUNNING card carries a Park button; tapping
# it parks the record (server: queued + parked) and the
# card re-renders in the queue, dimmed, badged Parked, Resume and
# Start now. Resume unparks with NO error shown; the card then
# reads Resuming (parked, resume in flight) with no Resume
# button, and a repeat resume at the API level is a 200 no-op,
# not the 409 the app toasted on 2026-11-25.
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
                parked=False, position=0, branch="", scopes=[],
                external=False, display_section="queued", display_label="",
                finished_at=None, reviewed_at=None)
    base.update(kw)
    return base
print(json.dumps({
    "target": 3, "enabled": True, "token_reset": None,
    "sessions": [
        s(f"r1-{run}", title=f"E2E Park-Running {run}", state="running", thread_id="mcp:fake-1",
          display_section="running", display_label="working"),
    ],
}))
PY
)
DQ_SEED "$SEED"
T="E2E Park-Running $RUN_ID"

DQ_LAUNCH
e2e_wait_text "$T" 15
e2e_assert_text "Park"                    # running card has Park now

# --- park the running session from the app --------------------------------
e2e_tap_text "Park"
e2e_wait_text "Parked" 15                 # badge after reload
[ "$(DQ_SESSION "r1-$RUN_ID" | python3 -c 'import json,sys; d=json.load(sys.stdin); print(d["state"], d["parked"])')" = "queued True" ] \
    || { echo "e2e: server did not park r1" >&2; exit 1; }
e2e_assert_text "Resume"
e2e_screenshot 01-parked-from-running
e2e_assert_status_bar_legible "$E2E_OUT/01-parked-from-running.png" parked-from-running

# --- resume from the app: no error, card reads Resuming --------------------
e2e_tap_text "Resume"
sleep 3
[ "$(DQ_SESSION "r1-$RUN_ID" | python3 -c 'import json,sys; d=json.load(sys.stdin); print(d["parked"], d["resume_requested"])')" = "False True" ] \
    || { echo "e2e: server did not clear paused on resume" >&2; exit 1; }
if e2e_text_on_screen "HTTP 409"; then
    echo "e2e: resume showed the 409 error toast" >&2; exit 1
fi
# Resuming state: no Resume button offered.
e2e_assert_text "Resuming"
if e2e_text_on_screen "Resume"; then
    echo "e2e: Resume button still offered while resume in flight" >&2; exit 1
fi
e2e_screenshot 02-resuming

# --- repeat resume at the API level: 200 no-op, not 409 --------------------
KEY="e2e-viewer-key"
CODE=$(curl -s -o /dev/null -w '%{http_code}' -X POST -H "x-api-key: $KEY" \
    "$DQ_BASE/dev-queue/api/sessions/r1-$RUN_ID/resume")
[ "$CODE" = "200" ] || { echo "e2e: repeat resume returned $CODE" >&2; exit 1; }

echo "e2e: park-running ok"

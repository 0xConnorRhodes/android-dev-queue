#!/usr/bin/env bash
# dev_queue_manager paseo-backend: the Phase 2 backend fields on session
# records (backend field phase). Seeds paseo, t3, and native records
# against the LOCAL API double (env.sh/backend.py, in-memory, never the
# production queue) and asserts:
#   - a paseo record carries a "Paseo" badge next to its engine badge,
#     a t3 record a "T3" badge, and a native record neither (Muse chip
#     stays the whole story)
#   - branch strings render as delivered: paseo/<slug> vs t3/<slug>
#     (the app never adds a prefix of its own)
#   - a paseo failed record's details identify by "agent <id>", not
#     "thread <id>"
#   - paseo cards and the detail offer "Open in Paseo"
#   - actions still work off the record unchanged (Park from the detail)
#   - screenshots + status-bar legibility in the unfolded posture, then
#     the same asserts in the FOLDED posture on fold AVDs (guarded)
#
# Scroll targets are the DEEPEST node each leg asserts: a LazyColumn item
# only contributes semantics for its laid-out (on-screen) portion, so a
# card scrolled in by its title alone leaves its badge/action rows out of
# the dump and every wait below the title starves (this bit three runs).
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"
. "$(dirname "${BASH_SOURCE[0]}")/env.sh"

PKG="${E2E_PKG:?}"
RUN_ID=$(date +%s)
REASON="session run failed: paseo agent exited 3 while provisioning the workspace"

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
        s(f"p1-{run}", title=f"E2E Paseo Probe {run}", state="running",
          env="host-c", branch="paseo/backend-e2e",
          display_section="running", display_label="working",
          model="zai/glm-5.3-flash", model_label="GLM-5.3-Flash",
          backend="paseo", agent_id=f"ag-run-{run}",
          workspace_id=f"ws-{run}",
          paseo_url="http://localhost:6767"),
        s(f"n1-{run}", title=f"E2E Native Probe {run}", state="running",
          env="host-a", branch="native/e2e",
          display_section="running", display_label="working",
          model="muse/muse-coding", model_label="Muse",
          engine="muse-native", brief="Build the thing"),
        s(f"q1-{run}", title=f"E2E T3 Probe {run}", state="queued",
          env="host-c", branch="t3/backend-e2e", position=10,
          display_section="queued", display_label="",
          model="zai/glm-5.3-flash", model_label="GLM-5.3-Flash",
          backend="t3", thread_id=None),
        s(f"x1-{run}", title=f"E2E Failed Paseo Probe {run}", state="failed",
          env="host-c", branch="paseo/backend-e2e",
          display_section="failed", display_label="failed",
          model="zai/glm-5.3-flash", model_label="GLM-5.3-Flash",
          backend="paseo", agent_id=f"ag-x1-{run}",
          workspace_id=f"ws-x-{run}",
          paseo_url="http://localhost:6767",
          fail_reason=reason,
          finished_at="2026-12-11T07:00:00Z"),
        s(f"f1-{run}", title=f"E2E Finished T3 Probe {run}", state="closed",
          env="host-c", branch="t3/backend-e2e",
          display_section="finished", display_label="completed",
          model="zai/glm-5.3-flash", model_label="GLM-5.3-Flash",
          backend="t3", finished_at="2026-12-11T06:00:00Z"),
    ],
}))
PY
)
DQ_SEED "$SEED"

DQ_LAUNCH

# --- Unfolded posture (a fold AVD boots unfolded) -----------------------------
# Queued T3 record: T3 badge and the branch exactly as delivered
# (t3/<slug>, the app adds no prefix of its own). The meta line is
# the deepest node asserted, so scroll to it.
e2e_scroll_to_text "host-c · t3/backend-e2e" 15
e2e_wait_text "T3" 10
e2e_wait_text "t3/backend-e2e" 10

# Running paseo record: Paseo badge next to the engine badge, the
# paseo/ branch as delivered, and the Open in Paseo action, the
# action row is the card's deepest content, so scroll to it.
e2e_scroll_to_text "Open in Paseo" 15
e2e_wait_text "Paseo" 10
e2e_wait_text "paseo/backend-e2e" 10
e2e_wait_text "Open in Paseo" 10
e2e_wait_text "GLM-5.3-Flash" 10
e2e_screenshot 01-paseo-badge-unfolded
e2e_assert_status_bar_legible "$E2E_OUT/01-paseo-badge-unfolded.png" paseo-badge-unfolded

# Running native record: Muse chip only, no backend badge to add
# (positive check; badge absence is pinned by the Robolectric tests).
e2e_scroll_to_text "host-a · native/e2e" 15
e2e_wait_text "Muse" 10

# Detail of the paseo running record: Open in Paseo is offered there
# too, and Park still works off the record exactly as before (the
# failed section is still collapsed here, so the detail-open tap on
# the meta line hits the running card's block unambiguously).
e2e_scroll_to_text "E2E Paseo Probe $RUN_ID" 15
e2e_tap_text_substring "paseo/backend-e2e"
e2e_wait_text "Open in Paseo" 20
e2e_tap_text "Park"
e2e_wait_text "Parked" 20
e2e_tap_text "Back"
# The list restores its pre-detail scroll position, so the heading
# may sit above the viewport; the parked card is the target. (If Back
# failed, the detail has no Resume action and this fails loudly.)
e2e_scroll_to_text "E2E Paseo Probe $RUN_ID" 20
e2e_wait_text "Resume" 20
e2e_screenshot 03-paseo-parked-unfolded
e2e_assert_status_bar_legible "$E2E_OUT/03-paseo-parked-unfolded.png" paseo-parked-unfolded

# Failed paseo record: details identify by agent id, labeled agent.
# Scroll to the failed-at line (the deepest content of the collapsed
# card worth naming), expand, then scroll the revealed details block
# fully on screen before asserting its agent line.
e2e_scroll_to_text "Failed" 15
e2e_assert_text "Failed"
e2e_tap_text "Failed"
# Expanding may leave the header at the viewport bottom: the card
# composes below the fold, so scroll straight to its failed-at line.
e2e_scroll_to_text "failed 2026-12-11T07:00:00Z" 20
e2e_wait_text "E2E Failed Paseo Probe $RUN_ID" 20
# The row truncates the reason (maxLines=1); the prefix is what the
# dump carries until Details is expanded.
e2e_wait_text "session run failed: paseo agent exited 3" 30
e2e_tap_text "Details"
# The expanded details block (full reason + agent line) extends the
# card downward; its action row is the deepest content, so scroll to
# it to pull the whole block on screen.
e2e_scroll_to_text "Open in Paseo" 20
e2e_wait_text "$REASON" 30
e2e_wait_text "agent ag-x1-$RUN_ID" 20
if e2e_text_on_screen "thread"; then
    echo "e2e: paseo failed details show a thread line, expected agent" >&2
    exit 1
fi
e2e_screenshot 02-paseo-agent-line-unfolded
e2e_assert_status_bar_legible "$E2E_OUT/02-paseo-agent-line-unfolded.png" paseo-agent-unfolded

# --- Folded posture on fold AVDs ----------------------------------------------
FOLD_DISPLAYS=$(adb_e shell dumpsys SurfaceFlinger --display-id 2>/dev/null | grep -c "^Display ")
STATE=$(adb_e shell cmd device_state print-state 2>/dev/null | tr -dc '0-9')
if [ -n "$STATE" ] && [ "${FOLD_DISPLAYS:-0}" -ge 2 ]; then
    # Reseed fresh in the folded posture and re-run the key asserts.
    DQ_SEED "$SEED"
    adb_e emu fold; sleep 5
    adb_e shell am force-stop "$PKG"
    DQ_LAUNCH
    e2e_scroll_to_text "host-c · t3/backend-e2e" 15
    e2e_wait_text "T3" 15
    e2e_scroll_to_text "Open in Paseo" 15
    e2e_wait_text "Paseo" 15
    e2e_wait_text "Open in Paseo" 15
    e2e_wait_text "paseo/backend-e2e" 15
    e2e_screenshot_matching_display 04-paseo-badge-folded
    e2e_assert_status_bar_legible "$E2E_OUT/04-paseo-badge-folded.png" paseo-badge-folded
    adb_e emu unfold; sleep 4
fi

echo "e2e: PASS - paseo-backend (Paseo/T3 badges next to engine, agent id line, Open in Paseo, branches as delivered, park unchanged)"

# needs-input.sh, needs-input questions and answers inside the app.
#
# Seed: a running native session with a pending question and one
# already-answered exchange in its history. Checks: the card
# carries the "Needs input" badge; the detail shows the pending
# question with a reply field and the answered history; typing an
# answer and tapping Send writes it through the API (verified
# against /__state afterwards: pending cleared, the pair appended
# to input_history); screenshots in both postures with the
# standing status-bar checks.
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"
. "$(dirname "${BASH_SOURCE[0]}")/env.sh"

PKG="${E2E_PKG:?}"
RUN_ID=$(date +%s)
N1="n1-$RUN_ID"
QUESTION="Which host should this run on?"

seed_qa() {
    local seed
    seed=$(python3 - "$N1" "$QUESTION" <<'PY'
import json, sys
nid, question = sys.argv[1:3]
doc = dict(id=nid, title=f"E2E NeedsInput Probe {nid}", env="host-a",
           state="running", parked=False, position=0,
           branch="native/needs-input-probe", scopes=["the queue daemon"],
           external=False, display_section="running",
           display_label="working", engine="muse-native",
           brief="Build the needs-input thing",
           worker_status={"summary": "blocked on the answer",
                          "updated_at": "2026-12-02T10:00:00Z"},
           review_rounds=0, review_log=[], run_log=[],
           needs_input={"question": question,
                        "at": "2026-12-02T12:30:00Z", "wake_sent": True},
           input_history=[{"question": "First question?",
                           "at": "2026-12-02T11:00:00Z",
                           "answer": "the second host",
                           "answered_at": "2026-12-02T11:05:00Z",
                           "answer_wake_sent": True}],
           escalated_at=None, finished_at=None, reviewed_at=None)
print(json.dumps({"target": 3, "enabled": True, "token_reset": None,
                  "sessions": [doc]}))
PY
)
    DQ_SEED "$seed"
}

dq_start_backend
adb_e shell am force-stop "$PKG"
seed_qa
DQ_LAUNCH
e2e_wait_text "E2E NeedsInput Probe $N1" 15
# The pending question badges the card in the queue list.
e2e_assert_text "Needs input"

# No Full detail button anymore: tap the card's description (the
# meta line) to open the detail.
if e2e_node_bounds "Full detail" >/dev/null 2>&1; then
    echo "e2e: a Full detail button is still showing on the card" >&2
    exit 1
fi
e2e_tap_text_substring "native/needs-input-probe"
e2e_wait_text "$QUESTION" 15
e2e_assert_text "Needs input"
# The answered history renders below the pending question.
e2e_scroll_to_text "A: the second host" 8
e2e_assert_text "Q: First question?"
e2e_screenshot 01-needs-input-detail
e2e_assert_status_bar_legible "$E2E_OUT/01-needs-input-detail.png" needs-input-detail

# Postures: fold and unfold on the detail screen.
FOLD_DISPLAYS=$(adb_e shell dumpsys SurfaceFlinger --display-id 2>/dev/null | grep -c "^Display ")
STATE=$(adb_e shell cmd device_state print-state 2>/dev/null | tr -dc '0-9')
if [ -n "$STATE" ] && [ "${FOLD_DISPLAYS:-0}" -ge 2 ]; then
    adb_e emu fold; sleep 5
    e2e_wait_text "$QUESTION" 15
    e2e_screenshot_matching_display 02-detail-folded
    e2e_assert_status_bar_legible "$E2E_OUT/02-detail-folded.png" detail-folded
    adb_e emu unfold; sleep 5
    e2e_wait_text "$QUESTION" 15
    e2e_screenshot_matching_display 03-detail-unfolded
    e2e_assert_status_bar_legible "$E2E_OUT/03-detail-unfolded.png" detail-unfolded
fi

# Answer in the app: tap the reply field, type, Send.
e2e_scroll_to_text "Your answer" 8
e2e_tap_text "Your answer"
sleep 1
adb_e shell input text "the%shost-b"
sleep 1
e2e_tap_text "Send"
# The action reloads state: the reply field unmounts with the
# pending question, and the pair lands in the history.
e2e_wait_gone "Your answer" 20
e2e_scroll_to_text "A: the first host" 8
e2e_assert_text "Q: $QUESTION"
e2e_screenshot 04-answered
e2e_assert_status_bar_legible "$E2E_OUT/04-answered.png" answered

# Verify against the API: pending cleared, history appended.
DQ_SESSION "$N1" | python3 -c "
import json, sys
doc = json.load(sys.stdin)
assert doc['needs_input'] is None, doc['needs_input']
hist = doc['input_history']
assert len(hist) == 2, hist
assert hist[0]['answer'] == 'the second host', hist
last = hist[-1]
assert last['question'] == 'Which host should this run on?', last
assert last['answer'] == 'the first host', last
assert last['answered_at'], last
assert last['answer_wake_sent'] is False, last
print('e2e: backend state verified (pending cleared, answer in history)')
"

echo "e2e: PASS, needs-input (badge, detail, reply, history, postures)"

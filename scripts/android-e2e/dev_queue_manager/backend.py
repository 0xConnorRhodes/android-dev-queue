#!/usr/bin/env python3
"""Local test double of the dev session queue API for e2e scenarios.

Implements the exact routes the Android app calls (the same contract as
the queue server) against in-memory
state, plus two /__ control endpoints the scenarios use to seed and
inspect state. Binds 127.0.0.1:8791 so the emulator reaches it as
10.0.2.2:8791 (the URL the e2e build bakes into BuildConfig).

The double is a WRITE TEST SANDBOX: nothing here touches the production
the queue database or the daemon. It never
launches or stops sessions, exactly like the web app.

Auth mirrors the real contract: every /api/ route requires the x-api-key
header (401 {"error": "Invalid API Key"} when missing/wrong). The
scenario passes the synthetic e2e viewer key to /__seed, so a passing
run proves the app sends the correct baked key.

Run: python3 backend.py            (scenario does this; trap kills it)
"""
import json
import pathlib
import sys
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

PORT = 8791

# The model registry is defined once on the queue server; this double
# imports the vendored copy (models.py at the repo root) instead of
# keeping its own.
import importlib.util as _ilu
_reg_path = pathlib.Path(__file__).resolve().parents[3] / "models.py"
_spec = _ilu.spec_from_file_location("dev_queue_model_registry", _reg_path)
_reg = _ilu.module_from_spec(_spec); _spec.loader.exec_module(_reg)
MODEL_OPTIONS = _reg.MODEL_OPTIONS
MODELS_PAYLOAD = [{"model": m, "label": l, "provider": pr} for m, l, pr in MODEL_OPTIONS]
MODEL_LABELS = {m: l for m, l, _ in MODEL_OPTIONS}
MODEL_PROVIDERS = {m: pr for m, _, pr in MODEL_OPTIONS}
MOUNT = "/dev-queue/"

# In-memory backend state. Sessions are raw "docs" carrying the fields
# the server's clean() would surface; the Flask app's clean() output is exactly
# what GET api/state returns, so the double stores the clean shape and
# derives sections the same way app.py's state() does.
EXPECTED_KEY = None  # set by /__seed; None = seed not done yet
EXPECTED_ZAI_KEY = None  # set by /__seed when a quota is seeded
QUOTA = None  # full quota-monitor response body, verbatim


def now():
    return time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())


def closeout_unarranged(doc):
    """Mirrors queuelib.closeout_unarranged: a closed record with a
    thread and neither closeout flag was closed by a thinner write,
    and its skipped closeout is arranged by a second close."""
    return (doc.get("state") == "closed"
            and bool(doc.get("thread_id"))
            and doc.get("failed_closeout_done") is None
            and doc.get("reviewed_closeout_done") is None)


class Backend:
    def __init__(self):
        self.target = 3
        self.native_target = 10
        self.enabled = True
        self.token_reset = None
        self.sessions = {}  # id -> clean-shaped dict (insertion ordered)
        self.settled_threads = []  # thread ids the close action settled
        self.clear_requests = []  # one entry per POST api/sessions/clear
        self.close_count = 0  # per-record close POSTs (single actions)
        self.push_devices = {}  # device id -> UnifiedPush endpoint

    # ---- shaping (mirrors app.py state()) ----
    def state(self):
        sess = list(self.sessions.values())
        queued = sorted((s for s in sess if s["state"] == "queued"),
                        key=lambda s: s["position"])
        running = [s for s in sess if s["display_section"] == "running"]
        failed = sorted(
            (s for s in sess if s["display_section"] == "failed"),
            key=lambda s: s.get("finished_at") or "", reverse=True)
        finished = [s for s in sess if s["display_section"] == "finished"
                    and not s.get("reviewed_at")]
        reviewed = [s for s in sess if s["display_section"] == "finished"
                    and s.get("reviewed_at")]
        return {
            "target": self.target,
            "native_target": self.native_target,
            "enabled": self.enabled,
            "queued": queued,
            "running": running,
            "failed": failed,
            "finished": finished,
            "reviewed": reviewed,
            "token_reset": self.token_reset,
        }

    def get(self, sid):
        return self.sessions.get(sid)

    def apply_close(self, doc):
        # Mirrors the server's apply_close: the record's own close
        # bookkeeping (state closed, thread_settled hiding it from
        # every section at once, the closeout flag the daemon owes).
        # The daemon's settle is server-side; the double only stamps
        # the record and records the settled thread for scenario checks.
        doc["state"] = "closed"
        doc["display_section"] = "hidden"
        doc["display_label"] = ""
        doc["thread_settled"] = True
        doc["failed_closeout_done"] = False
        if doc.get("thread_id"):
            self.settled_threads.append(doc["thread_id"])

    # ---- bulk clear (mirrors the real POST api/sessions/clear) ----
    CLEAR_SECTIONS = ("failed", "finished", "reviewed")

    def clear_section(self, section):
        """One call closes every record the display rules show in the
        section. The server selects the records itself from the same
        display rules api/state uses (the client sends no id list),
        then applies the close guard per record: a record the guard
        refuses is skipped and counted with its reason, never closed
        out from under live work. Exactly one clear request is what
        the bulk-clear scenario asserts: the per-record loop this
        endpoint replaced is the bug it exists to catch."""
        self.clear_requests.append({"section": section})
        if section not in self.CLEAR_SECTIONS:
            return 400, {"error": "section must be one of: "
                                 + ", ".join(self.CLEAR_SECTIONS)}
        selected = []
        for doc in self.sessions.values():
            ds = doc["display_section"]
            if section == "failed" and ds == "failed":
                selected.append(doc)
            elif section == "finished" and ds == "finished" \
                    and not doc.get("reviewed_at"):
                selected.append(doc)
            elif section == "reviewed" and ds == "finished" \
                    and doc.get("reviewed_at"):
                selected.append(doc)
        closed = 0
        skip_reasons = {}
        for doc in selected:
            repair = closeout_unarranged(doc)
            if doc["display_section"] not in ("failed", "finished") \
                    and not repair:
                shows_as = doc.get("display_label") or doc["display_section"]
                reason = f"guard refused: displays as {shows_as}"
                skip_reasons[reason] = skip_reasons.get(reason, 0) + 1
                continue
            self.apply_close(doc)
            closed += 1
        return 200, {"section": section, "closed": closed,
                     "skipped": sum(skip_reasons.values()),
                     "skip_reasons": skip_reasons}

    # ---- action guards (mirrors the server guards) ----
    def apply(self, sid, action, body):
        doc = self.get(sid)
        if doc is None:
            return 404, {"error": "no such session"}
        state = doc["state"]
        if action == "park":
            if state not in ("running", "failed", "closed",
                             "quota_paused", "queued") or doc.get("parked"):
                return 409, {"error": f"cannot park a session in state {state}"}
            doc["state"] = "queued"
            doc["paused"] = False
            doc["parked"] = True
            doc["resume_requested"] = False
            doc["quota_blocked"] = False
            doc["quota_reset_at"] = None
            doc["display_section"] = "queued"
            doc["display_label"] = "Parked"
        elif action == "resume":
            if state != "queued" or not (doc.get("parked") or doc.get("resume_requested")):
                return 409, {"error": f"cannot resume a session in state {state}"}
            doc["paused"] = False
            doc["parked"] = False
            if doc.get("thread_id"):
                doc["resume_requested"] = True
                doc["display_label"] = "Resuming"
            else:
                doc["resume_requested"] = False
                doc["display_label"] = ""
        elif action == "close":
            # Mirrors the real close route (can_close /
            # apply_close): close works for every record the
            # display rules show in the Failed or Finished
            # sections — Reviewed is the reviewed subset of
            # Finished (reviewed_at set, state finished or
            # already closed by the reviewed close) — plus the
            # closeout_unarranged repair case. The close stamps
            # thread_settled and arranges the closeout, so the
            # record leaves every section at once. A settled
            # record is hidden and not closable again through
            # the section rule; queued and running records
            # refuse; a closed record still tracking a live
            # thread shows as running and refuses. The settled
            # thread ids are recorded for scenario checks.
            repair = closeout_unarranged(doc)
            if doc["display_section"] not in ("failed", "finished") \
                    and not repair:
                return 409, {"error": f"cannot close a session in state {state}"}
            self.apply_close(doc)
        elif action == "cancel":
            if state != "queued":
                return 409, {"error": f"cannot cancel a session in state {state}"}
            doc["state"] = "cancelled"
        elif action == "model":
            if body and "provider" in body:
                return 400, {"error": "provider is not accepted: it is "
                             "derived from the model; send model only"}
            model = (body or {}).get("model")
            labels = MODEL_LABELS
            if model not in labels:
                return 400, {"error": f"model must be one of: "
                             + ", ".join(sorted(labels))
                             + f"; got {model!r}"}
            if state != "queued":
                return 409, {"error": f"cannot set model on a session in state {state}"}
            doc["model"] = model
            doc["provider"] = MODEL_PROVIDERS[model]
            doc["model_label"] = labels[model]
        elif action == "answer":
            # Mirrors the real answer route (can_answer /
            # apply_answer): only while a question is pending; the
            # pair moves to input_history and the pending state
            # clears.
            pending = doc.get("needs_input")
            if not pending or not pending.get("question"):
                return 409, {"error": f"cannot answer a session in state {state}"}
            text = ((body or {}).get("answer") or "").strip()
            if not text:
                return 400, {"error": "answer must be a non-empty string"}
            history = doc.get("input_history") or []
            history.append({"question": pending.get("question"),
                            "at": pending.get("at"),
                            "answer": text,
                            "answered_at": now(),
                            "answer_wake_sent": False})
            doc["input_history"] = history
            doc["needs_input"] = None
        elif action == "start":
            if state != "queued":
                return 409, {"error": f"cannot start a session in state {state}"}
            doc["start_requested"] = True
        elif action == "review":
            if doc["display_section"] != "finished" or doc.get("reviewed_at"):
                return 409, {"error": f"cannot review a session in state {state}"}
            doc["reviewed_at"] = now()
        elif action == "unreview":
            if not doc.get("reviewed_at"):
                return 409, {"error": f"cannot unreview a session in state {state}"}
            doc["reviewed_at"] = None
        else:
            return 404, {"error": "no such session"}
        return 200, dict(doc)

    def move(self, sid, direction):
        if direction not in ("up", "down"):
            return 400, {"error": "direction must be up or down"}
        ids = [s["id"] for s in self.state()["queued"]]
        if sid not in ids:
            return 200, {"moved": sid, "changes": {}}
        i = ids.index(sid)
        j = i - 1 if direction == "up" else i + 1
        if j < 0 or j >= len(ids):
            return 200, {"moved": sid, "changes": {}}
        ids[i], ids[j] = ids[j], ids[i]
        return 200, {"moved": sid, "changes": self._renumber(ids)}

    def reorder(self, order):
        ids = [s["id"] for s in self.state()["queued"]]
        known = [i for i in order if i in ids]
        known += [i for i in ids if i not in set(known)]
        return 200, {"changes": self._renumber(known)}

    def _renumber(self, ids):
        changes = {}
        pos = {}
        for idx, doc_id in enumerate(ids):
            new_pos = (idx + 1) * 10
            pos[doc_id] = new_pos
            if self.sessions[doc_id]["position"] != new_pos:
                changes[doc_id] = new_pos
            self.sessions[doc_id]["position"] = new_pos
        return changes

    # ---- push endpoints (mirrors the real register routes) ----
    def push_register(self, body):
        device_id = ((body or {}).get("device_id") or "").strip()
        endpoint = ((body or {}).get("endpoint") or "").strip()
        if not device_id or not endpoint:
            return 400, {"error": "device_id and endpoint are required"}
        if not endpoint.startswith("https://"):
            return 400, {"error": "endpoint must be an https URL"}
        self.push_devices[device_id] = endpoint
        return 200, {"devices": len(self.push_devices)}

    def push_unregister(self, body):
        device_id = ((body or {}).get("device_id") or "").strip()
        if not device_id:
            return 400, {"error": "device_id is required"}
        self.push_devices.pop(device_id, None)
        return 200, {"devices": len(self.push_devices)}

    def set_config(self, body):
        if "native_target" in body:
            try:
                native_target = int(body["native_target"])
            except (TypeError, ValueError):
                return 400, {"error": "native_target must be 1..50"}
            if native_target < 1 or native_target > 50:
                return 400, {"error": "native_target must be 1..50"}
            self.native_target = native_target
        if "target" in body:
            try:
                target = int(body["target"])
            except (TypeError, ValueError):
                return 400, {"error": "target must be 0..10"}
            if target < 0 or target > 10:
                return 400, {"error": "target must be 0..10"}
            self.target = target
        if "enabled" in body:
            self.enabled = bool(body["enabled"])
        return 200, {"target": self.target,
                     "native_target": self.native_target,
                     "enabled": self.enabled}


BACKEND = Backend()


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):  # keep the scenario log readable
        sys.stderr.write("backend: " + (fmt % args) + "\n")

    def _send(self, code, payload):
        body = json.dumps(payload).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _authorized(self):
        if EXPECTED_KEY is None:
            self._send(500, {"error": "backend not seeded; POST /__seed first"})
            return False
        key = self.headers.get("x-api-key")
        if not key or key != EXPECTED_KEY:
            self._send(401, {"error": "Invalid API Key"})
            return False
        return True

    def _body(self):
        n = int(self.headers.get("Content-Length") or 0)
        if n <= 0:
            return {}
        try:
            return json.loads(self.rfile.read(n).decode())
        except ValueError:
            return {}

    def do_GET(self):
        path = self.path.split("?")[0]
        if path == "/__health":
            self._send(200, {"ok": True})
        elif path == "/__state":
            self._send(200, {"state": BACKEND.state(),
                             "sessions": list(BACKEND.sessions.values()),
                             "settled_threads": BACKEND.settled_threads,
                             "clear_requests": BACKEND.clear_requests,
                             "close_count": BACKEND.close_count,
                             "push_devices": BACKEND.push_devices,
                             "quota": QUOTA})
        elif path == MOUNT + "api/models":
            if not self._authorized():
                return
            self._send(200, {"models": MODELS_PAYLOAD})
        elif path == MOUNT + "api/state":
            if not self._authorized():
                return
            self._send(200, BACKEND.state())
        elif path == "/api/monitor/usage/quota/limit":
            # The Z.ai quota monitor: raw key in Authorization (NOT Bearer).
            # A Bearer-prefixed header is rejected so an app regression to
            # Bearer placement fails loudly here instead of silently.
            auth = self.headers.get("Authorization")
            if not auth or auth.startswith("Bearer "):
                self._send(401, {"error": "Invalid API Key"})
                return
            if auth != EXPECTED_ZAI_KEY:
                self._send(401, {"error": "Invalid API Key"})
                return
            if QUOTA is None:
                self._send(500, {"error": "quota not seeded; POST /__seed first"})
                return
            self._send(200, QUOTA)
        else:
            self._send(404, {"error": "no such route"})

    def do_POST(self):
        global EXPECTED_KEY, QUOTA, EXPECTED_ZAI_KEY
        path = self.path.split("?")[0]
        body = self._body()
        if path == "/__seed":
            # Scenario control. Queue seed: {key, sessions, target, enabled,
            # token_reset}. Quota seed: {zai_key, quota} (full response
            # body), queue state untouched, so quota legs can reseed while
            # the app keeps running.
            global QUOTA, EXPECTED_ZAI_KEY
            handled = False
            if "sessions" in body:
                EXPECTED_KEY = body.get("key")
                BACKEND.__init__()
                BACKEND.target = int(body.get("target", 3))
                BACKEND.native_target = int(body.get("native_target", 10))
                BACKEND.enabled = bool(body.get("enabled", True))
                BACKEND.token_reset = body.get("token_reset")
                for doc in body.get("sessions", []):
                    BACKEND.sessions[doc["id"]] = dict(doc)
                # Push endpoints as the server would hold them
                # ({device_id: endpoint}): the notify-toggle scenario
                # seeds one so the toggle-off leg can prove the app
                # told the server to drop it.
                BACKEND.push_devices = dict(body.get("push_devices") or {})
                handled = True
            if "quota" in body:
                EXPECTED_ZAI_KEY = body.get("zai_key")
                QUOTA = body["quota"]
                handled = True
            if handled:
                self._send(200, {"ok": True, "count": len(BACKEND.sessions)})
                return
            self._send(400, {"error": "seed body has neither sessions nor quota"})
            return
        if path == MOUNT + "api/push/register":
            if not self._authorized():
                return
            code, payload = BACKEND.push_register(body)
            self._send(code, payload)
        elif path == MOUNT + "api/push/unregister":
            if not self._authorized():
                return
            code, payload = BACKEND.push_unregister(body)
            self._send(code, payload)
        elif path == MOUNT + "api/config":
            if not self._authorized():
                return
            code, payload = BACKEND.set_config(body)
            self._send(code, payload)
        elif path == MOUNT + "api/reorder":
            if not self._authorized():
                return
            self._send(200, BACKEND.reorder(body.get("order") or []))
        elif path == MOUNT + "api/sessions/clear":
            # Bulk clear: exact route, matched BEFORE the per-record
            # sessions/<id>/<action> branch below (the old loop hit
            # that branch once per id; this endpoint takes the whole
            # section in one request).
            if not self._authorized():
                return
            code, payload = BACKEND.clear_section(body.get("section"))
            self._send(code, payload)
        elif path.startswith(MOUNT + "api/sessions/"):
            if not self._authorized():
                return
            rest = path[len(MOUNT + "api/sessions/"):]
            sid, _, action = rest.rpartition("/")
            if action == "move":
                code, payload = BACKEND.move(sid, body.get("direction"))
            else:
                if action == "close":
                    BACKEND.close_count += 1
                code, payload = BACKEND.apply(sid, action, body)
            self._send(code, payload)
        else:
            self._send(404, {"error": "no such route"})


if __name__ == "__main__":
    srv = ThreadingHTTPServer(("127.0.0.1", PORT), Handler)
    srv.daemon_threads = True
    print(f"dev-queue e2e backend on 127.0.0.1:{PORT}", flush=True)
    srv.serve_forever()

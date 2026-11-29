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
import sys
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

PORT = 8791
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


class Backend:
    def __init__(self):
        self.target = 3
        self.enabled = True
        self.token_reset = None
        self.sessions = {}  # id -> clean-shaped dict (insertion ordered)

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
        elif action == "cancel":
            if state != "queued":
                return 409, {"error": f"cannot cancel a session in state {state}"}
            doc["state"] = "cancelled"
        elif action == "model":
            model = (body or {}).get("model")
            labels = {"zai/glm-5.3-flash": "GLM-5.3-Flash",
                      "zai/glm-5.3": "GLM-5.3",
                      "zai/glm-5.4": "GLM-5.4",
                      "muse/muse-coding": "Muse Coding"}
            if model not in labels:
                return 400, {"error": f"model must be one of: "
                             f"muse/muse-coding, zai/glm-5.3, "
                             f"zai/glm-5.3-flash, zai/glm-5.4; "
                             f"got {model!r}"}
            if state != "queued":
                return 409, {"error": f"cannot set model on a session in state {state}"}
            doc["model"] = model
            doc["provider"] = "pi"
            doc["model_label"] = labels[model]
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

    def set_config(self, body):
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
        return 200, {"target": self.target, "enabled": self.enabled}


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
                             "quota": QUOTA})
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
                BACKEND.enabled = bool(body.get("enabled", True))
                BACKEND.token_reset = body.get("token_reset")
                for doc in body.get("sessions", []):
                    BACKEND.sessions[doc["id"]] = dict(doc)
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
        if path == MOUNT + "api/config":
            if not self._authorized():
                return
            code, payload = BACKEND.set_config(body)
            self._send(code, payload)
        elif path == MOUNT + "api/reorder":
            if not self._authorized():
                return
            self._send(200, BACKEND.reorder(body.get("order") or []))
        elif path.startswith(MOUNT + "api/sessions/"):
            if not self._authorized():
                return
            rest = path[len(MOUNT + "api/sessions/"):]
            sid, _, action = rest.rpartition("/")
            if action == "move":
                code, payload = BACKEND.move(sid, body.get("direction"))
            else:
                code, payload = BACKEND.apply(sid, action, body)
            self._send(code, payload)
        else:
            self._send(404, {"error": "no such route"})


if __name__ == "__main__":
    srv = ThreadingHTTPServer(("127.0.0.1", PORT), Handler)
    srv.daemon_threads = True
    print(f"dev-queue e2e backend on 127.0.0.1:{PORT}", flush=True)
    srv.serve_forever()

#!/usr/bin/env bash
# dev-queue settings-import e2e: the setup card opens the settings
# form, the bundle (MediaStore VIEW) fills the summary, the approval
# gate holds, Import writes both services and the probes report
# against a local receiver. Wrong-app refused; broken file raw error.
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

PKG="${E2E_PKG:?}"
note() { echo "scenario: $*" >&2; }
fail() { echo "e2e: $1" >&2; e2e_dump > "$E2E_OUT/fail-dump.xml" 2>/dev/null || true; e2e_screenshot "fail-screen" || true; exit 1; }

node_exact() {
    e2e_dump | E2E_TARGET="$1" python3 -c '
import os, re, sys
xml = sys.stdin.read(); target = os.environ["E2E_TARGET"]
for node in re.finditer(r"<node [^>]*>", xml):
    tag = node.group(0)
    tm = re.search(r"text=\"([^\"]*)\"", tag); dm = re.search(r"content-desc=\"([^\"]*)\"", tag)
    if target not in (tm and tm.group(1), dm and dm.group(1)): continue
    bm = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", tag)
    if not bm: continue
    x1,y1,x2,y2 = map(int, bm.groups()); print((x1+x2)//2,(y1+y2)//2); sys.exit(0)
sys.exit(1)'
}
tap_exact() { local c; c=$(node_exact "$1") && adb_e shell input tap $c; }

IMPORT_PORT=15994
pkill -f "python3? - $IMPORT_PORT " 2>/dev/null || true
fuser -k "$IMPORT_PORT"/tcp 2>/dev/null || true
sleep 1
IMPORT_HITS="$E2E_OUT/import-receiver-requests.txt"
: > "$IMPORT_HITS"

receiver_up() {
    # 10.0.2.2 is the emulator's alias for the host loopback, and the
    # app's network security config pins cleartext to exactly that IP.
    python3 - "$IMPORT_PORT" "$IMPORT_HITS" 9<&- <<'PY' &
import sys
from http.server import BaseHTTPRequestHandler, HTTPServer
port, log = int(sys.argv[1]), sys.argv[2]

class H(BaseHTTPRequestHandler):
    def _answer(self, code, body):
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        with open(log, "ab") as f:
            f.write(f"GET {self.path} api={self.headers.get('x-api-key','')[:14]}\n".encode())
        if self.path.startswith("api/state") or "/api/state" in self.path:
            self._answer(200, b'{"target":0,"native_target":10,"enabled":true,'
                              b'"queued":[],"running":[],"failed":[],"finished":[],'
                              b'"reviewed":[]}')
        elif "quota" in self.path:
            self._answer(200, b'{"data":{"limits":[{"type":"TOKENS_LIMIT",'
                              b'"unit":3,"number":5,"percentage":42.0,'
                              b'"nextResetTime":1730000000000}]}}')
        else:
            self._answer(200, b'{"ok":true}')

    def log_message(self, *a):
        pass

HTTPServer(("127.0.0.1", port), H).serve_forever()
PY
    RX_PID=$!
    kill_rx() { kill "$RX_PID" 2>/dev/null || true; }
    trap kill_rx EXIT
    sleep 1
}
receiver_up || fail "receiver did not start"
BASE="http://10.0.2.2:$IMPORT_PORT"

BLOB_NAME="devqueue-e2e-import.json"
BLOB_DEVICE="/sdcard/Download/$BLOB_NAME"
BLOB_LOCAL="$E2E_OUT/$BLOB_NAME"
printf '%s' "{\"appId\": \"$PKG\", \"formatVersion\": 1, \"fields\": {\"Queue server URL\": \"$BASE\", \"Viewer key (x-api-key)\": \"e2e-viewer-key\", \"Z.ai API key\": \"e2e-zai-key\", \"Quota endpoint URL\": \"$BASE/quota\", \"futureField\": \"ignored\"}}" > "$BLOB_LOCAL"
adb_e push "$BLOB_LOCAL" "$BLOB_DEVICE" >/dev/null || fail "bundle push failed"

wrong_app_local="$E2E_OUT/wrong-app.json"
printf '%s' '{"appId": "com.connor.notes", "formatVersion": 1, "fields": {"couchUrl": "x"}}' > "$wrong_app_local"
adb_e push "$wrong_app_local" "/sdcard/Download/wrong-app-e2e.json" >/dev/null || fail "wrong-app push failed"

broken_local="$E2E_OUT/broken.json"
printf '%s' '{"appId": broken' > "$broken_local"
adb_e push "$broken_local" "/sdcard/Download/broken-e2e.json" >/dev/null || fail "broken push failed"

media_id() {
    local name="$1" i got
    for i in 1 2 3 4 5; do
        adb_e shell "am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Download/$name" >/dev/null 2>&1
        sleep 1
        got=$(adb_e shell "content query --uri content://media/external/file --projection _id --where \"_display_name='$name'\"" 2>/dev/null |
            grep -oE "_id=[0-9]+" | head -1 | cut -d= -f2)
        [ -n "$got" ] && { echo "$got"; return 0; }
        sleep 1
    done
    return 1
}

open_blob() {
    local id
    id=$(media_id "$1") || fail "$1 never indexed by MediaStore"
    adb_e shell "am start -a android.intent.action.VIEW -p $PKG -t application/json --grant-read-uri-permission -d 'content://media/external/file/$id'" >/dev/null
}

# fresh prefs, launch, open the settings form from the setup card
adb_e shell am force-stop "$PKG" >/dev/null 2>&1 || true
adb_e shell "run-as $PKG rm shared_prefs/settings.xml" >/dev/null 2>&1 || true
adb_e shell "am start -n $PKG/com.connor.devqueuemanager.MainActivity" >/dev/null
sleep 2
if e2e_text_on_screen "isn't responding"; then
    tap_exact "Wait" || true; sleep 2
fi
tap_exact "Don't allow" || tap_exact "Don’t allow" || true
if e2e_text_on_screen "isn't responding"; then
    tap_exact "Wait" || true; sleep 2
fi
tap_exact "Open Settings" || {
    e2e_dump > "$E2E_OUT/settings-open-debug.xml" 2>/dev/null || true
    fail "settings form never opened from the setup card"
}

open_blob "$BLOB_NAME"

e2e_wait_text "Import settings" 25 || {
    e2e_dump > "$E2E_OUT/routing-debug.xml" 2>/dev/null || true
    fail "open did not land on the import section"
}
e2e_wait_text "Fills: Queue, Quota (Z.ai)" 10 || {
    e2e_dump > "$E2E_OUT/summary-debug.xml" 2>/dev/null || true
    fail "import summary never shown"
}
e2e_wait_text "Not used by this app: futureField" 15 || fail "unused field not reported"
e2e_screenshot "import-summary"

adb_e shell "run-as $PKG cat shared_prefs/settings.xml" > "$E2E_OUT/prefs-before.xml" 2>/dev/null || true
if grep -q "$BASE\|e2e-viewer-key" "$E2E_OUT/prefs-before.xml" 2>/dev/null; then
    fail "connection value written before the approval tap"
fi

tap_exact "Import" || fail "Import button not tappable"
e2e_wait_text "Queue: OK" 25 || {
    e2e_dump > "$E2E_OUT/import-debug.xml" 2>/dev/null || true
    e2e_screenshot "import-debug" || true
    fail "queue probe result never shown"
}
e2e_wait_text "Quota: OK (42% used)" 10 || fail "quota probe result never shown"
e2e_screenshot "import-results"

adb_e shell "run-as $PKG cat shared_prefs/settings.xml" > "$E2E_OUT/prefs-after.xml" 2>/dev/null || true
grep -q "$BASE" "$E2E_OUT/prefs-after.xml" || fail "queue URL not in the store"
grep -q "e2e-viewer-key" "$E2E_OUT/prefs-after.xml" || fail "viewer key not in the store"
grep -q "e2e-zai-key" "$E2E_OUT/prefs-after.xml" || fail "Z.ai key not in the store"
grep -q "api=e2e-viewer-key" "$IMPORT_HITS" || fail "queue probe did not send the imported key"

open_blob "wrong-app-e2e.json"
e2e_wait_text "This settings file is for com.connor.notes" 20 || {
    e2e_dump > "$E2E_OUT/wrongapp-debug.xml" 2>/dev/null || true
    fail "wrong-app bundle not refused by name"
}
if [ "$(e2e_dump | grep -c 'text="Import"')" -ge 1 ]; then
    fail "Import button offered for another app's bundle"
fi
e2e_screenshot "wrong-app-refused"

open_blob "broken-e2e.json"
e2e_wait_text "Not a settings file" 20 || {
    e2e_dump > "$E2E_OUT/broken-debug.xml" 2>/dev/null || true
    fail "broken file error not shown"
}
e2e_screenshot "broken-file-refused"

adb_e shell rm -f "$BLOB_DEVICE" /sdcard/Download/wrong-app-e2e.json /sdcard/Download/broken-e2e.json >/dev/null 2>&1 || true
note "settings-import: GREEN"

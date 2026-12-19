#!/usr/bin/env bash
# settings-import: the settings bundle flow end to end (rungs 3-5).
#
#   A. A bundle opened from outside (ACTION_VIEW on a JSON file in the
#      synced folder, exercised through the MediaStore content URI a
#      real file manager hands out) routes to the app, which lands on
#      Settings with the import summary: section names, field names,
#      the unused field called out. Values never on screen.
#   B. Approval gate: nothing is written until Import is tapped
#      (the prefs file still has no connection values).
#   C. After the one approval tap every value is in the store the
#      settings page writes (password and token encrypted at rest).
#   D. The per-section probes run against the imported values and the
#      outcomes come back verbatim: OK (HTTP 200) per section against
#      a local receiver through adb reverse.
#   E. Another app's bundle is refused by name with no Import button,
#      and a broken file shows the raw parse error.
#
# Delivery target: a throwaway HTTP receiver on the host (port 15990,
# reached through adb reverse; same pattern as agent-test-button).
#
#   scripts/bin/android-e2e movie_player settings-import
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

PKG="${E2E_PKG:?}"
note() { echo "scenario: $*" >&2; }
fail() { echo "e2e: $1" >&2; e2e_dump > "$E2E_OUT/fail-dump.xml" 2>/dev/null || true; e2e_screenshot "fail-screen" || true; exit 1; }

node_exact() { # EXACT_TEXT -> "x y" from a fresh dump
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

# --- local receiver (sync + agent + catalog probes) ---------------------------
IMPORT_PORT=15990
pkill -f "python3? - $IMPORT_PORT " 2>/dev/null || true
fuser -k "$IMPORT_PORT"/tcp 2>/dev/null || true
sleep 1
IMPORT_HITS="$E2E_OUT/import-receiver-requests.txt"
: > "$IMPORT_HITS"

receiver_up() {
    adb_e reverse "tcp:$IMPORT_PORT" "tcp:$IMPORT_PORT" >/dev/null
    # 9<&-: never inherit the AVD lease guard; kill_rx frees the port
    # (and any inherited fds) on every exit path.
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
            f.write(f"GET {self.path}\n".encode())
        if self.path.startswith("/media-playback_history"):
            self._answer(200, b'{"db_name":"media-playback_history","docs":[]}')
        elif self.path.startswith("/api/app/catalog"):
            self._answer(200, b'{"generatedAt":"e2e","movies":[{"relpath":"e2e-sample.mkv","size":10,"durationMs":1000}]}')
        else:
            self._answer(404, b'{"detail":"no route"}')

    def do_POST(self):
        n = int(self.headers.get("Content-Length", 0))
        body = self.rfile.read(n) if n else b""
        with open(log, "ab") as f:
            f.write(f"POST {self.path}\n".encode() + body[:4000] + b"\n")
        if self.path.startswith("/notes/send"):
            self._answer(200, b'{"status":"sent","chat":"main"}')
        else:
            self._answer(404, b'{"detail":"no route"}')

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
BASE="http://127.0.0.1:$IMPORT_PORT"

# --- the test bundle ----------------------------------------------------------
BLOB_NAME="mp-e2e-import.json"
BLOB_DEVICE="/sdcard/Download/$BLOB_NAME"
BLOB_LOCAL="$E2E_OUT/$BLOB_NAME"
cat > "$BLOB_LOCAL" <<EOF
{"appId": "$PKG", "formatVersion": 1, "fields": {
  "syncServerUrl": "$BASE",
  "syncUsername": "e2e-import-user",
  "syncPassword": "e2e-import-password",
  "syncDatabaseName": "media-playback_history",
  "catalogUrl": "$BASE",
  "agentEndpointUrl": "$BASE/notes/send",
  "agentToken": "e2e-import-agent-token"
}}
EOF
adb_e push "$BLOB_LOCAL" "$BLOB_DEVICE" >/dev/null || fail "bundle push failed"

wrong_app_local="$E2E_OUT/wrong-app.json"
cat > "$wrong_app_local" <<'EOF'
{"appId": "com.connor.notes", "formatVersion": 1, "fields": {"couchUrl": "https://db.example.com"}}
EOF
adb_e push "$wrong_app_local" "/sdcard/Download/wrong-app-e2e.json" >/dev/null || fail "wrong-app push failed"

broken_local="$E2E_OUT/broken.json"
echo '{"appId": broken' > "$broken_local"
adb_e push "$broken_local" "/sdcard/Download/broken-e2e.json" >/dev/null || fail "broken push failed"

media_id() { # FILENAME -> content id, scanning until it appears
    local name="$1" i
    for i in 1 2 3 4 5; do
        adb_e shell "am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Download/$name" >/dev/null 2>&1
        sleep 1
        local got
        got=$(adb_e shell "content query --uri content://media/external/file --projection _id --where \"_display_name='$name'\"" 2>/dev/null |
            grep -oE "_id=[0-9]+" | head -1 | cut -d= -f2)
        [ -n "$got" ] && { echo "$got"; return 0; }
        sleep 1
    done
    return 1
}

open_blob() { # FILENAME — ACTION_VIEW through MediaStore, straight to the app
    local id
    id=$(media_id "$1") || fail "$1 never indexed by MediaStore"
    # --grant-read-uri-permission: what real sending apps set; am from
    # shell omits it, so without the flag MediaProvider refuses the read.
    adb_e shell "am start -a android.intent.action.VIEW -p $PKG -t application/json --grant-read-uri-permission -d 'content://media/external/file/$id'" >/dev/null
}

dismiss_notif_dialog() {
    tap_exact "Don't allow" || tap_exact "Don’t allow" || true
}

# A cold pooled AVD can ANR its launcher while the app starts; dismiss
# the dialog and carry on (it names the launcher, not this app).
dismiss_anr() {
    if e2e_text_on_screen "isn't responding"; then
        tap_exact "Wait" || tap_exact "Close app" || true
        sleep 2
    fi
}

# --- fresh prefs, then the bundle opens ---------------------------------------
adb_e shell am force-stop "$PKG"
adb_e shell "run-as $PKG rm shared_prefs/settings.xml" >/dev/null 2>&1 || true
adb_e shell "am start -n $PKG/.MainActivity" >/dev/null
sleep 2
dismiss_anr
e2e_wait_text "Movie Player" 40 || fail "app never reached the foreground"
dismiss_notif_dialog
dismiss_anr
e2e_wait_text "Folders" 20 || fail "folders list never appeared"

open_blob "$BLOB_NAME"

# ============================================================ leg A: summary
e2e_wait_text "Import settings" 20 || {
    e2e_dump > "$E2E_OUT/routing-debug.xml" 2>/dev/null || true
    fail "open did not land on the import section"
}
e2e_wait_text "Fills: Playback sync, Downloads, Ask agent" 10 || {
    e2e_dump > "$E2E_OUT/summary-debug.xml" 2>/dev/null || true
    fail "import summary never shown"
}
e2e_wait_text "Not used by this app: syncDatabaseName" 5 || fail "unused field not reported"
e2e_screenshot "import-summary"

# ============================================================ leg B: approval gate
if adb_e shell "run-as $PKG cat shared_prefs/settings.xml" 2>/dev/null | grep -q "api_base"; then
    fail "connection value written before the approval tap"
fi

# ============================================================ leg C+D: import + probes
tap_exact "Import" || fail "Import button not tappable"
e2e_wait_text "Playback sync: OK (HTTP 200)" 20 || {
    e2e_dump > "$E2E_OUT/import-debug.xml" 2>/dev/null || true
    e2e_screenshot "import-debug" || true
    fail "sync probe result never shown"
}
e2e_wait_text "Ask agent: OK (HTTP 200)" 10 || fail "agent probe result never shown"
e2e_wait_text "Downloads: OK (HTTP 200, 1 videos)" 10 || fail "catalog probe result never shown"
e2e_screenshot "import-results"

PREFS=$(adb_e shell "run-as $PKG cat shared_prefs/settings.xml" 2>/dev/null)
echo "$PREFS" | grep -q "name=\"api_base\">$BASE<" || fail "sync server URL not in the store"
echo "$PREFS" | grep -q "name=\"sync_user\">e2e-import-user<" || fail "sync username not in the store"
echo "$PREFS" | grep -q "name=\"sync_password_enc\"" || fail "sync password not stored encrypted"
echo "$PREFS" | grep -q "e2e-import-password" && fail "sync password stored in plain text"
echo "$PREFS" | grep -q "name=\"winter_token_enc\"" || fail "agent token not stored encrypted"
echo "$PREFS" | grep -q "e2e-import-agent-token" && fail "agent token stored in plain text"
echo "$PREFS" | grep -q "name=\"catalog_url\">$BASE<" || fail "catalog URL not in the store"

grep -q "GET /media-playback_history" "$IMPORT_HITS" || fail "sync probe never reached the receiver"
grep -q "POST /notes/send" "$IMPORT_HITS" || fail "agent probe never reached the receiver"
grep -q "GET /api/app/catalog" "$IMPORT_HITS" || fail "catalog probe never reached the receiver"

# ============================================================ leg E: refusals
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

# --- cleanup ------------------------------------------------------------------
adb_e shell rm -f "$BLOB_DEVICE" /sdcard/Download/wrong-app-e2e.json /sdcard/Download/broken-e2e.json >/dev/null 2>&1 || true
note "settings-import: GREEN"

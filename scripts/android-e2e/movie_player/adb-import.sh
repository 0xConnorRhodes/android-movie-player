#!/usr/bin/env bash
# adb-import: the ADB settings-import surfaces end to end (the adb
# twin of the settings-import scenario).
#
#   A. The activity (am start, no grant yet): the field-names-only
#      summary and the grant checkbox show, the prefs file has NO
#      connection values before the tap, one tap on Import applies,
#      the per-section probes come back verbatim against a local
#      receiver through adb reverse, logcat carries RESULT APPLIED +
#      TEST lines, and the grant stays off (checkbox untouched).
#   B. Refusals through both surfaces: another app's blob (refused by
#      name), a malformed blob (raw error on screen), a start with no
#      blob — each with its RESULT REJECTED logcat line.
#   C. The provider (content call) without the grant: refused
#      (reason=needs_grant), nothing written.
#   D. The checkbox arms the grant (adb_import prefs approved=true).
#   E. With the grant on, a content call applies with NO screen and
#      NO tap (the silent path): new values in the store, the result
#      bundle comes back over the shell command, logcat RESULT APPLIED.
#   F. Revocation from the in-app import section ("Revoke") returns
#      the app to asking: needs_grant again on content call, and the
#      approval screen on am start.
#
#   bash scripts/android-e2e/movie_player/adb-import.sh  (with
#   ANDROID_SERIAL/E2E_OUT/E2E_PKG set by the driver)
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
IMPORT_PORT=15992
pkill -f "python3? - $IMPORT_PORT " 2>/dev/null || true
fuser -k "$IMPORT_PORT"/tcp 2>/dev/null || true
sleep 1
IMPORT_HITS="$E2E_OUT/adb-import-receiver-requests.txt"
: > "$IMPORT_HITS"

receiver_up() {
    adb_e reverse "tcp:$IMPORT_PORT" "tcp:$IMPORT_PORT" >/dev/null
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

# --- blobs ----------------------------------------------------------------------
blob_json() { # USERNAME -> the full blob on stdout, one line (adb
    # shell mangles multi-line quoted payloads less predictably)
    printf '{"appId": "%s", "formatVersion": 1, "fields": {' "$PKG"
    printf '"syncServerUrl": "%s", "syncUsername": "%s", "syncPassword": "e2e-adb-password",' "$BASE" "$1"
    printf '"syncDatabaseName": "media-playback_history", "catalogUrl": "%s",' "$BASE"
    printf '"agentEndpointUrl": "%s/notes/send", "agentToken": "e2e-adb-agent-token"}}' "$BASE"
}

ACTIVITY="$PKG/com.connor.movieplayer.AdbImportActivity"
AUTHORITY="$PKG.adbimport"

adb_start() { # BLOB — the screen surface
    adb_e shell "am start -n $ACTIVITY --es content '$1'" >/dev/null
}
adb_import_call() { # BLOB — the uid-verified silent path; echoes the result bundle
    adb_e shell "content call --uri content://$AUTHORITY --method import --arg '$1'"
}

logcat_lines() { adb_e logcat -d -s AdbSettingsImport 2>/dev/null; }

dismiss_anr() {
    if e2e_text_on_screen "isn't responding"; then
        tap_exact "Wait" || tap_exact "Close app" || true
        sleep 2
    fi
}

# --- fresh state ------------------------------------------------------------------
adb_e shell am force-stop "$PKG"
adb_e shell "run-as $PKG rm -f shared_prefs/settings.xml shared_prefs/adb_import.xml" >/dev/null 2>&1 || true
adb_e logcat -c >/dev/null 2>&1 || true

BLOB="$(blob_json e2e-adb-user)"

# ============================================================ leg A: activity gate + tap
adb_start "$BLOB"
e2e_wait_text "ADB settings import" 20 || fail "activity never showed the import screen"
e2e_wait_text "Fills: Playback sync, Downloads, Ask agent" 10 || {
    e2e_dump > "$E2E_OUT/gate-summary-debug.xml" 2>/dev/null || true
    fail "import summary never shown"
}
e2e_wait_text "Not used by this app: syncDatabaseName" 5 || fail "unused field not reported"
e2e_wait_text "Allow future ADB imports without asking" 5 || fail "grant checkbox not offered"
e2e_screenshot "adb-import-confirm"

if adb_e shell "run-as $PKG cat shared_prefs/settings.xml" 2>/dev/null | grep -q "api_base"; then
    fail "connection value written before the approval tap"
fi
if adb_e shell "run-as $PKG cat shared_prefs/adb_import.xml" 2>/dev/null | grep -q "true"; then
    fail "grant armed before the checkbox was tapped"
fi

tap_exact "Import" || fail "Import button not tappable"
e2e_wait_text "Playback sync: OK (HTTP 200)" 20 || {
    e2e_dump > "$E2E_OUT/adb-results-debug.xml" 2>/dev/null || true
    fail "sync probe result never shown"
}
e2e_wait_text "Ask agent: OK (HTTP 200)" 10 || fail "agent probe result never shown"
e2e_screenshot "adb-import-results"

PREFS=$(adb_e shell "run-as $PKG cat shared_prefs/settings.xml" 2>/dev/null)
echo "$PREFS" | grep -q 'name="api_base">' || fail "sync server URL not in the store"
echo "$PREFS" | grep -q "e2e-adb-user" || fail "sync username not in the store"
echo "$PREFS" | grep -q "e2e-adb-password" && fail "sync password stored in plain text"
echo "$PREFS" | grep -q 'name="sync_password_enc"' || fail "sync password not stored encrypted"

LC=$(logcat_lines)
APPLIED_LINE=$(echo "$LC" | grep -oE "RESULT APPLIED fields=.*" | tail -1)
[ -n "$APPLIED_LINE" ] || fail "logcat RESULT APPLIED line missing: $(echo "$LC" | tail -5)"
GOT=$(echo "$APPLIED_LINE" | sed 's/RESULT APPLIED fields=//' | tr ',' '\n' | sort | tr '\n' ' ')
WANT=$(printf 'syncServerUrl\nsyncUsername\nsyncPassword\ncatalogUrl\nagentEndpointUrl\nagentToken\n' | sort | tr '\n' ' ')
[ "$GOT" = "$WANT" ] || fail "applied fields mismatch: got [$GOT] want [$WANT]"
echo "$LC" | grep -q "TEST Playback sync ok" || fail "logcat TEST line missing"
! echo "$LC" | grep -q "e2e-adb-password" || fail "blob value leaked into logcat"
! echo "$LC" | grep -q "e2e-adb-agent-token" || fail "blob token leaked into logcat"

# ============================================================ leg B: refusals
adb_e logcat -c >/dev/null 2>&1 || true

adb_start '{"appId": "com.connor.notes", "formatVersion": 1, "fields": {"couchUrl": "https://db.example.com"}}'
e2e_wait_text "This settings file is for com.connor.notes" 20 || fail "wrong-app bundle not refused by name"
if [ "$(e2e_dump | grep -c 'text="Import"')" -ge 1 ]; then
    fail "Import button offered for another app's bundle"
fi
logcat_lines | grep -q "RESULT REJECTED reason=wrong_app" || fail "wrong_app logcat line missing"

adb_start '{"appId": broken'
e2e_wait_text "Refused (malformed)" 20 || fail "malformed blob not refused"
e2e_wait_text "Not a settings file" 10 || fail "raw parse error not shown"
logcat_lines | grep -q "RESULT REJECTED reason=malformed" || fail "malformed logcat line missing"
logcat_lines | grep -q "broken" && fail "malformed blob content leaked into logcat"

adb_e shell "am start -n $ACTIVITY" >/dev/null
e2e_wait_text "Refused (no_blob)" 20 || fail "blob-less start not refused"
logcat_lines | grep -q "RESULT REJECTED reason=no_blob" || fail "no_blob logcat line missing"

CALL_OUT=$(adb_import_call '{"appId": "com.connor.notes", "formatVersion": 1, "fields": {"couchUrl": "https://db.example.com"}}')
echo "$CALL_OUT" | grep -q "reason=wrong_app" || fail "provider did not refuse the wrong-app blob: $CALL_OUT"
if adb_e shell "run-as $PKG cat shared_prefs/settings.xml" 2>/dev/null | grep -q "couchUrl"; then
    fail "provider wrote a wrong-app blob"
fi
e2e_screenshot "adb-import-refusals"

# ============================================================ leg C: receiver needs the grant
adb_e logcat -c >/dev/null 2>&1 || true
GRANTLESS_BLOB="$(blob_json e2e-grantless-user)"
CALL_OUT=$(adb_import_call "$GRANTLESS_BLOB")
echo "$CALL_OUT" | grep -q "reason=needs_grant" || fail "grant-less call not refused: $CALL_OUT"
logcat_lines | grep -q "RESULT REJECTED reason=needs_grant" || fail "grant-less call has no logcat line"
if adb_e shell "run-as $PKG cat shared_prefs/settings.xml" 2>/dev/null | grep -q "e2e-grantless-user"; then
    fail "grant-less call applied the blob"
fi

# ============================================================ leg D: the grant
adb_start "$BLOB"
e2e_wait_text "Allow future ADB imports without asking" 20 || fail "confirm screen never came back"
tap_exact "Allow future ADB imports without asking" || fail "grant checkbox not tappable"
tap_exact "Import" || fail "Import not tappable"
e2e_wait_text "Playback sync: OK (HTTP 200)" 20 || fail "grant-leg probe never shown"
adb_e shell "run-as $PKG cat shared_prefs/adb_import.xml" 2>/dev/null | grep -q 'name="approved" value="true"' \
    || fail "grant not persisted after the checkbox tap"

# ============================================================ leg E: silent broadcast path
adb_e shell am force-stop "$PKG"
adb_e logcat -c >/dev/null 2>&1 || true
SILENT_BLOB="$(blob_json e2e-silent-user)"
CALL_OUT=$(adb_import_call "$SILENT_BLOB")
echo "$CALL_OUT" | grep -q "result=applied" || {
    e2e_dump > "$E2E_OUT/silent-debug.xml" 2>/dev/null || true
    fail "silent call never applied (no tap was sent): $CALL_OUT"
}
logcat_lines | grep -q "RESULT APPLIED fields=" || fail "silent call has no logcat line"
logcat_lines | grep -q "TEST Playback sync ok" || fail "silent call probe never ran"
PREFS=$(adb_e shell "run-as $PKG cat shared_prefs/settings.xml" 2>/dev/null)
echo "$PREFS" | grep -q "e2e-silent-user" || fail "silent broadcast did not update the store"
e2e_screenshot "adb-import-silent"

# ============================================================ leg F: revoke in-app
echo '{"appId": "'"$PKG"'", "formatVersion": 1, "fields": {"syncServerUrl": "https://db.example.com"}}' > "$E2E_OUT/revoke-view.json"
adb_e push "$E2E_OUT/revoke-view.json" /sdcard/Download/adb-revoke-e2e.json >/dev/null || fail "revoke blob push failed"

open_blob() { # FILENAME — ACTION_VIEW through MediaStore, straight to Settings
    local name="$1" id i
    for i in 1 2 3 4 5; do
        adb_e shell "am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Download/$name" >/dev/null 2>&1
        sleep 1
        id=$(adb_e shell "content query --uri content://media/external/file --projection _id --where \"_display_name='$name'\"" 2>/dev/null |
            grep -oE "_id=[0-9]+" | head -1 | cut -d= -f2)
        [ -n "$id" ] && break
        sleep 1
    done
    [ -n "$id" ] || fail "$name never indexed by MediaStore"
    adb_e shell "am start -a android.intent.action.VIEW -p $PKG -t application/json --grant-read-uri-permission -d 'content://media/external/file/$id'" >/dev/null
}

open_blob "adb-revoke-e2e.json"
# a fresh start can ask for notifications first; dismiss either way
if e2e_text_on_screen "send you notifications"; then
    tap_exact "Don't allow" || tap_exact "Don’t allow" || tap_exact "Allow" || true
    sleep 1
fi
e2e_wait_text "Import settings" 20 || fail "VIEW never landed on the settings import"
e2e_wait_text "ADB import: always allowed" 10 || {
    e2e_dump > "$E2E_OUT/revoke-row-debug.xml" 2>/dev/null || true
    fail "ADB import row does not show the granted state"
}
tap_exact "Revoke" || fail "Revoke not tappable"
e2e_wait_text "ADB import: asks every time" 10 || fail "revoke did not flip the row"

# back to asking: needs_grant on broadcast, approval screen on am start
adb_e logcat -c >/dev/null 2>&1 || true
CALL_OUT=$(adb_import_call "$(blob_json e2e-after-revoke)")
echo "$CALL_OUT" | grep -q "reason=needs_grant" || fail "post-revoke call was not refused: $CALL_OUT"
if adb_e shell "run-as $PKG cat shared_prefs/settings.xml" 2>/dev/null | grep -q "e2e-after-revoke"; then
    fail "post-revoke call applied the blob"
fi
adb_start "$(blob_json e2e-after-revoke-2)"
e2e_wait_text "Allow future ADB imports without asking" 20 || fail "post-revoke am start lost the approval screen"
if adb_e shell "run-as $PKG cat shared_prefs/settings.xml" 2>/dev/null | grep -q "e2e-after-revoke-2"; then
    fail "post-revoke am start applied without the tap"
fi

# --- cleanup ------------------------------------------------------------------
adb_e shell rm -f /sdcard/Download/adb-revoke-e2e.json >/dev/null 2>&1 || true
adb_e shell am force-stop "$PKG"
adb_e shell "run-as $PKG rm -f shared_prefs/settings.xml shared_prefs/adb_import.xml" >/dev/null 2>&1 || true
note "adb-import: GREEN"

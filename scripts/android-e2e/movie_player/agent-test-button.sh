#!/usr/bin/env bash
# movie_player agent-test-button — the Ask agent Settings section:
# token persistence through the paste path, the Test connection button
# against correct and wrong values, and the send path reading the same
# persisted values.
#
# Legs:
#   A. Persistence: URL typed normally; the token typed with NO Done
#      press and NO focus change (the way a paste lands), then Settings
#      left and reopened. The token must still be set — the label flips
#      to "(set" and the encrypted pref exists. This is the exact path
#      that shipped broken in v149: the token only committed on Done or
#      focus loss, and leaving the screen fires neither, so a paste was
#      silently dropped. `input text` models the paste: text arriving
#      in the field without a Done commit.
#   B. Test connection with a working pair: raw "OK (HTTP 200)" shown.
#   C. Test connection with a wrong token: the raw 401 body shown
#      unedited.
#   D. Test connection against an unreachable URL: the raw exception
#      text shown.
#   E. End to end: values restored, one composer send reaches the
#      receiver, and the receiver log holds both the labeled test
#      probe and the full send multipart.
#
# Delivery target: a throwaway HTTP receiver on the host (port 15987,
# reached through adb reverse like the agent-send scenario).
#
#   scripts/bin/android-e2e movie_player agent-test-button
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

PKG="${E2E_PKG:?}"
note() { echo "scenario: $*" >&2; }

# Pre-grant notifications: a plain dialog denial is not sticky, so the
# prompt would reappear on every relaunch and eat taps aimed at the app.
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true

# --- local receiver ----------------------------------------------------------
# A stale receiver from an interrupted run would hold the port and
# serve (and log to) the wrong run: kill it before binding.
AGENT_PORT=15987
pkill -f "python3? - $AGENT_PORT " 2>/dev/null || true
fuser -k "$AGENT_PORT"/tcp 2>/dev/null || true
sleep 1
AGENT_HITS="$E2E_OUT/agent-receiver-requests.txt"
AGENT_MODE="$E2E_OUT/agent-receiver-mode"   # ok | deny
echo ok > "$AGENT_MODE"
: > "$AGENT_HITS"

receiver_up() {
    adb_e reverse "tcp:$AGENT_PORT" "tcp:$AGENT_PORT" >/dev/null
    python3 - "$AGENT_PORT" "$AGENT_HITS" "$AGENT_MODE" <<'PY' &
import sys
from http.server import BaseHTTPRequestHandler, HTTPServer
port, log, mode_path = int(sys.argv[1]), sys.argv[2], sys.argv[3]

class H(BaseHTTPRequestHandler):
    def _answer(self, code, body):
        self.send_response(code)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_POST(self):
        n = int(self.headers.get("Content-Length", 0))
        body = self.rfile.read(n) if n else b""
        with open(log, "ab") as f:
            f.write(b"--- request ---\n")
            f.write(body[:20000] + b"\n")
        mode = "ok"
        try:
            mode = open(mode_path).read().strip()
        except OSError:
            pass
        if mode == "ok":
            self._answer(200, b'{"status":"sent","chat":"main"}')
        else:
            self._answer(401, b'{"detail":"Invalid notes token"}')

    def log_message(self, *a):
        pass

HTTPServer(("127.0.0.1", port), H).serve_forever()
PY
    sleep 1
}

receiver_up || fail "receiver did not start"
AGENT_DEVICE_URL="http://127.0.0.1:$AGENT_PORT/notes/send"
TOKEN_GOOD="e2e-test-button-token"
TOKEN_BAD="e2e-wrong-token"

# --- helpers (agent-send conventions) ----------------------------------------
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

scroll_and_tap() { # TEXT MAX_SWIPES — scroll until TEXT is visible, tap it
    local text="$1" max="${2:-6}" i
    if e2e_text_on_screen "$text"; then tap_exact "$text"; return 0; fi
    for _ in $(seq 1 "$max"); do
        adb_e shell input swipe 540 1800 540 600 400; sleep 1
        if e2e_text_on_screen "$text"; then tap_exact "$text"; return 0; fi
    done
    return 1
}

dismiss_notif_dialog() {
    tap_exact "Don't allow" || tap_exact "Don’t allow" || true
}

ensure_row() { # ROW_LABEL_SUBSTRING — scroll the settings column until the label
    local text="$1" i
    for i in 1 2 3 4 5 6 7 8; do
        e2e_text_on_screen "$text" && return 0
        adb_e shell input swipe 540 1600 540 800 400; sleep 1
    done
    return 1
}

ensure_row_up() { # ROW_LABEL_SUBSTRING — same, scrolling back up
    local text="$1" i
    for i in 1 2 3 4 5 6; do
        e2e_text_on_screen "$text" && return 0
        adb_e shell input swipe 540 800 540 1600 400; sleep 1
    done
    return 1
}

ime_open() { adb_e shell dumpsys input_method 2>/dev/null | grep -q "mInputShown=true"; }
ime_close() { ime_open && { adb_e shell input keyevent 4; sleep 1; } || true; }

type_into() { # LABEL_SUBSTRING VALUE — tap the field labelled LABEL, clear it,
    # type VALUE, verify it landed (pooled-AVD IMEs drop characters; retry).
    # The fallback scrolls DOWN then UP: the section can sit below or
    # above the viewport when the tap lands.
    local label="$1" value="$2" i got
    for i in 1 2 3; do
        ime_close
        e2e_tap_text_substring "$label" || {
            ensure_row "$label" && ime_close && e2e_tap_text_substring "$label" || {
                ensure_row_up "$label" || fail "$label row never on screen"
                ime_close
                e2e_tap_text_substring "$label" || fail "cannot tap $label"
            }
        }
        sleep 1
        adb_e shell input keyevent 123   # MOVE_END
        for _ in $(seq 1 60); do adb_e shell input keyevent 67; done  # DEL
        adb_e shell "input text '$value'"
        sleep 1
        got=$(e2e_dump | grep -c "text=\"$value\"" || true)
        [ "$got" -ge 1 ] && { ime_close; return 0; }
        adb_e shell input keyevent 123
        for _ in $(seq 1 60); do adb_e shell input keyevent 67; done
    done
    fail "could not type $value into $label"
}

# type_token_raw VALUE — the PASTE path: text lands in the focused
# token field with NO Done press, NO ime_close, NO focus change. The
# caller leaves the screen right after, exactly like paste-then-navigate.
# The field is masked (the dump shows dots, never the value), so
# verify through the encrypted pref instead: with the write-through
# fix the token is in prefs the moment the text lands. On the shipped
# v149 build this check fails here — that is the regression proof.
type_token_raw() { # VALUE [EXPECTED_DOTS] — EXPECTED_DOTS: the masked
    # field renders one bullet per character; when given, the leg waits
    # for exactly that many bullets (the wrong-token leg overwrites an
    # already-set token, so the pref key cannot discriminate).
    local value="$1" dots="${2:-}" i
    for i in 1 2 3; do
        ime_close
        e2e_tap_text_substring "Agent token" || {
            ensure_row "Agent token" && ime_close && e2e_tap_text_substring "Agent token" || {
                ensure_row_up "Agent token" || fail "Agent token row never on screen"
                ime_close
                e2e_tap_text_substring "Agent token" || fail "cannot tap Agent token"
            }
        }
        sleep 1
        adb_e shell input keyevent 123   # MOVE_END
        for _ in $(seq 1 60); do adb_e shell input keyevent 67; done  # DEL
        adb_e shell "input text '$value'"
        sleep 1
        if adb_e shell "run-as $PKG cat shared_prefs/settings.xml" 2>/dev/null | grep -q "winter_token_enc"; then
            [ -z "$dots" ] && return 0
            e2e_wait_text "$dots" 5 && return 0
        fi
    done
    fail "token never reached the encrypted pref on typing alone (paste path)"
}

# tap_agent_test — tap the Ask agent section's Test connection button.
# Three sections have a "Test connection" button (sync, downloads,
# agent). The agent section's button sits below its "Agent token"
# field: accept only nodes BELOW that label's y, scrolling down until
# one is on screen.
tap_agent_test() {
    local i c
    for i in 1 2 3 4 5 6; do
        c=$(e2e_dump | python3 -c '
import re, sys
xml = sys.stdin.read()
token_y = None
best = None
for node in re.finditer(r"<node [^>]*>", xml):
    tag = node.group(0)
    m = re.search(r"text=\"([^\"]*)\"", tag)
    b = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\"", tag)
    if not b:
        continue
    y = (int(b.group(2)) + int(b.group(4))) // 2
    x = (int(b.group(1)) + int(b.group(3))) // 2
    if m and "Agent token" in m.group(1) and token_y is None:
        token_y = y
    if m and "Test connection" in m.group(1):
        if best is None or y > best[1]:
            best = (x, y)
if best and token_y is not None and best[1] > token_y:
    print(best[0], best[1])
') && adb_e shell input tap $c && return 0
        adb_e shell input swipe 540 1600 540 800 400; sleep 1
    done
    return 1
}

# --- configure (fresh prefs every run) ---------------------------------------
adb_e shell am force-stop "$PKG"
adb_e shell "run-as $PKG rm shared_prefs/settings.xml" >/dev/null 2>&1 || true
e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30
dismiss_notif_dialog
e2e_wait_text "Folders" 20
tap_exact "Settings"
e2e_wait_text "Playback sync" 20

# ============================================================ leg A: persistence
ensure_row "Ask agent" || fail "Ask agent section never on screen"
# The heading sits at the viewport edge when ensure_row stops; the
# fields render below it. One more scroll brings the URL field in.
adb_e shell input swipe 540 1600 540 800 400; sleep 1
type_into "Agent endpoint URL" "$AGENT_DEVICE_URL"
type_token_raw "$TOKEN_GOOD"
# Paste-then-navigate: leave the screen with the field still holding
# the text, no Done anywhere. BACK closes the IME, BACK leaves Settings.
adb_e shell input keyevent 4; sleep 1
adb_e shell input keyevent 4; sleep 1.5
e2e_wait_text "Folders" 10 || fail "did not return to the folders list after leaving Settings"
tap_exact "Settings"
e2e_wait_text "Playback sync" 20
ensure_row "Ask agent" || fail "Ask agent section never on screen (return)"
# Same viewport rule as leg A: the heading at the edge, the fields
# below the fold. One more scroll puts the token label in the dump.
adb_e shell input swipe 540 1600 540 800 400; sleep 1
e2e_wait_text "Agent token (set" 10 || {
    e2e_dump > "$E2E_OUT/persistence-debug.xml" 2>/dev/null || true
    e2e_screenshot "persistence-debug" || true
    fail "token lost after navigate away and back (paste path)"
}
adb_e shell "run-as $PKG cat shared_prefs/settings.xml" 2>/dev/null | grep -q "winter_token_enc" \
    || fail "encrypted token pref missing after navigate away and back"
e2e_screenshot "agent-token-persists"
e2e_assert_status_bar_legible "$E2E_OUT/agent-token-persists.png" "persistence leg" || true

# ============================================================ leg B: test OK
tap_agent_test || fail "Test connection button not tappable"
e2e_wait_text "OK (HTTP 200)" 15 || {
    e2e_dump > "$E2E_OUT/test-ok-debug.xml" 2>/dev/null || true
    e2e_screenshot "test-ok-debug" || true
    fail "raw success never shown"
}
e2e_screenshot "agent-test-ok"
e2e_assert_status_bar_legible "$E2E_OUT/agent-test-ok.png" "test ok leg" || true

# ============================================================ leg C: wrong token
echo deny > "$AGENT_MODE"
type_token_raw "$TOKEN_BAD" "•••••••••••••••"
ime_close
tap_agent_test || fail "Test connection not tappable (wrong token leg)"
e2e_wait_text "Invalid notes token" 15 || {
    e2e_dump > "$E2E_OUT/test-denied-debug.xml" 2>/dev/null || true
    e2e_screenshot "test-denied-debug" || true
    fail "raw 401 body never shown"
}
e2e_screenshot "agent-test-raw-error"
e2e_assert_status_bar_legible "$E2E_OUT/agent-test-raw-error.png" "raw error leg" || true

# ============================================================ leg D: unreachable
type_into "Agent endpoint URL" "http://127.0.0.1:9/notes/send"
tap_agent_test || fail "Test connection not tappable (unreachable leg)"
e2e_wait_text "Failed to connect" 30 || {
    e2e_dump > "$E2E_OUT/test-unreachable-debug.xml" 2>/dev/null || true
    e2e_screenshot "test-unreachable-debug" || true
    fail "raw exception text never shown for an unreachable endpoint"
}
e2e_screenshot "agent-test-unreachable"

# ============================================================ leg E: send reaches it
echo ok > "$AGENT_MODE"
type_into "Agent endpoint URL" "$AGENT_DEVICE_URL"
type_token_raw "$TOKEN_GOOD"
ime_close
tap_agent_test || fail "Test connection not tappable (restore leg)"
e2e_wait_text "OK (HTTP 200)" 15 || fail "restored pair does not test OK"

# Seed the video (same asset and folder flow as agent-send).
VID=/sdcard/sync/vids/e2e-agent.mp4
ASSET="$(dirname "${BASH_SOURCE[0]}")/assets/e2e-agent.mp4"
adb_e shell mkdir -p /sdcard/sync/vids
if [ ! -f "$ASSET" ]; then
    note "generating $ASSET (ffmpeg)"
    mkdir -p "$(dirname "$ASSET")"
    ffmpeg -y -loglevel error -f lavfi -i "testsrc2=size=1280x720:rate=30:duration=90" \
        -f lavfi -i "sine=frequency=440:duration=90" \
        -c:v libx264 -preset veryfast -pix_fmt yuv420p -c:a aac -shortest "$ASSET"
fi
if ! adb_e shell "ls $VID" >/dev/null 2>&1; then
    adb_e push "$ASSET" "$VID" >/dev/null
fi

tap_exact "Settings" 2>/dev/null || true
# Leave Settings: BACK (the settings screen has no IME up right now).
adb_e shell input keyevent 4; sleep 1.5
e2e_wait_text "Folders" 10 || fail "did not return to folders before the send leg"
if ! e2e_text_on_screen "e2e-agent.mp4"; then
    tap_exact "Folders" || true
    sleep 2
    if ! e2e_text_on_screen "e2e-agent.mp4"; then
        if e2e_text_on_screen "vids"; then
            tap_exact "vids"; sleep 2
        fi
        if ! e2e_text_on_screen "e2e-agent.mp4"; then
            e2e_wait_text "Add folder" 15
            tap_exact "Add folder"; sleep 2
            e2e_wait_text "USE THIS FOLDER" 20
            scroll_and_tap "sync" 5; sleep 1.5; scroll_and_tap "vids" 5; sleep 1.5
            e2e_wait_text "e2e-agent.mp4" 15
            tap_exact "USE THIS FOLDER"
            e2e_wait_text "ALLOW" 10 || true
            tap_exact "ALLOW" 2>/dev/null || true
            e2e_wait_text "e2e-agent.mp4" 20
        fi
    fi
fi

tap_exact "e2e-agent.mp4" || fail "video row not tappable"
sleep 4
if e2e_text_on_screen "Got it"; then tap_exact "Got it"; sleep 1.5; fi
adb_e shell cmd media_session dispatch pause >/dev/null 2>&1 || true
sleep 1
adb_e shell input tap 400 400; sleep 1   # chrome up; paused keeps it up

# Snowflake: aim from ONE dump (osd auto-hide race); scroll the chrome
# row on narrow widths.
tap_snowflake() {
    local i xml c
    for i in 1 2 3 4 5 6 7 8; do
        xml=$(e2e_dump) || xml=""
        c=$(printf '%s' "$xml" | python3 -c '
import re, sys
xml = sys.stdin.read()
for node in re.finditer(r"<node [^>]*>", xml):
    tag = node.group(0)
    if "Ask agent" in tag:
        m = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\"", tag)
        if m:
            print((int(m.group(1)) + int(m.group(3))) // 2, (int(m.group(2)) + int(m.group(4))) // 2)
            sys.exit(0)
sys.exit(1)
') && [ -n "$c" ] && { adb_e shell input tap $c; return 0; }
        adb_e shell input swipe 980 1500 120 1500 400; sleep 1
        adb_e shell input tap 400 400; sleep 1
    done
    return 1
}
tap_snowflake || fail "Ask agent button never tappable on the toolbar"
e2e_wait_text "Message your agent" 20 || fail "composer never opened"
adb_e shell "input text 'E2E TEST: agent-test-button send leg'"
sleep 1
tap_exact "Send"
e2e_wait_gone "Message your agent" 15 || fail "composer stayed open after a 200 send"

# The receiver saw the labeled test probe AND the full send multipart.
sleep 1
python3 - "$AGENT_HITS" <<'PY' || fail "receiver payload missing expected parts"
import sys
data = open(sys.argv[1], "rb").read().decode("utf-8", "replace")
assert "Connection test from Movie Player Settings" in data, "labeled probe part"
assert 'name="source"' in data and "movie_player" in data, "source part"
assert 'name="video_path"' in data and "e2e-agent.mp4" in data, "video_path part"
assert 'name="image"' in data and 'filename="agent_frame.jpg"' in data, "image part"
assert "E2E TEST: agent-test-button send leg" in data, "send message part"
print("receiver payload: probe + send both present")
PY

note "all legs passed"

#!/usr/bin/env bash
# movie_player winter-send — the Ask Winter snowflake on the player
# toolbar: pause + frame capture, the composer (frame, file name,
# position, message field), a successful send whose multipart payload
# the local receiver sees in full (movie_player source, video_path,
# video_position_ms, image part), and a failed send that shows the
# RAW error in the composer. Toolbar + composer are screenshot in
# both fold postures on the fold AVD.
#
# Delivery target: a throwaway HTTP receiver on the host (port 15986,
# reached through adb reverse like the notes app's send-to-agent
# scenario). The LIVE endpoint is verified separately (a real POST
# against the configured agent endpoint); set WINTER_LIVE_URL +
# WINTER_LIVE_TOKEN in the environment to also send one clearly-marked
# test message through the real endpoint from the app itself.
#
#   scripts/bin/android-e2e movie_player winter-send
#   scripts/bin/android-e2e movie_player winter-send \
#       --avd forge-test-movie_player-fold     # for the posture legs
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

PKG="${E2E_PKG:?}"
note() { echo "scenario: $*" >&2; }

# --- local receiver ----------------------------------------------------------
WINTER_PORT=15986
WINTER_HITS="$E2E_OUT/winter-receiver-requests.txt"
WINTER_MODE="$E2E_OUT/winter-receiver-mode"   # ok | deny
echo ok > "$WINTER_MODE"
: > "$WINTER_HITS"

receiver_up() {
    adb_e reverse "tcp:$WINTER_PORT" "tcp:$WINTER_PORT" >/dev/null
    python3 - "$WINTER_PORT" "$WINTER_HITS" "$WINTER_MODE" <<'PY' &
import sys
from http.server import BaseHTTPRequestHandler, HTTPServer
port, log, mode_path = int(sys.argv[1]), sys.argv[2], sys.argv[3]

class H(BaseHTTPRequestHandler):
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
            self.send_response(200)
            self.end_headers()
            self.wfile.write(b'{"status":"sent","chat":"main"}')
        else:
            self.send_response(401)
            self.end_headers()
            self.wfile.write(b'{"detail":"Invalid notes token"}')
    def log_message(self, *a):
        pass

HTTPServer(("127.0.0.1", port), H).serve_forever()
PY
    RECEIVER_PID=$!
}

receiver_down() {
    adb_e reverse --remove "tcp:$WINTER_PORT" >/dev/null 2>&1 || true
    [ -n "${RECEIVER_PID:-}" ] && kill "$RECEIVER_PID" 2>/dev/null || true
}
trap receiver_down EXIT

WINTER_DEVICE_URL="http://127.0.0.1:$WINTER_PORT/notes/send"

fail() { echo "e2e: $1" >&2; exit 1; }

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
    local text="$1" max="$2" i
    for i in $(seq 1 "$max"); do
        if e2e_text_on_screen "$text"; then tap_exact "$text"; return 0; fi
        adb_e shell input swipe 540 1800 540 600 400; sleep 1
    done
    e2e_text_on_screen "$text" && { tap_exact "$text"; return 0; }
    return 1
}

dismiss_notif_dialog() {
    local i
    for i in 1 2 3 4 5; do
        if e2e_text_on_screen "send you notifications"; then
            tap_exact "Don't allow" || tap_exact "Don’t allow" || true
            sleep 1; return 0
        fi
        sleep 1
    done
    return 0
}

ensure_row() { # ROW_LABEL — scroll the settings column until the label
    # is comfortably on screen (adapted from gesture-settings; the swipe
    # shape matters: ~800px drags with cycling start points)
    local i y sy
    for i in $(seq 1 30); do
        y=$(e2e_dump | E2E_TARGET="$1" python3 -c '
import os, re, sys
xml = sys.stdin.read(); target = os.environ["E2E_TARGET"]
for n in re.finditer(r"<node [^>]*>", xml):
    t = n.group(0)
    tm = re.search(r"text=\"([^\"]*)\"", t)
    if tm and tm.group(1) == target:
        bm = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", t)
        if bm: print(bm.group(2)); sys.exit(0)
sys.exit(1)
') || true
        if [ -n "$y" ] && [ "$y" -lt 1500 ] 2>/dev/null; then return 0; fi
        if [ "$i" -le 16 ]; then
            case $((i % 3)) in
                0) sy=2200 ;; 1) sy=1900 ;; 2) sy=1600 ;;
            esac
            adb_e shell input swipe 540 $sy 540 $((sy - 800)) 400
        else
            case $((i % 3)) in
                0) sy=700 ;; 1) sy=1000 ;; 2) sy=1300 ;;
            esac
            adb_e shell input swipe 540 $sy 540 $((sy + 800)) 400
        fi
        sleep 1
    done
    return 1
}

# type_into LABEL VALUE — tap the field labelled LABEL, type VALUE,
# verify it landed (pooled-AVD IMEs drop characters; one clear+retry)
type_into() { # LABEL VALUE
    local label="$1" value="$2" i got
    for i in 1 2 3; do
        tap_exact "$label" || { ensure_row "$label" || fail "$label row never on screen"; tap_exact "$label" || fail "cannot tap $label"; }
        sleep 1
        adb_e shell "input text '$value'"
        sleep 1
        got=$(e2e_dump | grep -c "text=\"$value\"" || true)
        [ "$got" -ge 1 ] && return 0
        adb_e shell input keyevent 123   # MOVE_END
        for _ in $(seq 1 60); do adb_e shell input keyevent 67; done  # DEL
    done
    fail "could not type $value into $label"
}

# --- seed the video ----------------------------------------------------------
VID=/sdcard/sync/vids/e2e-winter.mp4
ASSET="$(dirname "${BASH_SOURCE[0]}")/assets/e2e-winter.mp4"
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

# --- configure the winter settings once (fresh prefs every run) ---------------
adb_e shell am force-stop "$PKG"
adb_e shell "run-as $PKG rm shared_prefs/settings.xml" >/dev/null 2>&1 || true
e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30
e2e_wait_text "Folders" 20
tap_exact "Settings"
e2e_wait_text "Playback sync" 20
ensure_row "Ask Winter" || fail "Ask Winter section never on screen"
type_into "Agent endpoint URL" "$WINTER_DEVICE_URL"
ensure_row "Agent token" || fail "token field never on screen"
type_into "Agent token" "e2e-winter-token"
adb_e shell am force-stop "$PKG"
sleep 1

# --- open the player -----------------------------------------------------------
e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30
if ! e2e_text_on_screen "e2e-winter.mp4"; then
    e2e_tap_text "Folders"
    sleep 2
    if ! e2e_text_on_screen "e2e-winter.mp4"; then
        e2e_wait_text "Add folder" 15
        tap_exact "Add folder"; sleep 2
        e2e_wait_text "USE THIS FOLDER" 20
        if ! e2e_text_on_screen "e2e-winter.mp4"; then
            sleep 2; scroll_and_tap "sync" 5; sleep 1.5; scroll_and_tap "vids" 5; sleep 1.5
            e2e_wait_text "e2e-winter.mp4" 15
        fi
        tap_exact "USE THIS FOLDER"
        e2e_wait_text "ALLOW" 10 || true
        tap_exact "ALLOW" 2>/dev/null || true
        e2e_wait_text "e2e-winter.mp4" 20
    fi
fi

open_player() {
    tap_exact "e2e-winter.mp4"
    sleep 4
}

# Tap the snowflake (content-desc "Ask Winter"), retrying through the
# OSD auto-hide (the toolbar may vanish under the first dump).
tap_snowflake() {
    local i c
    for i in 1 2 3 4 5; do
        adb_e shell input tap 400 400   # wake the OSD
        sleep 1
        c=$(node_exact "Ask Winter") && { adb_e shell input tap $c; return 0; }
        sleep 1
    done
    return 1
}

# ============================================================ success leg
open_player
# Wake the OSD and confirm the snowflake is on the toolbar (retry
# through the auto-hide), then shoot the folded toolbar BEFORE the
# composer covers it.
tap_snowflake_wake() {
    local i
    for i in 1 2 3 4 5; do
        adb_e shell input tap 400 400   # wake the OSD
        sleep 1
        node_exact "Ask Winter" >/dev/null && return 0
        sleep 1
    done
    return 1
}
tap_snowflake_wake || fail "Ask Winter button never visible on the toolbar"
adb_e shell input tap 400 400; sleep 0.5
e2e_screenshot "winter-toolbar-folded"
tap_snowflake || fail "Ask Winter button never tappable"
e2e_wait_text "Message to Winter" 15 || fail "composer never opened"
e2e_wait_text "e2e-winter.mp4" 5 || fail "composer missing the file name"
e2e_screenshot "winter-composer-folded"
e2e_assert_text "Position:" || fail "composer missing the position"

# Type and send; the receiver answers 200, the composer must close.
adb_e shell "input text 'E2E TEST: transcribe the code on screen'"
sleep 1
tap_exact "Send"
e2e_wait_gone "Message to Winter" 15 || fail "composer stayed open after a 200 send"

# Paused: the snowflake tap pauses playback; assert via the player time.
sleep 1
adb_e shell input tap 400 400   # wake OSD behind the dismissed dialog
sleep 1
STRICT=1 e2e_player_paused || fail "video did not pause after the snowflake tap"

# The receiver saw the full multipart: source, path, position, image.
sleep 1
python3 - "$WINTER_HITS" <<'PY' || fail "receiver payload missing expected parts"
import sys
data = open(sys.argv[1], "rb").read().decode("utf-8", "replace")
assert 'name="source"' in data and "movie_player" in data, "source part"
assert 'name="video_path"' in data and "e2e-winter.mp4" in data, "video_path part"
assert 'name="video_position_ms"' in data, "position part"
assert 'name="image"' in data and 'filename="winter_frame.jpg"' in data, "image part"
assert "E2E TEST: transcribe the code on screen" in data, "message part"
assert 'name="send_id"' in data, "send_id part"
print("receiver payload: all expected parts present")
PY

# ============================================================ raw-error leg
echo deny > "$WINTER_MODE"
tap_snowflake || fail "Ask Winter not tappable for the error leg"
e2e_wait_text "Message to Winter" 15 || fail "composer never opened (error leg)"
adb_e shell "input text 'E2E TEST: wrong token leg'"
sleep 1
tap_exact "Send"
# The 401 body's raw detail is shown verbatim in the composer.
e2e_wait_text "Invalid notes token" 15 || fail "raw error never shown"
e2e_screenshot "winter-send-error"
tap_exact "Cancel"

# ============================================================ unfolded leg
if e2e_is_fold_avd; then
    e2e_set_posture OPENED
    sleep 2
    # Toolbar screenshot (unfolded): wake the OSD and shoot BEFORE the
    # composer covers it.
    adb_e shell input tap 400 400; sleep 1
    e2e_screenshot "winter-toolbar-unfolded"
    tap_snowflake || fail "Ask Winter not tappable unfolded"
    e2e_wait_text "Message to Winter" 15 || fail "composer never opened (unfolded)"
    e2e_screenshot "winter-composer-unfolded"
    tap_exact "Cancel"
    e2e_set_posture CLOSED
else
    note "flat AVD: posture legs skipped (screenshots still captured)"
fi

# ============================================================ optional live leg
if [ -n "${WINTER_LIVE_URL:-}" ] && [ -n "${WINTER_LIVE_TOKEN:-}" ]; then
    note "live leg: sending one marked test message to the real endpoint"
    echo ok > "$WINTER_MODE"
    # Point the app at the real endpoint through the SAME settings flow.
    adb_e shell am force-stop "$PKG"
    e2e_launch "$PKG"
    e2e_wait_text "Movie Player" 30
    tap_exact "Settings"
    e2e_wait_text "Playback sync" 20
    ensure_row "Ask Winter" || fail "Ask Winter section never on screen (live leg)"
    type_into "Agent endpoint URL" "$WINTER_LIVE_URL"
    ensure_row "Agent token" || fail "token field never on screen (live leg)"
    type_into "Agent token" "$WINTER_LIVE_TOKEN"
    adb_e shell am force-stop "$PKG"
    sleep 1
    e2e_launch "$PKG"
    e2e_wait_text "Movie Player" 30
    tap_exact "e2e-winter.mp4"
    sleep 4
    tap_snowflake || fail "Ask Winter not tappable (live leg)"
    e2e_wait_text "Message to Winter" 15 || fail "composer never opened (live leg)"
    adb_e shell "input text 'TEST - ignore: Movie Player app live endpoint check, snowflake E2E'"
    sleep 1
    tap_exact "Send"
    e2e_wait_gone "Message to Winter" 30 || fail "live send did not succeed"
    e2e_screenshot "winter-live-sent"
    note "live send delivered (composer closed on 200)"
fi

echo "winter-send: all assertions passed"

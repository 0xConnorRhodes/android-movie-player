#!/usr/bin/env bash
# movie_player agent-send — the Ask agent snowflake on the player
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
# against the configured agent endpoint); set AGENT_LIVE_URL +
# AGENT_LIVE_TOKEN in the environment to also send one clearly-marked
# test message through the real endpoint from the app itself.
#
#   scripts/bin/android-e2e movie_player agent-send
#   scripts/bin/android-e2e movie_player agent-send \
#       --avd forge-test-movie_player-fold     # for the posture legs
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

PKG="${E2E_PKG:?}"
note() { echo "scenario: $*" >&2; }

# Pre-grant notifications: a plain dialog denial is not sticky, so the
# prompt would reappear on every relaunch and eat taps aimed at the app.
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true

# --- local receiver ----------------------------------------------------------
AGENT_PORT=15986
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
    adb_e reverse --remove "tcp:$AGENT_PORT" >/dev/null 2>&1 || true
    [ -n "${RECEIVER_PID:-}" ] && kill "$RECEIVER_PID" 2>/dev/null || true
}
trap receiver_down EXIT
receiver_up

AGENT_DEVICE_URL="http://127.0.0.1:$AGENT_PORT/notes/send"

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

ensure_row() { # ROW_LABEL_SUBSTRING — scroll the settings column until the label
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
    if tm and target in tm.group(1):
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

# type_into LABEL_SUBSTRING VALUE — tap the field labelled LABEL,
# clear it, type VALUE, verify it landed (pooled-AVD IMEs drop
# characters; one clear+retry).
type_into() { # LABEL_SUBSTRING VALUE
    local label="$1" value="$2" i got
    for i in 1 2 3; do
        ime_close   # a covering IME eats the tap aimed at the field
        e2e_tap_text_substring "$label" || { ensure_row "$label" || fail "$label row never on screen"; ime_close; e2e_tap_text_substring "$label" || fail "cannot tap $label"; }
        sleep 1
        adb_e shell input keyevent 123   # MOVE_END
        for _ in $(seq 1 60); do adb_e shell input keyevent 67; done  # DEL
        adb_e shell "input text '$value'"
        sleep 1
        got=$(e2e_dump | grep -c "text=\"$value\"" || true)
        [ "$got" -ge 1 ] && { ime_close; return 0; }
        adb_e shell input keyevent 123   # MOVE_END
        for _ in $(seq 1 60); do adb_e shell input keyevent 67; done  # DEL
    done
    fail "could not type $value into $label"
}

# type_token VALUE — the token field is masked (the dump shows dots,
# never the value), so type + Done-commit and verify the ENCRYPTED
# pref key landed in the app's settings file instead.
ime_open() { adb_e shell dumpsys input_method 2>/dev/null | grep -q "mInputShown=true"; }
ime_close() { ime_open && { adb_e shell input keyevent 4; sleep 1; } || true; }

type_token() { # VALUE
    local value="$1" i
    for i in 1 2 3; do
        # The IME from the previous field's typing covers the bottom
        # half of the screen; a tap aimed at the token field would hit
        # the keyboard instead (the classic e2e IME trap). Close it —
        # but only if it is up: BACK with the IME closed leaves the
        # screen entirely.
        ime_close
        e2e_tap_text_substring "Agent token" || { ensure_row "Agent token" || fail "Agent token row never on screen"; ime_close; e2e_tap_text_substring "Agent token" || fail "cannot tap Agent token"; }
        sleep 1
        adb_e shell input keyevent 123   # MOVE_END
        for _ in $(seq 1 60); do adb_e shell input keyevent 67; done  # DEL
        adb_e shell "input text '$value'"
        sleep 1
        adb_e shell input keyevent 66   # ENTER = Done: commits the token
        sleep 1.5
        if adb_e shell "run-as $PKG cat shared_prefs/settings.xml" 2>/dev/null | grep -q "token_enc"; then
            return 0
        fi
        # Debug evidence before the retry / give-up: what the screen and
        # the prefs store actually hold at this moment.
        e2e_dump > "$E2E_OUT/token-debug-dump.xml" 2>/dev/null || true
        adb_e shell "run-as $PKG cat shared_prefs/settings.xml" > "$E2E_OUT/token-debug-prefs.xml" 2>/dev/null || true
        e2e_screenshot "token-debug" || true
        adb_e shell input keyevent 123
        for _ in $(seq 1 60); do adb_e shell input keyevent 67; done
    done
    fail "could not store the agent token"
}

# --- seed the video ----------------------------------------------------------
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

# --- configure the agent settings once (fresh prefs every run) ---------------
adb_e shell am force-stop "$PKG"
adb_e shell "run-as $PKG rm shared_prefs/settings.xml" >/dev/null 2>&1 || true
e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30
dismiss_notif_dialog
e2e_wait_text "Folders" 20
tap_exact "Settings"
e2e_wait_text "Playback sync" 20
ensure_row "Ask agent" || fail "Ask agent section never on screen"
type_into "Agent endpoint URL" "$AGENT_DEVICE_URL"
ensure_row "Agent token" || fail "token field never on screen"
type_token "e2e-agent-token"
adb_e shell am force-stop "$PKG"
sleep 1

# --- open the player -----------------------------------------------------------
e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30
# Wholesale runs leave other scenarios' state behind: the app may sit
# on the Folders ROOT (folder rows) or inside a folder (video rows).
if ! e2e_text_on_screen "e2e-agent.mp4"; then
    e2e_tap_text "Folders" || {
        e2e_dump > "$E2E_OUT/folders-debug.xml" 2>/dev/null || true
        e2e_screenshot "folders-debug" || true
        fail "Folders tab not tappable after launch"
    }
    sleep 2
    if ! e2e_text_on_screen "e2e-agent.mp4"; then
        if e2e_text_on_screen "vids"; then
            # Folder root: enter the seeded folder first.
            tap_exact "vids"
            sleep 2
        fi
        if ! e2e_text_on_screen "e2e-agent.mp4"; then
            e2e_wait_text "Add folder" 15
            tap_exact "Add folder"; sleep 2
            e2e_wait_text "USE THIS FOLDER" 20
            if ! e2e_text_on_screen "e2e-agent.mp4"; then
                sleep 2; scroll_and_tap "sync" 5; sleep 1.5; scroll_and_tap "vids" 5; sleep 1.5
                e2e_wait_text "e2e-agent.mp4" 15
            fi
            tap_exact "USE THIS FOLDER"
            e2e_wait_text "ALLOW" 10 || true
            tap_exact "ALLOW" 2>/dev/null || true
            e2e_wait_text "e2e-agent.mp4" 20
        fi
    fi
fi

open_player() {
    tap_exact "e2e-agent.mp4" || {
        e2e_dump > "$E2E_OUT/open-player-debug.xml" 2>/dev/null || true
        e2e_screenshot "open-player-debug" || true
        fail "video row not tappable"
    }
    sleep 4
    # Fullscreen entry may drop a one-time coach-mark over everything.
    if e2e_text_on_screen "Got it"; then
        tap_exact "Got it"
        sleep 1.5
    fi
}

# Pause the video and PROVE it: the transport button reads Pause while
# playing, Play while paused. One dispatch can land before the media
# session goes live (fresh AVD, cold decoder), so retry until the
# button says Play. Once paused, the chrome never auto-hides.
pause_video() {
    local i xml
    for i in 1 2 3 4 5 6; do
        adb_e shell cmd media_session dispatch pause >/dev/null 2>&1 || true
        sleep 2
        adb_e shell input tap 400 400   # chrome up; paused keeps it up
        sleep 1
        xml=$(e2e_dump) || xml=""
        printf '%s' "$xml" | grep -q 'content-desc="Play"' && return 0
        printf '%s' "$xml" | grep -q 'content-desc="Pause"' && sleep 1 && continue
    done
    return 1
}

# The chrome row (history … PiP, snowflake) is horizontally scrollable
# and Compose only materializes near-viewport items: on phone widths
# the snowflake sits scrolled out of the tree until the row scrolls.
# chrome_row_scroll — one leftward swipe along the row's y (read from
# the preamp pill, present at every width).
chrome_row_scroll() {
    local y
    y=$(e2e_dump | E2E_ANCHOR='0dB' python3 -c '
import os, re, sys
xml = sys.stdin.read(); target = os.environ["E2E_ANCHOR"]
for n in re.finditer(r"<node [^>]*>", xml):
    tag = n.group(0)
    tm = re.search(r"text=\"([^\"]*)\"", tag)
    if tm and tm.group(1) == target:
        bm = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", tag)
        if bm:
            print((int(bm.group(2)) + int(bm.group(4))) // 2)
            sys.exit(0)
sys.exit(1)
') || return 1
    adb_e shell input swipe 980 "$y" 120 "$y" 400
    sleep 1
}

# Tap the snowflake (content-desc "Ask agent"). The single-tap
# gesture on the video TOGGLES the OSD: a wake tap when the chrome is
# already visible hides it. So dump first (tap only if already up),
# and aim from the SAME dump — any re-dump between aim and tap races
# the ~3s auto-hide (osd-fold-layout pattern). On phone widths the
# button may need the chrome row scrolled into view first.
tap_snowflake() {
    local i xml c
    for i in 1 2 3 4 5 6 7 8; do
        xml=$(e2e_dump) || xml=""
        c=$(_e2e_center_from "$xml" "Ask agent")
        [ -n "$c" ] && { adb_e shell input tap $c; return 0; }
        if [ "$i" -ge 3 ]; then
            chrome_row_scroll || adb_e shell input tap 400 400
        else
            adb_e shell input tap 400 400   # chrome hidden: show it
        fi
        sleep 1.5
    done
    return 1
}

# A TAP now starts a voice recording; the text composer is the
# long-press path. Long-press = same-point swipe over the press
# duration, aimed from a fresh dump.
long_press_snowflake() {
    local c
    c=$(tap_snowflake_aim_only) || fail "Ask agent button never visible"
    adb_e shell input swipe $c $c 1100
}
tap_snowflake_aim_only() {
    local i xml c
    for i in 1 2 3 4 5 6 7 8; do
        xml=$(e2e_dump) || xml=""
        c=$(_e2e_center_from "$xml" "Ask agent")
        [ -n "$c" ] && { echo "$c"; return 0; }
        if [ "$i" -ge 3 ]; then
            chrome_row_scroll || adb_e shell input tap 400 400
        else
            adb_e shell input tap 400 400
        fi
        sleep 1.5
    done
    return 1
}

# ============================================================ success leg
open_player
pause_video || fail "could not pause the video"
# Long-press the snowflake (content-desc "Ask agent") with the
# toolbar parked on screen (paused video: no auto-hide). A single
# tap RECORDS now; the composer is the long-press path. Aim from
# ONE dump — any re-dump between aim and tap is the osd-fold-layout
# trap. On phone widths the button may need the chrome row scrolled
# first.
tap_snowflake_wake() {
    local i xml c
    for i in 1 2 3 4 5 6 7 8; do
        xml=$(e2e_dump) || xml=""
        c=$(_e2e_center_from "$xml" "Ask agent")
        [ -n "$c" ] && return 0
        if [ "$i" -ge 3 ]; then
            chrome_row_scroll || adb_e shell input tap 400 400
        else
            adb_e shell input tap 400 400
        fi
        sleep 1.5
    done
    e2e_dump > "$E2E_OUT/snowflake-debug.xml" 2>/dev/null || true
    e2e_screenshot "snowflake-debug" || true
    return 1
}
tap_snowflake_wake || fail "Ask agent button never visible on the toolbar"
e2e_screenshot "agent-toolbar-folded"
long_press_snowflake
e2e_wait_text "Message your agent" 20 || {
    adb_e logcat -d > "$E2E_OUT/agent-logcat.txt" 2>/dev/null || true
    e2e_dump > "$E2E_OUT/composer-debug.xml" 2>/dev/null || true
    e2e_screenshot "composer-debug" || true
    fail "composer never opened"
}
e2e_wait_text "e2e-agent.mp4" 5 || fail "composer missing the file name"
e2e_screenshot "agent-composer-folded"
e2e_assert_text "Position:" || fail "composer missing the position"

# Type and send; the receiver answers 200, the composer must close.
adb_e shell "input text 'E2E TEST: transcribe the code on screen'"
sleep 1
tap_exact "Send"
e2e_wait_gone "Message your agent" 15 || fail "composer stayed open after a 200 send"

# Paused: the snowflake tap pauses playback; the player time on the
# (still visible, paused) OSD must not advance.
STRICT=1 e2e_player_paused || fail "video did not pause after the snowflake tap"

# The receiver saw the full multipart: source, path, position, image.
sleep 1
python3 - "$AGENT_HITS" <<'PY' || fail "receiver payload missing expected parts"
import sys
data = open(sys.argv[1], "rb").read().decode("utf-8", "replace")
assert 'name="source"' in data and "movie_player" in data, "source part"
assert 'name="video_path"' in data and "e2e-agent.mp4" in data, "video_path part"
assert 'name="video_position_ms"' in data, "position part"
assert 'name="image"' in data and 'filename="agent_frame.jpg"' in data, "image part"
assert "E2E TEST: transcribe the code on screen" in data, "message part"
assert 'name="send_id"' in data, "send_id part"
print("receiver payload: all expected parts present")
PY

# ============================================================ raw-error leg
echo deny > "$AGENT_MODE"
ime_close
pause_video || fail "player not paused for the error leg"
long_press_snowflake || fail "Ask agent not tappable for the error leg"
e2e_wait_text "Message your agent" 15 || fail "composer never opened (error leg)"
adb_e shell "input text 'E2E TEST: wrong token leg'"
sleep 1
tap_exact "Send"
# The 401 body's raw detail is shown verbatim in the composer.
e2e_wait_text "Invalid notes token" 15 || fail "raw error never shown"
e2e_screenshot "agent-send-error"
tap_exact "Cancel"

# ============================================================ unfolded leg
if e2e_is_fold_avd; then
    e2e_set_posture OPENED
    sleep 2
    # Toolbar screenshot (unfolded): paused + OSD up, shoot BEFORE the
    # composer covers it.
    pause_video 2>/dev/null || true
    tap_snowflake_wake || fail "Ask agent not visible unfolded"
    e2e_screenshot "agent-toolbar-unfolded"
    long_press_snowflake || fail "Ask agent not tappable unfolded"
    e2e_wait_text "Message your agent" 15 || fail "composer never opened (unfolded)"
    e2e_screenshot "agent-composer-unfolded"
    tap_exact "Cancel"
    e2e_set_posture CLOSED
else
    note "flat AVD: posture legs skipped (screenshots still captured)"
fi

# ============================================================ optional live leg
if [ -n "${AGENT_LIVE_URL:-}" ] && [ -n "${AGENT_LIVE_TOKEN:-}" ]; then
    note "live leg: sending one marked test message to the real endpoint"
    echo ok > "$AGENT_MODE"
    # Point the app at the real endpoint through the SAME settings flow.
    adb_e shell am force-stop "$PKG"
    e2e_launch "$PKG"
    e2e_wait_text "Movie Player" 30
    tap_exact "Settings"
    e2e_wait_text "Playback sync" 20
    ensure_row "Ask agent" || fail "Ask agent section never on screen (live leg)"
    type_into "Agent endpoint URL" "$AGENT_LIVE_URL"
    ensure_row "Agent token" || fail "token field never on screen (live leg)"
    type_token "$AGENT_LIVE_TOKEN"
    adb_e shell am force-stop "$PKG"
    sleep 1
    e2e_launch "$PKG"
    e2e_wait_text "Movie Player" 30
    tap_exact "e2e-agent.mp4"
    sleep 4
    if e2e_text_on_screen "Got it"; then tap_exact "Got it"; sleep 1.5; fi
    pause_video 2>/dev/null || true
    long_press_snowflake || fail "Ask agent not tappable (live leg)"
    e2e_wait_text "Message your agent" 15 || fail "composer never opened (live leg)"
    adb_e shell "input text 'TEST - ignore: Movie Player app live endpoint check, snowflake E2E'"
    sleep 1
    tap_exact "Send"
    e2e_wait_gone "Message your agent" 30 || fail "live send did not succeed"
    e2e_screenshot "agent-live-sent"
    note "live send delivered (composer closed on 200)"
fi

echo "agent-send: all assertions passed"

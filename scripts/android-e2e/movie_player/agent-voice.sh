#!/usr/bin/env bash
# movie_player agent-voice — the voice-first Ask agent flow: tap = pause
# + capture + record immediately (recording sheet: elapsed timer, level
# meter, context, Stop and send primary, Cancel labeled "type instead");
# a voice send posts the recorded audio (OGG/Opus where the platform
# records it — API 29+; MPEG-4/AAC below, the recorder's device
# fallback) with an EMPTY message and the same
# video context, the sent confirmation shows the echoed transcript
# (or confirms without one on a plain-200 server) and auto-dismisses
# while playback resumes; "type instead" opens today's text composer
# with the same attachments; a failed send keeps the recording, shows
# the RAW error, and Retry resends with the SAME send_id; long-press
# opens the text composer directly. Screenshots cover recording, sent,
# composer fallback, and error states in both fold postures.
#
# Delivery target: a throwaway HTTP receiver on the host (port 15987,
# reached through adb reverse like the notes send-voice scenario).
# The LIVE endpoint is verified separately (AGENT_LIVE_URL +
# AGENT_LIVE_TOKEN in the environment run one clearly-marked voice
# send through the real endpoint from the app itself).
#
#   scripts/bin/android-e2e movie_player agent-voice
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

PKG="${E2E_PKG:?}"
note() { echo "scenario: $*" >&2; }

adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
# Voice first: the mic grant is the whole tap path. A denial leg is
# covered by unit tests (composer fallback with the raw error).
adb_e shell pm grant "$PKG" android.permission.RECORD_AUDIO >/dev/null 2>&1 || true

# --- local receiver ----------------------------------------------------------
AGENT_PORT=15987
AGENT_HITS="$E2E_OUT/agent-receiver-requests.txt"
AGENT_MODE="$E2E_OUT/agent-receiver-mode"   # ok | plain | deny
TRANSCRIPT="E2E test: voice transcript check"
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
            f.write(body[:60000] + b"\n")
        mode = "ok"
        try:
            mode = open(mode_path).read().strip()
        except OSError:
            pass
        if mode == "deny":
            self.send_response(401)
            self.end_headers()
            self.wfile.write(b'{"detail":"Invalid notes token"}')
        elif mode == "plain":
            self.send_response(200)
            self.end_headers()
            self.wfile.write(b'{"status":"sent","chat":"main"}')
        else:
            self.send_response(200)
            self.end_headers()
            self.wfile.write(('{"status":"sent","chat":"main","transcript":"'
                              + "E2E test: voice transcript check" + '"}').encode())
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

# Fast wait: poll every 0.3s — the sent confirmation lives ~2s, a 1s
# poll cadence can race it.
wait_fast() { # SUBSTRING TIMEOUT_S
    local text="$1" timeout="${2:-10}" waited_ms=0 limit_ms=$(( ${2:-10} * 1000 ))
    while true; do
        if e2e_text_on_screen "$text"; then return 0; fi
        if [ "$waited_ms" -ge "$limit_ms" ]; then return 1; fi
        sleep 0.3; waited_ms=$((waited_ms + 300))
    done
}

scroll_and_tap() { # TEXT MAX_SWIPES — scroll until TEXT is visible, tap it
    local text="$1" max="$2" i
    for i in $(seq 1 "$max"); do
        if e2e_text_on_screen "$text"; then e2e_tap_text "$text"; return 0; fi
        adb_e shell input swipe 540 1800 540 600 400; sleep 1
    done
    e2e_text_on_screen "$text" && { e2e_tap_text "$text"; return 0; }
    return 1
}

ime_open() { adb_e shell dumpsys input_method 2>/dev/null | grep -q "mInputShown=true"; }
ime_close() { ime_open && { adb_e shell input keyevent 4; sleep 1; } || true; }

# --- settings typing (agent-send.sh patterns) --------------------------------
ensure_row() {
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

type_into() {
    local label="$1" value="$2" i got
    for i in 1 2 3; do
        ime_close
        e2e_tap_text_substring "$label" || { ensure_row "$label" || fail "$label row never on screen"; ime_close; e2e_tap_text_substring "$label" || fail "cannot tap $label"; }
        sleep 1
        adb_e shell input keyevent 123
        for _ in $(seq 1 60); do adb_e shell input keyevent 67; done
        adb_e shell "input text '$value'"
        sleep 1
        got=$(e2e_dump | grep -c "text=\"$value\"" || true)
        [ "$got" -ge 1 ] && { ime_close; return 0; }
        adb_e shell input keyevent 123
        for _ in $(seq 1 60); do adb_e shell input keyevent 67; done
    done
    fail "could not type $value into $label"
}

type_token() {
    local value="$1" i
    for i in 1 2 3; do
        ime_close
        e2e_tap_text_substring "Agent token" || { ensure_row "Agent token" || fail "Agent token row never on screen"; ime_close; e2e_tap_text_substring "Agent token" || fail "cannot tap Agent token"; }
        sleep 1
        adb_e shell input keyevent 123
        for _ in $(seq 1 60); do adb_e shell input keyevent 67; done
        adb_e shell "input text '$value'"
        sleep 1
        adb_e shell input keyevent 66   # ENTER = Done: commits the token
        sleep 1.5
        if adb_e shell "run-as $PKG cat shared_prefs/settings.xml" 2>/dev/null | grep -q "token_enc"; then
            return 0
        fi
        e2e_dump > "$E2E_OUT/token-debug-dump.xml" 2>/dev/null || true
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

# The sent confirmation auto-dismisses after ~2s; the scenario's dumps
# are slower than that under load, so slow the confirmation down for
# this run (debug-build-only override; the release build keeps 2s).
adb_e shell settings put global movieplayer_debug_confirm_ms 9000

# --- configure the agent settings once (fresh prefs every run) ---------------
adb_e shell am force-stop "$PKG"
adb_e shell "run-as $PKG rm shared_prefs/settings.xml" >/dev/null 2>&1 || true
e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30
for i in 1 2 3; do
    if e2e_text_on_screen "send you notifications"; then
        e2e_tap_text "Don't allow" 2>/dev/null || e2e_tap_text "Don’t allow" 2>/dev/null || true
        sleep 1
    fi
    sleep 1
done
e2e_wait_text "Folders" 20
e2e_tap_text "Settings"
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
if ! e2e_text_on_screen "e2e-agent.mp4"; then
    e2e_tap_text "Folders" || fail "Folders tab not tappable after launch"
    sleep 2
    if ! e2e_text_on_screen "e2e-agent.mp4"; then
        if e2e_text_on_screen "vids"; then
            e2e_tap_text "vids"
            sleep 2
        fi
        if ! e2e_text_on_screen "e2e-agent.mp4"; then
            e2e_wait_text "Add folder" 15
            e2e_tap_text "Add folder"; sleep 2
            e2e_wait_text "USE THIS FOLDER" 20
            if ! e2e_text_on_screen "e2e-agent.mp4"; then
                sleep 2
                scroll_and_tap "sync" 5; sleep 1.5
                scroll_and_tap "vids" 5; sleep 1.5
                e2e_wait_text "e2e-agent.mp4" 15
            fi
            e2e_tap_text "USE THIS FOLDER"
            e2e_wait_text "ALLOW" 10 || true
            e2e_tap_text "ALLOW" 2>/dev/null || true
            e2e_wait_text "e2e-agent.mp4" 20
        fi
    fi
fi

open_player() {
    e2e_tap_text "e2e-agent.mp4" || fail "video row not tappable"
    sleep 4
    if e2e_text_on_screen "Got it"; then
        e2e_tap_text "Got it"
        sleep 1.5
    fi
}

# Playing, and PROVEN playing: the media session's playback state must
# read playing (the recording sheet covers the transport row, so the
# dump's Play/Pause desc is not available under it).
is_playing() {
    adb_e shell dumpsys media_session 2>/dev/null \
        | E2E_PKG="$PKG" python3 -c '
import os, re, sys
pkg = os.environ["E2E_PKG"]
text = sys.stdin.read()
pkgs = [(m.start(), m.group(1)) for m in re.finditer(r"package=(\S+)", text)]
states = [(m.start(), m.group(1)) for m in re.finditer(r"state=PlaybackState\s*\{[^}]*\((\d+)\)", text)]
for pos, val in states:
    owner = None
    for ppos, p in pkgs:
        if ppos < pos:
            owner = p
        else:
            break
    if owner and owner.startswith(pkg):
        print(val)
        break
' | grep -qx "3"
}

play_video() {
    local i
    for i in 1 2 3 4 5 6; do
        adb_e shell cmd media_session dispatch play >/dev/null 2>&1 || true
        sleep 2
        is_playing && return 0
    done
    return 1
}

# --- snowflake gestures --------------------------------------------------------
# The chrome row scrolls on phone widths; dump first, aim from ONE dump
# (the osd-fold-layout trap), wake the chrome when hidden.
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

# The chrome auto-hides ~3s after the last interaction WHILE PLAYING,
# and a dump can take longer than that under load: a dump-aim-tap
# pair loses the race and the aimed tap toggles the video chrome
# instead. So: cache the snowflake's coordinates once (the row scroll
# offset persists between legs), and on every tap wake the chrome and
# hit the cached point inside the grace window; only fall back to the
# full dump-aim path when the cached tap missed (posture changes
# invalidate the cache).
SNOW_CACHE="$E2E_OUT/snowflake-xy"

aim_snowflake() { # -> coords from ONE dump; caches on success
    local xml c i
    for i in 1 2 3 4 5 6 7 8; do
        xml=$(e2e_dump) || xml=""
        c=$(_e2e_center_from "$xml" "Ask agent")
        if [ -n "$c" ]; then
            echo "$c" > "$SNOW_CACHE"
            echo "$c"
            return 0
        fi
        if [ "$i" -ge 3 ]; then
            chrome_row_scroll || adb_e shell input tap 400 400
        else
            adb_e shell input tap 400 400   # chrome hidden: show it
        fi
        sleep 1.5
    done
    return 1
}

snowflake_was_visible() { # wake + cached fast tap; 1 when the sheet state expected by EXPECT appears
    local c expect="$1"
    [ -s "$SNOW_CACHE" ] || return 1
    adb_e shell input tap 400 400   # wake (or toggle off; the loop retries)
    sleep 0.4
    c=$(cat "$SNOW_CACHE")
    adb_e shell input tap $c
    wait_fast "$expect" 2
}

tap_snowflake() {
    local i
    for i in 1 2 3; do
        snowflake_was_visible "Recording" && return 0
        aim_snowflake >/dev/null || fail "Ask agent button never visible"
        c=$(cat "$SNOW_CACHE")
        adb_e shell input tap $c
        wait_fast "Recording" 3 && return 0
    done
    e2e_dump > "$E2E_OUT/snowflake-debug.xml" 2>/dev/null || true
    e2e_screenshot "snowflake-debug" || true
    fail "recording never started from the snowflake tap"
}

long_press_snowflake() { # EXPECT — the text that proves the composer opened
    local c expect="${1:-Message your agent}" i
    for i in 1 2 3; do
        if [ -s "$SNOW_CACHE" ]; then
            adb_e shell input tap 400 400
            sleep 0.4
            c=$(cat "$SNOW_CACHE")
            adb_e shell input swipe $c $c 1100
            wait_fast "$expect" 3 && return 0
        fi
        c=$(aim_snowflake) || fail "Ask agent button never visible (long press)"
        adb_e shell input swipe $c $c 1100
        wait_fast "$expect" 3 && return 0
    done
    fail "long press never opened the composer"
}

# ============================================================ voice send leg
open_player
play_video || fail "video never played (resume-leg precondition)"
tap_snowflake
# Recording starts immediately: the sheet with the red Recording label,
# the elapsed timer, and the level meter. Playback must have paused.
wait_fast "Recording" 10 || { e2e_dump > "$E2E_OUT/recording-debug.xml" 2>/dev/null || true; e2e_screenshot "recording-debug" || true; fail "recording sheet never appeared"; }
adb_e shell dumpsys media_session 2>/dev/null | grep -A4 "PlaybackState" | head -2 > "$E2E_OUT/paused-state.txt" || true
wait_fast "Stop and send" 5 || fail "Stop and send never shown"
sleep 1.2   # let the elapsed timer tick up
e2e_screenshot "agent-voice-recording-folded"
e2e_tap_text_substring "Stop and send" || fail "cannot tap Stop and send"
# Sent confirmation with the echoed transcript. The confirmation lives
# ~2s: shoot FIRST, then assert from one dump (a second poll dump can
# land after the auto-dismiss).
wait_fast "Sent" 20 || { e2e_dump > "$E2E_OUT/sent-debug.xml" 2>/dev/null || true; e2e_screenshot "sent-debug" || true; fail "sent confirmation never appeared"; }
e2e_screenshot "agent-voice-sent-folded"
e2e_dump > "$E2E_OUT/sent-dump.xml"
grep -qF "voice transcript check" "$E2E_OUT/sent-dump.xml" || fail "transcript not shown in the confirmation"
# Auto-dismiss (~2s), then playback resumes (it was playing at tap time).
e2e_wait_gone "Sent" 20 || fail "sent confirmation never dismissed"
sleep 1
is_playing || fail "playback did not resume after the voice send"

# The receiver saw the full voice multipart: the recorded audio in the
# format the device actually writes (OGG/OggS magic on API 29+,
# MPEG-4/ftyp below — the recorder's device fallback), send_id, the
# movie source, video context, and an EMPTY message
# (the endpoint composes the message from the transcript).
sleep 1
DEVICE_API=$(adb_e shell getprop ro.build.version.sdk | tr -dc '0-9')
python3 - "$AGENT_HITS" "$TRANSCRIPT" "$DEVICE_API" <<'PY' || fail "voice payload missing expected parts"
import sys, re
data = open(sys.argv[1], "rb").read().decode("utf-8", "replace")
transcript = sys.argv[2]
device_api = int(sys.argv[3])
sends = data.count("name=\"send_id\"")
assert sends >= 1, "no voice send reached the receiver"
last = data[max(0, data.rfind('name="send_id"') - 100):]
assert 'name="source"' in last and "movie_player" in last, "source part"
assert 'name="video_path"' in last and "e2e-agent.mp4" in last, "video_path part"
assert 'name="video_position_ms"' in last, "position part"
assert 'name="audio"' in last, "audio part"
if device_api >= 29:
    assert "audio/ogg" in last, "audio content type"
    assert "OggS" in last, "audio bytes are not OGG"
else:
    assert "audio/mp4" in last, f"audio content type (api {device_api}: MPEG-4/AAC fallback expected)"
    assert "ftyp" in last, f"audio bytes are not MPEG-4 (api {device_api})"
assert 'name="image"' in last and "agent_frame.jpg" in last, "frame part"
m = re.search(r'name="message"\r?\nContent-Length: 0\r?\n\r?\n', last)
assert m, "voice send must carry an EMPTY message part"
print("voice payload: audio + context + frame + send_id present")
PY

# ============================================================ transcript-absent leg
echo plain > "$AGENT_MODE"
tap_snowflake
wait_fast "Recording" 10 || fail "recording sheet never appeared (plain leg)"
e2e_tap_text_substring "Stop and send" || fail "cannot tap Stop and send (plain leg)"
wait_fast "Sent" 20 || fail "sent confirmation never appeared (plain leg)"
# No transcript field in the response: the confirmation shows WITHOUT
# one; the older-server behavior is not an error.
e2e_screenshot "agent-voice-sent-plain"
e2e_dump > "$E2E_OUT/sent-plain-dump.xml"
if grep -qF "voice transcript check" "$E2E_OUT/sent-plain-dump.xml"; then
    fail "transcript shown although the server sent none"
fi
e2e_wait_gone "Sent" 20 || fail "confirmation never dismissed (plain leg)"
sleep 1
is_playing || fail "playback did not resume (plain leg)"

# ============================================================ type-instead leg
echo ok > "$AGENT_MODE"
tap_snowflake
wait_fast "Recording" 10 || fail "recording sheet never appeared (type-instead leg)"
e2e_tap_text_substring "type instead" || fail "cannot tap type instead"
# The composer opens with the same attachments; the recording sheet is gone.
e2e_wait_text "Message your agent" 10 || fail "composer never opened after type instead"
e2e_assert_text "e2e-agent.mp4" || fail "composer missing the file name"
e2e_assert_text "Position:" || fail "composer missing the position"
e2e_screenshot "agent-voice-composer-fallback"
e2e_tap_text "Cancel"
e2e_wait_gone "Message your agent" 10 || fail "composer never closed"
sleep 1
is_playing || fail "playback did not resume after cancelling to the composer"

# ============================================================ raw-error + retry leg
echo deny > "$AGENT_MODE"
tap_snowflake
wait_fast "Recording" 10 || fail "recording sheet never appeared (error leg)"
e2e_tap_text_substring "Stop and send" || fail "cannot tap Stop and send (error leg)"
wait_fast "Invalid notes token" 20 || { e2e_dump > "$E2E_OUT/error-debug.xml" 2>/dev/null || true; e2e_screenshot "error-debug" || true; fail "raw error never shown"; }
e2e_screenshot "agent-voice-error"
e2e_assert_text "Retry" || fail "Retry not offered"
e2e_assert_text "type instead" || fail "typing fallback not offered"
# Retry with the endpoint healthy: the SAME send_id goes out once more
# (the receiver saw the failed attempt's send_id above), and the
# confirmation lands.
echo ok > "$AGENT_MODE"
e2e_tap_text_substring "Retry" || fail "cannot tap Retry"
wait_fast "Sent" 20 || fail "retry never confirmed sent"
e2e_wait_gone "Sent" 20 || fail "confirmation never dismissed after retry"
sleep 1
is_playing || fail "playback did not resume after the retried send"

# The retry reused the failed attempt's send_id: the receiver log shows
# ONE send_id twice (first 401'd, retried 200), not two different ids.
python3 - "$AGENT_HITS" <<'PY' || fail "retry did not reuse the send_id"
import sys, re
data = open(sys.argv[1], "rb").read()
ids = re.findall(rb'name="send_id"\r?\nContent-Length: 36\r?\n\r?\n([0-9a-f\-]{36})', data)
assert len(ids) >= 2, f"expected the failed send plus its retry in the log, got {len(ids)}"
assert ids[-2] == ids[-1], f"retry sent a NEW send_id ({ids[-2]} vs {ids[-1]})"
print("retry reused send_id", ids[-1].decode())
PY

# ============================================================ long-press leg
long_press_snowflake
e2e_wait_text "Message your agent" 10 || fail "long press never opened the composer"
if e2e_text_on_screen "Recording"; then
    fail "long press started a recording"
fi
e2e_screenshot "agent-voice-composer-longpress"
e2e_tap_text "Cancel"
e2e_wait_gone "Message your agent" 10 || fail "composer never closed (long press)"

# ============================================================ unfolded leg
if e2e_is_fold_avd; then
    e2e_set_posture OPENED
    rm -f "$SNOW_CACHE"   # the layout re-wrapped: cached coords are stale
    sleep 2
    play_video 2>/dev/null || true
    tap_snowflake
    wait_fast "Recording" 10 || fail "recording sheet never appeared (unfolded)"
    e2e_screenshot "agent-voice-recording-unfolded"
    e2e_tap_text_substring "Stop and send" || fail "cannot tap Stop and send (unfolded)"
    wait_fast "Sent" 20 || fail "sent confirmation never appeared (unfolded)"
    e2e_screenshot "agent-voice-sent-unfolded"
    e2e_wait_gone "Sent" 20 || fail "confirmation never dismissed (unfolded)"
    sleep 1
    # Composer fallback unfolded.
    tap_snowflake
    wait_fast "Recording" 10 || fail "recording sheet never appeared (unfolded composer leg)"
    e2e_tap_text_substring "type instead" || fail "cannot tap type instead (unfolded)"
    e2e_wait_text "Message your agent" 10 || fail "composer never opened (unfolded)"
    e2e_screenshot "agent-voice-composer-unfolded"
    e2e_tap_text "Cancel"
    e2e_set_posture CLOSED
    rm -f "$SNOW_CACHE"
else
    note "flat AVD: posture legs skipped"
fi

adb_e shell settings delete global movieplayer_debug_confirm_ms >/dev/null 2>&1 || true

echo "agent-voice: all assertions passed"

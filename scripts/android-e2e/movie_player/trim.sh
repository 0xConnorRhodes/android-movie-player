#!/usr/bin/env bash
# movie_player trim — the filmstrip clip editor (scissors button in the OSD):
#
#   1. paused player -> scissors opens the trim overlay ("New clip")
#   2. ±30s shuttle seeks the player while in the overlay
#   3. "From A" plays from the left anchor; playback auto-pauses at the
#      right anchor B (position lands just under B, state PAUSED)
#   4. dragging the A handle moves START (label changes)
#   5. pinch on the filmstrip zooms the timeline window (boundary labels move)
#   6. Save stream-copies the span: a new file appears in <video folder>/Clips,
#      its duration matches the selected span, and the overlay dismisses
#
# Deterministic signals: uiautomator dump for trim UI text, dumpsys
# media_session for state/position, filesystem + ffprobe for the exported
# clip. Two-finger input via the MT injector (see MT.java).
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

PKG="${E2E_PKG:?}"
CENTER_X=540; CENTER_Y=1150
VID=/sdcard/sync/vids/e2e-testsrc.mp4
ASSET="$(dirname "${BASH_SOURCE[0]}")/assets/e2e-testsrc.mp4"

adb_e shell cmd connectivity airplane-mode enable >/dev/null 2>&1 || true
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true

# --- build + push the multi-pointer injector (pinch test) ---
build_mt() {
    : "${ANDROID_HOME:?ANDROID_HOME not set}"
    local w jar d8
    w=$(mktemp -d)
    jar="$ANDROID_HOME/platforms/android-35/android.jar"
    d8=$(ls "$ANDROID_HOME"/build-tools/*/d8 | sort -V | tail -1)
    javac --release 11 -cp "$jar" -d "$w" "$(dirname "${BASH_SOURCE[0]}")/MT.java" || return 1
    "$d8" --lib "$jar" --release "$w"/MT.class --output "$w" || return 1
    adb_e push "$w/classes.dex" /data/local/tmp/mtinject.dex >/dev/null || return 1
}
build_mt || { echo "mt injector build failed"; exit 1; }
MT_SH='CLASSPATH=/data/local/tmp/mtinject.dex app_process /system/bin MT'

fail() { echo "FAIL: $1"; exit 1; }

node_exact() { # EXACT_TEXT — prints "x y"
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

# bounds_raw EXACT_TEXT — prints "x1 y1 x2 y2"
bounds_raw() {
    e2e_dump | E2E_TARGET="$1" python3 -c '
import os, re, sys
xml = sys.stdin.read(); target = os.environ["E2E_TARGET"]
for node in re.finditer(r"<node [^>]*>", xml):
    tag = node.group(0)
    tm = re.search(r"text=\"([^\"]*)\"", tag); dm = re.search(r"content-desc=\"([^\"]*)\"", tag)
    if target not in (tm and tm.group(1), dm and dm.group(1)): continue
    bm = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", tag)
    if not bm: continue
    print(*bm.groups()); sys.exit(0)
sys.exit(1)'
}

scroll_and_tap() { # TEXT MAX_SWIPES
    local text="$1" max="$2" i
    for i in $(seq 1 "$max"); do
        if e2e_text_on_screen "$text"; then tap_exact "$text"; return 0; fi
        adb_e shell input swipe 540 1800 540 600 400
        sleep 1
    done
    e2e_text_on_screen "$text" && { tap_exact "$text"; return 0; }
    return 1
}

# sess — "STATE POSITION" of the app's active media session record.
sess() {
    adb_e shell dumpsys media_session | python3 -c '
import re, sys
dump = sys.stdin.read()
for block in dump.split("package="):
    if not block.startswith("com.connor.movieplayer"): continue
    if "active=true" not in block: continue
    m = re.search(r"state=PlaybackState \{state=([A-Z]+)\(\d+\), position=(\d+)", block)
    if m:
        print(m.group(1), m.group(2))
    break'
}

settle_paused() {
    local i xml play pb
    tap_exact "Got it" 2>/dev/null || true
    for i in 1 2 3 4 5 6; do
        xml=$(e2e_dump) || continue
        play=$(echo "$xml" | grep -oE 'content-desc="(Play|Pause)"' | head -1 | cut -d'"' -f2)
        pb=$(echo "$xml" | python3 -c '
import re, sys
xml = sys.stdin.read()
for node in re.finditer(r"<node [^>]*>", xml):
    tag = node.group(0)
    dm = re.search(r"content-desc=\"([^\"]*)\"", tag)
    if not dm or dm.group(1) not in ("Play", "Pause"): continue
    bm = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", tag)
    if not bm: continue
    x1,y1,x2,y2 = map(int, bm.groups()); print((x1+x2)//2,(y1+y2)//2); sys.exit(0)
sys.exit(1)')
        [ "$play" = "Play" ] && [ -n "$pb" ] && return 0   # paused, controls up
        if [ -z "$play" ]; then
            adb_e shell input tap $CENTER_X $CENTER_Y
            sleep 1.2
        elif [ -n "$pb" ]; then
            adb_e shell input tap $pb
            sleep 0.8
        fi
    done
    return 1
}

# --- seed the video + open the player (idempotent across scenarios) ---
adb_e shell mkdir -p /sdcard/sync/vids
if ! adb_e shell "ls $VID" >/dev/null 2>&1; then
    adb_e push "$ASSET" "$VID" >/dev/null
fi

adb_e shell am force-stop "$PKG"
e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30

if ! e2e_text_on_screen "e2e-testsrc.mp4"; then
    e2e_tap_text "Folders"
    sleep 1.5
fi
if ! e2e_text_on_screen "e2e-testsrc.mp4"; then
    # fresh install: grant the sync/vids folder through the SAF picker
    e2e_wait_text "Add folder" 15
    tap_exact "Add folder"
    sleep 2
    e2e_wait_text "USE THIS FOLDER" 20
    if ! e2e_text_on_screen "e2e-testsrc.mp4"; then
        sleep 2
        scroll_and_tap "sync" 5
        sleep 1.5
        scroll_and_tap "vids" 5
        sleep 1.5
    fi
    tap_exact "USE THIS FOLDER"
    sleep 2
fi
e2e_tap_text "e2e-testsrc.mp4"

# --- settle: player open, paused, OSD visible ---
sleep 2
settle_paused || fail "player did not settle to paused with OSD visible"

# Rewind to near the start so the default selection is deterministic
# (A=0, B≈15s) — the file may resume from a saved position.
for i in $(seq 1 12); do
    read -r S P <<<"$(sess)"
    P=${P:-999999}
    [ "$P" -lt 5000 ] && break
    if ! tap_exact "Back 30s"; then
        adb_e shell input tap $CENTER_X $CENTER_Y
        sleep 1.2
        tap_exact "Back 30s" || true
    fi
    sleep 1
done
read -r S P <<<"$(sess)"
[ "${P:-999999}" -lt 8000 ] || fail "could not rewind to start (pos=$P)"

# --- 1. scissors opens the trim overlay ---
open_trim() {
    local i c
    for i in $(seq 1 10); do
        c=$(node_exact "Make a clip") && { adb_e shell input tap $c; return 0; }
        adb_e shell input tap $CENTER_X $CENTER_Y
        sleep 1.5
    done
    e2e_screenshot 00-trim-open-failed
    return 1
}
open_trim || fail "scissors (Make a clip) button not found in OSD"
e2e_wait_text "New clip" 15 || fail "trim overlay did not open"
e2e_assert_text "From A" || fail "From A transport missing"
e2e_assert_text "Clip name" || fail "name field missing"
e2e_assert_text "START" || fail "START label missing"
e2e_assert_text "END" || fail "END label missing"
e2e_screenshot 01-trim-open

# Selection defaults to the last 15s ending at the playhead (~1-2s here):
# A=0, B=15s. Window = 75s starting at 0.

# --- 2. ±30s shuttle seeks while in the overlay ---
tap_exact "Forward 30 seconds" || fail "Forward 30s button missing"
sleep 1.5
read -r ST POS <<<"$(sess)"
[ "$ST" != "PLAYING" ] || fail "shuttle seek started playback"
[ "${POS:-0}" -gt 25000 ] || fail "Forward 30s did not seek (pos=$POS)"
tap_exact "Back 30 seconds"
sleep 1.5

# --- 3. From A: plays from A, auto-pauses at B (15s) ---
tap_exact "▶ From A" || fail "From A button missing"
sleep 2
read -r ST2 POS2 <<<"$(sess)"
[ "$ST2" = "PLAYING" ] || fail "From A did not start playback (state=$ST2 pos=$POS2)"
# Poll until playback auto-stops at B.
auto_paused=""; i=0
while [ $i -lt 25 ]; do
    read -r S P <<<"$(sess)"
    if [ "$S" != "PLAYING" ]; then auto_paused="$P"; break; fi
    sleep 1; i=$((i+1))
done
[ -n "$auto_paused" ] || fail "playback never auto-paused at B"
[ "$auto_paused" -ge 13000 ] && [ "$auto_paused" -le 17000 ] \
    || fail "auto-pause position not near B=15s ($auto_paused)"

# --- 4. dragging the A handle moves START ---
# Strip sits ~60px above the hint row ("pinch to zoom · drag to pan · tap to seek").
hint_bounds=$(bounds_raw "pinch to zoom · drag to pan · tap to seek") || fail "hint row not found"
read -r HX1 HY1 HX2 HY2 <<<"$hint_bounds"
STRIP_Y=$((HY1 - 60))
# A is at x~0; its 34dp touch zone reaches ~120px. Drag right by 120px.
adb_e shell input swipe 80 $STRIP_Y 220 $STRIP_Y 400
sleep 1
e2e_screenshot 02-after-handle-drag
# START label no longer 0:00.0
start_lbl=$(e2e_dump | python3 -c '
import re, sys
xml = sys.stdin.read()
for node in re.finditer(r"<node [^>]*>", xml):
    tag = node.group(0)
    tm = re.search(r"text=\"([^\"]*)\"", tag)
    if not tm: continue
    t = tm.group(1)
    if re.fullmatch(r"[0-9]+:[0-9]{2}\.[0-9]", t):
        print(t); sys.exit(0)
sys.exit(1)')
[ -n "$start_lbl" ] && [ "$start_lbl" != "0:00.0" ] \
    || fail "START label unchanged after A drag ($start_lbl)"

# --- 5. pinch zooms the timeline window ---
# Before: window [0, 75s] -> boundary labels "0:00" and "1:15".
win_before=$(e2e_dump | python3 -c '
import re, sys
xml = sys.stdin.read()
labels = []
for node in re.finditer(r"<node [^>]*>", xml):
    tm = re.search(r"text=\"([^\"]*)\"", node.group(0))
    if tm and re.fullmatch(r"[0-9]+:[0-9]{2}", tm.group(1)): labels.append(tm.group(1))
print(" ".join(labels[:2]))')
STRIP_CX=$(( (HX1 + HX2) / 2 ))
adb_e shell "$MT_SH pinch2 $((STRIP_CX-150)) $STRIP_Y $((STRIP_CX+150)) $STRIP_Y 2.0 600"
sleep 1.5
e2e_screenshot 03-after-pinch-zoom
win_after=$(e2e_dump | python3 -c '
import re, sys
xml = sys.stdin.read()
labels = []
for node in re.finditer(r"<node [^>]*>", xml):
    tm = re.search(r"text=\"([^\"]*)\"", node.group(0))
    if tm and re.fullmatch(r"[0-9]+:[0-9]{2}", tm.group(1)): labels.append(tm.group(1))
print(" ".join(labels[:2]))')
[ -n "$win_before" ] && [ "$win_before" != "$win_after" ] \
    || fail "window labels unchanged after pinch (before='$win_before' after='$win_after')"

# --- 6. Save stream-copies the span into <video folder>/Clips ---
adb_e shell rm -f /sdcard/sync/vids/Clips/*.mp4 2>/dev/null || true
tap_exact "Save" || fail "Save button missing"
# Export is a stream copy; allow a few seconds.
saved=""
for i in $(seq 1 15); do
    saved=$( (adb_e shell "ls /sdcard/sync/vids/Clips/ 2>/dev/null" 2>/dev/null || true) | grep -v '^$' | head -1 || true)
    [ -n "$saved" ] && break
    sleep 1
done
[ -n "$saved" ] || {
    e2e_screenshot 05-save-failed
    echo "--- screen text at save failure ---"
    e2e_dump | grep -oE '(text|content-desc)="[^"]*"' | cut -d'"' -f2 | grep -v '^$' | head -40 || true
    echo "--- vids dir ---"
    adb_e shell "ls -la /sdcard/sync/vids/ 2>/dev/null" || true
    fail "no clip file appeared in Clips folder"
}
sleep 1
! e2e_text_on_screen "New clip" || fail "trim overlay did not dismiss after save"
e2e_screenshot 04-after-save

# --- verify the exported clip: pull and probe ---
adb_e pull "/sdcard/sync/vids/Clips/$saved" "$E2E_OUT/clip.mp4" >/dev/null
dur=$(ffprobe -v error -show_entries format=duration -of csv=p=0 "$E2E_OUT/clip.mp4" 2>/dev/null || echo 0)
python3 - "$dur" <<'EOF' || fail "clip duration out of range"
import sys
d = float(sys.argv[1])
assert 3.0 <= d <= 20.0, f"clip duration {d}s not in [3,20]"
EOF

echo "TRIM E2E PASS: clip=$saved dur=${dur}s"

#!/usr/bin/env bash
# movie_player osd-seek — while the on-screen controls are visible, a
# one-finger horizontal slide scrubs the video (right = forward, left =
# back) at 10 seconds per centimeter of finger travel, independent of
# the file length. A center overlay shows the signed delta (e.g. +5s)
# on a translucent pill while the finger is down. The controls stay
# up. A vertical slide does not seek. A two-finger brightness swipe
# does not seek. With the controls hidden, the same horizontal slide
# does not seek (it pans only when zoomed). Repeated after a long-press
# zoom, so the scrub is shown to win over pan.
#
# The fixture is scripts/android-e2e/movie_player/assets/e2e-testsrc.mp4
# (240s). Position is read from the app's media session, not the OSD
# label — the label is the same clock, but dumpsys is the seek target.
#
# While PLAYING the OSD auto-hides after 3s, which races uiautomator, so
# the video stays paused (controls then stay up until a tap hides them).
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

PKG="${E2E_PKG:?}"
VID=/sdcard/sync/vids/e2e-testsrc.mp4
ASSET="$(dirname "${BASH_SOURCE[0]}")/assets/e2e-testsrc.mp4"
# Fixture length. A mismatch fails the duration-label check below.
DURATION_MS=240000

adb_e shell cmd connectivity airplane-mode enable >/dev/null 2>&1 || true
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true

read -r W H < <(adb_e shell wm size | tr -d '\r' | awk -F '[ x:]+' '/size:/{w=$(NF-1); h=$NF} END{print w, h}')
[ -n "${W:-}" ] && [ -n "${H:-}" ] && [ "$W" -gt 0 ] || { echo "FAIL: wm size"; exit 1; }
CENTER_X=$((W / 2))
CENTER_Y=$((H / 2))
# Mid-video, clear of the top and bottom chrome.
SLIDE_Y=$((H * 42 / 100))
# Half the width, starting in from the left edge.
DX=$((W / 2))
X0=$((W / 5))
X1=$((X0 + DX))
# densityDpi, same clock MX uses (not raw xdpi).
DENSITY=$(adb_e shell wm density | tr -d '\r' | awk -F '[ :]+' '/density:/{d=$NF} END{print d}')
[ -n "${DENSITY:-}" ] && [ "$DENSITY" -gt 0 ] || { echo "FAIL: wm density"; exit 1; }
# dx / (dpi * 39.3701) * 10 sec/cm * 100000 → milliseconds.
EXPECT_DX=$(python3 -c "print(int($DX / ($DENSITY * 39.3701) * 10 * 100000))")
# Touch-slop is excluded from the seek, and injection undershoots a bit.
TOL_MS=10000
# Paused position should not move. A couple seconds covers dumpsys jitter.
STILL_MS=2500

fail() { echo "FAIL: $*"; exit 1; }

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

scroll_and_tap() {
    local text="$1" max="$2" i
    for i in $(seq 1 "$max"); do
        if e2e_text_on_screen "$text"; then tap_exact "$text"; return 0; fi
        adb_e shell input swipe 540 1800 540 600 400
        sleep 1
    done
    e2e_text_on_screen "$text" && { tap_exact "$text"; return 0; }
    return 1
}

osd_visible() { e2e_text_on_screen "Back 30s"; }

dump_state() {
    local xml
    xml=$(e2e_dump) || { OSD=0; PLAY=""; PB=""; return 1; }
    if echo "$xml" | grep -qF "Back 30s"; then OSD=1; else OSD=0; fi
    PLAY=$(echo "$xml" | grep -oE 'content-desc="(Play|Pause)"' | head -1 | cut -d'"' -f2)
    PB=$(echo "$xml" | python3 -c '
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
    return 0
}

settle_paused() {
    local i
    tap_exact "Got it" 2>/dev/null || true
    for i in 1 2 3 4 5; do
        dump_state || continue
        if [ "$OSD" = "1" ] && [ "$PLAY" = "Play" ]; then return 0; fi
        if [ "$OSD" = "0" ]; then
            adb_e shell input tap "$CENTER_X" "$CENTER_Y"
            sleep 1
            dump_state || continue
        fi
        if [ "$PLAY" = "Pause" ] && [ -n "$PB" ]; then
            adb_e shell input tap $PB
            sleep 0.5
            dump_state || continue
        fi
        if [ "$OSD" = "1" ] && [ "$PLAY" = "Play" ]; then return 0; fi
    done
    echo "settle debug, screen texts:" >&2
    e2e_dump | grep -oE '(text|content-desc)="[^"]+"' | sort -u | head -14 >&2
    return 1
}

# Media-session position (ms) of the active movie player session.
pos_ms() {
    local i line
    for i in 1 2 3 4 5; do
        line=$(adb_e shell dumpsys media_session | python3 -c '
import re, sys
dump = sys.stdin.read()
for block in dump.split("package="):
    if not block.startswith("com.connor.movieplayer"): continue
    if "active=true" not in block: continue
    m = re.search(r"state=PlaybackState \{state=([A-Z]+)\(\d+\), position=(\d+)", block)
    if m:
        print(m.group(2))
        break
')
        line=${line//$'\r'/}
        if [ -n "$line" ]; then echo "$line"; return 0; fi
        sleep 0.4
    done
    return 1
}

# |a-b| <= tol
near() { local d=$(( $1 > $2 ? $1 - $2 : $2 - $1 )); [ "$d" -le "$3" ]; }

# Horizontal slide on the video. Sleep first so a preceding tap's
# tap-swipe window (400ms) has closed — otherwise this is a speed swipe.
slide_x() { # X0 X1
    sleep 0.7
    adb_e shell input swipe "$1" "$SLIDE_Y" "$2" "$SLIDE_Y" 400
    sleep 0.8
}

expect_seek() { # START_MS END_MS DIRECTION(1 or -1) LABEL
    local start=$1 end=$2 dir=$3 label=$4
    local expect=$((start + dir * EXPECT_DX))
    if [ "$expect" -lt 0 ]; then expect=0; fi
    if [ "$expect" -gt "$DURATION_MS" ]; then expect=$DURATION_MS; fi
    near "$end" "$expect" "$TOL_MS" \
        || fail "$label: position $start -> $end, expected ~$expect (±${TOL_MS})"
    echo "$label: $start -> $end (expected ~$expect)"
}

expect_still() { # START_MS END_MS LABEL
    near "$2" "$1" "$STILL_MS" \
        || fail "$3: position moved $1 -> $2"
    echo "$3: held at $2"
}

# --- seed the video + open the player ---
adb_e shell mkdir -p /sdcard/sync/vids
if ! adb_e shell "ls $VID" >/dev/null 2>&1; then
    adb_e push "$ASSET" "$VID" >/dev/null
fi

adb_e shell am force-stop "$PKG"
adb_e shell "run-as $PKG rm -f shared_prefs/settings.xml shared_prefs/movie_positions.xml" >/dev/null 2>&1 || true
e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30

if ! e2e_text_on_screen "e2e-testsrc.mp4"; then
    e2e_tap_text "Folders"
    sleep 2
    if ! e2e_text_on_screen "e2e-testsrc.mp4"; then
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
            e2e_wait_text "e2e-testsrc.mp4" 15
        fi
        tap_exact "USE THIS FOLDER"
        e2e_wait_text "ALLOW" 10
        tap_exact "ALLOW"
        e2e_wait_text "e2e-testsrc.mp4" 20
    fi
fi
tap_exact "e2e-testsrc.mp4"
sleep 3
settle_paused || fail "could not reach paused+OSD"
e2e_text_on_screen "4:00" || fail "OSD duration is not 4:00 — fixture is 240s"
e2e_screenshot 01-paused-osd

# Park near the start so a half-width slide can't clamp at the end.
park() {
    local i p
    for i in 1 2 3 4 5 6 7 8 9 10; do
        p=$(pos_ms) || fail "no media session while parking"
        [ "$p" -lt 8000 ] && { echo "parked at $p"; return 0; }
        tap_exact "Back 30s" || fail "Back 30s missing"
        sleep 0.5
    done
    fail "could not park near the start (still $(pos_ms))"
}
park

# --- 1. controls up: slide right seeks forward, overlay while down ---
P0=$(pos_ms) || fail "no position before right slide"
sleep 0.7
adb_e shell input swipe "$X0" "$SLIDE_Y" "$X1" "$SLIDE_Y" 6500 &
SLIDE_PID=$!
sleep 1.4
e2e_screenshot 02-seek-overlay   # mid-slide: screencap before the slow dump
e2e_dump | grep -qE '[+][0-9]+(m[0-9]+)?s' \
    || { wait $SLIDE_PID; fail "no signed delta overlay during the slide"; }
wait $SLIDE_PID
sleep 0.5
e2e_dump | grep -qE '[+-][0-9]+(m[0-9]+)?s' \
    && fail "seek overlay stayed up after the finger lifted"
osd_visible || fail "right slide dismissed the controls"
P1=$(pos_ms) || fail "no position after right slide"
expect_seek "$P0" "$P1" 1 "right slide"
e2e_screenshot 02-seek-forward

# --- 1b. two-finger brightness swipe does not also seek ---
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
build_mt || fail "mt injector build failed"
MT_SH="CLASSPATH=/data/local/tmp/mtinject.dex app_process /system/bin MT"
PB=$(pos_ms) || fail "no position before brightness swipe"
adb_e shell "$MT_SH hswipe2 $((CENTER_X - 60)) $SLIDE_Y $((CENTER_X + 60)) $SLIDE_Y 0 -500 0 -500 700 500"
sleep 0.6
PA=$(pos_ms) || fail "no position after brightness swipe"
expect_still "$PB" "$PA" "two-finger brightness"
e2e_screenshot 02b-brightness-no-seek

# --- 2. slide left seeks back ---
slide_x "$X1" "$X0"
osd_visible || fail "left slide dismissed the controls"
P2=$(pos_ms) || fail "no position after left slide"
expect_seek "$P1" "$P2" -1 "left slide"
e2e_screenshot 03-seek-back

# --- 3. vertical slide does not seek ---
PV=$(pos_ms) || fail "no position before vertical"
sleep 0.7
adb_e shell input swipe "$CENTER_X" "$SLIDE_Y" "$CENTER_X" $((SLIDE_Y + 450)) 400
sleep 0.8
osd_visible || fail "vertical slide dismissed the controls"
PV2=$(pos_ms) || fail "no position after vertical"
expect_still "$PV" "$PV2" "vertical slide"
e2e_screenshot 04-vertical-no-seek

# --- 4. controls hidden: horizontal slide does not seek ---
adb_e shell input tap "$CENTER_X" "$CENTER_Y"
sleep 1.2
osd_visible && fail "tap did not hide controls"
PH=$(pos_ms) || fail "no position before hidden slide"
slide_x "$X0" "$X1"
osd_visible && fail "hidden-controls slide showed the controls (it was a tap)"
PH2=$(pos_ms) || fail "no position after hidden slide"
expect_still "$PH" "$PH2" "hidden horizontal slide"
e2e_screenshot 05-hidden-no-seek

# --- 5. show controls, zoom in, horizontal slide seeks (overrides pan) ---
adb_e shell input tap "$CENTER_X" "$CENTER_Y"
sleep 1.2
osd_visible || fail "tap did not show controls"
# Past the tap-swipe window, then a still hold — the long-press zoom.
sleep 0.7
adb_e shell input swipe "$CENTER_X" "$SLIDE_Y" "$CENTER_X" "$SLIDE_Y" 550
sleep 0.6
osd_visible || fail "long press hid the controls (should zoom)"
e2e_screenshot 06-zoomed-osd
PZ=$(pos_ms) || fail "no position before zoomed slide"
slide_x "$X0" "$X1"
osd_visible || fail "zoomed slide dismissed the controls"
PZ2=$(pos_ms) || fail "no position after zoomed slide"
expect_seek "$PZ" "$PZ2" 1 "zoomed right slide"
e2e_screenshot 07-zoomed-seek

# --- 6. zoomed, controls hidden: horizontal slide does not seek ---
adb_e shell input tap "$CENTER_X" "$CENTER_Y"
sleep 1.2
osd_visible && fail "tap did not hide controls while zoomed"
PZH=$(pos_ms) || fail "no position before zoomed hidden slide"
slide_x "$X0" "$X1"
PZH2=$(pos_ms) || fail "no position after zoomed hidden slide"
expect_still "$PZH" "$PZH2" "zoomed hidden horizontal slide"
e2e_screenshot 08-zoomed-hidden-no-seek

echo "osd-seek: all assertions passed"

#!/usr/bin/env bash
# movie_player tap-swipe-speed — verifies the tap-swipe speed gesture:
# a single tap followed by a one-finger HORIZONTAL swipe adjusts playback
# speed (right = faster, left = slower; live speed pill during the drag,
# lingering ~2s after lift; full screen width sweeps the whole 1x..2x
# range). The pill hugs the top/bottom edge OPPOSITE the swiping finger's
# half, the OSD Speed chip tracks the gesture value, and the gesture does
# NOT fire for a plain drag (no preceding tap). Regressions: vertical
# tap-swipe still drives volume (not speed), the tap's pending single-tap
# action stays cancelled (OSD does not toggle), single tap toggles OSD,
# double tap toggles play.
#
# The tap+swipe pair is injected with MT.java's tapswipe command — one
# process, so the gap between the tap's lift and the swipe's press is
# exact (two separate `input` invocations can't guarantee landing inside
# the 400ms tap-swipe window).
#
# Taps that arm the swipe aim at mid-screen video (y~1000): taps on the
# frosted OSD chrome don't count as video taps, so they wouldn't arm.
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

PKG="${E2E_PKG:?}"
MT_SH="CLASSPATH=/data/local/tmp/mtinject.dex app_process /system/bin MT"
CENTER_X=540; CENTER_Y=1150
TAP_Y=1000          # mid-screen: video, clear of top/bottom chrome (top half)
VID=/sdcard/sync/vids/e2e-testsrc.mp4
ASSET="$(dirname "${BASH_SOURCE[0]}")/assets/e2e-testsrc.mp4"

adb_e shell cmd connectivity airplane-mode enable >/dev/null 2>&1 || true
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true

# --- build + push the multi-pointer injector ---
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

# --- helpers (same shape as tap-swipe-volume.sh) ---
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

play_state() {
    local i out
    for i in 1 2 3 4 5; do
        out=$(e2e_dump | grep -oE 'content-desc="(Play|Pause)"' | head -1 | cut -d'"' -f2)
        [ -n "$out" ] && { echo "$out"; return 0; }
        sleep 1
    done
    return 1
}
osd_visible() { e2e_text_on_screen "Back 30s"; }

speed_number() { # speed value from the pill ("Speed 1.5x") or, when the
# OSD is open (paused), the Speed chip ("1.5x") — the chip has no 2s
# linger, so it is the reliable read when controls are up
    e2e_dump | grep -oE 'Speed [0-9.]+x|text="[0-9]+(\.[0-9]+)?x"' | head -1 | grep -oE '[0-9.]+' | head -1
}
speed_pill() { # the pill ONLY (chip excluded — it always shows a speed)
    e2e_dump | grep -oE 'text="Speed [0-9.]+x"' | head -1
}
speed_retry() {
    local i v
    for i in 1 2 3; do v=$(speed_number) && { echo "$v"; return 0; }; sleep 0.3; done
    return 1
}
# x-center of the pill's label node (for the away-from-the-finger rule).
# Only meaningful mid-gesture (the pill lingers just 2s after lift), so
# callers run it against a slow in-flight swipe.
speed_label_x() {
    e2e_dump | python3 -c '
import re, sys
xml = sys.stdin.read()
for node in re.finditer(r"<node [^>]*>", xml):
    tag = node.group(0)
    if not re.search(r"text=\"Speed [0-9.]+x\"", tag): continue
    bm = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", tag)
    if not bm: continue
    x1,_,x2,_ = map(int, bm.groups()); print((x1+x2)//2); sys.exit(0)
sys.exit(1)'
}
# OSD Speed chip text (bare "1.5x" node next to the Speed icon), or fails
osd_chip_speed() {
    e2e_dump | grep -oE 'text="[0-9]+(\.[0-9]+)?x"' | head -1 | cut -d'"' -f2
}
gt() { [ "$(awk "BEGIN{print ($1 > $2)}")" = "1" ]; }
lt() { [ "$(awk "BEGIN{print ($1 < $2)}")" = "1" ]; }

dump_state() {
    local xml
    xml=$(e2e_dump) || { OSD=0; PLAY=""; PB=""; return 1; }
    if echo "$xml" | grep -qF "Back 30s"; then OSD=1; else OSD=0; fi
    PLAY=$(echo "$xml" | grep -oE 'content-desc="(Play|Pause)"' | head -1 | cut -d'"' -f2)
    PB=$(echo "$xml" | E2E_PB=1 python3 -c '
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
            adb_e shell input tap $CENTER_X $CENTER_Y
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

# speed 1x — repeat tap-swipe LEFT until the pill floor reads 1.
# No sleep before the first dump: the pill lingers only ~2s after lift
# and a dump itself takes ~1.5s, so any leading delay races the fade.
park_speed_min() {
    local i v
    for i in 1 2 3 4; do
        adb_e shell "$MT_SH tapswipe 900 $TAP_Y -700 0 150 250"
        v=$(speed_retry) || return 1
    [ "$v" = "1" ] && return 0
    done
    return 1
}

# --- seed the video + open the player (idempotent across scenarios) ---
adb_e shell mkdir -p /sdcard/sync/vids
if ! adb_e shell "ls $VID" >/dev/null 2>&1; then
    adb_e push "$ASSET" "$VID" >/dev/null
fi

open_player() { # launch (or relaunch) straight into the test video
    adb_e shell am force-stop "$PKG"
    e2e_launch "$PKG"
    e2e_wait_text "Movie Player" 30
    tap_exact "e2e-testsrc.mp4"
    sleep 3
}

# start from the default gesture map even if a previous scenario run
# remapped them (wipe prefs; the SAF grant lives in the system)
adb_e shell "run-as $PKG rm shared_prefs/settings.xml" >/dev/null 2>&1 || true
adb_e shell am force-stop "$PKG"
e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30

if ! e2e_text_on_screen "e2e-testsrc.mp4"; then
    e2e_tap_text "Folders"
    sleep 2
    # persisted system SAF grant (per-app AVD survives runs) -> the
    # Folders tab lists the video directly; the picker flow below is the
    # fresh-install path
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

settle_paused || { echo "FAIL: could not reach paused+OSD state at start"; exit 1; }
e2e_screenshot 01-player-osd

# --- 1. tap-swipe left parks speed at 1x, pill appears ---
park_speed_min || { echo "FAIL: tap-swipe left never showed pill / hit 1x"; exit 1; }
e2e_screenshot 02-speed-pill-min

# --- 2. tap-swipe right speeds up; again = faster ---
adb_e shell "$MT_SH tapswipe 540 $TAP_Y 500 0 150 250"
V1=$(speed_retry) || { echo "FAIL: no speed pill after swipe right"; exit 1; }
gt "$V1" 1 || { echo "FAIL: swipe right left speed at 1x ($V1)"; exit 1; }
adb_e shell "$MT_SH tapswipe 540 $TAP_Y 500 0 150 250"
V2=$(speed_retry) || { echo "FAIL: no speed pill after second swipe right"; exit 1; }
gt "$V2" "$V1" || { echo "FAIL: second swipe right did not speed up ($V1 -> $V2)"; exit 1; }
e2e_screenshot 03-speed-raised

# --- 3. tap-swipe left slows it back down ---
adb_e shell "$MT_SH tapswipe 540 $TAP_Y -500 0 150 250"
V3=$(speed_retry) || { echo "FAIL: no speed pill after swipe left"; exit 1; }
lt "$V3" "$V2" || { echo "FAIL: swipe left did not slow down ($V2 -> $V3)"; exit 1; }
e2e_screenshot 04-speed-lowered

# --- 3b. the pill hugs the side the swiping finger moves AWAY from:
# a right-swipe pins it to the left edge, a left-swipe to the right
# (finger never covers its own feedback). Read MID-GESTURE against slow
# in-flight swipes — the pill lingers only ~2s after lift, slower than
# a fresh dump. The swipes cross touch slop (21px) inside the first
# ~150ms so they commit as tap-swipes before the double-tap-hold
# brightness arming window (600ms of touch-slop-still second press
# arms brightness instead — a slower drag would be eaten by the arm). ---
sleep 2.5
adb_e shell "$MT_SH tapswipe 540 1700 400 0 150 1000" &   # rightward: pill left
MT_PID=$!
sleep 2
X=$(speed_label_x) || { echo "FAIL: no pill during rightward in-flight swipe"; exit 1; }
[ "$X" -lt $CENTER_X ] \
    || { echo "FAIL: rightward swipe put pill at x=$X, expected left edge"; exit 1; }
wait $MT_PID
e2e_screenshot 04a-pill-left-of-rightward-swipe
sleep 2.5
adb_e shell "$MT_SH tapswipe 540 500 -400 0 150 1000" &   # leftward: pill right
MT_PID=$!
MT_PID=$!
X=""
for i in 1 2 3 4 5 6; do X=$(speed_label_x) && break; sleep 0.5; done
wait $MT_PID
[ -n "$X" ] || { echo "FAIL: no pill during leftward in-flight swipe"; exit 1; }
[ "$X" -gt $CENTER_X ] \
    || { echo "FAIL: leftward swipe put pill at x=$X, expected right edge"; exit 1; }
wait $MT_PID
e2e_screenshot 04b-pill-right-of-leftward-swipe

# --- 4. live feedback: pill on screen WHILE the swipe is in flight and
# climbing. The swipe is a RAMP (MT tapramp): a fast 150px start crosses
# touch slop in ~65ms so the double-tap-hold arming window can't claim
# it, then a 750px climb over 6.5s — after commit the arming is dead,
# and a climb that slow outlasts any uiautomator dump's snapshot
# latency, so the first dump always lands mid-climb at a lower value
# than the second. Tops out at 1x + 0.83x, under the 2x clamp (speed
# parked at 1x first). y=850 / x≤400 stays clear of the pill pinned to
# the left edge (which spans y≈1060-1280). ---
sleep 2.5   # let the previous pill fade so in-flight values are unambiguous
park_speed_min || { echo "FAIL: could not park speed at 1x before in-flight climb"; exit 1; }
sleep 2.5
adb_e shell "$MT_SH tapramp 100 850 150 900 150 100 6500" &
MT_PID=$!
sleep 0.8
M1=$(speed_retry) || { echo "FAIL: no speed pill while swipe in flight"; exit 1; }
sleep 1
M2=$(speed_retry) || { echo "FAIL: pill vanished mid-swipe"; exit 1; }
wait $MT_PID
gt "$M2" "$M1" || { echo "FAIL: in-flight swipe did not speed up progressively ($M1 -> $M2)"; exit 1; }
e2e_screenshot 05-live-pill

# --- 5. clamp: repeat right swipes cap at 2x (OSD chip must agree) ---
sleep 2.5
adb_e shell "$MT_SH tapswipe 540 $TAP_Y 500 0 150 250"
adb_e shell "$MT_SH tapswipe 540 $TAP_Y 500 0 150 250"
VMAX=$(speed_retry) || { echo "FAIL: no pill after max swipes"; exit 1; }
[ "$VMAX" = "2" ] || { echo "FAIL: repeat right swipes overshot 2x ($VMAX)"; exit 1; }
e2e_screenshot 06-clamped-at-2x

# OSD open: the Speed chip must show the same 2x the gesture left behind
adb_e shell input tap $CENTER_X $CENTER_Y   # hide OSD (was open from settle)
sleep 1
adb_e shell input tap $CENTER_X $CENTER_Y   # show OSD
sleep 1
CHIP=$(osd_chip_speed) || { echo "FAIL: OSD Speed chip missing"; exit 1; }
[ "$CHIP" = "2x" ] \
    || { echo "FAIL: OSD Speed chip shows $CHIP, expected 2x"; exit 1; }
e2e_screenshot 07-osd-chip-matches
settle_paused || { echo "FAIL: settle after OSD chip check"; exit 1; }

# --- 6. a plain horizontal drag (no preceding tap) is NOT a tap-swipe,
# and changes neither speed (chip before vs after) nor fires the pill ---
park_speed_min || { echo "FAIL: could not park speed at 1x before plain drag"; exit 1; }
sleep 2.5
adb_e shell input swipe 400 $TAP_Y 800 $TAP_Y 300
sleep 2.5   # let a (wrongly) fired pill fade before the chip comparison
adb_e shell input tap $CENTER_X $CENTER_Y; sleep 1
adb_e shell input tap $CENTER_X $CENTER_Y; sleep 1
CHIP=$(osd_chip_speed) || { echo "FAIL: OSD Speed chip missing after plain drag"; exit 1; }
[ "$CHIP" = "1x" ] \
    || { echo "FAIL: plain horizontal drag changed speed (chip=$CHIP)"; exit 1; }
settle_paused || { echo "FAIL: settle after plain drag"; exit 1; }
e2e_screenshot 08-plain-drag-no-speed

# --- 7. vertical tap-swipe regression: still VOLUME, not speed. The
# swipe crosses touch slop in ~65ms (before the 600ms arming window can
# claim it) and runs 2.5s so the volume slider is held up past the
# first dump's latency ---
adb_e shell "$MT_SH tapswipe 540 $TAP_Y 0 -800 150 2500" &
MT_PID=$!
sleep 2
[ -n "$(speed_pill)" ] \
    && { wait $MT_PID; echo "FAIL: vertical tap-swipe fired the speed pill"; exit 1; }
VOL_UP_OK=""
for i in 1 2 3; do
    if e2e_dump | grep -qE 'Volume [0-9]+%'; then VOL_UP_OK=1; break; fi
    sleep 0.5
done
wait $MT_PID
[ -n "$VOL_UP_OK" ] \
    || { echo "FAIL: vertical tap-swipe no longer fires the volume slider"; exit 1; }
e2e_screenshot 09-vertical-still-volume
sleep 2.5

# --- 8. regressions: the swipe's tap prefix must not fire the single-tap
# action (a horizontal tap-swipe leaves the OSD as it was) ---
osd_visible || { echo "FAIL: OSD not visible before tap-prefix check"; exit 1; }
adb_e shell "$MT_SH tapswipe 540 $TAP_Y 400 0 150 250"
sleep 1.5
osd_visible \
    || { echo "FAIL: tap-swipe hid the OSD — tap prefix fired single-tap"; exit 1; }
sleep 2.5

# tap the play/pause button until it reads Pause (i.e. paused). Used
# after the double-tap regression leaves the video PLAYING: while
# playing, the OSD auto-hides after 3s, which races uiautomator's slow
# dumps — settle_paused's hide/show dance can ping-pong on a slow round.
pause_via_button() {
    local i pb
    for i in 1 2 3 4 5 6; do
        pb=$(node_exact "Pause" 2>/dev/null) && { adb_e shell input tap $pb; sleep 0.5; return 0; }
        adb_e shell input tap $CENTER_X $CENTER_Y   # show the OSD
        sleep 1.2
    done
    return 1
}

# --- 9. single tap toggles OSD, double tap toggles play ---
settle_paused || { echo "FAIL: settle before tap regressions"; exit 1; }
osd_visible || { echo "FAIL: OSD not visible before single-tap check"; exit 1; }
adb_e shell input tap $CENTER_X $CENTER_Y
sleep 1.2
if osd_visible; then echo "FAIL: single tap did not hide controls"; exit 1; fi
adb_e shell input tap $CENTER_X $CENTER_Y
sleep 1.2
osd_visible || { echo "FAIL: single tap did not show controls"; exit 1; }
# if the video restored to its END (4:00, ENDED), play toggles straight
# back to ENDED and the readout stays "Play" — seek off the tail first
P=$(e2e_dump | grep -oE 'text="[0-9]+:[0-9]{2}"' | head -1 | cut -d'"' -f2)
D=$(e2e_dump | grep -oE 'text="[0-9]+:[0-9]{2}"' | tail -1 | cut -d'"' -f2)
if [ -n "$P" ] && [ "$P" = "$D" ]; then
    tap_exact "Back 30s"; sleep 0.5; tap_exact "Back 30s"; sleep 1
fi
S1=$(play_state)
adb_e shell "input tap $CENTER_X $CENTER_Y; input tap $CENTER_X $CENTER_Y"
sleep 1
S2=$(play_state)
[ -n "$S1" ] && [ -n "$S2" ] && [ "$S1" != "$S2" ] \
    || { echo "FAIL: double tap did not toggle play/pause ($S1 -> $S2)"; exit 1; }
e2e_screenshot 10-double-tap-toggled
pause_via_button || { echo "FAIL: could not tap Pause after double tap"; exit 1; }
settle_paused || { echo "FAIL: settle after double tap"; exit 1; }

echo "tap-swipe-speed: all assertions passed"

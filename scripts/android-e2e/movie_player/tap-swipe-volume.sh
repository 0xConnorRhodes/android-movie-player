#!/usr/bin/env bash
# movie_player tap-swipe-volume — verifies the tap-swipe volume gesture:
# a single tap followed by a one-finger swipe up/down adjusts the in-app
# volume (live right-edge slider during the drag, lingers after lift),
# the level persists across an app restart, and the gesture does NOT fire
# for a plain drag (no preceding tap). A tap + horizontal swipe is the
# SPEED gesture (tap-swipe-speed.sh): it must not touch volume.
# Single-tap and double-tap regressions included.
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
TAP_Y=1000          # mid-screen: video, clear of top/bottom chrome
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

# --- helpers (same shape as gesture-defaults.sh) ---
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

volume_percent() { # integer from the volume slider label, or fails
    e2e_dump | grep -oE 'Volume [0-9]+%' | head -1 | grep -oE '[0-9]+'
}
speed_label() { # speed HUD text: pill ("Speed 1.5x") or, with the OSD
# open (paused), the Speed chip ("1.5x") — chip has no 2s linger, so it
# is the reliable read when controls are up
    e2e_dump | grep -oE 'Speed [0-9.]+x|text="[0-9]+(\.[0-9]+)?x"' | head -1
}
volume_percent_retry() {
    local i v
    for i in 1 2 3; do v=$(volume_percent) && { echo "$v"; return 0; }; sleep 0.3; done
    return 1
}

# x-center of the slider's "Volume N%" label node, or fails. Used to
# assert WHICH edge the slider hugs.
volume_label_x() {
    e2e_dump | python3 -c '
import re, sys
xml = sys.stdin.read()
for node in re.finditer(r"<node [^>]*>", xml):
    tag = node.group(0)
    if not re.search(r"text=\"Volume [0-9]+%\"", tag): continue
    bm = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", tag)
    if not bm: continue
    x1,_,x2,_ = map(int, bm.groups()); print((x1+x2)//2); sys.exit(0)
sys.exit(1)'
}

# SYSTEM media-stream volume index (the level the hardware volume keys
# change). The gesture must move THIS, not a per-player multiplier.
stream_vol() {
    adb_e shell dumpsys audio | awk '/- STREAM_MUSIC:/{f=1;next} f&&/streamVolume:/{split($0,a,":");print a[2];exit}'
}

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

# volume 0 — repeat tap-swipe down until the slider floor reads 0.
# No sleep before the first dump: the slider lingers only ~2s after lift
# and a dump itself takes ~1.5s, so any leading delay races the fade.
park_volume_zero() {
    local i v
    for i in 1 2 3 4; do
        adb_e shell "$MT_SH tapswipe 540 300 0 1900 150 300"
        v=$(volume_percent_retry) || return 1
        [ "$v" = "0" ] && return 0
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

# start from the default gesture map + default volume even if a previous
# scenario run remapped them (wipe prefs; the SAF grant lives in the system)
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

# --- 1. tap-swipe down parks volume at 0, slider appears, SYSTEM
# stream volume follows to its floor ---
park_volume_zero || { echo "FAIL: tap-swipe down never showed slider / hit 0"; exit 1; }
SV0=$(stream_vol)
[ "$SV0" = "0" ] \
    || { echo "FAIL: system stream volume not at 0 (stream=$SV0) — gesture drove a player multiplier?"; exit 1; }
e2e_screenshot 02-volume-slider-zero

# --- 2. tap-swipe up raises volume ---
adb_e shell "$MT_SH tapswipe 540 $TAP_Y 0 -700 150 250"
V1=$(volume_percent_retry) || { echo "FAIL: no volume slider after swipe up"; exit 1; }
[ "$V1" -gt 0 ] || { echo "FAIL: swipe up left volume at 0"; exit 1; }
adb_e shell "$MT_SH tapswipe 540 $TAP_Y 0 -700 150 250"
V2=$(volume_percent_retry) || { echo "FAIL: no volume slider after second swipe up"; exit 1; }
[ "$V2" -gt "$V1" ] || { echo "FAIL: second swipe up did not raise volume ($V1 -> $V2)"; exit 1; }
SV2=$(stream_vol)
[ "$SV2" -gt 0 ] \
    || { echo "FAIL: system stream volume still 0 after swipe up (stream=$SV2)"; exit 1; }
e2e_screenshot 03-volume-raised

# --- 3. tap-swipe down lowers it ---
adb_e shell "$MT_SH tapswipe 540 $TAP_Y 0 1150 150 250"
V3=$(volume_percent_retry) || { echo "FAIL: no volume slider after swipe down"; exit 1; }
[ "$V3" -lt "$V2" ] || { echo "FAIL: swipe down did not lower volume ($V2 -> $V3)"; exit 1; }
SV3=$(stream_vol)
[ "$SV3" -lt "$SV2" ] \
    || { echo "FAIL: system stream volume did not follow swipe down ($SV2 -> $SV3)"; exit 1; }
e2e_screenshot 04-volume-lowered

# --- 3b. the slider hugs the edge OPPOSITE the swiping finger: a
# right-half swipe parks it on the left edge, a left-half swipe on
# the right (finger never covers its own feedback) ---
sleep 2.5
adb_e shell "$MT_SH tapswipe 900 $TAP_Y 0 -500 150 250"   # finger: right half
X=$(volume_label_x) || { echo "FAIL: no slider after right-half swipe"; exit 1; }
[ "$X" -lt $CENTER_X ] \
    || { echo "FAIL: right-finger swipe put slider at x=$X, expected left edge"; exit 1; }
e2e_screenshot 04a-slider-left-of-right-finger
sleep 2.5
adb_e shell "$MT_SH tapswipe 180 $TAP_Y 0 -500 150 250"   # finger: left half
X=$(volume_label_x) || { echo "FAIL: no slider after left-half swipe"; exit 1; }
[ "$X" -gt $CENTER_X ] \
    || { echo "FAIL: left-finger swipe put slider at x=$X, expected right edge"; exit 1; }
e2e_screenshot 04b-slider-right-of-left-finger

# --- 4. live feedback: slider is on screen WHILE the swipe is in flight
# and climbs progressively (two mid-gesture dumps; swipe runs 6s) ---
sleep 2.5   # let the previous slider fade so in-flight values are unambiguous
adb_e shell "$MT_SH tapswipe 540 1800 0 -1300 150 6000" &
MT_PID=$!
sleep 1.2
M1=$(volume_percent_retry) || { echo "FAIL: no volume slider while swipe in flight"; exit 1; }
sleep 1.5
M2=$(volume_percent_retry) || { echo "FAIL: slider vanished mid-swipe"; exit 1; }
wait $MT_PID
[ "$M2" -gt "$M1" ] || { echo "FAIL: in-flight swipe did not raise volume progressively ($M1 -> $M2)"; exit 1; }
e2e_screenshot 05-live-slider

# --- 5. a plain vertical drag (no preceding tap) is NOT a tap-swipe,
# and moves neither the slider nor the system volume ---
sleep 2.5
SV_BEFORE=$(stream_vol)
adb_e shell input swipe 540 1600 540 500 300
sleep 1
[ -n "$(volume_percent)" ] \
    && { echo "FAIL: plain drag without tap fired the volume slider"; exit 1; }
SV_AFTER=$(stream_vol)
[ "$SV_AFTER" = "$SV_BEFORE" ] \
    || { echo "FAIL: plain drag changed system volume ($SV_BEFORE -> $SV_AFTER)"; exit 1; }
e2e_screenshot 06-plain-drag-no-volume

# --- 6. tap + HORIZONTAL swipe is the SPEED gesture (see
# tap-swipe-speed.sh), NOT a volume tap-swipe: no volume slider fires,
# and the tap's pending single-tap action stays cancelled (OSD untouched;
# it would otherwise toggle the controls ~300ms after the tap) ---
sleep 2.5
adb_e shell "$MT_SH tapswipe 540 $TAP_Y 700 0 150 300"
sleep 1
[ -n "$(volume_percent)" ] \
    && { echo "FAIL: horizontal tap-swipe fired the volume slider"; exit 1; }
[ -n "$(speed_label)" ] \
    || { echo "FAIL: horizontal tap-swipe did not fire the speed pill"; exit 1; }
osd_visible \
    || { echo "FAIL: horizontal tap-swipe hid the OSD — tap prefix fired single-tap"; exit 1; }
e2e_screenshot 07-horizontal-speed

# --- 7. regressions: single tap toggles OSD, double tap toggles play ---
settle_paused || { echo "FAIL: settle before tap regressions"; exit 1; }
osd_visible || { echo "FAIL: OSD not visible before single-tap check"; exit 1; }
adb_e shell input tap $CENTER_X $CENTER_Y
sleep 1.2
if osd_visible; then echo "FAIL: single tap did not hide controls"; exit 1; fi
adb_e shell input tap $CENTER_X $CENTER_Y
sleep 1.2
osd_visible || { echo "FAIL: single tap did not show controls"; exit 1; }
S1=$(play_state)
adb_e shell "input tap $CENTER_X $CENTER_Y; input tap $CENTER_X $CENTER_Y"
sleep 1
S2=$(play_state)
[ -n "$S1" ] && [ -n "$S2" ] && [ "$S1" != "$S2" ] \
    || { echo "FAIL: double tap did not toggle play/pause ($S1 -> $S2)"; exit 1; }
e2e_screenshot 08-double-tap-toggled
settle_paused || { echo "FAIL: settle after double tap"; exit 1; }

# --- 8. volume persists across an app restart (it IS the system
# stream volume, so the OS holds it) ---
park_volume_zero || { echo "FAIL: could not park volume at 0 before restart"; exit 1; }
adb_e shell "$MT_SH tapswipe 540 1200 0 -1000 150 250"   # ~ -1000/2340 -> ~+40%
V4=$(volume_percent_retry) || { echo "FAIL: no slider reading before restart"; exit 1; }
SV4=$(stream_vol)
open_player
settle_paused || { echo "FAIL: settle after restart"; exit 1; }
SV5=$(stream_vol)
[ "$SV5" = "$SV4" ] \
    || { echo "FAIL: system volume did not persist across restart ($SV4 -> $SV5)"; exit 1; }
# nudge down ~12%: persisted (~30%) vs fresh install (88%) are far apart
adb_e shell "$MT_SH tapswipe 540 $TAP_Y 0 300 150 250"
V5=$(volume_percent_retry) || { echo "FAIL: no slider reading after restart"; exit 1; }
[ "$V5" -ge 10 ] && [ "$V5" -le 60 ] \
    || { echo "FAIL: volume did not persist across restart (pre=$V4 post=$V5)"; exit 1; }
e2e_screenshot 09-persisted-after-restart

echo "tap-swipe-volume: all assertions passed"

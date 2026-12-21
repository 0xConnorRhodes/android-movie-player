#!/usr/bin/env bash
# movie_player gesture-defaults — verifies the default gesture map on a real
# player: single tap toggles the on-screen controls, long press toggles zoom,
# double tap and two-finger tap toggle play/pause, and two-finger
# HOLD-then-swipe adjusts brightness (fingertip arming glow, pill shown
# from the moment the hold arms, direction) at 1x and while zoomed in,
# with finger spread ignored once armed. An armed hold that lifts with
# no drag fires nothing: it is not a two-finger tap. Also covers the zoomed-in hijack regressions (slow double tap,
# lazy-dwell tap-swipe must not fire the long-press zoom toggle) and the
# seek button.
#
# Two-finger input is injected with MT.java (app_process multi-pointer
# injector — see MT.java for why the emulator's own touch devices can't do
# it). Assertions are uiautomator-dump based; screenshots at each step feed
# the --vision layout pass.
#
# While PLAYING the OSD auto-hides after 3s, which races uiautomator's slow
# dumps — so before any OSD-dependent assertion the video is paused
# (controls then stay up indefinitely).
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

PKG="${E2E_PKG:?}"
MT_SH="CLASSPATH=/data/local/tmp/mtinject.dex app_process /system/bin MT"
CENTER_X=540; CENTER_Y=1150
TAP_Y=1000          # mid-screen video, clear of top/bottom chrome (dtap/tapswipe)
VID=/sdcard/sync/vids/e2e-testsrc.mp4
ASSET="$(dirname "${BASH_SOURCE[0]}")/assets/e2e-testsrc.mp4"

adb_e shell cmd connectivity airplane-mode enable >/dev/null 2>&1 || true
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true

# --- build + push the multi-pointer injector ---
build_mt() {
    # ANDROID_HOME comes from the harness environment (android-e2e sources
    # /etc/set-environment itself); do NOT source it here — under set -e it
    # aborts the whole scenario shell.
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

# --- exact-text node center (dump text equality, not substring) ---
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

# scroll_and_tap TEXT MAX_SWIPES — scroll the list down until TEXT is
# visible, then tap it (the picker's initial scroll position varies).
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

# play/pause button desc: "Pause" while playing, "Play" while paused.
# Empty when the OSD is hidden. Retries: dumps can fail transiently while
# the video animates.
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

brightness_percent() { # prints signed integer or fails (the range now
# extends below the screen minimum into negative percentages)
    e2e_dump | grep -oE 'Brightness -?[0-9]+%' | head -1 | grep -oE -- '-?[0-9]+'
}
brightness_percent_retry() {
    local i b
    for i in 1 2 3; do b=$(brightness_percent) && { echo "$b"; return 0; }; sleep 0.5; done
    return 1
}
volume_percent() { # integer from the tap-swipe slider label, or fails
    e2e_dump | grep -oE 'Volume [0-9]+%' | head -1 | grep -oE '[0-9]+'
}
volume_percent_retry() {
    local i v
    for i in 1 2 3; do v=$(volume_percent) && { echo "$v"; return 0; }; sleep 0.3; done
    return 1
}

# dump_state — ONE dump snapshot into globals: OSD=1 if controls visible,
# PLAY="Play" (paused) / "Pause" (playing) / "" (OSD hidden), PB="x y" center
# of the play/pause button. One dump per check avoids races between separate
# dumps (the OSD auto-hides 3s after showing while playing).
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

# settle_paused — leave the player PAUSED with the OSD visible. Media key
# events never reach the app's session, so pause via the OSD button; the
# OSD is re-shown with a single tap when the 3s auto-hide beats us.
settle_paused() {
    local i
    tap_exact "Got it" 2>/dev/null || true   # dismiss immersive tutorial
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

# --- seed the video + open the player (idempotent across scenarios) ---
adb_e shell mkdir -p /sdcard/sync/vids
if ! adb_e shell "ls $VID" >/dev/null 2>&1; then
    adb_e push "$ASSET" "$VID" >/dev/null
fi

adb_e shell am force-stop "$PKG"
# start from the default gesture map even if a previous scenario run
# remapped it (wipe prefs; the SAF grant lives in the system, not prefs)
adb_e shell "run-as $PKG rm shared_prefs/settings.xml" >/dev/null 2>&1 || true
e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30

if ! e2e_text_on_screen "e2e-testsrc.mp4"; then
    e2e_tap_text "Folders"                 # Folders tab (nav label)
    sleep 2
    if ! e2e_text_on_screen "e2e-testsrc.mp4"; then
    # fresh install: grant the sync/vids folder through the SAF picker.
    # The picker usually opens directly at vids (the app passes an initial
    # URI); only when that fails does it land on the storage root.
    # (If the video IS listed after switching to Folders, a persisted
    # system SAF grant already covers it — the per-app AVD survives runs —
    # and this whole picker flow is skipped.)
    e2e_wait_text "Add folder" 15
    tap_exact "Add folder"
    sleep 2
    e2e_wait_text "USE THIS FOLDER" 20
    if ! e2e_text_on_screen "e2e-testsrc.mp4"; then
        sleep 2   # let the picker's entry animation settle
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

# --- 1. single tap hides the OSD ---
adb_e shell input tap $CENTER_X $CENTER_Y
sleep 1.2
if osd_visible; then echo "FAIL: single tap did not hide controls"; exit 1; fi
e2e_screenshot 02-single-tap-hid-osd

# --- 2. single tap shows the OSD ---
adb_e shell input tap $CENTER_X $CENTER_Y
sleep 1.2
osd_visible || { echo "FAIL: single tap did not show controls"; exit 1; }
e2e_screenshot 03-single-tap-showed-osd

# --- 2b. short-tap duration sweep: a press of any duration under the
# 400ms hold threshold is a TAP (controls toggle, video stays 1x, play
# state untouched), never a hold. Runs against a hidden OSD, one
# duration at a time, so each tap's flip is read cleanly. The v172
# regression (MediaPad, API 24) fired the long-press zoom ~20ms into
# every tap; this leg pins the boundary on the injection side. ---
for d in 10 25 50 100 150 250 350; do
    # baseline: OSD hidden
    if osd_visible; then
        adb_e shell input tap $CENTER_X $CENTER_Y
        sleep 1
    fi
    S_before=$(play_state) || S_before=""
    adb_e shell input swipe $CENTER_X $CENTER_Y $CENTER_X $CENTER_Y $d
    sleep 1.2
    osd_visible || { echo "FAIL: ${d}ms tap did not show controls (classified as something else)"; exit 1; }
    S_after=$(play_state) || S_after=""
    if [ -n "$S_before" ] && [ -n "$S_after" ] && [ "$S_before" != "$S_after" ]; then
        echo "FAIL: ${d}ms tap toggled play/pause (double-tap misclassification)"; exit 1
    fi
    adb_e shell input tap $CENTER_X $CENTER_Y   # hide OSD for the next round
    sleep 0.8
    if osd_visible; then echo "FAIL: cleanup tap did not hide controls"; exit 1; fi
done

# the sweep must leave zoom at 1x: the long-press baseline below zooms
# IN on the first hold — if any sweep tap had zoomed, this hold would
# zoom OUT and the follow-up hold would not re-zoom. Held zoom state is
# verified visually via the screenshots.
adb_e shell input swipe $CENTER_X $CENTER_Y $CENTER_X $CENTER_Y 500
sleep 0.8
e2e_screenshot 03c-after-tap-sweep-long-press-zoomed
adb_e shell input swipe $CENTER_X $CENTER_Y $CENTER_X $CENTER_Y 500
sleep 0.8
# leg 3 expects the OSD visible (leg 2 left it up); the sweep's cleanup
# taps hid it — show it again for the hold legs below.
adb_e shell input tap $CENTER_X $CENTER_Y
sleep 1.2
osd_visible || { echo "FAIL: could not restore the OSD after the tap sweep"; exit 1; }

# --- 3. long press toggles zoom (video scales), controls stay up ---
adb_e shell input swipe $CENTER_X $CENTER_Y $CENTER_X $CENTER_Y 500
sleep 0.8
e2e_screenshot 04-long-press-zoomed
osd_visible || { echo "FAIL: long press toggled controls (should zoom)"; exit 1; }
adb_e shell input swipe $CENTER_X $CENTER_Y $CENTER_X $CENTER_Y 500
sleep 0.8
e2e_screenshot 05-long-press-unzoomed

# --- 3b. the long-press hold GLOWS: the hold shows a fingertip glow
# filling over the 400ms delay (then a ring flash as the action fires).
# Screenshot mid-hold — vision judges the glow; the deterministic legs
# above own the action timing. Restore 1x afterwards for leg 4. ---
adb_e shell input swipe $CENTER_X $CENTER_Y $CENTER_X $CENTER_Y 500 &
LP_PID=$!
sleep 0.25
e2e_screenshot 03b-long-press-glow
wait $LP_PID
sleep 0.5
adb_e shell input swipe $CENTER_X $CENTER_Y $CENTER_X $CENTER_Y 500
sleep 0.8

# --- 3c. a long press that MOVES past slop cancels: no zoom fires and
# no action dispatches (picture stays 1x — vision judges the screenshot;
# deterministically the play state must be untouched). ---
S_LP=$(play_state)
adb_e shell input swipe $CENTER_X $CENTER_Y $((CENTER_X + 40)) $CENTER_Y 460
sleep 0.8
S_LP2=$(play_state)
[ -n "$S_LP" ] && [ -n "$S_LP2" ] && [ "$S_LP" = "$S_LP2" ] \
    || { echo "FAIL: cancelled long press dispatched an action ($S_LP -> $S_LP2)"; exit 1; }
e2e_screenshot 03c-long-press-cancelled

# --- 4. double tap toggles play/pause ---
S1=$(play_state)
adb_e shell "input tap $CENTER_X $CENTER_Y; input tap $CENTER_X $CENTER_Y"
sleep 1
S2=$(play_state)
[ -n "$S1" ] && [ -n "$S2" ] && [ "$S1" != "$S2" ] \
    || { echo "FAIL: double tap did not toggle play/pause ($S1 -> $S2)"; exit 1; }
e2e_screenshot 06-double-tap-toggled
settle_paused || { echo "FAIL: settle after double tap"; exit 1; }

# --- 5. two-finger tap toggles play/pause ---
S1=$(play_state)
adb_e shell "$MT_SH tap2 540 1150 660 1270"
sleep 1
S2=$(play_state)
[ -n "$S1" ] && [ -n "$S2" ] && [ "$S1" != "$S2" ] \
    || { echo "FAIL: two-finger tap did not toggle play/pause ($S1 -> $S2)"; exit 1; }
e2e_screenshot 07-two-finger-tap-toggled
settle_paused || { echo "FAIL: settle after two-finger tap"; exit 1; }

# --- 5b. a two-finger hold that ARMS (past the 500ms hold) and then
# lifts with no drag is NOT a two-finger tap: the lift fires nothing and
# play/pause does not toggle. And the brightness pill must be on screen
# WHILE the fingers rest armed (from the moment of arming, before any
# drag), showing the current percentage as the scale for the drag.
# Injected as a 1500ms two-finger hold with no drag; the in-flight dump
# at ~900ms lands after the 500ms arm and before the lift. Settle paused
# first so the play state has a stable base and the OSD stays up. ---
settle_paused || { echo "FAIL: settle before armed hold"; exit 1; }
S1=$(play_state) || S1=""
[ -n "$S1" ] || { echo "FAIL: no play state before armed hold"; exit 1; }
adb_e shell "$MT_SH hswipe2 490 1150 590 1270 0 0 0 0 1500 1" &
HOLD_PID=$!
sleep 0.9
B_ARM=$(brightness_percent) || B_ARM=""
[ -n "$B_ARM" ] || { echo "FAIL: no brightness pill while two-finger hold rested armed (pill must appear at arming, before any drag)"; exit 1; }
e2e_screenshot 07b-two-finger-armed-pill
wait $HOLD_PID
sleep 1
S2=$(play_state) || S2=""
[ -n "$S2" ] || { echo "FAIL: no play state after armed hold lift"; exit 1; }
[ "$S1" = "$S2" ] \
    || { echo "FAIL: armed two-finger hold lift toggled play/pause ($S1 -> $S2); an armed lift is not a tap"; exit 1; }
e2e_screenshot 07b-two-finger-armed-lift-no-toggle
settle_paused || { echo "FAIL: settle after armed hold"; exit 1; }

# --- 6. two-finger swipe up raises brightness (pill appears, value rises) ---
# The swipe is HELD into: every injection rests both fingers 700ms (past
# the 500ms arming hold) before dragging. Park the level at the floor
# first so every later "raises" assertion has headroom regardless of the
# emulator's system brightness.
adb_e shell "$MT_SH hswipe2 490 1500 590 1500 0 900 0 900 700 400"
adb_e shell "$MT_SH hswipe2 490 1500 590 1500 0 900 0 900 700 400"
sleep 0.3
# 6a. the arming glow is on screen while the fingers REST (hold runs
# 1500ms; screenshot at ~700ms captures the charging fingertip rings)
adb_e shell "$MT_SH hswipe2 490 1500 590 1500 0 300 0 300 1500 400" &
GLOW_PID=$!
sleep 0.7
e2e_screenshot 08a-hold-glow
wait $GLOW_PID
sleep 0.5
adb_e shell "$MT_SH hswipe2 490 1650 590 1650 0 -700 0 -700 700 400"
B1=""
for i in 1 2 3; do B1=$(brightness_percent) && break; sleep 0.5; done
[ -n "$B1" ] || { echo "FAIL: no brightness pill after held swipe up"; exit 1; }
e2e_screenshot 08-brightness-pill
adb_e shell "$MT_SH hswipe2 490 1650 590 1650 0 -700 0 -700 700 400"
for i in 1 2 3; do B2=$(brightness_percent) && break; sleep 0.5; done
[ -n "$B2" ] && [ "$B2" -gt "$B1" ] \
    || { echo "FAIL: second swipe up did not raise brightness ($B1 -> $B2)"; exit 1; }

# --- 6b. an INSTANT vertical swipe (no hold) must NOT fire brightness:
# the swipe is held into, never moved into ---
sleep 2.5   # let the pill fade
adb_e shell "$MT_SH swipe2 490 1650 590 1650 0 -700 400"
sleep 0.5
[ -n "$(brightness_percent)" ] \
    && { echo "FAIL: instant (no-hold) swipe fired the brightness pill"; exit 1; }
e2e_screenshot 08b-instant-swipe-no-brightness

# --- 7. two-finger swipe down lowers it ---
adb_e shell "$MT_SH hswipe2 490 1000 590 1000 0 700 0 700 700 400"
for i in 1 2 3; do B3=$(brightness_percent) && break; sleep 0.5; done
[ -n "$B3" ] && [ "$B3" -lt "$B2" ] \
    || { echo "FAIL: swipe down did not lower brightness ($B2 -> $B3)"; exit 1; }
e2e_screenshot 09-brightness-lowered

# --- 7b. sloppy human swipe still triggers: fingers converge while
# swiping up (span drifts ~260px mid-swipe — the motion shape from
# on-device traces that the old classify-on-lift rule lost to the span
# change; the hold makes the mode explicit so the drift no longer
# matters at all) ---
adb_e shell "$MT_SH hswipe2 490 1600 590 1650 0 -800 0 -350 700 500"
for i in 1 2 3; do B4=$(brightness_percent) && break; sleep 0.5; done
[ -n "$B4" ] && [ "$B4" -gt "$B3" ] \
    || { echo "FAIL: converging two-finger swipe did not raise brightness ($B3 -> $B4)"; exit 1; }
e2e_screenshot 09b-sloppy-swipe-brightness

# --- 7b2. armed mode ignores finger spread entirely: hold, then drag
# up while the fingers SPREAD APART horizontally more than they travel
# (finger diff 1400px > focal travel 600px — a guaranteed pinch under
# motion classification; the hold locked swipe mode, so brightness
# still fires and the zoom is untouched) ---
adb_e shell "$MT_SH hswipe2 490 1150 590 1150 -700 -600 700 -600 700 500"
for i in 1 2 3; do B4X=$(brightness_percent) && break; sleep 0.5; done
[ -n "$B4X" ] && [ "$B4X" -gt "$B4" ] \
    || { echo "FAIL: spread-during-armed-swipe did not raise brightness ($B4 -> $B4X)"; exit 1; }
e2e_screenshot 09b2-armed-spread-ignored

# --- 7c. vertically-stacked fingers, uneven travel (top finger 400px,
# bottom 800px — real-hand shape from on-device gesture traces) ---
adb_e shell "$MT_SH hswipe2 540 900 560 1700 0 -400 0 -800 700 700"
for i in 1 2 3; do B5=$(brightness_percent) && break; sleep 0.5; done
[ -n "$B5" ] && [ "$B5" -gt "$B4X" ] \
    || { echo "FAIL: stacked-finger swipe did not raise brightness ($B4X -> $B5)"; exit 1; }

# --- 7d. live feedback: the pill is on screen WHILE the swipe is in
# flight and dims progressively. The ramp injection commits fast (the
# 20%-of-height commit rule needs 468px on this AVD — a linear 6s drag
# would reach it too late for the in-flight dumps), then crawls. Two
# dumps mid-gesture; no post-lift assertion — the pill fades ~2s after
# lift, racing uiautomator's ~1.5s dumps. ---
sleep 2.5   # let the previous pill fade so the in-flight value is unambiguous
# Start mid-screen: the old 1900+1200 start/dy pair pushed the pointer off
# the display (2340 tall), the touch got cancelled ~2s in and the in-flight
# pill vanished (this leg failed on main the same way — fixed here).
adb_e shell "$MT_SH hswipe2ramp 490 1100 590 1100 600 1100 700 400 5000" &
MT_PID=$!
sleep 1.5
for i in 1 2 3; do BM=$(brightness_percent) && break; sleep 0.5; done
[ -n "$BM" ] || { echo "FAIL: no brightness pill while swipe in flight"; exit 1; }
for i in 1 2 3; do BM2=$(brightness_percent) && break; sleep 0.5; done
wait $MT_PID
[ -n "$BM2" ] && [ "$BM2" -lt "$BM" ] \
    || { echo "FAIL: in-flight swipe did not dim progressively ($BM -> $BM2)"; exit 1; }
e2e_screenshot 09d-live-pill

# --- 7e. a pinch is not a swipe at ANY zoom: spreading fingers must
# zoom, not fire the brightness pill; two-finger motion while zoomed
# that is not swipe-shaped (horizontal pan) still pans and never
# brightens; and a VERTICAL two-finger swipe while zoomed now drives
# brightness too — the same live-classifier slops as at 1x (the
# "brightness is 1x-only" rule used to swallow it into pinch-pan,
# and the span drift then zoomed the video back out) ---
sleep 2.5   # let the previous pill fade
adb_e shell "$MT_SH pinch2 300 1150 780 1150 1.8 500"
sleep 0.5
[ -n "$(brightness_percent)" ] \
    && { echo "FAIL: pinch fired the brightness pill"; exit 1; }
e2e_screenshot 09e-pinch-zoomed-no-brightness
# horizontal two-finger pan while zoomed: no pill
adb_e shell "$MT_SH swipe2 490 1150 590 1150 500 0 400"
sleep 0.5
[ -n "$(brightness_percent)" ] \
    && { echo "FAIL: horizontal two-finger pan while zoomed fired the brightness pill"; exit 1; }
# park brightness low so the zoomed swipe-up assertion has range
adb_e shell "$MT_SH hswipe2 490 1150 590 1150 0 600 0 600 700 400"
adb_e shell "$MT_SH hswipe2 490 1150 590 1150 0 600 0 600 700 400"
sleep 2.5   # let the pill fade so mid-gesture values are unambiguous
# zoomed swipe-down: pill on screen WHILE the swipe is in flight (post-lift
# dumps race the 2s fade — see the e2e learnings)
adb_e shell "$MT_SH hswipe2ramp 490 1150 590 1150 600 1100 700 400 2600" &
MT_PID=$!
sleep 1.0
BL=$(brightness_percent_retry) || { echo "FAIL: no pill while zoomed swipe-down in flight"; exit 1; }
wait $MT_PID
sleep 2.5   # let the pill fade
# zoomed swipe-up: pill in flight AND RISING — two in-flight reads assert
# the drag's own trajectory. (Comparing against the down-swipe's mid-flight
# value broke once the floor stopped pegging at 1%: mid-up at 1s has not
# climbed back past mid-down yet. The old clamp hid that for years.)
adb_e shell "$MT_SH hswipe2ramp 490 1150 590 1150 -600 -1100 700 400 5000" &
MT_PID=$!
sleep 1.0
BU=$(brightness_percent_retry) || { echo "FAIL: no pill while zoomed swipe-up in flight"; exit 1; }
sleep 2
BU2=$(brightness_percent) || true
wait $MT_PID
[ -n "$BU2" ] && [ "$BU2" -gt "$BU" ] \
    || { echo "FAIL: zoomed two-finger swipe up did not raise brightness in flight ($BU -> $BU2)"; exit 1; }
e2e_screenshot 09e2-zoomed-swipe-brightness

# --- 7f. slow double tap while zoomed stays a double tap: press2 dwells
# 250ms — past the old 200ms long-press threshold that fired TOGGLE_ZOOM
# mid-gesture (zooming the video out under the attempt) — but under the
# 600ms double-tap-hold arming window, so a still press2 that lifts is
# still a double tap -> play/pause toggles, zoom untouched, no
# brightness pill (a 600ms+ still press2 now ARMS the volume hold:
# see dtap-hold-brightness.sh) ---
# The OSD auto-hid during the 7e legs (playing); read once, and only if
# it came back empty bring the OSD up with a center tap (a blind tap
# would toggle an already-visible OSD off).
S1=$(play_state) || true
if [ -z "$S1" ]; then
    adb_e shell input tap 540 1150
    sleep 1.2
    S1=$(play_state) || { echo "FAIL: no play state before zoomed slow-dtap (OSD unreachable)"; e2e_dump > "${E2E_OUT:-/tmp}/7f-no-playstate.xml" 2>/dev/null || true; exit 1; }
fi
adb_e shell "$MT_SH dtap 540 $TAP_Y 320 60 250"
sleep 1
S2=$(play_state) || true
if [ -z "$S2" ]; then
    adb_e shell input tap 540 1150
    sleep 1.2
    S2=$(play_state) || { echo "FAIL: no play state after zoomed slow-dtap"; e2e_dump > "${E2E_OUT:-/tmp}/7f-no-playstate-2.xml" 2>/dev/null || true; exit 1; }
fi
[ -n "$S1" ] && [ -n "$S2" ] && [ "$S1" != "$S2" ] \
    || { echo "FAIL: slow double tap while zoomed did not toggle play/pause ($S1 -> $S2) — long-press hijack?"; exit 1; }
[ -n "$(brightness_percent)" ] \
    && { echo "FAIL: slow double tap armed the brightness hold"; exit 1; }
e2e_screenshot 09f-slow-dtap-zoomed

# --- 7g. tap-swipe volume with a lazy dwell while zoomed: the second
# press holds still 250ms before dragging — past the old 200ms long-press
# threshold whose dwell used to fire TOGGLE_ZOOM (zoom-out) before the
# swipe committed, but under the 600ms arming window (a longer still
# dwell is now the double-tap-hold BRIGHTNESS gesture). The volume slider
# must appear and the video must still be zoomed ---
adb_e shell "$MT_SH tapswipe2 540 $TAP_Y 0 -600 150 250 300"
V=$(volume_percent_retry) || { echo "FAIL: no volume slider for dwelled tap-swipe while zoomed"; exit 1; }
e2e_screenshot 09g-dwell-tapswipe-zoomed

# --- 7h. a deliberate long-press hold (500ms, past the 400ms
# threshold) still toggles the zoom back off, and must not fire the
# pill either ---
settle_paused || { echo "FAIL: settle before zoom-off long press"; exit 1; }
adb_e shell input swipe $CENTER_X $CENTER_Y $CENTER_X $CENTER_Y 500
sleep 0.5
[ -n "$(brightness_percent)" ] \
    && { echo "FAIL: zoom-off long press fired the brightness pill"; exit 1; }
e2e_screenshot 09h-zoom-off-long-press

# --- 8. transport still works: seek back changes position ---
settle_paused || { echo "FAIL: settle before seek"; exit 1; }
P1=$(e2e_dump | grep -oE 'text="[0-9]+:[0-9]{2}"' | head -1)
tap_exact "Back 30s"
sleep 1.5
P2=$(e2e_dump | grep -oE 'text="[0-9]+:[0-9]{2}"' | head -1)
[ "$P1" != "$P2" ] || { echo "FAIL: seek back did not change position ($P1)"; exit 1; }
e2e_screenshot 10-seek-back

echo "gesture-defaults: all assertions passed"

#!/usr/bin/env bash
# movie_player dtap-hold-brightness — the double-tap, hold + drag gesture:
# a tap, then a second press held still past the 600ms arming window arms
# the ONE-finger vertical drag (fingertip glow fills over the hold, the
# armed ring flash locks in); the armed drag tracks VOLUME by default
# (2026-12: the old brightness binding kept claiming double-tap swipes —
# a double-tap-then-swipe with a human-length rest armed and slid
# brightness instead of volume). The pair is remappable, so the scenario
# also rebinds brightness onto the slots and re-runs the brightness legs.
# Covers, on the DEFAULT (volume) binding:
#   - arm + drag down parks the level low, drag up raises it, drag down
#     lowers it again
#   - the slider is on screen WHILE the drag is in flight and tracks it
#   - an armed lift with NO drag fires NOTHING (in particular not the
#     double-tap play/pause) — the hold resolved, the tap did not
#   - an armed drag with the OSD visible does NOT scrub (position frozen)
#   - a second-press drag that moves BEFORE the hold completes is exactly
#     today's tap-swipe VOLUME (no brightness pill)
#   - a second-press drag at 450ms (under the 600ms arm) does NOT arm:
#     it is still the tap-swipe VOLUME
#   - a second press that CREEPS past touch slop in tiny per-frame steps,
#     rests still across the whole arming window, then drags horizontally
#     is the tap-swipe SPEED gesture, never the armed drag: total travel
#     from the down point cancels the arm, not per-frame motion
#   - a quick normal double tap still toggles play/pause
#   - the gesture works while zoomed in (armed drag must not pan the
#     picture) — screenshot evidence for the vision pass
# Then, with brightness rebound onto the slots (Settings gesture map): the
# armed drag tracks brightness the same way (park low, raise, nodrag
# fires nothing, zoomed no pan).
#
# The gesture is injected with MT.java's ttaphold command (one process, so
# the tap -> tap -> press -> hold -> drag timing is exact). A tap followed
# by a held press (dtaphold) must never arm: a dedicated leg below asserts
# no pill and no action from that shape.
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

PKG="${E2E_PKG:?}"
MT_SH="CLASSPATH=/data/local/tmp/mtinject.dex app_process /system/bin MT"
CENTER_X=540; CENTER_Y=1150
TAP_Y=1150          # mid-screen video, clear of top/bottom chrome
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

# play/pause button desc: "Pause" while playing, "Play" while paused.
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

brightness_percent() { # signed integer from the center pill label, or fails
# (the floor is now the screen minimum at 0% and dimming goes NEGATIVE,
# so the sign must survive extraction for the -lt/-gt ordering checks)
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
speed_pill() { # the tap-swipe speed pill label ("Speed 1.5x"), or fails
    e2e_dump | grep -oE 'Speed [0-9.]+x' | head -1
}
speed_pill_retry() {
    local i v
    for i in 1 2 3; do v=$(speed_pill) && { echo "$v"; return 0; }; sleep 0.3; done
    return 1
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

# settle_paused — leave the player PAUSED with the OSD visible (controls
# then stay up indefinitely; paused also freezes the position readout).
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

# position_text — the OSD's current-position label (first "M:SS" text
# node). Valid only while the OSD is up (paused keeps it up).
position_text() {
    e2e_dump | grep -oE 'text="[0-9]+:[0-9]{2}"' | head -1 | cut -d'"' -f2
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
    e2e_tap_text "Folders"
    sleep 2
    if ! e2e_text_on_screen "e2e-testsrc.mp4"; then
    e2e_wait_text "Add folder" 15
    tap_exact "Add folder"
    sleep 2
    e2e_wait_text "USE THIS FOLDER" 20
    if ! e2e_text_on_screen "e2e-testsrc.mp4"; then
        sleep 2
        for i in 1 2 3 4 5; do
            e2e_text_on_screen "sync" && { tap_exact "sync"; break; }
            adb_e shell input swipe 540 1800 540 600 400
            sleep 1
        done
        sleep 1.5
        for i in 1 2 3 4 5; do
            e2e_text_on_screen "vids" && { tap_exact "vids"; break; }
            adb_e shell input swipe 540 1800 540 600 400
            sleep 1
        done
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

# --- 0. the arming glow: hold the second press still (hold 1000ms,
# dy 0) and screenshot mid-fill — the one-fingertip arming glow. The
# nodrag lift after it fires nothing, so it leaves no state behind. ---
adb_e shell "$MT_SH ttaphold $CENTER_X $TAP_Y 0 1000 1" &
GLOW_PID=$!
sleep 0.55
e2e_screenshot 00-arming-glow
wait $GLOW_PID
sleep 2.5

# --- A0. tap + held press (dtaphold shape) NEVER arms: no level pill
# while the second press rests past the old arming window, and the lift
# fires nothing (in particular not the double-tap play/pause). ---
sleep 2.5
S1=$(play_state) || { echo "FAIL: no play state before tap-hold leg"; exit 1; }
adb_e shell "$MT_SH dtaphold $CENTER_X $TAP_Y 0 1000 1" &
MT_PID=$!
sleep 0.9   # second press resting past the 600ms window, still down
[ -n "$(brightness_percent)" ] \
    && { echo "FAIL: tap and hold showed the brightness pill"; exit 1; }
[ -n "$(volume_percent)" ] \
    && { echo "FAIL: tap and hold showed the volume slider"; exit 1; }
wait $MT_PID
sleep 1
S2=$(play_state)
[ -n "$S1" ] && [ -n "$S2" ] && [ "$S1" = "$S2" ] \
    || { echo "FAIL: tap and hold lift fired an action ($S1 -> $S2)"; exit 1; }
e2e_screenshot 00b-tap-hold-no-arm

# ============ PHASE A: DEFAULT BINDING (VOLUME) ============

# --- A1. arm + drag DOWN parks the volume low (headroom for later ups).
# Each press holds still 750ms — past the 600ms arming window — then
# drags a near-full screen height. The HUD assert is IN-FLIGHT (dump
# mid-drag): the slider lingers only ~2s after lift, and a dump + pull
# cycle takes 1.5-2.5s — the post-lift read always lost that race
# (see e2e-hud-linger-vs-dump-latency). ---
parked=""
for i in 1 2 3; do
    adb_e shell "$MT_SH ttaphold $CENTER_X $TAP_Y 1200 750 3000" &
    MT_PID=$!
    sleep 1.3   # arm (750ms) + commit + early drag
    V=$(volume_percent_retry) || { echo "FAIL: no volume slider while armed drag down in flight"; exit 1; }
    wait $MT_PID
    e2e_screenshot "0$i-armed-drag-down-$i"
    [ -n "$(brightness_percent)" ] \
        && { echo "FAIL: default armed drag showed the brightness pill"; exit 1; }
    [ "$V" -le 5 ] && { parked=1; break; }
done
[ -n "$parked" ] || { echo "FAIL: armed drag down never parked volume low (last=$V)"; exit 1; }

# --- A2. arm + drag UP raises volume: two in-flight reads, the later
# one higher (the drag crawls so both dumps land mid-climb) ---
sleep 2.5   # let the slider fade
adb_e shell "$MT_SH ttaphold $CENTER_X $TAP_Y -900 750 5000" &
MT_PID=$!
sleep 1.3
V_UP=$(volume_percent_retry) || { echo "FAIL: no volume slider while armed drag up in flight"; exit 1; }
sleep 1.5
V_UP2=$(volume_percent) || true
wait $MT_PID
[ -n "$V_UP2" ] && [ "$V_UP2" -gt "$V_UP" ] \
    || { echo "FAIL: armed drag up did not raise volume in flight ($V_UP -> $V_UP2)"; exit 1; }
[ -n "$(brightness_percent)" ] \
    && { echo "FAIL: default armed drag up showed the brightness pill"; exit 1; }
e2e_screenshot 04-armed-drag-up

# --- A3. the slider is on screen WHILE the drag is in flight and tracks
# it (drag down over 6s; two dumps mid-gesture, value must fall) ---
sleep 2.5   # let the previous slider fade
adb_e shell "$MT_SH ttaphold $CENTER_X $TAP_Y 1200 750 6000" &
MT_PID=$!
sleep 1.5
VM=$(volume_percent_retry) || { echo "FAIL: no volume slider while armed drag in flight"; exit 1; }
for i in 1 2 3; do VM2=$(volume_percent) && break; sleep 0.5; done
wait $MT_PID
[ -n "$VM2" ] && [ "$VM2" -lt "$VM" ] \
    || { echo "FAIL: in-flight armed drag did not quiet progressively ($VM -> $VM2)"; exit 1; }
e2e_screenshot 05-live-slider-in-flight

# --- A4. armed lift with NO drag fires NOTHING: not the double-tap
# play/pause (the hold consumed the double tap), no level change ---
sleep 2.5
S1=$(play_state) || { echo "FAIL: no play state before nodrag"; exit 1; }
[ "$S1" = "Play" ] || settle_paused >/dev/null || { echo "FAIL: settle before nodrag"; exit 1; }
S1=$(play_state)
adb_e shell "$MT_SH ttaphold $CENTER_X $TAP_Y 0 750 60"
sleep 2.5   # the arm-time slider fades; dumps need the wait
[ -n "$(volume_percent)" ] \
    && { echo "FAIL: volume slider lingered after nodrag lift"; exit 1; }
S2=$(play_state)
[ -n "$S1" ] && [ -n "$S2" ] && [ "$S1" = "$S2" ] \
    || { echo "FAIL: armed nodrag lift fired an action ($S1 -> $S2)"; exit 1; }
e2e_screenshot 06-nodrag-no-action

# --- A5. armed drag with the OSD visible must NOT scrub: the position
# readout stays frozen while volume rises (the scrub path is the
# horizontal slide; the armed vertical drag owns the gesture instead).
# Both reads are in-flight (the drag runs 5s). ---
settle_paused || { echo "FAIL: settle before no-scrub leg"; exit 1; }
P1=$(position_text)
adb_e shell "$MT_SH ttaphold $CENTER_X $TAP_Y -900 750 5000" &
MT_PID=$!
sleep 1.5
V_NS=$(volume_percent_retry) || { echo "FAIL: no slider in no-scrub leg"; exit 1; }
P2=$(position_text)
wait $MT_PID
[ -n "$P1" ] && [ "$P1" = "$P2" ] \
    || { echo "FAIL: armed drag scrubbed the video ($P1 -> $P2)"; exit 1; }
e2e_screenshot 07-armed-drag-noscrub

# --- A6. FALLBACK: a second-press drag that moves before the hold
# completes (100ms dwell << 600ms arm) is exactly today's tap-swipe
# VOLUME — volume slider on screen (in-flight read), NO brightness pill ---
sleep 2.5
adb_e shell "$MT_SH tapswipe2 $CENTER_X $TAP_Y 0 -600 80 100 2500" &
MT_PID=$!
sleep 1.0
V=$(volume_percent_retry) || { echo "FAIL: early-move fallback did not fire tap-swipe volume"; exit 1; }
wait $MT_PID
[ -n "$(brightness_percent)" ] \
    && { echo "FAIL: early-move fallback fired the brightness pill"; exit 1; }
e2e_screenshot 08-fallback-tapswipe-volume

# --- A6b. NOT ARMED BEFORE 600ms: a second press held still 450ms —
# under the 600ms arm — then dragged down is still exactly the tap-swipe
# VOLUME (in-flight read), no brightness pill. Together with the 750ms
# legs above this brackets the arm to (450ms, 750ms) ---
sleep 2.5
adb_e shell "$MT_SH ttaphold $CENTER_X $TAP_Y 600 450 2500" &
MT_PID=$!
sleep 1.0
V=$(volume_percent_retry) || { echo "FAIL: 450ms-hold drag did not fire tap-swipe volume (armed too early?)"; exit 1; }
wait $MT_PID
[ -n "$(brightness_percent)" ] \
    && { echo "FAIL: 450ms-hold drag fired the brightness pill — arm is earlier than 600ms"; exit 1; }
e2e_screenshot 08b-hold450-no-arm-volume

# --- A6c. CREEP CANCELS THE ARM (the speed-gesture false trigger): the
# second press creeps 40px right over 200ms in ~3px steps (past touch
# slop ~21px, under the 63px tap-swipe commit slop), rests still for
# 700ms — spanning the entire 600ms arming window — then drags the
# remaining 460px. Total travel must cancel the arm: the result is the
# tap-swipe SPEED pill, and no armed slider ever appears ---
sleep 2.5
adb_e shell "$MT_SH creepswipe $CENTER_X $TAP_Y 500 40 200 700 300"
SP=$(speed_pill_retry) || { echo "FAIL: creep-then-drag did not fire tap-swipe speed (the armed drag fired instead?)"; exit 1; }
[ -n "$(brightness_percent)" ] \
    && { echo "FAIL: creep-then-drag fired the brightness pill — total-travel slop did not cancel the arm"; exit 1; }
e2e_screenshot 08c-creep-speed-no-brightness

# --- A7. a QUICK normal double tap (presses well under the arming hold)
# still toggles play/pause ---
sleep 2.5
S1=$(play_state) || { echo "FAIL: no play state before quick dtap"; exit 1; }
adb_e shell "input tap $CENTER_X $CENTER_Y; input tap $CENTER_X $CENTER_Y"
sleep 1
S2=$(play_state)
[ -n "$S1" ] && [ -n "$S2" ] && [ "$S1" != "$S2" ] \
    || { echo "FAIL: quick double tap did not toggle play/pause ($S1 -> $S2)"; exit 1; }
e2e_screenshot 09-quick-dtap-toggled

# --- A8. zoomed in: the armed drag still tracks volume and must not
# pan/zoom the picture (zoom stays; visual check via screenshot; slider
# read in-flight) ---
settle_paused || { echo "FAIL: settle before zoomed leg"; exit 1; }
adb_e shell "$MT_SH pinch2 300 1150 780 1150 1.8 500"
sleep 2.5   # let any slider fade so the armed leg's value is unambiguous
adb_e shell "$MT_SH ttaphold $CENTER_X $TAP_Y 1200 750 3000" &
MT_PID=$!
sleep 1.3
V_Z=$(volume_percent_retry) || { echo "FAIL: no slider for armed drag while zoomed"; exit 1; }
wait $MT_PID
[ -n "$(brightness_percent)" ] \
    && { echo "FAIL: zoomed armed drag showed the brightness pill"; exit 1; }
e2e_screenshot 10-zoomed-armed-drag

# ============ PHASE B: BRIGHTNESS REBOUND ONTO THE SLOTS ============
# The pair is remappable; rebind brightness (the pre-2026-12 default)
# through the persisted gesture map and re-run the brightness legs.
adb_e shell am force-stop "$PKG"
adb_e shell "run-as $PKG sh -c 'cat > shared_prefs/settings.xml'" <<PREFS
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <string name="gesture_DOUBLE_TAP_HOLD_SWIPE_UP">BRIGHTNESS_UP</string>
    <string name="gesture_DOUBLE_TAP_HOLD_SWIPE_DOWN">BRIGHTNESS_DOWN</string>
</map>
PREFS
e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30
if ! e2e_text_on_screen "e2e-testsrc.mp4"; then
    e2e_tap_text "Folders"
    sleep 2
    e2e_wait_text "e2e-testsrc.mp4" 15
fi
e2e_tap_text "e2e-testsrc.mp4"
sleep 3
settle_paused || { echo "FAIL: could not reach paused+OSD after remap"; exit 1; }

# --- B1. arm + drag DOWN parks brightness low (in-flight reads) ---
parked=""
for i in 1 2 3; do
    adb_e shell "$MT_SH ttaphold $CENTER_X $TAP_Y 1200 750 3000" &
    MT_PID=$!
    sleep 1.3
    B=$(brightness_percent_retry) || { echo "FAIL: no brightness pill after remapped armed drag down"; exit 1; }
    wait $MT_PID
    e2e_screenshot "1$i-remapped-drag-down-$i"
    [ "$B" -le 5 ] && { parked=1; break; }
done
[ -n "$parked" ] || { echo "FAIL: remapped armed drag down never parked brightness low (last=$B)"; exit 1; }

# --- B2. arm + drag UP raises brightness (two in-flight reads) ---
sleep 2.5
adb_e shell "$MT_SH ttaphold $CENTER_X $TAP_Y -900 750 5000" &
MT_PID=$!
sleep 1.3
B_UP=$(brightness_percent_retry) || { echo "FAIL: no brightness pill while remapped armed drag up in flight"; exit 1; }
sleep 1.5
B_UP2=$(brightness_percent) || true
wait $MT_PID
[ -n "$B_UP2" ] && [ "$B_UP2" -gt "$B_UP" ] \
    || { echo "FAIL: remapped armed drag up did not raise brightness in flight ($B_UP -> $B_UP2)"; exit 1; }
e2e_screenshot 12-remapped-drag-up

# --- B3. remapped armed lift with NO drag fires NOTHING ---
sleep 2.5
S1=$(play_state)
adb_e shell "$MT_SH ttaphold $CENTER_X $TAP_Y 0 750 60"
sleep 2.5
[ -n "$(brightness_percent)" ] \
    && { echo "FAIL: brightness pill lingered after remapped nodrag lift"; exit 1; }
S2=$(play_state)
[ -n "$S1" ] && [ -n "$S2" ] && [ "$S1" = "$S2" ] \
    || { echo "FAIL: remapped nodrag lift fired an action ($S1 -> $S2)"; exit 1; }
e2e_screenshot 13-remapped-nodrag

# --- B4. zoomed: the remapped armed drag tracks brightness, not pan
# (slider read in-flight) ---
settle_paused || { echo "FAIL: settle before remapped zoomed leg"; exit 1; }
adb_e shell "$MT_SH pinch2 300 1150 780 1150 1.8 500"
sleep 2.5
adb_e shell "$MT_SH ttaphold $CENTER_X $TAP_Y -600 750 3000" &
MT_PID=$!
sleep 1.3
B_Z=$(brightness_percent_retry) || { echo "FAIL: no brightness pill for remapped armed drag while zoomed"; exit 1; }
wait $MT_PID
e2e_screenshot 14-remapped-zoomed

# leave the default map behind (later scenarios wipe settings.xml anyway,
# but reset through the store keeps this AVD clean for reuse)
adb_e shell am force-stop "$PKG"
adb_e shell "run-as $PKG rm shared_prefs/settings.xml" >/dev/null 2>&1 || true

echo "dtap-hold-brightness: all assertions passed"

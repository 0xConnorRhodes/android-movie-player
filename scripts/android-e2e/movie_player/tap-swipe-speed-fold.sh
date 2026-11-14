#!/usr/bin/env bash
# movie_player tap-swipe-speed-fold — the tap-swipe SPEED sweep is fold-aware:
# a swipe across HALF the window width crosses the whole 1x..2x range on an
# UNFOLDED foldable (the inner display is ~2x the cover width, so a
# full-width sweep there would need a thumb-numbing drag), while phone/cover
# widths keep the FULL-width sweep. Verified on the Pixel 9 Pro Fold AVD:
# folded cover 1080x2424 (~443dp) vs unfolded inner 2076x2424 (~790dp).
#
# Needs the real-device-profile fold AVD (two displays, posture support):
#   scripts/bin/android-e2e movie_player tap-swipe-speed-fold \
#       --avd forge-test-movie_player-fold
# On a standard phone AVD (no foldable posture) this scenario skips, so a
# whole-app run stays green. The base sweep behavior on phone widths is
# tap-swipe-speed.sh's job.
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

note() { echo "scenario: $*" >&2; }

PKG="${E2E_PKG:?}"
MT_SH="CLASSPATH=/data/local/tmp/mtinject.dex app_process /system/bin MT"
TAP_Y_FRAC=45   # swipe height, % of display height (clear of OSD chrome)

adb_e shell cmd connectivity airplane-mode enable >/dev/null 2>&1 || true
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
# Clean start: a prior failed run may leave overrides stuck.
adb_e shell wm size reset >/dev/null 2>&1 || true
adb_e shell wm density reset >/dev/null 2>&1 || true

# Skip on non-foldable AVDs (no posture support there).
STATE=$(adb_e shell cmd device_state print-state 2>/dev/null | tr -dc '0-9')
if [ -z "$STATE" ]; then
    note "no foldable posture on this AVD — skipping (run with --avd forge-test-movie_player-fold)"
    exit 0
fi

# --- build + push the multi-pointer injector (same as tap-swipe-speed.sh) ---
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

# --- helpers (same shapes as tap-swipe-speed.sh) ---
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

wm_size() { adb_e shell wm size | tr -dc '0-9x'; }
screen_w() { wm_size | cut -dx -f1; }
screen_h() { wm_size | cut -dx -f2; }

speed_number() { # speed value from the pill or the OSD Speed chip
    e2e_dump | grep -oE 'Speed [0-9.]+x|text="[0-9]+(\.[0-9]+)?x"' | head -1 | grep -oE '[0-9.]+' | head -1
}
speed_retry() {
    local i v
    for i in 1 2 3; do v=$(speed_number) && { echo "$v"; return 0; }; sleep 0.3; done
    return 1
}
between() { # V LO HI — float comparison via awk
    [ "$(awk "BEGIN{print ($1 >= $2 && $1 <= $3)}")" = "1" ]
}

play_state() {
    local i out
    for i in 1 2 3 4 5; do
        out=$(e2e_dump | grep -oE 'content-desc="(Play|Pause)"' | head -1 | cut -d'"' -f2)
        [ -n "$out" ] && { echo "$out"; return 0; }; sleep 1
    done
    return 1
}
osd_visible() { e2e_text_on_screen "Back 30s"; }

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
            adb_e shell input tap 540 1150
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
    return 1
}

# speed 1x — repeat tap-swipe LEFT until the read floors at 1.
park_speed_min() {
    local i v W
    W=$(screen_w)
    for i in 1 2 3 4 5; do
        adb_e shell "$MT_SH tapswipe $((W * 8 / 10)) $(( $(screen_h) * TAP_Y_FRAC / 100 )) -$(( W * 6 / 10 )) 0 150 250"
        v=$(speed_retry) || return 1
        [ "$v" = "1" ] && return 0
    done
    return 1
}

# swipe right across FRACTION of the current window width, read the speed.
# The anchor is the touch-down x, so a swipe across exactly FRACTION of
# the width lands on 1 + FRACTION/sweep — with sweep = width (folded,
# fraction 1/2) that is 1.5x, and with sweep = width/2 (unfolded) it
# clamps at 2x.
swipe_fraction_read() { # FRACTION_PCT — prints the speed after the swipe
    local W H x0 dx v
    W=$(screen_w); H=$(screen_h)
    x0=$((W / 10))
    dx=$((W * $1 / 100))
    adb_e shell "$MT_SH tapswipe $x0 $((H * TAP_Y_FRAC / 100)) $dx 0 150 250"
    speed_retry
}

# --- seed the video + open the player (idempotent across scenarios) ---
adb_e shell mkdir -p /sdcard/sync/vids
VID=/sdcard/sync/vids/e2e-testsrc.mp4
ASSET="$(dirname "${BASH_SOURCE[0]}")/assets/e2e-testsrc.mp4"
if ! adb_e shell "ls $VID" >/dev/null 2>&1; then
    adb_e push "$ASSET" "$VID" >/dev/null
fi

adb_e shell "run-as $PKG rm shared_prefs/settings.xml" >/dev/null 2>&1 || true
# A stale library root whose system-side persisted URI grant died (emulator
# userdata copied between boots) makes the Folders tab list the root as
# silently EMPTY (FolderListing swallows the SecurityException), which
# strands the fixture flow between "fixture visible" and "Add folder".
# Wipe the root so this scenario's own grant flow always runs fresh.
adb_e shell "run-as $PKG rm shared_prefs/movie_library.xml" >/dev/null 2>&1 || true
adb_e shell am force-stop "$PKG"
e2e_launch "$PKG"
tap_exact "Got it" 2>/dev/null || true   # first-run immersive tutorial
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

# ------------------------------------------------------------------ FOLDED
adb_e emu fold
sleep 3
STATE=$(adb_e shell cmd device_state print-state 2>/dev/null | tr -dc '0-9')
[ "$STATE" = "0" ] || { echo "e2e: FAIL — device did not fold (state=${STATE:-none})"; exit 1; }
note "folded: $(wm_size) ($(screen_w)px wide)"
settle_paused || { echo "e2e: FAIL — no paused+OSD state while folded"; exit 1; }

park_speed_min || { echo "FAIL: folded park at 1x"; exit 1; }
sleep 2.5

# Folded = phone width: HALF the width is half the range -> ~1.5x
V=$(swipe_fraction_read 50) || { echo "FAIL: no speed read while folded"; exit 1; }
between "$V" 1.42 1.58 \
    || { echo "FAIL: folded half-width swipe expected ~1.5x, got ${V}x"; exit 1; }
note "folded half-width swipe -> ${V}x (full-width sweep confirmed)"
e2e_screenshot 01-folded-half-width-1half-x

# ------------------------------------------------------------- UNFOLDED
adb_e emu unfold
sleep 3
note "unfolded: $(wm_size) ($(screen_w)px wide)"
settle_paused || { echo "e2e: FAIL — no paused+OSD state after unfold"; exit 1; }

park_speed_min || { echo "FAIL: unfolded park at 1x"; exit 1; }
sleep 2.5

# Unfolded: HALF the (doubled) width = the whole range -> clamps at 2x
V=$(swipe_fraction_read 50) || { echo "FAIL: no speed read while unfolded"; exit 1; }
between "$V" 1.9 2.0 \
    || { echo "FAIL: unfolded half-width swipe expected 2x, got ${V}x (full-width sweep leaking through?)"; exit 1; }
note "unfolded half-width swipe -> ${V}x (half-width sweep confirmed)"
e2e_screenshot 02-unfolded-half-width-2x

# and a QUARTER-width swipe lands mid-range (~1.5x) on the halved sweep
sleep 2.5
park_speed_min >/dev/null || { echo "FAIL: unfolded re-park at 1x"; exit 1; }
sleep 2.5
V=$(swipe_fraction_read 25) || { echo "FAIL: no speed read (quarter swipe)"; exit 1; }
between "$V" 1.42 1.58 \
    || { echo "FAIL: unfolded quarter-width swipe expected ~1.5x, got ${V}x"; exit 1; }
note "unfolded quarter-width swipe -> ${V}x"
e2e_screenshot 03-unfolded-quarter-width-1half-x

adb_e logcat -d -b crash > "$E2E_OUT/crash.log" 2>&1 || true
note "fold-aware sweep verified; left the device unfolded"

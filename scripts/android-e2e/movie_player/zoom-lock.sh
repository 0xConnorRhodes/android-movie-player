#!/usr/bin/env bash
# movie_player zoom-lock — verifies the toolbar zoom lock on a real
# player: the frame-and-lock button shows on the toolbar and toggles
# between "Zoom lock off" and "Zoom lock on"; while locked, a pinch, a
# two-finger pan, a single-finger pan, and the tap-and-hold zoom toggle
# all leave the picture exactly where it was (screenshot region diffs
# of the paused frame), a tap-swipe still adjusts volume, and after
# unlocking a pinch returns the picture to 1x. The helper preamble
# (MT injector build, dump helpers, settle_paused, seeding) is shared
# with gesture-defaults.sh.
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


# ==== zoom-lock scenario steps (preamble above is gesture-defaults') ====
# Screen is 1600x2560 on the api24 AVD; override the 1080-wide defaults.
CENTER_X=800; CENTER_Y=1280; TAP_Y=1280

# Region compare on the video center (away from the status bar and the
# bottom chrome, so the OSD and the lock button's own tint never enter
# the comparison): mean absolute pixel difference of the cropped gray
# frames. A paused video is a static frame, so an unchanged transform
# reads ~0 and any zoom or pan reads large.
region_diff() { # PNG_A PNG_B -> prints mean abs diff
    ffmpeg -v error -i "$1" -i "$2" \
        -filter_complex "[0:v]crop=1200:1200:200:500,format=gray[a];[1:v]crop=1200:1200:200:500,format=gray[b];[a][b]blend=all_mode=difference,format=gray" \
        -f rawvideo - 2>/dev/null | python3 -c '
import sys
data = sys.stdin.buffer.read()
print(sum(data) / max(len(data), 1) if data else 999)'
}
assert_region_same() { # A B LABEL
    local d; d=$(region_diff "$1" "$2")
    echo "region diff $3: $d"
    python3 -c "import sys; sys.exit(0 if float('$d') < 2.0 else 1)" \
        || { echo "FAIL: $3 (region diff $d, expected ~0)"; exit 1; }
}
assert_region_differs() { # A B LABEL
    local d; d=$(region_diff "$1" "$2")
    echo "region diff $3: $d"
    python3 -c "import sys; sys.exit(0 if float('$d') > 5.0 else 1)" \
        || { echo "FAIL: $3 (region diff $d, expected large)"; exit 1; }
}
shot() { adb_e exec-out screencap -p > "$E2E_OUT/$1.png"; }

# --- 0. the toolbar carries the zoom lock button, starting off ---
e2e_text_on_screen "Zoom lock off" \
    || { echo "FAIL: zoom lock button not on the toolbar"; exit 1; }
e2e_screenshot 01-osd-zoom-lock-off
shot flat

# --- 1. pinch in: the picture zooms ---
adb_e shell "$MT_SH pinch2 450 1280 1150 1280 1.8 500"
sleep 1
settle_paused || { echo "FAIL: could not re-settle paused+OSD after pinch"; exit 1; }
shot zoomed
assert_region_differs "$E2E_OUT/flat.png" "$E2E_OUT/zoomed.png" "pinch zoomed the picture"

# --- 2. press the button: lock turns on, transform untouched ---
tap_exact "Zoom lock off"
sleep 0.5
e2e_text_on_screen "Zoom lock on" \
    || { echo "FAIL: button did not switch to Zoom lock on"; exit 1; }
e2e_screenshot 02-zoom-lock-on
shot locked
assert_region_same "$E2E_OUT/zoomed.png" "$E2E_OUT/locked.png" "locking changed nothing"

# --- 3. locked: pinch out, two-finger pan, single-finger pan, and the
#        tap-and-hold zoom toggle all leave the picture alone ---
adb_e shell "$MT_SH pinch2 450 1280 1150 1280 0.5 500"
sleep 0.5
adb_e shell "$MT_SH swipe2 600 1280 1000 1280 400 0 400"
sleep 0.5
adb_e shell input swipe 800 900 800 1700 300
sleep 0.5
adb_e shell input swipe 800 1280 800 1280 800
sleep 0.5
settle_paused || { echo "FAIL: could not re-settle paused+OSD while locked"; exit 1; }
shot locked_after
assert_region_same "$E2E_OUT/locked.png" "$E2E_OUT/locked_after.png" "locked pinch/pan/hold moved the picture"

# --- 4. locked: a tap-swipe still adjusts volume ---
adb_e shell "$MT_SH tapswipe 800 1280 0 -900 150 300"
VUP=$(volume_percent_retry) || { echo "FAIL: no volume pill after locked tap-swipe up"; exit 1; }
echo "volume after tap-swipe up: $VUP%"
sleep 2.5
adb_e shell "$MT_SH tapswipe 800 1280 0 900 150 300"
VDN=$(volume_percent_retry) || { echo "FAIL: no volume pill after locked tap-swipe down"; exit 1; }
echo "volume after tap-swipe down: $VDN%"
[ "$VUP" -gt "$VDN" ] \
    || { echo "FAIL: tap-swipe volume did not track ($VUP -> $VDN)"; exit 1; }

# --- 5. unlock: pinch works again ---
settle_paused || { echo "FAIL: could not re-settle paused+OSD for unlock"; exit 1; }
tap_exact "Zoom lock on"
sleep 0.5
e2e_text_on_screen "Zoom lock off" \
    || { echo "FAIL: button did not switch back to Zoom lock off"; exit 1; }
adb_e shell "$MT_SH pinch2 450 1280 1150 1280 0.5 500"
sleep 1
settle_paused || { echo "FAIL: could not re-settle paused+OSD after unlock pinch"; exit 1; }
shot unlocked_out
assert_region_same "$E2E_OUT/flat.png" "$E2E_OUT/unlocked_out.png" "pinch out after unlock did not return to 1x"
e2e_screenshot 03-unlocked-back-to-flat

echo "ZOOM-LOCK SCENARIO PASS"

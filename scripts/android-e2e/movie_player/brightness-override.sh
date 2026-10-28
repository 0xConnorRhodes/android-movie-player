#!/usr/bin/env bash
# movie_player brightness-override — the player's brightness override must
# only touch the window while it can actually matter:
#
#   1. untouched player (no brightness change) never overrides — the
#      system slider owns the screen even in the foreground
#   2. after a two-finger brightness swipe, the override IS applied while
#      the player is the foreground UI
#   3. entering PiP (button, or HOME while playing) clears it — the system
#      brightness slider owns the floating window (the reported bug)
#   4. hidden to the background (HOME while paused, audio-only case)
#      clears it too
#   5. expanding / returning re-applies the modified value
#
# Deterministic signal: PowerManager's
#   mScreenBrightnessOverrideFromWindowManager  (dumpsys power)
# NaN = no window is overriding display brightness; a float = the top
# visible window's screenBrightness override (ours when the player is up).
# Two-finger input is injected with MT.java (see gesture-defaults.sh).
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

PKG="${E2E_PKG:?}"
MT_SH="CLASSPATH=/data/local/tmp/mtinject.dex app_process /system/bin MT"
VID=/sdcard/sync/vids/e2e-testsrc.mp4
ASSET="$(dirname "${BASH_SOURCE[0]}")/assets/e2e-testsrc.mp4"

adb_e shell cmd connectivity airplane-mode enable >/dev/null 2>&1 || true
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true

fail() { echo "FAIL: $1"; exit 1; }

# --- build + push the multi-pointer injector (from gesture-defaults.sh) ---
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

# override — the PowerManager window-brightness override. Prints "NaN" when
# no window overrides, else the float (e.g. "0.94"). Retry loop: dumpsys
# races the apply/clear by a frame or two on transitions.
#   override <expected> — expected is "NaN" or "set" (any float)
override() { # EXPECTED LABEL
    local want="$1" label="$2" i v
    for i in 1 2 3 4 5 6 7 8 9 10; do
        v=$(adb_e shell "dumpsys power | grep -m1 mScreenBrightnessOverrideFromWindowManager" 2>/dev/null \
            | grep -oE '=.*' | tr -d '=\r')
        if [ "$want" = "NaN" ] && [ "$v" = "NaN" ]; then echo "  ok($label): NaN"; return 0; fi
        if [ "$want" = "set" ] && [ -n "$v" ] && [ "$v" != "NaN" ]; then echo "  ok($label): $v"; return 0; fi
        sleep 1
    done
    echo "  override ($label): wanted $want, last='$v'"; return 1
}

# pip_active — the app's activity window is the system PiP window.
pip_active() {
    adb_e shell dumpsys activity "$PKG" | grep -q "mWindowingMode=pinned"
}

# settle_paused — leave the player PAUSED with the OSD visible (from pip.sh).
settle_paused() {
    local i xml play pb
    tap_exact "Got it" 2>/dev/null || true   # dismiss immersive tutorial
    for i in 1 2 3 4 5 6; do
        xml=$(e2e_dump) || continue
        play=$(echo "$xml" | grep -oE 'content-desc="(Play|Pause)"' | head -1 | cut -d'"' -f2)
        pb=$(echo "$xml" | E2E_PB=1 python3 -c '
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
        if [ -z "$play" ]; then                             # OSD hidden
            adb_e shell input tap 540 1150
            sleep 1.2
        elif [ -n "$pb" ]; then                             # playing — pause it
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
    # fresh install: grant the sync/vids folder through the SAF picker
    e2e_tap_text "Folders"
    e2e_wait_text "Add folder" 15
    tap_exact "Add folder"
    sleep 2
    e2e_wait_text "USE THIS FOLDER" 20
    if ! e2e_text_on_screen "e2e-testsrc.mp4"; then
        sleep 2   # let the picker's entry animation settle
        adb_e shell input swipe 540 1800 540 600 400; sleep 1
        tap_exact "sync" || true; sleep 1.5
        tap_exact "vids" || true; sleep 1.5
        e2e_wait_text "e2e-testsrc.mp4" 15
    fi
    tap_exact "USE THIS FOLDER"
    e2e_wait_text "ALLOW" 10
    tap_exact "ALLOW"
    e2e_wait_text "e2e-testsrc.mp4" 20
fi
tap_exact "e2e-testsrc.mp4"
sleep 3
settle_paused || fail "could not reach paused+OSD state at start"
e2e_screenshot 01-paused-osd

# --- 1. untouched player: no override, even in the foreground ---
override NaN "fresh player" || fail "fresh player overrides brightness (should follow system)"

# --- 2. two-finger swipe up: override applied while foreground ---
adb_e shell "$MT_SH hswipe2 490 1650 590 1650 0 -700 0 -700 700 400"
sleep 1
override set "after swipe" || fail "swipe did not apply brightness override"
e2e_screenshot 02-override-applied

# --- 3. PiP button: floating window must not override ---
tap_exact "Picture in picture" || fail "PiP button not on the bottom toolbar"
sleep 3
pip_active || fail "PiP button did not enter picture-in-picture"
override NaN "in pip" || fail "override still set in PiP (system slider cannot win)"
e2e_screenshot 03-pip-cleared

# --- 4. expand back: modified value re-applies ---
adb_e shell am start -n "$PKG/.MainActivity" >/dev/null
sleep 2.5
pip_active && fail "still pinned after expand"
override set "expanded back" || fail "override not re-applied after expanding from PiP"
settle_paused || fail "player not usable after expanding from PiP"

# --- 5. HOME while playing (auto-PiP): cleared while floating ---
tap_exact "Play" || fail "Play button missing"
sleep 1
adb_e shell input keyevent KEYCODE_HOME
sleep 3
pip_active || fail "HOME while playing did not auto-enter PiP"
override NaN "auto pip" || fail "override still set in auto-PiP"
e2e_screenshot 04-home-autopip-cleared

# --- 6. expand mid-play, pause, then HOME while paused: hidden clears too ---
adb_e shell am start -n "$PKG/.MainActivity" >/dev/null
sleep 2.5
pip_active && fail "still pinned after expand (playing)"
override set "expanded from auto pip" || fail "override not re-applied after auto-PiP expand"
settle_paused || fail "player not usable after expanding mid-play"
adb_e shell input keyevent KEYCODE_HOME
sleep 3
pip_active && fail "HOME while paused entered PiP (should not)"
override NaN "hidden background" || fail "override still set while hidden in background"
e2e_screenshot 05-hidden-cleared

# --- 7. return once more: still remembers the modified value ---
adb_e shell am start -n "$PKG/.MainActivity" >/dev/null
sleep 2.5
override set "returned again" || fail "override lost after returning from background"

echo "PASS: brightness-override"

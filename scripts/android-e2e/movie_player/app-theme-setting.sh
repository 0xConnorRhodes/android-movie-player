#!/usr/bin/env bash
# movie_player app-theme-setting — the Settings Theme row (System / Light /
# Dark). Light and Dark pin the scheme regardless of the system dark mode;
# System follows it; a tap re-themes live without a restart; the pin
# survives a force-stop + relaunch; and the stored pref matches the chip
# at every step (asserted via run-as on the prefs file, never
# screenshots).
#
# Folded and unfolded. Background pixels assert the actual scheme on each
# pass (a dump cannot see colors); status-bar legibility on every
# screenshot. The player is screenshotted once under a pinned LIGHT app
# to prove it still forces dark. Restores: theme back to System, uimode
# auto, wm size/density reset, seeded folder removed.
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

PKG="${E2E_PKG:?}"
VID=/sdcard/sync/vids/e2e-testsrc.mp4
DIR=/sdcard/sync/vids/e2e-theme-dir
ASSET="$(dirname "${BASH_SOURCE[0]}")/assets/e2e-testsrc.mp4"

fail() { echo "FAIL: $*" >&2; exit 1; }

row_center() { # TEXT
    e2e_dump | E2E_TARGET="$1" python3 -c "
import os, re, sys
xml = sys.stdin.read(); target = os.environ['E2E_TARGET']
for node in re.finditer(r'<node [^>]*>', xml):
    t = node.group(0)
    tm = re.search(r'text=\"([^\"]*)\"', t)
    if not tm or tm.group(1) != target:
        continue
    bm = re.search(r'bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"', t)
    if not bm:
        continue
    x1, y1, x2, y2 = map(int, bm.groups())
    if (y1 + y2) // 2 < 1700:
        print((x1 + x2) // 2, (y1 + y2) // 2)
        sys.exit(0)
sys.exit(1)"
}

scroll_and_tap() { # TEXT MAX_SWIPES
    local text="$1" max="$2" i
    for i in $(seq 1 "$max"); do
        if e2e_text_on_screen "$text"; then e2e_tap_text "$text"; return 0; fi
        adb_e shell input swipe 540 1500 540 800 400; sleep 1
    done
    e2e_text_on_screen "$text" && { e2e_tap_text "$text"; return 0; }
    return 1
}

set_night() { # yes|no — flip the system theme and wait until it sticks
    # Verify via dumpsys (exits 0, parsed in full by python): querying
    # `cmd uimode night` piped through grep|head dies silently under
    # pipefail when the service returns non-zero or SIGPIPE lands.
    local want=$1 want_n=1 i mode=""
    [ "$want" = yes ] && want_n=2
    adb_e shell cmd uimode night "$want" >/dev/null 2>&1 || true
    for i in $(seq 1 15); do
        mode=$(adb_e shell dumpsys uimode 2>/dev/null | python3 -c '
import re, sys
m = re.search(r"mNightMode=(\d+)", sys.stdin.read())
print(m.group(1) if m else "")' || true)
        if [ "$mode" = "$want_n" ]; then sleep 2; return 0; fi
        sleep 1
    done
    fail "uimode night never became $want (mNightMode=$mode)"
}

assert_bg() { # PNG X Y light|dark — the pixel is list background
    local rgb r g b lum
    rgb=$(e2e_pixel_rgb "$1" "$2" "$3") || fail "pixel read failed: $1"
    read -r r g b <<< "$rgb"
    lum=$(python3 -c "print(int(0.299*$r + 0.587*$g + 0.114*$b))")
    echo "bg pixel ($1 @ $2,$3): rgb=$rgb lum=$lum want=$4"
    if [ "$4" = light ]; then
        [ "$lum" -gt 200 ] || fail "background not light (lum=$lum)"
    else
        [ "$lum" -lt 60 ] || fail "background not dark (lum=$lum)"
    fi
}

shot() { # NAME X Y MODE — screenshot + status bar + background checks
    e2e_screenshot "$1"
    e2e_assert_status_bar_legible "$E2E_OUT/$1.png" "$1"
    assert_bg "$E2E_OUT/$1.png" "$2" "$3" "$4"
}

read_pref_theme() { # -> stored value ("", LIGHT, DARK, SYSTEM)
    adb_e shell run-as "$PKG" cat shared_prefs/settings.xml \
        > "$E2E_OUT/prefs-dump.xml" 2>/dev/null || true
    E2E_PREFS="$E2E_OUT/prefs-dump.xml" python3 -c '
import os, re
xml = open(os.environ["E2E_PREFS"]).read()
m = re.search(r"name=\"theme_mode\"[^>]*>([^<]*)<", xml)
print(m.group(1) if m else "")'
}

assert_pref() { # EXPECTED
    local got
    got=$(read_pref_theme)
    [ "$got" = "$1" ] || fail "theme_mode pref = '$got', want '$1'"
}

chip_selected() { # NAME
    e2e_dump | E2E_CHIP="$1" python3 -c '
import os, re, sys
xml = sys.stdin.read(); chip = os.environ["E2E_CHIP"]
for node in re.finditer(r"<node [^>]*>", xml):
    t = node.group(0)
    tm = re.search(r"text=\"([^\"]*)\"", t)
    if not tm or tm.group(1) != chip:
        continue
    if re.search(r"selected=\"true\"", t):
        sys.exit(0)
sys.exit(1)'
}

open_settings() {
    e2e_tap_text "Settings"
    e2e_wait_text "Theme" 15 || fail "settings never showed the Theme row"
    e2e_wait_text "Accent color" 10 || fail "settings content incomplete"
}

select_chip() { # NAME — tap until the chip reports selected
    local name=$1 i
    for i in $(seq 1 6); do
        if chip_selected "$name"; then return 0; fi
        if e2e_text_on_screen "$name"; then
            e2e_tap_text "$name"
        else
            adb_e shell input swipe 540 1500 540 800 400
        fi
        sleep 1
    done
    fail "chip never selected: $name"
}

to_folders() {
    adb_e shell input keyevent KEYCODE_BACK; sleep 1.5
    e2e_wait_text "e2e-testsrc.mp4" 15 || fail "never returned to Folders"
}

launch_browser() { # — launch, land on Folders with the seeded rows visible
    adb_e shell am force-stop "$PKG"
    e2e_launch "$PKG"
    e2e_wait_text "Movie Player" 30
    e2e_dismiss_cling
    scroll_and_tap "Folders" 3 || fail "Folders tab missing"
    e2e_wait_text "e2e-testsrc.mp4" 20 || fail "seeded file not listed"
}

relaunch() { # — force-stop + relaunch: the pin must survive a restart
    adb_e shell am force-stop "$PKG"
    e2e_launch "$PKG"
    e2e_wait_text "Movie Player" 30
    e2e_dismiss_cling
    scroll_and_tap "Folders" 3 || fail "Folders tab missing after relaunch"
    e2e_wait_text "e2e-testsrc.mp4" 20 || fail "seeded file not listed after relaunch"
}

exit_player() {
    local i
    for i in 1 2 3 4 5; do
        e2e_text_on_screen "Movie Player" && return 0
        if e2e_text_on_screen "Got it"; then e2e_tap_text "Got it" || true; sleep 1; continue; fi
        adb_e shell input keyevent KEYCODE_BACK; sleep 1.5
    done
    e2e_text_on_screen "Movie Player" || fail "never left the player"
}

wm_size() { adb_e shell wm size 2>/dev/null | tr -dc '0-9x'; }
wait_wm_size() { # WxH
    local i
    for i in $(seq 1 20); do case "$(wm_size)" in *"$1"*) return 0;; esac; sleep 1; done
    fail "wm size never reached $1 (now: $(wm_size))"
}
display_count() { adb_e shell dumpsys SurfaceFlinger --display-id 2>/dev/null | grep -c ':' || true; }

# --- setup ---
adb_e shell wm size reset >/dev/null 2>&1 || true
adb_e shell wm density reset >/dev/null 2>&1 || true
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true

FOLDABLE=""; [ "$(display_count)" -ge 2 ] && FOLDABLE=1
if [ -n "$FOLDABLE" ]; then adb_e emu fold >/dev/null 2>&1 || true; wait_wm_size 1080x2424; fi

adb_e shell mkdir -p "$DIR"
if ! adb_e shell "ls $VID" >/dev/null 2>&1; then adb_e push "$ASSET" "$VID" >/dev/null; fi

set_night no
launch_browser
if ! e2e_wait_text "e2e-testsrc.mp4" 5; then
    e2e_tap_text "Add folder"; sleep 2
    e2e_wait_text "USE THIS FOLDER" 20
    if ! e2e_text_on_screen "e2e-testsrc.mp4"; then
        sleep 2; scroll_and_tap "sync" 5; sleep 1.5; scroll_and_tap "vids" 5; sleep 1.5
        e2e_wait_text "e2e-testsrc.mp4" 15
    fi
    e2e_tap_text "USE THIS FOLDER"; e2e_wait_text "ALLOW" 10; e2e_tap_text "ALLOW"
    e2e_wait_text "e2e-testsrc.mp4" 20
fi

# Play once so the now-playing bar renders under later passes.
c=$(row_center "e2e-testsrc.mp4") || fail "seeded row has no center"
adb_e shell input tap ${c% *} ${c#* }
sleep 4
exit_player
e2e_dismiss_cling

# ============ FOLDED ============

# --- System (the default): follows the live system dark mode ---
open_settings
select_chip "System"
assert_pref "SYSTEM"
e2e_screenshot 00-settings-system-folded
e2e_assert_status_bar_legible "$E2E_OUT/00-settings-system-folded.png" 00-settings-system-folded
to_folders
shot 01-system-follows-light-folded 540 1200 light
set_night yes
shot 02-system-follows-dark-folded 540 1200 dark

# --- Pinned Light: stays light in a dark system, survives relaunch ---
open_settings
select_chip "Light"
assert_pref "LIGHT"
to_folders
shot 03-light-pinned-system-dark-folded 540 1200 light
relaunch
shot 04-light-pinned-relaunch-folded 540 1200 light
# The player still forces its own dark theme under a pinned-light app.
c=$(row_center "e2e-testsrc.mp4") || fail "row center missing"
adb_e shell input tap ${c% *} ${c#* }
sleep 4
e2e_screenshot 05-player-under-pinned-light-folded
e2e_assert_status_bar_legible "$E2E_OUT/05-player-under-pinned-light-folded.png" 05-player-under-pinned-light
assert_bg "$E2E_OUT/05-player-under-pinned-light-folded.png" 540 300 dark
exit_player

# --- Pinned Dark: live re-theme on tap, then pinned in a light system ---
open_settings
set_night no
select_chip "Dark"
assert_pref "DARK"
to_folders
shot 06-dark-live-rettheme-folded 540 1200 dark
relaunch
shot 07-dark-pinned-system-light-folded 540 1200 dark

# ============ UNFOLDED ============
adb_e shell am force-stop "$PKG"
if [ -n "$FOLDABLE" ]; then
    adb_e emu unfold >/dev/null 2>&1 || true; wait_wm_size 2076x2152
else
    adb_e shell wm size 2076x2152; adb_e shell wm density 480; sleep 2
fi
relaunch

open_settings
select_chip "Light"
assert_pref "LIGHT"
e2e_screenshot 08-settings-light-unfolded
e2e_assert_status_bar_legible "$E2E_OUT/08-settings-light-unfolded.png" 08-settings-light-unfolded
to_folders
set_night yes
relaunch
shot 09-light-pinned-unfolded 1038 1300 light

open_settings
select_chip "Dark"
assert_pref "DARK"
to_folders
set_night no
relaunch
shot 10-dark-pinned-unfolded 1038 1300 dark

# --- back to System (also the restore), then fold and reset ---
open_settings
select_chip "System"
assert_pref "SYSTEM"
to_folders
e2e_screenshot 11-system-follows-light-unfolded
e2e_assert_status_bar_legible "$E2E_OUT/11-system-follows-light-unfolded.png" 11-system-follows-light-unfolded
assert_bg "$E2E_OUT/11-system-follows-light-unfolded.png" 1038 1300 light

if [ -n "$FOLDABLE" ]; then adb_e emu fold >/dev/null 2>&1 || true; fi
adb_e shell wm size reset >/dev/null 2>&1 || true
adb_e shell wm density reset >/dev/null 2>&1 || true
adb_e shell cmd uimode night auto >/dev/null 2>&1 || true
adb_e shell rm -rf "$DIR" >/dev/null 2>&1 || true

echo "PASS: app-theme-setting"

#!/usr/bin/env bash
# movie_player browser-theme — the file browser follows the system theme:
# light scheme when the system is in light mode, dark scheme (as before)
# when it is in dark mode. The video player stays dark in both modes.
#
# For each mode, folded and unfolded: screenshots the Folders screen, the
# Recent screen (row + now-playing bar), and in light mode a long-press
# menu, and asserts the Folders background pixels are actually light or
# dark (a dump cannot see colors). Status bar legibility is asserted on
# every browser screenshot, light mode included, via the lib pixel check.
# Theme flips use `cmd uimode night yes|no`; the original mode is not
# known, so the scenario restores `auto` at the end.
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

long_press() { # TEXT
    local c
    c=$(row_center "$1") && adb_e shell input swipe ${c% *} ${c#* } ${c% *} ${c#* } 650
}

tap_retry() { # TEXT [TRIES]
    local text=$1 tries=${2:-10} i c
    for i in $(seq 1 "$tries"); do
        c=$(e2e_node_center "$text" 2>/dev/null) && { adb_e shell input tap $c; return 0; }
        sleep 1
    done
    fail "node never appeared: $text"
}

scroll_and_tap() { # TEXT MAX_SWIPES
    local text="$1" max="$2" i
    for i in $(seq 1 "$max"); do
        if e2e_text_on_screen "$text"; then e2e_tap_text "$text"; return 0; fi
        adb_e shell input swipe 540 1800 540 600 400; sleep 1
    done
    e2e_text_on_screen "$text" && { e2e_tap_text "$text"; return 0; }
    return 1
}

tab_active() { # TEXT
    e2e_dump | E2E_TAB="$1" python3 -c "
import os, sys
import xml.etree.ElementTree as ET
root = ET.fromstring(sys.stdin.read())
tab = os.environ['E2E_TAB']
parents = {c: p for p in root.iter() for c in p}
for el in root.iter():
    if el.get('text') == tab:
        p = el
        while p is not None:
            if p.get('selected') == 'true':
                sys.exit(0)
            p = parents.get(p)
sys.exit(1)"
}

goto_tab() { # TEXT
    local i
    tap_retry "$1" || return 1
    for i in $(seq 1 10); do tab_active "$1" && return 0; sleep 1; done
    fail "tab never activated: $1"
}

wm_size() { adb_e shell wm size 2>/dev/null | tr -dc '0-9x'; }
wait_wm_size() { # WxH
    local i
    for i in $(seq 1 20); do case "$(wm_size)" in *"$1"*) return 0;; esac; sleep 1; done
    fail "wm size never reached $1 (now: $(wm_size))"
}
display_count() { adb_e shell dumpsys SurfaceFlinger --display-id 2>/dev/null | grep -c ':' || true; }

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

# assert_bg PNG X Y light|dark — the pixel at X,Y is list background:
# well below the seeded rows, above the bottom bars.
assert_bg() { # PNG X Y MODE
    local rgb r g b lum
    rgb=$(e2e_pixel_rgb "$1" "$2" "$3") || fail "pixel read failed: $1"
    read -r r g b <<< "$rgb"
    lum=$(python3 -c "print(int(0.299*$r + 0.587*$g + 0.114*$b))")
    echo "bg pixel ($1 @ $2,$3): rgb=$rgb lum=$lum want=$4"
    if [ "$4" = light ]; then
        [ "$lum" -gt 200 ] || fail "background not light in light mode (lum=$lum)"
    else
        [ "$lum" -lt 60 ] || fail "background not dark in dark mode (lum=$lum)"
    fi
}

shot() { # NAME X Y MODE — screenshot + status bar + background checks
    e2e_screenshot "$1"
    e2e_assert_status_bar_legible "$E2E_OUT/$1.png" "$1"
    assert_bg "$E2E_OUT/$1.png" "$2" "$3" "$4"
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

launch_browser() { # — launch, land on Folders with the seeded rows visible
    adb_e shell am force-stop "$PKG"
    e2e_launch "$PKG"
    e2e_wait_text "Movie Player" 30
    e2e_dismiss_cling
    goto_tab "Folders" || exit 1
    e2e_wait_text "e2e-testsrc.mp4" 20 || fail "seeded file not listed"
    e2e_wait_text "e2e-theme-dir" 10 || fail "seeded folder not listed"
}

browser_pass() { # MODE POSTURE BGX BGY PREFIX
    local mode=$1 posture=$2 bgx=$3 bgy=$4 prefix=$5
    launch_browser
    shot "$prefix-folders-$posture" "$bgx" "$bgy" "$mode"
    goto_tab "Recent" || exit 1
    e2e_wait_text "e2e-testsrc.mp4" 20 || fail "recent row missing ($mode $posture)"
    e2e_screenshot "$prefix-recent-$posture"
    e2e_assert_status_bar_legible "$E2E_OUT/$prefix-recent-$posture.png" "$prefix-recent-$posture"
    goto_tab "Folders" || exit 1
    e2e_wait_text "e2e-testsrc.mp4" 20
    if [ "$mode" = light ]; then
        long_press "e2e-testsrc.mp4"
        e2e_wait_text "Rename" 10 || fail "long-press menu did not open ($posture)"
        e2e_assert_text "Delete everywhere"
        e2e_screenshot "$prefix-menu-$posture"
        e2e_assert_status_bar_legible "$E2E_OUT/$prefix-menu-$posture.png" "$prefix-menu-$posture"
        adb_e shell input keyevent KEYCODE_BACK; sleep 1
    fi
}

# --- setup ---
adb_e shell wm size reset >/dev/null 2>&1 || true
adb_e shell wm density reset >/dev/null 2>&1 || true
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true

FOLDABLE=""; [ "$(display_count)" -ge 2 ] && FOLDABLE=1
if [ -n "$FOLDABLE" ]; then adb_e emu fold >/dev/null 2>&1 || true; wait_wm_size 1080x2424; fi

adb_e shell mkdir -p "$DIR"
if ! adb_e shell "ls $VID" >/dev/null 2>&1; then adb_e push "$ASSET" "$VID" >/dev/null; fi

# Start in light mode for the seed/grant flow.
set_night no
adb_e shell am force-stop "$PKG"
e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30
e2e_dismiss_cling
goto_tab "Folders" || exit 1
if ! e2e_wait_text "e2e-testsrc.mp4" 15; then
    e2e_tap_text "Add folder"; sleep 2
    e2e_wait_text "USE THIS FOLDER" 20
    if ! e2e_text_on_screen "e2e-testsrc.mp4"; then
        sleep 2; scroll_and_tap "sync" 5; sleep 1.5; scroll_and_tap "vids" 5; sleep 1.5
        e2e_wait_text "e2e-testsrc.mp4" 15
    fi
    e2e_tap_text "USE THIS FOLDER"; e2e_wait_text "ALLOW" 10; e2e_tap_text "ALLOW"
    e2e_wait_text "e2e-testsrc.mp4" 20
fi

# Play once so Recents has the row and the now-playing bar renders.
c=$(row_center "e2e-testsrc.mp4") || fail "seeded row has no center"
adb_e shell input tap ${c% *} ${c#* }
sleep 4
# The player itself stays dark in light mode: screenshot it as evidence.
e2e_screenshot 00-player-light-folded
exit_player
e2e_dismiss_cling

# --- folded: light, then dark ---
browser_pass light folded 540 1200 01-light
set_night yes
browser_pass dark folded 540 1200 02-dark

# --- unfolded: light, then dark ---
adb_e shell am force-stop "$PKG"
if [ -n "$FOLDABLE" ]; then
    adb_e emu unfold >/dev/null 2>&1 || true; wait_wm_size 2076x2152
else
    adb_e shell wm size 2076x2152; adb_e shell wm density 480; sleep 2
fi
set_night no
browser_pass light unfolded 1038 1300 03-light
set_night yes
browser_pass dark unfolded 1038 1300 04-dark

# --- fold back, restore ---
if [ -n "$FOLDABLE" ]; then adb_e emu fold >/dev/null 2>&1 || true; fi
adb_e shell wm size reset >/dev/null 2>&1 || true
adb_e shell wm density reset >/dev/null 2>&1 || true
adb_e shell cmd uimode night auto >/dev/null 2>&1 || true
adb_e shell rm -rf "$DIR" >/dev/null 2>&1 || true

echo "PASS: browser-theme"

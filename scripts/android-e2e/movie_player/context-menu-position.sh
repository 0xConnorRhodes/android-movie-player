#!/usr/bin/env bash
# movie_player context-menu-position — every long-press item menu in the
# app (Recent, New, Folders file rows, Folders folder rows) opens AT the
# long-press point: the menu's top-left corner sits at the finger, like a
# desktop right-click menu, not centered on the row. A press near the
# right edge clamps: the menu shifts only enough to stay fully on screen.
#
# Assertions read the popup window's bounds from the uiautomator dump
# (while a menu is open the dump is the popup window only, so the
# highest node's bounds ARE the menu bounds). Press points are chosen off-center so
# the old centered placement fails these checks. Folded leg first, then
# an unfolded leg (real posture on a foldable AVD, wm-size override on a
# phone AVD — same pattern as folders-rename.sh).
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

PKG="${E2E_PKG:?}"
VID=/sdcard/sync/vids/e2e-testsrc.mp4
DIR=/sdcard/sync/vids/e2e-menu-dir
ASSET="$(dirname "${BASH_SOURCE[0]}")/assets/e2e-testsrc.mp4"
TOL=36   # px; the menu is placed exactly, this only absorbs dump rounding

adb_e shell cmd connectivity airplane-mode enable >/dev/null 2>&1 || true
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
adb_e shell wm size reset >/dev/null 2>&1 || true
adb_e shell wm density reset >/dev/null 2>&1 || true

fail() { echo "FAIL: $*" >&2; exit 1; }

screen_w() { adb_e shell wm size | grep -oE '[0-9]+' | head -1; }

# row_bounds TEXT — "x1 y1 x2 y2" of the row containing the exact-text
# node: its widest short ancestor (the clickable row / wrapping box).
row_bounds() { # TEXT
    e2e_dump | E2E_TARGET="$1" python3 -c "
import os, sys
import xml.etree.ElementTree as ET
root = ET.fromstring(sys.stdin.read())
target = os.environ['E2E_TARGET']
parents = {c: p for p in root.iter() for c in p}
def bounds(el):
    b = el.get('bounds') or ''
    import re
    m = re.match(r'\[(\d+),(\d+)\]\[(\d+),(\d+)\]', b)
    return tuple(map(int, m.groups())) if m else None
for el in root.iter():
    if el.get('text') != target:
        continue
    tb = bounds(el)
    if tb and (tb[1] + tb[3]) // 2 >= 1700:
        continue   # now-playing bar copy of the title, not the list row
    best = tb
    p = parents.get(el)
    while p is not None:
        pb = bounds(p)
        if pb and pb[2] - pb[0] >= 600 and 30 <= pb[3] - pb[1] <= 300:
            best = pb
        p = parents.get(p)
    if best:
        print(*best); sys.exit(0)
sys.exit(1)"
}

PRESS_X=0; PRESS_Y=0
# stable_row_bounds TEXT — row bounds unchanged across two dumps 1s
# apart, so a press never aims at a row still settling after a pager
# swipe or a menu dismissal.
stable_row_bounds() { # TEXT
    local prev="" cur="" i
    for i in 1 2 3 4 5; do
        cur=$(row_bounds "$1") || return 1
        [ "$cur" = "$prev" ] && { echo "$cur"; return 0; }
        prev="$cur"; sleep 1
    done
    echo "$cur"
}
# press_at TEXT DX DY — long-press at (row left + DX, row top + DY)
press_at() { # TEXT DX DY
    local b x1 y1 x2 y2
    b=$(stable_row_bounds "$1") || fail "row not found: $1"
    read -r x1 y1 x2 y2 <<< "$b"
    PRESS_X=$((x1 + $2)); PRESS_Y=$((y1 + $3))
    adb_e shell input swipe "$PRESS_X" "$PRESS_Y" "$PRESS_X" "$PRESS_Y" 650
}
# press_at_right TEXT DY — long-press near the row's right edge
press_at_right() { # TEXT DY
    local b x1 y1 x2 y2
    b=$(stable_row_bounds "$1") || fail "row not found: $1"
    read -r x1 y1 x2 y2 <<< "$b"
    PRESS_X=$((x2 - 20)); PRESS_Y=$((y1 + $2))
    adb_e shell input swipe "$PRESS_X" "$PRESS_Y" "$PRESS_X" "$PRESS_Y" 650
}

# menu_bounds ITEM_TEXT — "x1 y1 x2 y2" of the open menu (see header).
# While a menu is open the dump is the popup window only: the highest
# node below <hierarchy> is the popup window's content root and its
# bounds ARE the menu bounds. (An earlier version read the target
# item's bounds instead, which is only right when the target is the
# first item — the folder menu's "Delete folder everywhere" is the second.)
menu_bounds() { # ITEM_TEXT
    e2e_dump | E2E_TARGET="$1" python3 -c "
import os, re, sys
import xml.etree.ElementTree as ET
root = ET.fromstring(sys.stdin.read())
target = os.environ['E2E_TARGET']
def bounds(el):
    m = re.match(r'\[(\d+),(\d+)\]\[(\d+),(\d+)\]', el.get('bounds') or '')
    return tuple(map(int, m.groups())) if m else None
parents = {c: p for p in root.iter() for c in p}
for el in root.iter():
    if el.get('text') != target:
        continue
    chain = []
    p = parents.get(el)
    while p is not None and p is not root:
        chain.append(p); p = parents.get(p)
    if chain:
        wb = bounds(chain[-1])
        if wb and wb[2] - wb[0] < 2000 and wb[3] - wb[1] < 2000:
            print(*wb); sys.exit(0)
    p = parents.get(el)
    while p is not None:
        if p.get('clickable') == 'true':
            pb = bounds(p)
            print(pb[0], pb[1] - 22, pb[2], pb[3]); sys.exit(0)
        p = parents.get(p)
sys.exit(1)"
}

assert_menu_at_press() { # ITEM_TEXT LABEL
    local b x1 y1 x2 y2
    b=$(menu_bounds "$1") || fail "menu bounds not found ($2)"
    read -r x1 y1 x2 y2 <<< "$b"
    echo "menu ($2): [$x1,$y1][$x2,$y2] press=($PRESS_X,$PRESS_Y)"
    [ $((x1 - PRESS_X)) -ge -$TOL ] && [ $((x1 - PRESS_X)) -le $TOL ] ||
        fail "menu left $x1 != press x $PRESS_X ($2)"
    [ $((y1 - PRESS_Y)) -ge -$TOL ] && [ $((y1 - PRESS_Y)) -le $TOL ] ||
        fail "menu top $y1 != press y $PRESS_Y ($2)"
}

# assert_menu_clamped ITEM_TEXT — press was near the right edge: menu is
# fully on screen, right edge at the screen edge, shifted left of press.
assert_menu_clamped() { # ITEM_TEXT LABEL
    local b x1 y1 x2 y2 w
    b=$(menu_bounds "$1") || fail "menu bounds not found ($2)"
    read -r x1 y1 x2 y2 <<< "$b"
    w=$(screen_w)
    echo "menu ($2): [$x1,$y1][$x2,$y2] press=($PRESS_X,$PRESS_Y) screenW=$w"
    [ "$x1" -ge 0 ] || fail "menu off left edge ($2)"
    [ "$x2" -le "$w" ] || fail "menu off right edge: $x2 > $w ($2)"
    [ $((w - x2)) -le $TOL ] || fail "menu not clamped to right edge: right=$x2 w=$w ($2)"
    [ "$x1" -lt $((PRESS_X - 100)) ] || fail "menu did not shift left of press ($2)"
}

dismiss_menu() { # ITEM_TEXT
    adb_e shell input keyevent KEYCODE_BACK
    sleep 1
    e2e_text_on_screen "$1" && { adb_e shell input keyevent KEYCODE_BACK; sleep 1; }
    e2e_text_on_screen "$1" && fail "menu did not dismiss: $1"
    return 0
}

tap_retry() { # TEXT [TRIES]
    local text=$1 tries=${2:-10} i c
    for i in $(seq 1 "$tries"); do
        c=$(e2e_node_center "$text" 2>/dev/null) && { adb_e shell input tap $c; return 0; }
        sleep 1
    done
    fail "node never appeared: $text"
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

scroll_and_tap() { # TEXT MAX_SWIPES
    local text="$1" max="$2" i
    for i in $(seq 1 "$max"); do
        if e2e_text_on_screen "$text"; then e2e_tap_text "$text"; return 0; fi
        adb_e shell input swipe 540 1800 540 600 400; sleep 1
    done
    e2e_text_on_screen "$text" && { e2e_tap_text "$text"; return 0; }
    return 1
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
FOLDABLE=""; [ "$(display_count)" -ge 2 ] && FOLDABLE=1
if [ -n "$FOLDABLE" ]; then adb_e emu fold >/dev/null 2>&1 || true; wait_wm_size 1080x2424; fi

# --- seed: video + an (empty) folder, grant, one play so Recents has it ---
adb_e shell mkdir -p /sdcard/sync/vids "$DIR"
if ! adb_e shell "ls $VID" >/dev/null 2>&1; then adb_e push "$ASSET" "$VID" >/dev/null; fi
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
# play once -> Recents entry (tap the row's center via its bounds)
b=$(stable_row_bounds "e2e-testsrc.mp4"); read -r x1 y1 x2 y2 <<< "$b"
adb_e shell input tap $(((x1 + x2) / 2)) $(((y1 + y2) / 2))
sleep 4
exit_player
e2e_dismiss_cling

check_tab() { # TAB ROW ITEM LABEL SHOT
    goto_tab "$1" || exit 1
    e2e_wait_text "$2" 20 || fail "row not on $1 tab: $2"
    press_at "$2" 100 18
    e2e_wait_text "$3" 10
    e2e_text_on_screen "$3" || fail "menu did not open on $1 tab"
    assert_menu_at_press "$3" "$4"
    e2e_screenshot "$5"
    dismiss_menu "$3"
}

# --- folded: every screen's menu at the press point ---
check_tab "Recent" "e2e-testsrc.mp4" "Remove from Recents" "recent folded" 01-recent-folded
check_tab "New" "e2e-testsrc.mp4" "Delete file" "new folded" 02-new-folded
check_tab "Folders" "e2e-testsrc.mp4" "Rename" "folders file folded" 03-folders-file-folded
check_tab "Folders" "e2e-menu-dir" "Delete folder everywhere" "folders folder folded" 04-folders-folder-folded

# --- folded: press near the right edge clamps fully on screen ---
goto_tab "Recent" || exit 1
e2e_wait_text "e2e-testsrc.mp4" 20
press_at_right "e2e-testsrc.mp4" 18
e2e_wait_text "Remove from Recents" 10 || fail "menu did not open (right edge)"
assert_menu_clamped "Remove from Recents" "recent right-edge"
e2e_screenshot 05-recent-right-edge
dismiss_menu "Remove from Recents"

# --- unfolded: same checks on the wide screen ---
adb_e shell am force-stop "$PKG"
if [ -n "$FOLDABLE" ]; then
    adb_e emu unfold >/dev/null 2>&1 || true; wait_wm_size 2076x2152
else
    adb_e shell wm size 2076x2152; adb_e shell wm density 480; sleep 2
fi
e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30
e2e_dismiss_cling
check_tab "Recent" "e2e-testsrc.mp4" "Remove from Recents" "recent unfolded" 06-recent-unfolded
check_tab "New" "e2e-testsrc.mp4" "Delete file" "new unfolded" 07-new-unfolded
check_tab "Folders" "e2e-testsrc.mp4" "Rename" "folders file unfolded" 08-folders-file-unfolded

# --- restore ---
adb_e shell wm size reset >/dev/null 2>&1 || true
adb_e shell wm density reset >/dev/null 2>&1 || true
if [ -n "$FOLDABLE" ]; then adb_e emu fold >/dev/null 2>&1 || true; fi
adb_e shell rm -rf "$DIR" >/dev/null 2>&1 || true
echo "PASS: context-menu-position"

#!/usr/bin/env bash
# movie_player mark-played — long-press a part-watched video in the Folders
# browser, tap "Mark played" in the menu, and the row updates in place to
# the played (grayed) state: no "Resume at" hint and the empty-folder
# dimming, exactly like a video played to the end (played-gray). No
# confirmation dialog. The state survives a restart.
#
# Fixtures under mark_show/: 01-long.mp4 and 02-long.mp4 (240s each).
# Legs:
#   1 partway   02 played a few seconds and paused -> "Resume at" hint,
#               full strength (the before state)
#   2 menu      long-press 02 -> menu shows Rename, Mark played, Delete file
#   3 marked    tap Mark played -> menu gone, no dialog, 02 has no hint and
#               is dimmed against 01; 01 untouched
#   4 restart   force-stop + relaunch -> 02 still finished
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

PKG="${E2E_PKG:?}"
SHOW=/sdcard/sync/vids/mark_show
ASSETS="$(dirname "${BASH_SOURCE[0]}")/assets"

fail() { echo "FAIL: $*"; exit 1; }
trap 'adb_e logcat -d -v threadtime > "$E2E_OUT/logcat.txt" 2>/dev/null || true' EXIT

row_hint() {
    e2e_dump | E2E_NAME="$1" python3 -c '
import os, re, sys
nodes = []
for m in re.finditer(r"<node [^>]*>", sys.stdin.read()):
    tag = m.group(0)
    t = re.search(r"text=\"([^\"]*)\"", tag)
    b = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", tag)
    if t and b:
        x1, y1, x2, y2 = map(int, b.groups())
        nodes.append((t.group(1), y1, y2))
name = os.environ["E2E_NAME"]
titles = sorted((y1, y2) for t, y1, y2 in nodes if t == name)
if not titles:
    sys.exit("row not on screen: " + name)
_, y2 = titles[0]
print(next((t for t, h1, _ in nodes if t.startswith("Resume at") and y2 - 6 <= h1 <= y2 + 90), ""))' \
        || return 1
}

wait_hint() {
    local t="${2:-25}" i h
    for i in $(seq 1 "$t"); do
        h=$(row_hint "$1") || return 1
        [ -n "$h" ] && { echo "$h"; return 0; }
        sleep 1
    done
    return 1
}

assert_hint() {
    local h
    h=$(row_hint "$1") || fail "row not on screen: $1"
    if [ "${2:-}" = empty ]; then
        [ -z "$h" ] || fail "'$1' is marked played but shows: $h"
        echo "ok: '$1' has no resume hint"
    else
        [ -n "$h" ] || fail "'$1' lost its resume hint"
        echo "ok: '$1' -> $h"
    fi
}

shot() {
    e2e_screenshot "$1"
    e2e_dump > "$E2E_OUT/$1.xml" || true
    e2e_assert_status_bar_legible "$E2E_OUT/$1.png" "$1" || fail "status bar not legible ($1)"
    SHOT="$1"
}

ink() {
    local b
    b=$(e2e_dump | E2E_TARGET="$1" python3 -c '
import os, re, sys
best = None
for m in re.finditer(r"<node [^>]*>", sys.stdin.read()):
    tag = m.group(0)
    t = re.search(r"text=\"([^\"]*)\"", tag)
    d = re.search(r"content-desc=\"([^\"]*)\"", tag)
    if os.environ["E2E_TARGET"] not in (t and t.group(1), d and d.group(1)):
        continue
    b = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", tag)
    if b and (best is None or int(b.group(2)) < best[1]):
        best = list(map(int, b.groups()))
if best is None:
    sys.exit("node not on screen: " + os.environ["E2E_TARGET"])
print(*best)') || fail "node not on screen: $1"
    e2e_ink_contrast "$E2E_OUT/$SHOT.png" $b
}

assert_dimmed() {
    local a b
    a=$(ink "$1"); b=$(ink "$2")
    [ "$b" -ge 60 ] || fail "reference '$2' ink too faint to compare against: $b"
    [ $((a * 100)) -le $((b * 80)) ] || fail "'$1' is not dimmed: ink $a vs '$2' ink $b"
    echo "ok: '$1' ink $a <= 0.8 x '$2' ink $b"
}

row_center() {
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

long_press() {
    local c
    c=$(row_center "$1") || fail "row not found for long-press: $1"
    adb_e shell input swipe ${c% *} ${c#* } ${c% *} ${c#* } 650
    sleep 1
}

tap_retry() {
    local text=$1 tries=${2:-10} i c
    for i in $(seq 1 "$tries"); do
        c=$(e2e_node_center "$text" 2>/dev/null) && { adb_e shell input tap $c; return 0; }
        sleep 1
    done
    fail "node never appeared: $text"
}

open_show() {
    adb_e shell am force-stop "$PKG"
    e2e_launch "$PKG"
    e2e_wait_text "Movie Player" 30
    e2e_dismiss_cling
    e2e_tap_text "Folders"
    e2e_wait_text "mark_show" 15 || fail "sync/vids root not listed"
    e2e_tap_text "mark_show"
    e2e_wait_text "01-long.mp4" 15 || fail "mark_show did not open"
}

back_to_list() {
    local i
    for i in 1 2 3 4 5; do
        if e2e_text_on_screen "01-long.mp4"; then e2e_dismiss_cling; return 0; fi
        if e2e_text_on_screen "Got it"; then e2e_tap_text "Got it" || true; sleep 1; continue; fi
        adb_e shell input keyevent KEYCODE_BACK
        sleep 1.5
    done
    fail "never left the player"
}

# --- setup -----------------------------------------------------------------
adb_e shell cmd connectivity airplane-mode enable >/dev/null 2>&1 || true
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
adb_e shell wm size reset >/dev/null 2>&1 || true
adb_e shell wm density reset >/dev/null 2>&1 || true
e2e_set_night no

adb_e shell mkdir -p "$SHOW"
adb_e push "$ASSETS/e2e-testsrc.mp4" "$SHOW/01-long.mp4" >/dev/null
adb_e push "$ASSETS/e2e-testsrc.mp4" "$SHOW/02-long.mp4" >/dev/null

adb_e shell am force-stop "$PKG"
e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30
e2e_dismiss_cling
e2e_tap_text "Folders"
sleep 2
if ! e2e_text_on_screen "mark_show"; then
    e2e_wait_text "Add folder" 15
    e2e_tap_text "Add folder"
    sleep 2
    e2e_wait_text "USE THIS FOLDER" 20 || fail "folder picker did not open"
    if ! e2e_text_on_screen "mark_show"; then
        e2e_scroll_to_text "sync" 6 || fail "picker lists no 'sync'"
        e2e_tap_text "sync"; sleep 1.5
        e2e_scroll_to_text "vids" 6 || fail "picker lists no 'vids'"
        e2e_tap_text "vids"; sleep 1.5
        e2e_wait_text "mark_show" 15
    fi
    e2e_tap_text "USE THIS FOLDER"
    e2e_wait_text "ALLOW" 10
    e2e_tap_text "ALLOW"
    e2e_wait_text "mark_show" 20
fi

# --- leg 1: partway ---------------------------------------------------------
open_show
e2e_tap_text "02-long.mp4" || fail "row not tappable: 02-long.mp4"
e2e_session_wait PLAYING 20 || fail "02 never started playing"
back_to_list
wait_hint "02-long.mp4" 25 >/dev/null || fail "02 never showed a resume hint while playing"
e2e_tap_desc "Pause" || fail "mini player has no Pause button"
e2e_session_wait PAUSED 10 || fail "02 did not pause"
shot 01-partway
assert_hint "02-long.mp4"
assert_hint "01-long.mp4" empty

# --- legs 2+3: menu, then marked -------------------------------------------
long_press "02-long.mp4"
e2e_wait_text "Mark played" 10 || fail "long-press menu has no 'Mark played'"
e2e_assert_text "Rename"
e2e_assert_text "Delete file"
shot 02-menu
tap_retry "Mark played" || exit 1
sleep 1
# No confirmation dialog: the list itself is back, with the row updated.
e2e_text_on_screen "permanently deletes" && fail "a confirmation dialog appeared"
shot 03-marked
assert_hint "02-long.mp4" empty
assert_hint "01-long.mp4" empty
assert_dimmed "02-long.mp4" "01-long.mp4"
assert_dimmed "Select 02-long.mp4" "Select 01-long.mp4"

# --- leg 4: restart ---------------------------------------------------------
open_show
shot 04-marked-after-restart
assert_hint "02-long.mp4" empty
assert_dimmed "02-long.mp4" "01-long.mp4"

echo "OK: 'Mark played' in the folder long-press menu grays the row in place with no dialog, and the state survives a restart"

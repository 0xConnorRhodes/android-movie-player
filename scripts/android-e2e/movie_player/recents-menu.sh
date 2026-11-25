#!/usr/bin/env bash
# movie_player recents-menu — long-press on the Recent tab opens a context
# sheet with multiple options (Remove from Recents, Delete file) instead of
# the bare remove dialog. Delete file removes the underlying file from
# storage exactly like the Files tab does; the New tab gets long-press
# delete with the same confirm dialog. Dump-based assertions + screenshots
# at each step.
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

PKG="${E2E_PKG:?}"
VID=/sdcard/sync/vids/e2e-testsrc.mp4
ASSET="$(dirname "${BASH_SOURCE[0]}")/assets/e2e-testsrc.mp4"

adb_e shell cmd connectivity airplane-mode enable >/dev/null 2>&1 || true
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true

# row_center TEXT — center of the TEXT node in the list area (above the
# now-playing bar). The bar also renders the media title, so bare text
# checks can't tell a list row from the bar (cost run 4).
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

tap_row() { # TEXT — tap the list row for TEXT
    local c
    c=$(row_center "$1") && adb_e shell input tap $c
}

wait_row_gone() { # TEXT [TIMEOUT_S]
    local text=$1 t=${2:-15} i
    for i in $(seq 1 "$t"); do
        row_center "$text" >/dev/null 2>&1 || return 0
        sleep 1
    done
    return 1
}

# long_press TEXT — same-coords swipe = long press on the exact-text row;
# the press point is kept in LP_X/LP_Y so callers can assert the menu
# opened at the finger (see context-menu-position.sh for the full matrix)
LP_X=0; LP_Y=0
long_press() { # TEXT
    local c
    c=$(row_center "$1") || return 1
    LP_X=${c% *}; LP_Y=${c#* }
    adb_e shell input swipe "$LP_X" "$LP_Y" "$LP_X" "$LP_Y" 650
}

# tap_retry TEXT — poll for the node, then tap. Overlays (sheets, dialogs)
# animate in; a dump taken mid-animation comes back empty and a plain
# e2e_tap_text would silently no-op (source of the first run's failure).
tap_retry() { # TEXT [TRIES]
    local text=$1 tries=${2:-10} i c
    for i in $(seq 1 "$tries"); do
        c=$(e2e_node_center "$text" 2>/dev/null) && {
            adb_e shell input tap $c
            return 0
        }
        sleep 1
    done
    echo "FAIL: node never appeared: $text" >&2
    return 1
}

# exit_player — back to the home screen. Two traps on the way out:
# the immersive cling (pops on the player's first edge-to-edge draw on a
# pristine pooled AVD — BACK does not dismiss it, only "Got it" does), and
# visible OSD controls eating the first BACK (first hides them, second
# exits). Loop: dismiss cling if present, else BACK, never counting presses.
exit_player() {
    local i
    for i in 1 2 3 4 5; do
        e2e_text_on_screen "Movie Player" && return 0
        if e2e_text_on_screen "Got it"; then
            e2e_tap_text "Got it" || true
            sleep 1
            continue
        fi
        adb_e shell input keyevent KEYCODE_BACK
        sleep 1.5
    done
    e2e_text_on_screen "Movie Player" && return 0
    echo "FAIL: never left the player" >&2
    return 1
}

# tab_active TEXT — true when the bottom-nav item TEXT is selected. BACK from
# the player lands on whatever tab started playback, so every tab switch
# must be verified before acting on the new page. The selected flag sits on
# the nav item container (empty text); the label is a descendant.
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

# goto_tab TEXT — tap the nav item and wait for it to be selected
goto_tab() { # TEXT
    local i
    tap_retry "$1" || return 1
    for i in $(seq 1 10); do
        tab_active "$1" && return 0
        sleep 1
    done
    echo "FAIL: tab never activated: $1" >&2
    return 1
}

# wait_gone TEXT — poll until SUBSTRING no longer on screen
wait_gone() { # TEXT [TIMEOUT_S]
    local text=$1 t=${2:-15} i
    for i in $(seq 1 "$t"); do
        e2e_text_on_screen "$text" || return 0
        sleep 1
    done
    return 1
}

# scroll_and_tap TEXT MAX_SWIPES — scroll until TEXT visible, then tap
scroll_and_tap() {
    local text="$1" max="$2" i
    for i in $(seq 1 "$max"); do
        if e2e_text_on_screen "$text"; then e2e_tap_text "$text"; return 0; fi
        adb_e shell input swipe 540 1800 540 600 400
        sleep 1
    done
    e2e_text_on_screen "$text" && { e2e_tap_text "$text"; return 0; }
    return 1
}

# --- seed the video + grant the folder if needed (idempotent) ---
adb_e shell mkdir -p /sdcard/sync/vids
if ! adb_e shell "ls $VID" >/dev/null 2>&1; then
    adb_e push "$ASSET" "$VID" >/dev/null
fi

adb_e shell am force-stop "$PKG"
e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30

# Always approach via the Folders tab — the Recent list loads async, so a
# one-shot filename check there races (cost the second run).
e2e_tap_text "Folders"
sleep 2
if ! e2e_wait_text "e2e-testsrc.mp4" 15; then
    # no SAF grant yet: grant sync/vids through the picker (see
    # gesture-defaults.sh for why the picker path varies)
    e2e_tap_text "Add folder"
    sleep 2
    e2e_wait_text "USE THIS FOLDER" 20
    if ! e2e_text_on_screen "e2e-testsrc.mp4"; then
        sleep 2   # picker entry animation
        scroll_and_tap "sync" 5
        sleep 1.5
        scroll_and_tap "vids" 5
        sleep 1.5
        e2e_wait_text "e2e-testsrc.mp4" 15
    fi
    e2e_tap_text "USE THIS FOLDER"
    e2e_wait_text "ALLOW" 10
    e2e_tap_text "ALLOW"
    e2e_wait_text "e2e-testsrc.mp4" 20
fi

# --- 1. play the file once so it lands in Recents ---
tap_row "e2e-testsrc.mp4" || { echo "FAIL: could not tap file row"; exit 1; }
sleep 4
exit_player
e2e_dismiss_cling   # player's first immersive entry pops the cling
goto_tab "Recent" || exit 1
e2e_wait_text "e2e-testsrc.mp4" 20
e2e_screenshot 01-recents-entry

# --- 2. long-press opens the context menu with both options, at the finger ---
long_press "e2e-testsrc.mp4"
e2e_wait_text "Remove from Recents" 10
e2e_assert_text "Delete file"
# while the menu is the dumped window, its root bounds are the menu's:
# top-left must sit at the press point (LP_X/LP_Y), not centered
e2e_dump | LP_X=$LP_X LP_Y=$LP_Y python3 -c "
import os, re, sys
xml = sys.stdin.read()
root = re.search(r'<node [^>]*>', xml)
b = re.search(r'bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"', root.group(0))
x1, y1, x2, y2 = map(int, b.groups())
px, py = int(os.environ['LP_X']), int(os.environ['LP_Y'])
# at the press point, clamped only enough to stay fully on screen:
# the row-center press overflows on the right (menu is 605 wide), so
# the expected left is the clamp, the expected top is the press y
ex = min(px, 1080 - (x2 - x1))
print(f'menu root: [{x1},{y1}][{x2},{y2}] press=({px},{py}) expected left={ex}')
sys.exit(0 if abs(x1 - ex) <= 36 and abs(y1 - py) <= 36 else 1)" || { echo "FAIL: menu not at press point"; exit 1; }
e2e_screenshot 02-sheet

# --- 3. Remove from Recents drops the entry, keeps the file ---
tap_retry "Remove from Recents" || exit 1
if ! wait_row_gone "e2e-testsrc.mp4"; then
    echo "FAIL: entry still listed after Remove from Recents"; exit 1
fi
adb_e shell "ls $VID" >/dev/null 2>&1 || { echo "FAIL: remove deleted the file"; exit 1; }
e2e_screenshot 03-after-remove

# --- 4. New tab long-press offers delete (same dialog), Cancel keeps it ---
goto_tab "Folders" || exit 1
e2e_wait_text "e2e-testsrc.mp4" 15
tap_row "e2e-testsrc.mp4" || { echo "FAIL: could not re-tap file row"; exit 1; }
sleep 4
exit_player
e2e_dismiss_cling
goto_tab "Recent" || exit 1
e2e_wait_text "e2e-testsrc.mp4" 20
goto_tab "New" || exit 1
e2e_wait_text "e2e-testsrc.mp4" 20
long_press "e2e-testsrc.mp4"
e2e_wait_text "Delete file" 10
e2e_screenshot 04-new-tab-menu
tap_retry "Delete file" || exit 1
e2e_wait_text "permanently deletes" 10
e2e_screenshot 04b-new-tab-delete-dialog
tap_retry "Cancel" || exit 1
wait_gone "permanently deletes" 10 || { echo "FAIL: dialog stayed after Cancel"; exit 1; }
sleep 1
adb_e shell "ls $VID" >/dev/null 2>&1 || { echo "FAIL: cancel deleted the file"; exit 1; }

# --- 5. Delete file from the sheet removes entry AND file ---
goto_tab "Recent" || exit 1
e2e_wait_text "e2e-testsrc.mp4" 20
long_press "e2e-testsrc.mp4"
e2e_wait_text "Remove from Recents" 10
e2e_screenshot 05-menu-again
tap_retry "Delete file" || exit 1
e2e_wait_text "permanently deletes" 10
e2e_screenshot 06-delete-confirm
tap_retry "Delete" || exit 1
if ! wait_row_gone "e2e-testsrc.mp4" 20; then
    echo "FAIL: entry still listed after delete"; exit 1
fi
if adb_e shell "ls $VID" >/dev/null 2>&1; then
    echo "FAIL: file still on disk after delete"; exit 1
fi
e2e_screenshot 07-after-delete

# restore the asset so sibling scenarios (and re-runs) stay green
adb_e push "$ASSET" "$VID" >/dev/null
echo "PASS: recents-menu"

#!/usr/bin/env bash
# movie_player folders-rename — long-press in the Folders tab opens the
# fold-out menu (Rename + Delete everywhere) on both folder and file rows; Rename
# rewrites the name on disk (SAF) and the list reflects it immediately.
# Rename dialog modeled on the Notes app: extension stripped from the
# editable field and shown as a fixed suffix. Screenshots folded + unfolded.
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

PKG="${E2E_PKG:?}"
VID=/sdcard/sync/vids/e2e-testsrc.mp4
DIR=/sdcard/sync/vids/e2e-rename-dir
ASSET="$(dirname "${BASH_SOURCE[0]}")/assets/e2e-testsrc.mp4"

row_center() { # TEXT — center of the exact-text node in the list area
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

long_press() { # TEXT — same-coords swipe = long press on the exact-text row
    local c
    c=$(row_center "$1") && adb_e shell input swipe ${c% *} ${c#* } ${c% *} ${c#* } 650
}

tap_retry() { # TEXT [TRIES] — poll for the node, then tap (overlays animate in)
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

wait_gone() { # TEXT [TIMEOUT_S]
    local text=$1 t=${2:-15} i
    for i in $(seq 1 "$t"); do
        e2e_text_on_screen "$text" || return 0
        sleep 1
    done
    return 1
}

scroll_and_tap() { # TEXT MAX_SWIPES — scroll until TEXT visible, then tap
    local text="$1" max="$2" i
    for i in $(seq 1 "$max"); do
        if e2e_text_on_screen "$text"; then e2e_tap_text "$text"; return 0; fi
        adb_e shell input swipe 540 1800 540 600 400
        sleep 1
    done
    e2e_text_on_screen "$text" && { e2e_tap_text "$text"; return 0; }
    return 1
}

dismiss_cling() { e2e_dismiss_cling; }   # shared primitive from lib.sh

tab_active() { # TEXT — selected flag sits on the nav item container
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
    for i in $(seq 1 10); do
        tab_active "$1" && return 0
        sleep 1
    done
    echo "FAIL: tab never activated: $1" >&2
    return 1
}

append_to_field() { # TEXT_IN_FIELD CHARS — focus the field, cursor to end, type
    tap_retry "$1" || return 1
    adb_e shell input keyevent 123   # KEYCODE_MOVE_END
    adb_e shell input text "$2"
}

wm_size() { # — current size, normalized like "1080x2424"
    adb_e shell wm size 2>/dev/null | tr -dc '0-9x'
}

wait_wm_size() { # WxH TIMEOUT_S — wait until the posture change lands
    local want="$1" t=${2:-20} i sz
    for i in $(seq 1 "$t"); do
        sz=$(wm_size)
        case "$sz" in *"$want"*) return 0;; esac
        sleep 1
    done
    echo "FAIL: wm size never reached $want (now: $(wm_size))" >&2
    return 1
}

cover_shot() { # NAME — screenshot the fold cover display (1080x2424); plain
    # screencap grabs display 0, which is black/stale while folded (see the
    # foldables notes in the android-dev skill).
    local did
    did=$(adb_e shell dumpsys SurfaceFlinger --display-id 2>/dev/null | python3 -c '
import re, sys
for line in sys.stdin:
    if "1080x2424" in line:
        m = re.search(r"(\d{10,})", line)
        if m:
            print(m.group(1)); sys.exit(0)
sys.exit(1)
' 2>/dev/null) || did=""
    if [ -n "$did" ]; then
        adb_e shell "screencap -d $did -p /sdcard/e2e_cover.png"
        adb_e pull /sdcard/e2e_cover.png "$E2E_OUT/$1.png" >/dev/null
        adb_e shell rm -f /sdcard/e2e_cover.png
    else
        echo "scenario: could not find cover display id — plain screenshot" >&2
        e2e_screenshot "$1"
    fi
}

# reset any size override a previous crashed run left on the AVD
adb_e shell wm size reset >/dev/null 2>&1 || true
adb_e shell wm density reset >/dev/null 2>&1 || true
# restore names a previous crashed run may have left renamed
adb_e shell "mv /sdcard/sync/vids/e2e-testsrcx.mp4 $VID" >/dev/null 2>&1 || true
adb_e shell "mv /sdcard/sync/vids/e2e-rename-dir2 $DIR" >/dev/null 2>&1 || true

# Foldable AVD (fold pool): pin FOLDED posture for the main flow so the
# primary pass exercises the cover display, then cycle unfold→fold later.
# Detection: foldables expose TWO displays (cmd device_state print-state
# prints a state on flat AVDs too — the phone pool is 1080x2340 and must
# not take this branch).
display_count() {
    adb_e shell dumpsys SurfaceFlinger --display-id 2>/dev/null | grep -c ':' || true
}
FOLDABLE=""
if [ "$(display_count)" -ge 2 ]; then FOLDABLE=1; fi
if [ -n "$FOLDABLE" ]; then
    adb_e emu fold >/dev/null 2>&1 || true
    wait_wm_size 1080x2424 20
fi

adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true

# --- seed: one video + one (empty) folder in the granted root ---
adb_e shell mkdir -p "$DIR"
if ! adb_e shell "ls $VID" >/dev/null 2>&1; then
    adb_e push "$ASSET" "$VID" >/dev/null
fi

adb_e shell am force-stop "$PKG"
e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30
dismiss_cling   # first edge-to-edge launch on a pristine AVD pops the cling

goto_tab "Folders" || exit 1
if ! e2e_wait_text "e2e-testsrc.mp4" 15; then
    # no SAF grant yet: grant sync/vids through the picker (see gesture-defaults.sh)
    e2e_tap_text "Add folder"
    sleep 2
    e2e_wait_text "USE THIS FOLDER" 20
    if ! e2e_text_on_screen "e2e-testsrc.mp4"; then
        sleep 2
        e2e_tap_text "sync" || { sleep 1.5; scroll_and_tap "sync" 5; }
        sleep 1.5
        e2e_tap_text "vids" || { sleep 1.5; scroll_and_tap "vids" 5; }
        sleep 1.5
        e2e_wait_text "e2e-testsrc.mp4" 15
    fi
    e2e_tap_text "USE THIS FOLDER"
    e2e_wait_text "ALLOW" 10
    e2e_tap_text "ALLOW"
    e2e_wait_text "e2e-testsrc.mp4" 20
fi
e2e_wait_text "e2e-rename-dir" 10

# --- 1. file long-press: fold-out menu with Rename + Delete everywhere ---
long_press "e2e-testsrc.mp4"
e2e_wait_text "Rename" 10
e2e_assert_text "Delete everywhere"
e2e_screenshot 01-file-menu-folded

# --- 2. rename dialog: prefilled base, fixed .mp4 suffix ---
tap_retry "Rename" || exit 1
e2e_wait_text "Rename file" 10
e2e_screenshot 02-rename-dialog-folded

# --- 3. append 'x' → rename lands on disk + row updates ---
append_to_field "e2e-testsrc" "x" || exit 1
tap_retry "Rename" || exit 1
e2e_wait_text "e2e-testsrcx.mp4" 20 || { echo "FAIL: renamed file not listed"; exit 1; }
adb_e shell "ls /sdcard/sync/vids/e2e-testsrcx.mp4" >/dev/null 2>&1 || { echo "FAIL: new name not on disk"; exit 1; }
adb_e shell "ls $VID" >/dev/null 2>&1 && { echo "FAIL: old name still on disk"; exit 1; }
e2e_screenshot 03-file-renamed-folded

# --- 4. folder long-press: same menu, Delete folder everywhere label ---
long_press "e2e-rename-dir"
e2e_wait_text "Rename" 10
e2e_assert_text "Delete folder everywhere"
e2e_screenshot 04-folder-menu-folded

# --- 5. rename the folder on disk ---
tap_retry "Rename" || exit 1
e2e_wait_text "Rename folder" 10
append_to_field "e2e-rename-dir" "2" || exit 1
tap_retry "Rename" || exit 1
e2e_wait_text "e2e-rename-dir2" 20 || { echo "FAIL: renamed folder not listed"; exit 1; }
adb_e shell "ls -d /sdcard/sync/vids/e2e-rename-dir2" >/dev/null 2>&1 || { echo "FAIL: new folder name not on disk"; exit 1; }
e2e_screenshot 05-folder-renamed-folded

# --- 6. Cancel leaves the name untouched ---
long_press "e2e-rename-dir2"
e2e_wait_text "Rename" 10
tap_retry "Rename" || exit 1
e2e_wait_text "Rename folder" 10
tap_retry "Cancel" || exit 1
wait_gone "Rename folder" 10 || { echo "FAIL: dialog stayed after Cancel"; exit 1; }
sleep 1
e2e_text_on_screen "e2e-rename-dir2" || { echo "FAIL: row vanished after cancel"; exit 1; }
adb_e shell "ls -d /sdcard/sync/vids/e2e-rename-dir2" >/dev/null 2>&1 || { echo "FAIL: cancel touched disk"; exit 1; }
e2e_screenshot 06-after-cancel-folded

# --- 7. unfolded posture: menu + dialog render correctly on the inner screen ---
# Foldable: real posture change (emu unfold). Phone AVD: wm-size override
# (same approach as empty-folder-gray).
adb_e shell am force-stop "$PKG"
if [ -n "$FOLDABLE" ]; then
    adb_e emu unfold >/dev/null 2>&1 || true
    wait_wm_size 2076x2152 20
else
    adb_e shell wm size 2076x2152
    adb_e shell wm density 480
    sleep 2
fi
e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30
dismiss_cling
goto_tab "Folders" || exit 1
e2e_wait_text "e2e-testsrcx.mp4" 20
long_press "e2e-testsrcx.mp4"
e2e_wait_text "Rename" 10
e2e_assert_text "Delete everywhere"
e2e_screenshot 07-file-menu-unfolded
tap_retry "Rename" || exit 1
e2e_wait_text "Rename file" 10
e2e_screenshot 08-rename-dialog-unfolded
tap_retry "Cancel" || exit 1
wait_gone "Rename file" 10

# --- 8. fold back and re-check (foldable only): the list survives the
# unfold→fold cycle and renders on the cover display ---
if [ -n "$FOLDABLE" ]; then
    adb_e shell am force-stop "$PKG"
    adb_e emu fold >/dev/null 2>&1 || true
    wait_wm_size 1080x2424 20
    e2e_launch "$PKG"
    e2e_wait_text "Movie Player" 30
    dismiss_cling
    goto_tab "Folders" || exit 1
    e2e_wait_text "e2e-testsrcx.mp4" 20
    e2e_screenshot 09-folded-cover-list
    # one more full cycle — inset/menu bugs are stateful across folds
    adb_e shell am force-stop "$PKG"
    adb_e emu unfold >/dev/null 2>&1; sleep 3
    adb_e emu fold >/dev/null 2>&1; sleep 3
    e2e_launch "$PKG"
    e2e_wait_text "Movie Player" 30
    dismiss_cling
    goto_tab "Folders" || exit 1
    e2e_wait_text "e2e-testsrcx.mp4" 20
    long_press "e2e-testsrcx.mp4"
    e2e_wait_text "Rename" 10
    cover_shot 10-folded-cover-menu
    adb_e shell input keyevent 4   # BACK closes the fold-out menu
    wait_gone "Delete everywhere" 10 || true
else
    adb_e shell wm size reset >/dev/null 2>&1 || true
    adb_e shell wm density reset >/dev/null 2>&1 || true
fi

# --- restore: names back + size overrides off ---
adb_e shell "mv /sdcard/sync/vids/e2e-testsrcx.mp4 $VID" >/dev/null 2>&1
adb_e shell "mv /sdcard/sync/vids/e2e-rename-dir2 $DIR" >/dev/null 2>&1
adb_e shell wm size reset >/dev/null 2>&1 || true
adb_e shell wm density reset >/dev/null 2>&1 || true

echo "PASS: folders-rename"

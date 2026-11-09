#!/usr/bin/env bash
# movie_player empty-folder-gray — the Folders tab must still list empty
# subfolders (they open to the normal empty state), but render them grayed
# out: translucent folder icon, dimmed name — visibly quieter than a folder
# with content. Screenshots the list (portrait + unfolded) so a human judges
# the gray level, and taps the empty folder to prove it is not a dead row.
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

PKG="${E2E_PKG:?}"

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

scroll_and_tap() { # TEXT MAX_SWIPES — scroll until TEXT is visible, tap it
    local text="$1" max="$2" i
    for i in $(seq 1 "$max"); do
        if e2e_text_on_screen "$text"; then tap_exact "$text"; return 0; fi
        adb_e shell input swipe 540 1800 540 600 400
        sleep 1
    done
    e2e_text_on_screen "$text" && { tap_exact "$text"; return 0; }
    return 1
}

# reset any size override a previous crashed run left on the AVD
adb_e shell wm size reset >/dev/null 2>&1 || true
adb_e shell wm density reset >/dev/null 2>&1 || true

adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true

# --- seed: grant root (vids) holds an empty subfolder and one with a video ---
VID=/sdcard/sync/vids/e2e-testsrc.mp4
ASSET="$(dirname "${BASH_SOURCE[0]}")/assets/e2e-testsrc.mp4"
adb_e shell mkdir -p /sdcard/sync/vids/empty_show /sdcard/sync/vids/full_show
if ! adb_e shell "ls $VID" >/dev/null 2>&1; then
    adb_e push "$ASSET" "$VID" >/dev/null
fi
if ! adb_e shell "ls /sdcard/sync/vids/full_show/e2e-testsrc.mp4" >/dev/null 2>&1; then
    adb_e push "$ASSET" /sdcard/sync/vids/full_show/e2e-testsrc.mp4 >/dev/null
fi

adb_e shell am force-stop "$PKG"
e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30

e2e_tap_text "Folders"
sleep 2
if ! e2e_text_on_screen "empty_show"; then
    # fresh install: grant the sync/vids folder through the SAF picker
    # (same flow as gesture-defaults.sh; see the notes there)
    e2e_wait_text "Add folder" 15
    tap_exact "Add folder"
    sleep 2
    e2e_wait_text "USE THIS FOLDER" 20
    if ! e2e_text_on_screen "empty_show"; then
        sleep 2
        scroll_and_tap "sync" 5
        sleep 1.5
        scroll_and_tap "vids" 5
        sleep 1.5
        e2e_wait_text "empty_show" 15
    fi
    tap_exact "USE THIS FOLDER"
    e2e_wait_text "ALLOW" 10
    tap_exact "ALLOW"
    e2e_wait_text "empty_show" 20
fi

e2e_assert_text "empty_show"
e2e_assert_text "full_show"
sleep 1
e2e_screenshot 01-folder-list-empty-grayed

# --- the grayed row is still tappable: opens the normal empty state ---
tap_exact "empty_show"
e2e_wait_text "No media files in this folder" 15
e2e_screenshot 02-empty-folder-opened
adb_e shell input keyevent 4   # back to the list
sleep 1.5

# --- unfolded form factor: activity recreates, re-navigate to Folders ---
adb_e shell wm size 2076x2152
adb_e shell wm density 480
sleep 3
e2e_wait_text "Movie Player" 15
e2e_tap_text "Folders"
sleep 2
e2e_assert_text "empty_show"
e2e_assert_text "full_show"
sleep 1
e2e_screenshot 03-folder-list-unfolded
tap_exact "empty_show"
e2e_wait_text "No media files in this folder" 15
e2e_screenshot 04-empty-folder-opened-unfolded

# restore the AVD for the next run
adb_e shell wm size reset
adb_e shell wm density reset

echo "OK: empty folder listed grayed, still opens; screenshots in artifact dir"

#!/usr/bin/env bash
# movie_player folder-refresh — a folder created on disk while the app
# is running appears in the Folders tab without restarting the app
# (cache-first list + background refresh on entering the section), and
# re-entering the section with no disk changes does NOT rescan: the
# FolderRefresh logcat line reports scanned=false (the cheap stamp
# check proved the cached listing current). Same-process proof: the
# app pid never changes across the whole scenario.
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

PKG="${E2E_PKG:?}"
VID=/sdcard/sync/vids/e2e-testsrc.mp4
ASSET="$(dirname "${BASH_SOURCE[0]}")/assets/e2e-testsrc.mp4"
DIRA=/sdcard/sync/vids/e2e-refresh-alpha
DIRB=/sdcard/sync/vids/e2e-refresh-beta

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

display_count() {
    adb_e shell dumpsys SurfaceFlinger --display-id 2>/dev/null | grep -c ':' || true
}

# reset any size override a previous crashed run left on the AVD
adb_e shell wm size reset >/dev/null 2>&1 || true
adb_e shell wm density reset >/dev/null 2>&1 || true
# clean leftovers from a previous crashed run of this scenario
adb_e shell "rm -rf $DIRA $DIRB" >/dev/null 2>&1 || true

# Foldable AVD (fold pool): pin FOLDED posture for the main flow, then
# cycle to unfolded for the second leg (same approach as folders-rename).
FOLDABLE=""
if [ "$(display_count)" -ge 2 ]; then FOLDABLE=1; fi
if [ -n "$FOLDABLE" ]; then
    adb_e emu fold >/dev/null 2>&1 || true
    wait_wm_size 1080x2424 20
fi

adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true

# --- seed: the stock video + folder alpha (with a video) in the root ---
if ! adb_e shell "ls $VID" >/dev/null 2>&1; then
    adb_e push "$ASSET" "$VID" >/dev/null
fi
adb_e shell "mkdir -p $DIRA && cp $VID $DIRA/"

adb_e shell am force-stop "$PKG"
e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30
e2e_dismiss_cling

goto_tab "Folders" || exit 1
if ! e2e_wait_text "e2e-refresh-alpha" 15; then
    # no SAF grant yet: grant sync/vids through the picker (see folders-rename)
    e2e_tap_text "Add folder"
    sleep 2
    e2e_wait_text "USE THIS FOLDER" 20
    if ! e2e_text_on_screen "e2e-refresh-alpha"; then
        sleep 2
        e2e_tap_text "sync" || { sleep 1.5; scroll_and_tap "sync" 5; }
        sleep 1.5
        e2e_tap_text "vids" || { sleep 1.5; scroll_and_tap "vids" 5; }
        sleep 1.5
        e2e_wait_text "e2e-refresh-alpha" 15
    fi
    e2e_tap_text "USE THIS FOLDER"
    e2e_wait_text "ALLOW" 10
    e2e_tap_text "ALLOW"
    e2e_wait_text "e2e-refresh-alpha" 20
fi

PID1=$(adb_e shell pidof "$PKG" | tr -d '\r')
[ -n "$PID1" ] || { echo "FAIL: app pid not found after launch"; exit 1; }

# --- 1. create folder beta on disk while the app runs, re-enter the
#        Folders section, and it appears — same process, no restart ---
adb_e shell "mkdir -p $DIRB && cp $VID $DIRB/"
goto_tab "Recent" || exit 1
goto_tab "Folders" || exit 1
e2e_wait_text "e2e-refresh-beta" 20 || {
    echo "FAIL: folder created on disk never appeared without a restart"
    exit 1
}
e2e_screenshot 01-beta-appeared-folded

PID2=$(adb_e shell pidof "$PKG" | tr -d '\r')
[ "$PID1" = "$PID2" ] || {
    echo "FAIL: app process changed ($PID1 -> $PID2); the list was fixed by a restart, not a refresh"
    exit 1
}

# --- 2. unchanged case: re-enter with no disk changes; the refresh
#        must be the cheap stamp check only (scanned=false) ---
adb_e logcat -c >/dev/null 2>&1 || true
goto_tab "Recent" || exit 1
goto_tab "Folders" || exit 1
sleep 3
LOGS=$(adb_e logcat -d -s FolderRefresh 2>/dev/null || true)
echo "$LOGS" | grep -q "scanned=false" || {
    echo "FAIL: no scanned=false FolderRefresh line after an unchanged re-entry"
    echo "$LOGS"
    exit 1
}
echo "$LOGS" | grep -q "scanned=true" && {
    echo "FAIL: an unchanged re-entry ran the full scan"
    echo "$LOGS"
    exit 1
}
e2e_screenshot 02-unchanged-no-rescan-folded

# --- 3. unfolded posture: relaunch (cold start renders the persisted
#        cache) and both folders list on the inner screen ---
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
e2e_dismiss_cling
goto_tab "Folders" || exit 1
e2e_wait_text "e2e-refresh-alpha" 20
e2e_wait_text "e2e-refresh-beta" 20
e2e_screenshot 03-both-folders-unfolded

# --- restore ---
adb_e shell "rm -rf $DIRA $DIRB" >/dev/null 2>&1 || true
adb_e shell wm size reset >/dev/null 2>&1 || true
adb_e shell wm density reset >/dev/null 2>&1 || true

echo "PASS: folder-refresh"

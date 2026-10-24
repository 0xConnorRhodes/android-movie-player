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

# long_press TEXT — same-coords swipe = long press on the exact-text node
long_press() { # TEXT
    local c
    c=$(e2e_node_center "$1") && adb_e shell input swipe ${c% *} ${c#* } ${c% *} ${c#* } 650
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
e2e_tap_text "e2e-testsrc.mp4"
sleep 4
adb_e shell input keyevent KEYCODE_BACK
e2e_wait_text "e2e-testsrc.mp4" 20
e2e_screenshot 01-recents-entry

# --- 2. long-press opens the context sheet with both options ---
long_press "e2e-testsrc.mp4"
e2e_wait_text "Remove from Recents" 10
e2e_assert_text "Delete file"
e2e_screenshot 02-sheet

# --- 3. Remove from Recents drops the entry, keeps the file ---
tap_retry "Remove from Recents" || exit 1
if ! wait_gone "e2e-testsrc.mp4"; then
    echo "FAIL: entry still listed after Remove from Recents"; exit 1
fi
adb_e shell "ls $VID" >/dev/null 2>&1 || { echo "FAIL: remove deleted the file"; exit 1; }
e2e_screenshot 03-after-remove

# --- 4. New tab long-press offers delete (same dialog), Cancel keeps it ---
e2e_tap_text "Folders"
e2e_wait_text "e2e-testsrc.mp4" 15
e2e_tap_text "e2e-testsrc.mp4"
sleep 4
adb_e shell input keyevent KEYCODE_BACK
e2e_wait_text "e2e-testsrc.mp4" 20
e2e_tap_text "New"
e2e_wait_text "e2e-testsrc.mp4" 20
long_press "e2e-testsrc.mp4"
e2e_wait_text "permanently deletes" 10
e2e_screenshot 04-new-tab-delete-dialog
tap_retry "Cancel" || exit 1
sleep 1
adb_e shell "ls $VID" >/dev/null 2>&1 || { echo "FAIL: cancel deleted the file"; exit 1; }

# --- 5. Delete file from the sheet removes entry AND file ---
e2e_tap_text "Recent"
e2e_wait_text "e2e-testsrc.mp4" 20
long_press "e2e-testsrc.mp4"
e2e_wait_text "Remove from Recents" 10
e2e_screenshot 05-sheet-again
tap_retry "Delete file" || exit 1
e2e_wait_text "permanently deletes" 10
e2e_screenshot 06-delete-confirm
tap_retry "Delete" || exit 1
if ! wait_gone "e2e-testsrc.mp4" 20; then
    echo "FAIL: entry still listed after delete"; exit 1
fi
if adb_e shell "ls $VID" >/dev/null 2>&1; then
    echo "FAIL: file still on disk after delete"; exit 1
fi
e2e_screenshot 07-after-delete

# restore the asset so sibling scenarios (and re-runs) stay green
adb_e push "$ASSET" "$VID" >/dev/null
echo "PASS: recents-menu"

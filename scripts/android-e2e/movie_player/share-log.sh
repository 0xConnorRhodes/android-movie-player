#!/usr/bin/env bash
# movie_player share-log — the Settings "Share log" entry end to end
# (rungs 3-5).
#
#   A. Fresh state (pm clear), logging never enabled: tapping Share log
#      shows the plain "No log file yet" message in place, the screen
#      stays on Settings, and no share sheet opens.
#   B. Logging on, a video played (the app itself writes the "play"
#      event): tapping Share log opens the system share sheet with the
#      events file attached (the sheet shows events.jsonl); backing out
#      returns to Settings untouched.
#   C. Folded posture (wm size 1080x2340 on the fold AVD, which boots
#      unfolded at 2076x2152): the Settings page lays out with the Share
#      log row intact at the narrow width.
#
# The share sheet's real target check (Agent Messenger receives the
# file) needs the phone, where Agent Messenger is installed; on the
# pooled AVD this scenario proves the sheet opens and carries the file.
#
# Fixture under share_log_show/: 01-long.mp4, generated with ffmpeg
# (the repo carries no binary fixtures). The events file is never
# written by the scenario: the app's own play event must produce it.
#
#   scripts/bin/android-e2e movie_player share-log
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

PKG="${E2E_PKG:?}"
SHOW=/sdcard/sync/vids/share_log_show
VID=/sdcard/sync/vids/share_log_show/01-long.mp4

note() { echo "scenario: $*" >&2; }
fail() { echo "FAIL: $*" >&2; e2e_dump > "$E2E_OUT/fail-dump.xml" 2>/dev/null || true; e2e_screenshot "fail-screen" || true; exit 1; }
trap 'adb_e logcat -d -v threadtime > "$E2E_OUT/logcat.txt" 2>/dev/null || true' EXIT

shot() {
    e2e_screenshot "$1"
    e2e_dump > "$E2E_OUT/$1.xml" || true
    e2e_assert_status_bar_legible "$E2E_OUT/$1.png" "$1" || fail "status bar not legible ($1)"
    SHOT="$1"
}

# The switch of the row whose label is $1: a checkable node on the
# right half of the screen whose vertical band overlaps the label's.
# Prints "x y checked" or nothing.
settings_switch() { # LABEL
    e2e_dump | E2E_TARGET="$1" python3 -c '
import os, re, sys
xml = sys.stdin.read(); target = os.environ["E2E_TARGET"]
band = None
for node in re.finditer(r"<node [^>]*>", xml):
    tag = node.group(0)
    tm = re.search(r"text=\"([^\"]*)\"", tag)
    if not tm or tm.group(1) != target: continue
    bm = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", tag)
    if bm: band = (int(bm.group(2)), int(bm.group(4))); break
if band is None: sys.exit(0)
for node in re.finditer(r"<node [^>]*>", xml):
    tag = node.group(0)
    if "checkable=\"true\"" not in tag: continue
    bm = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", tag)
    if not bm: continue
    x1, y1, x2, y2 = map(int, bm.groups())
    if x1 < 500: continue
    overlap = min(y2, band[1]) - max(y1, band[0])
    if overlap >= 20:
        x = (x1 + x2) // 2
        y = (y1 + y2) // 2
        ck = re.search(r"checked=\"([^\"]*)\"", tag)
        print(x, y, ck.group(1) if ck else "?"); sys.exit(0)
sys.exit(0)'
}

# Tap the switch of the LABEL row until the persisted pref carries
# VALUE (ground truth via run-as, like adb-import).
set_switch() { # LABEL VALUE_KEY VALUE
    local label="$1" key="$2" want="$3" i n c
    for i in $(seq 1 5); do
        if pref_has "$key" "$want"; then return 0; fi
        n=$(settings_switch "$label") || n=""
        if [ -n "$n" ]; then
            c=$(echo "$n" | cut -d' ' -f1,2)
            adb_e shell input swipe $c $c 250
        fi
        sleep 1
    done
    pref_has "$key" "$want" || fail "switch never reached $key=$want"
}

pref_has() { # VALUE_KEY VALUE — grep the app's settings.xml
    # SharedPreferences stores booleans as attributes:
    # <boolean name="logging_enabled" value="true" />
    adb_e shell "run-as $PKG cat shared_prefs/settings.xml" 2>/dev/null |
        grep -q "name=\"$1\"[^>]*value=\"$2\""
}

back_to_list() {
    local i
    for i in 1 2 3 4 5; do
        if e2e_text_on_screen "01-long.mp4"; then e2e_dismiss_cling; return 0; fi
        if e2e_text_on_screen "Got it"; then e2e_tap_text "Got it" || true; sleep 1; continue; fi
        adb_e shell input keyevent KEYCODE_BACK; sleep 1.5
    done
    fail "never left the player"
}

open_settings() {
    e2e_tap_desc "Settings" || e2e_tap_text "Settings"
    e2e_wait_text "Theme" 15 || fail "settings never showed the Theme row"
}

# Leave whatever surface is up and stand on the app root (the browser
# listing, whose Settings gear opens the page). After an activity
# recreation (wm size change) the app relands on the same root.
to_root() {
    local i
    for i in 1 2 3 4 5 6; do
        if e2e_text_on_screen "Got it"; then e2e_tap_text "Got it" || true; sleep 1; continue; fi
        if e2e_text_on_screen "share_log_show"; then e2e_dismiss_cling; return 0; fi
        adb_e shell input keyevent KEYCODE_BACK; sleep 1.5
    done
    fail "never reached the app root"
}

to_folders() {
    local i
    for i in $(seq 1 6); do
        e2e_text_on_screen "share_log_show" && e2e_dismiss_cling && return 0
        if e2e_text_on_screen "Got it"; then e2e_tap_text "Got it" || true; sleep 1; continue; fi
        adb_e shell input keyevent KEYCODE_BACK; sleep 1.5
    done
    fail "never returned to the folder list"
}

# --- setup -------------------------------------------------------------------
adb_e shell cmd connectivity airplane-mode enable >/dev/null 2>&1 || true
adb_e shell pm clear "$PKG" >/dev/null 2>&1 || fail "pm clear failed"
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
adb_e shell wm size reset >/dev/null 2>&1 || true
adb_e shell wm density reset >/dev/null 2>&1 || true
e2e_set_night no

adb_e shell mkdir -p "$(dirname "$VID")"
SHOW_LOCAL="$E2E_OUT/01-long.mp4"
if [ ! -f "$SHOW_LOCAL" ]; then
    note "generating 01-long.mp4 (ffmpeg)"
    ffmpeg -y -loglevel error -f lavfi -i "testsrc2=size=1280x720:rate=30:duration=90" \
        -f lavfi -i "sine=frequency=440:duration=90" \
        -c:v libx264 -preset veryfast -pix_fmt yuv420p -c:a aac -shortest "$SHOW_LOCAL"
fi
if ! adb_e shell "ls $VID" >/dev/null 2>&1; then
    adb_e push "$SHOW_LOCAL" "$VID" >/dev/null
fi

e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30
e2e_dismiss_cling
e2e_tap_text "Folders"
sleep 2
if ! e2e_text_on_screen "share_log_show"; then
    e2e_wait_text "Add folder" 15
    e2e_tap_text "Add folder"
    sleep 2
    e2e_wait_text "USE THIS FOLDER" 20 || fail "folder picker did not open"
    if ! e2e_text_on_screen "share_log_show"; then
        e2e_scroll_to_text "sync" 6 || fail "picker lists no 'sync'"
        e2e_tap_text "sync"; sleep 1.5
        e2e_scroll_to_text "vids" 6 || fail "picker lists no 'vids'"
        e2e_tap_text "vids"; sleep 1.5
        e2e_wait_text "share_log_show" 15
    fi
    e2e_tap_text "USE THIS FOLDER"
    e2e_wait_text "ALLOW" 10
    e2e_tap_text "ALLOW"
    e2e_wait_text "share_log_show" 20
fi

# --- leg A: nothing recorded yet ----------------------------------------------
open_settings
e2e_scroll_to_text "Share log" 15 || fail "Share log row missing"
e2e_tap_text "Share log"
e2e_wait_text "No log file yet" 5 || fail "no-file tap gave no plain message"
shot 01-no-file-message
# Still on Settings: no sheet opened over the message.
e2e_assert_text "Diagnostic logging" || fail "settings vanished after the no-file tap"
echo "ok: no log file yet says so plainly and stays in Settings"

# --- leg B: logging on, one play event, share the sheet -----------------------
# Logging off means the play event writes nothing; turn it on first.
e2e_scroll_to_text "Enable logging" 15 || fail "Enable logging row missing"
sleep 1
set_switch "Enable logging" "logging_enabled" "true"
echo "ok: logging toggled on (pref = true)"

to_folders
e2e_tap_text "share_log_show" && e2e_wait_text "01-long.mp4" 15 || fail "show folder did not open"
e2e_tap_text "01-long.mp4" || fail "row not tappable: 01-long.mp4"
e2e_session_wait PLAYING 20 || fail "01 never started playing"
sleep 3   # the play event flushes on the telemetry worker (~75ms coalesce)
back_to_list

open_settings
e2e_scroll_to_text "Share log" 15 || fail "Share log row missing (leg B)"
e2e_tap_text "Share log"
# The system share sheet covers the app and previews the file name.
e2e_wait_text "events.jsonl" 10 || fail "share sheet did not offer the events file"
shot 02-share-sheet
adb_e shell input keyevent KEYCODE_BACK; sleep 2
e2e_wait_text "Diagnostic logging" 10 || fail "settings did not come back after the sheet"
echo "ok: with the log recorded, Share log opens the sheet with events.jsonl"

# --- leg C: folded posture ------------------------------------------------------
# Legs A and B ran at the fold AVD's unfolded size (2076x2152). Narrow
# the window to the cover-screen shape: the activity recreates, the
# scenario re-navigates from wherever the app stands (leg B ended in
# Settings), and the row must render whole at the narrow width.
adb_e shell wm size 1080x2340 >/dev/null
sleep 3
to_root
open_settings
e2e_scroll_to_text "Share log" 15 || fail "Share log row missing folded"
shot 03-folded
e2e_assert_text "Opens the share sheet" || fail "Share log row incomplete folded"
adb_e shell wm size reset >/dev/null
sleep 2
echo "ok: folded, the row lays out whole"

echo "OK: share-log — no-file tap says so plainly; with a log the sheet offers events.jsonl"

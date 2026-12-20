#!/usr/bin/env bash
# movie_player played-gray — a video played to the end looks used up in the
# Folders tab: the empty-folder dimming (icon 50%, label 62%) and no
# "Resume at" line, while a partially watched video in the same list keeps
# its hint at full strength.
#
# Fixtures under played_show/: 01-short.mp4 (8s), 02-long.mp4 and
# 03-long.mp4 (240s each). Legs:
#   1 baseline        no hints, labels equally strong
#   2 partial         02 played until its row shows a hint (the list is on
#                     screen: the row updates without a reload), paused from
#                     the mini player -> "Resume at 0:xx"
#   3 played to end   01 runs out on its own -> no hint, dimmed, and still
#                     no hint two save-loop ticks later (older builds wrote
#                     the duration back as the position every 5s)
#   4 restart         force-stop + relaunch: still finished
#   5 unfolded, dark  2076x2152 @480 in night mode, status bar legible
#   6 legacy          older builds left the duration itself as the position
#                     of a finished video. Seeded at-the-end positions (01
#                     with a cached duration, 03 probed from the file) lose
#                     their "Resume at <end>" on the folder's first open; a
#                     seeded mid-watch one (02 at 0:30) keeps its hint
#   7 rewatched       tapping finished 03 starts it from the top (its hint
#                     then reads a few seconds, not the old 4:00); paused
#                     there it is back at full strength + "Resume at"
#
# Everything is asserted on what a user sees. Hints come from the dump
# (row_hint). Dimming is pixels, which the dump cannot show (alpha is not a
# node attribute), so each state's screenshot is measured with
# e2e_ink_contrast: the finished label and icon must read well under the
# reference row's. Playback state comes from dumpsys media_session. The
# prefs file is NOT read through run-as: under load its on-disk copy lags
# the app by many seconds and a run failed on that lag alone. The mini
# player's own "Playing/Paused" label is not watched either (it is read off
# the controller at composition and can sit stale across a pause). Airplane
# mode throughout: nothing here reaches CouchDB.
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

PKG="${E2E_PKG:?}"
SHOW=/sdcard/sync/vids/played_show
ASSETS="$(dirname "${BASH_SOURCE[0]}")/assets"

fail() { echo "FAIL: $*" >&2; exit 1; }

# The whole device log next to the screenshots, on a pass and on a fail.
trap 'adb_e logcat -d -v threadtime > "$E2E_OUT/logcat.txt" 2>/dev/null || true' EXIT

uri_for() { # FILE — SAF document uri of a file in the fixture folder
    printf 'content://com.android.externalstorage.documents/tree/primary%%3Async%%2Fvids/document/primary%%3Async%%2Fvids%%2Fplayed_show%%2F%s' "$1"
}
U1=$(uri_for 01-short.mp4); U2=$(uri_for 02-long.mp4); U3=$(uri_for 03-long.mp4)

row_hint() { # NAME — the "Resume at ..." line in NAME's row (topmost match),
    #          empty when that row has none; fails when the row is not on screen
    e2e_dump | E2E_NAME="$1" python3 -c '
import os, re, sys
nodes = []
for m in re.finditer(r"<node [^>]*>", sys.stdin.read()):
    tag = m.group(0)
    t = re.search(r"text=\"([^\"]*)\"", tag)
    b = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", tag)
    if t and b:
        x1, y1, x2, y2 = map(int, b.groups())
        nodes.append((t.group(1), y1, y2))
name = os.environ["E2E_NAME"]
titles = sorted((y1, y2) for t, y1, y2 in nodes if t == name)  # the row sits above the mini player
if not titles:
    sys.exit("row not on screen: " + name)
# The hint is the next line of the row: its top sits right under the title,
# well above the next row (a row is ~190px tall at 440dpi). In the unified
# (downloads-only) row the hint is a segment of the meta line, so match it
# anywhere in the text.
_, y2 = titles[0]
print(next((t for t, h1, _ in nodes if "Resume at" in t and y2 - 6 <= h1 <= y2 + 90), ""))' \
        || return 1
}

wait_hint() { # NAME [TIMEOUT_S] — polls until NAME's row shows a hint; prints it
    local t="${2:-25}" i h
    for i in $(seq 1 "$t"); do
        h=$(row_hint "$1") || return 1
        [ -n "$h" ] && { echo "$h"; return 0; }
        sleep 1
    done
    return 1
}

wait_no_hint() { # NAME [TIMEOUT_S] — polls until NAME's row shows no hint
    local t="${2:-15}" i h
    for i in $(seq 1 "$t"); do
        h=$(row_hint "$1") || return 1
        [ -z "$h" ] && return 0
        sleep 1
    done
    return 1
}

hint_seconds() { # "... Resume at h:mm:ss" | "... Resume at m:ss" — seconds
    python3 -c '
import sys
parts = [int(p) for p in sys.argv[1].split("Resume at ")[-1].split(":")]
print(sum(v * 60 ** i for i, v in enumerate(reversed(parts))))' "$1"
}

assert_hint() { # NAME [empty] — the row has a "Resume at" line, or none with "empty"
    local h
    h=$(row_hint "$1") || fail "row not on screen: $1"
    if [ "${2:-}" = empty ]; then
        [ -z "$h" ] || fail "'$1' is finished but shows: $h"
        echo "ok: '$1' has no resume hint"
    else
        [ -n "$h" ] || fail "'$1' lost its resume hint"
        echo "ok: '$1' -> $h"
    fi
}

shot() { # NAME — screenshot (+ the dump it pairs with), status bar legibility, becomes SHOT for ink()
    e2e_screenshot "$1"
    e2e_dump > "$E2E_OUT/$1.xml" || true
    e2e_assert_status_bar_legible "$E2E_OUT/$1.png" "$1" || fail "status bar not legible ($1)"
    SHOT="$1"
}

ink() { # NODE — label/icon ink on the SHOT screenshot; topmost match, the
    #          mini player repeats the current title at the bottom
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

assert_dimmed() { # ROW-LABEL REFERENCE-LABEL — label at most 0.8x the reference's ink
    local a b
    a=$(ink "$1"); b=$(ink "$2")
    [ "$b" -ge 60 ] || fail "reference '$2' ink too faint to compare against: $b"
    [ $((a * 100)) -le $((b * 80)) ] || fail "'$1' is not dimmed: ink $a vs '$2' ink $b"
    echo "ok: '$1' ink $a <= 0.8 x '$2' ink $b"
}

assert_full() { # ROW-LABEL REFERENCE-LABEL — label at least 0.8x the reference's ink
    local a b
    a=$(ink "$1"); b=$(ink "$2")
    [ "$a" -ge 60 ] || fail "'$1' ink too faint to be a drawn label: $a"
    [ $((a * 100)) -ge $((b * 80)) ] || fail "'$1' is dimmed: ink $a vs '$2' ink $b"
    echo "ok: '$1' ink $a >= 0.8 x '$2' ink $b"
}

assert_finished_row() { # NAME REFERENCE-LABEL — no hint, dimmed label + icon
    assert_hint "$1" empty
    assert_dimmed "$1" "$2"
    assert_dimmed "Select $1" "Select $2"
}

open_show() { # cold launch into the fixture folder
    adb_e shell am force-stop "$PKG"
    e2e_launch "$PKG"
    e2e_wait_text "Movie Player" 30
    e2e_dismiss_cling
    e2e_tap_text "Folders"
    e2e_wait_text "played_show" 15 || fail "sync/vids root not listed"
    e2e_tap_text "played_show"
    e2e_wait_text "01-short.mp4" 15 || fail "played_show did not open"
}

back_to_list() { # leave the player; the folder is still open behind it
    local i
    for i in 1 2 3 4 5; do
        if e2e_text_on_screen "01-short.mp4"; then e2e_dismiss_cling; return 0; fi
        if e2e_text_on_screen "Got it"; then e2e_tap_text "Got it" || true; sleep 1; continue; fi
        adb_e shell input keyevent KEYCODE_BACK
        sleep 1.5
    done
    fail "never left the player"
}

wait_not_playing() { # [TIMEOUT_S] — once PLAYING has been seen, until it is over
    local t="${1:-30}" i s
    for i in $(seq 1 "$t"); do
        s=$(e2e_session_state)
        if [ -n "$s" ] && [ "$s" != "PLAYING" ] && [ "$s" != "BUFFERING" ]; then return 0; fi
        sleep 1
    done
    return 1
}

play_partway() { # NAME — play NAME, leave the player, pause from the mini player once its row
    #            shows a hint; prints the hinted position in seconds
    local name="$1" h
    e2e_tap_text "$name" || fail "row not tappable: $name"
    e2e_session_wait PLAYING 20 || fail "$name: playback never started"
    back_to_list
    # The 5s save loop writes the first position past the 1s threshold, and
    # the row picks it up with the list already on screen.
    h=$(wait_hint "$name" 25) || fail "$name: its row never showed a resume hint while playing"
    e2e_tap_desc "Pause" || fail "mini player has no Pause button"
    e2e_session_wait PAUSED 10 || fail "$name: the mini player's Pause did not pause (state: $(e2e_session_state))"
    h=$(row_hint "$name") || fail "row not on screen: $name"
    echo "note: '$name' paused with its row reading: $h" >&2
    hint_seconds "$h"
}

# --- setup -----------------------------------------------------------------
adb_e shell cmd connectivity airplane-mode enable >/dev/null 2>&1 || true
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
# reset whatever a crashed run left on the AVD
adb_e shell wm size reset >/dev/null 2>&1 || true
adb_e shell wm density reset >/dev/null 2>&1 || true
e2e_set_night no

adb_e shell mkdir -p "$SHOW"
adb_e push "$ASSETS/e2e-short.mp4" "$SHOW/01-short.mp4" >/dev/null
adb_e push "$ASSETS/e2e-testsrc.mp4" "$SHOW/02-long.mp4" >/dev/null
adb_e push "$ASSETS/e2e-testsrc.mp4" "$SHOW/03-long.mp4" >/dev/null

adb_e shell am force-stop "$PKG"
e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30
e2e_dismiss_cling
e2e_tap_text "Folders"
sleep 2
if ! e2e_text_on_screen "played_show"; then
    # fresh install: grant the sync/vids folder through the SAF picker
    e2e_wait_text "Add folder" 15
    e2e_tap_text "Add folder"
    sleep 2
    e2e_wait_text "USE THIS FOLDER" 20 || fail "folder picker did not open"
    if ! e2e_text_on_screen "played_show"; then
        e2e_scroll_to_text "sync" 6 || fail "picker lists no 'sync'"
        e2e_tap_text "sync"; sleep 1.5
        e2e_scroll_to_text "vids" 6 || fail "picker lists no 'vids'"
        e2e_tap_text "vids"; sleep 1.5
        e2e_wait_text "played_show" 15
    fi
    e2e_tap_text "USE THIS FOLDER"
    e2e_wait_text "ALLOW" 10
    e2e_tap_text "ALLOW"
    e2e_wait_text "played_show" 20
fi

# --- leg 1: baseline — nothing watched, no hints ---------------------------
open_show
shot 01-baseline
assert_hint "01-short.mp4" empty
assert_hint "02-long.mp4" empty
assert_hint "03-long.mp4" empty
assert_full "01-short.mp4" "02-long.mp4"

# --- leg 2: partial — a few seconds in, paused, keeps its hint -------------
play_partway "02-long.mp4" > /dev/null || fail "02 could not be paused partway"
sleep 1
shot 02-partial
assert_hint "02-long.mp4"
assert_hint "01-short.mp4" empty
assert_full "02-long.mp4" "01-short.mp4"

# --- leg 3: played to the end — no hint, dimmed ----------------------------
e2e_tap_text "01-short.mp4" || fail "row not tappable: 01-short.mp4"
e2e_session_wait PLAYING 20 || fail "01 never started playing"
wait_not_playing 40 || fail "01 (8s) was still playing after 40s"
sleep 2
back_to_list
# Two save-loop ticks: an ended player used to write its duration back as
# the position every 5s, which showed as "Resume at <end>". The row follows
# the store live, so a write-back would put the hint right back.
sleep 7
shot 03-finished
assert_finished_row "01-short.mp4" "02-long.mp4"
assert_hint "02-long.mp4"

# --- leg 4: survives a restart ---------------------------------------------
open_show
shot 04-finished-after-restart
assert_finished_row "01-short.mp4" "02-long.mp4"
assert_hint "02-long.mp4"

# --- leg 5: unfolded posture in dark mode ----------------------------------
show_in_folder() { # after a configuration change: make sure the list is up
    e2e_wait_text "Movie Player" 15 || fail "app not back after the configuration change"
    e2e_tap_text "Folders"
    sleep 2
    if ! e2e_text_on_screen "01-short.mp4"; then
        e2e_tap_text "played_show"
        e2e_wait_text "01-short.mp4" 15 || fail "folder list not back after the configuration change"
    fi
    sleep 1
}
pid_before=$(adb_e shell pidof "$PKG" | tr -d "\r")
adb_e shell wm size 2076x2152
adb_e shell wm density 480
sleep 3
e2e_set_night yes
show_in_folder
pid_after=$(adb_e shell pidof "$PKG" | tr -d "\r")
[ "$pid_after" = "$pid_before" ] || echo "note: app process restarted across the fold/theme change ($pid_before -> $pid_after)"
echo "note: media session after the fold/theme change: '$(e2e_session_state)'"
shot 05-finished-unfolded-dark
rgb=$(e2e_pixel_rgb "$E2E_OUT/$SHOT.png" 1038 1300) || fail "pixel read failed"
lum=$(python3 -c "r, g, b = map(int, '$rgb'.split()); print(int(0.299*r + 0.587*g + 0.114*b))")
[ "$lum" -lt 60 ] || fail "list background is not dark in night mode (lum=$lum at 1038,1300)"
echo "ok: dark background (lum=$lum)"
assert_finished_row "01-short.mp4" "02-long.mp4"
assert_hint "02-long.mp4"

adb_e shell wm size reset
adb_e shell wm density reset
e2e_set_night no
sleep 3

# --- leg 6: legacy — older builds' "Resume at <end>" converts on open ------
# 01: duration cached from the real playback above; 03: probed from the file.
adb_e shell am force-stop "$PKG"
adb_e shell "run-as $PKG sh -c 'cat > shared_prefs/movie_positions.xml'" <<XML
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <long name="pos:$U1" value="8000" />
    <long name="dur:$U1" value="8000" />
    <long name="pos:$U2" value="30000" />
    <long name="pos:$U3" value="240000" />
</map>
XML
open_show
# Seeded: 01 "Resume at 0:08", 02 "Resume at 0:30", 03 "Resume at 4:00".
# The conversion runs right after the listing lands; the rows follow it.
wait_no_hint "01-short.mp4" 15 || fail "legacy: 01 (at its end, cached duration) kept its hint: $(row_hint "01-short.mp4")"
wait_no_hint "03-long.mp4" 15 || fail "legacy: 03 (at its end, duration probed) kept its hint: $(row_hint "03-long.mp4")"
sleep 1
shot 06-legacy-converted
assert_finished_row "01-short.mp4" "02-long.mp4"
assert_finished_row "03-long.mp4" "02-long.mp4"
h=$(assert_hint "02-long.mp4") || fail
case "$h" in *"Resume at 0:30") ;; *) fail "legacy: 02's mid-watch position changed ($h)";; esac

# --- leg 7: rewatched — a finished video restarts from the top -------------
# and stopping partway brings back full strength + "Resume at".
secs=$(play_partway "03-long.mp4") || fail "03 did not restart from the top"
[ "$secs" -le 30 ] || fail "finished 03 resumed at ${secs}s instead of the top"
echo "ok: finished 03 restarted from the top (paused at ${secs}s; legacy position was 240s)"
sleep 1
shot 07-rewatched
assert_hint "03-long.mp4"
assert_full "03-long.mp4" "02-long.mp4"
assert_finished_row "01-short.mp4" "02-long.mp4"

echo "OK: finished videos gray out like empty folders with no resume hint (played to end, after restart, unfolded+dark, legacy positions); partial and rewatched ones keep their hint at full strength"

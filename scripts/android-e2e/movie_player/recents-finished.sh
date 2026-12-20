#!/usr/bin/env bash
# movie_player recents-finished — a video played to the end leaves the
# Recent tab (its entry drops from the list; with nothing else played the
# tab shows the empty state), while everything that preserves the file
# still finds it: the Folders row (dimmed, covered in depth by
# played-gray), search, and Recents again once it is rewatched past the
# resume threshold. A video paused partway keeps its Recent slot the whole
# time.
#
# Fixtures under recents_show/: 01-short.mp4 (30s, ends naturally) and
# 02-long.mp4 (90s, paused partway). Legs:
#   1 baseline        nothing played: the Recent tab is empty
#   2 played to end   01 runs out on its own -> Recent still shows the
#                     empty state, no 01 row (older builds kept the row)
#   3 folders         01's row is still in the Folders listing
#   4 search          typing "short" still finds 01
#   5 in progress     02 paused partway -> Recent lists 02 with its
#                     resume hint, still no 01
#   6 rewatched       tapping finished 01 restarts it from the top;
#                     paused a few seconds in, it is back in Recent
#                     next to 02
#
# Everything is asserted on what a user sees (dump text). Airplane mode
# throughout: nothing here reaches CouchDB.
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

PKG="${E2E_PKG:?}"
SHOW=/sdcard/sync/vids/recents_show
ASSETS="$(dirname "${BASH_SOURCE[0]}")/assets"

fail() { echo "FAIL: $*" >&2; exit 1; }
note() { echo "note: $*" >&2; }

# The whole device log next to the screenshots, on a pass and on a fail.
trap 'adb_e logcat -d -v threadtime > "$E2E_OUT/logcat.txt" 2>/dev/null || true' EXIT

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

# list_has / list_lacks TEXT [TIMEOUT_S] — exact-text ROW presence in the
# list area (above the now-playing bar). The bar repeats the current media
# title at the bottom, so whole-screen text checks can't tell a list row
# from the bar: a finished video's session keeps its title there even after
# the row has left Recents.
list_has() { # TEXT [TIMEOUT_S]
    local text=$1 t=${2:-15} i
    for i in $(seq 1 "$t"); do
        row_center "$text" >/dev/null 2>&1 && return 0
        sleep 1
    done
    return 1
}
list_lacks() { # TEXT [TIMEOUT_S]
    local text=$1 t=${2:-10} i
    for i in $(seq 1 "$t"); do
        row_center "$text" >/dev/null 2>&1 || return 0
        sleep 1
    done
    return 1
}

shot() { # NAME — screenshot (+ the dump it pairs with), status bar legible
    e2e_screenshot "$1"
    e2e_dump > "$E2E_OUT/$1.xml" || true
    e2e_assert_status_bar_legible "$E2E_OUT/$1.png" "$1" || fail "status bar not legible ($1)"
}

# tab_active TEXT — true when the bottom-nav item TEXT is selected. BACK from
# the player lands on whatever tab started playback, so every tab switch
# must be verified before acting on the new page.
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
    local i c
    for i in $(seq 1 10); do
        c=$(e2e_node_center "$1" 2>/dev/null) && adb_e shell input tap $c && break
        sleep 1
    done
    for i in $(seq 1 10); do
        tab_active "$1" && return 0
        sleep 1
    done
    echo "FAIL: tab never activated: $1" >&2
    return 1
}

# wait_gone TEXT — poll until TEXT is no longer on screen
wait_gone() { # TEXT [TIMEOUT_S]
    local text=$1 t=${2:-15} i
    for i in $(seq 1 "$t"); do
        e2e_text_on_screen "$text" || return 0
        sleep 1
    done
    return 1
}

# exit_player — back to the home screen. Two traps on the way out:
# the immersive cling (BACK does not dismiss it, only "Got it" does), and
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

wait_not_playing() { # [TIMEOUT_S] — once PLAYING has been seen, until it is over
    local t="${1:-30}" i s
    for i in $(seq 1 "$t"); do
        s=$(e2e_session_state)
        if [ -n "$s" ] && [ "$s" != "PLAYING" ] && [ "$s" != "BUFFERING" ]; then return 0; fi
        sleep 1
    done
    return 1
}

# hint_seconds — "Resume at m:ss" in the topmost matching subtitle line of
#               NAME's row, empty when none. Row = list area above the bar.
#               The subtitle is a combined line (unified rows: "m:ss  •
#               size  •  Resume at m:ss"; recent rows: "ago  •  Resume at
#               m:ss"), so match the hint anywhere in it.
row_hint() { # NAME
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
print(next((t for t, h1, _ in nodes if "Resume at" in t and y2 - 6 <= h1 <= y2 + 90), ""))' \
        || return 1
}

wait_hint() { # NAME [TIMEOUT_S] — polls until NAME's row shows a hint;
    #           on failure saves a dump + screenshot naming the miss
    local t="${2:-25}" i h last=""
    for i in $(seq 1 "$t"); do
        if ! h=$(row_hint "$1"); then
            last="row not on screen"
        elif [ -n "$h" ]; then
            echo "$h"; return 0
        else
            last="row present, no hint"
        fi
        sleep 1
    done
    e2e_dump > "$E2E_OUT/fail-$1-hint.xml" || true
    e2e_screenshot "fail-$1-hint" || true
    fail "$1: no resume hint after ${t}s (last: $last)"
}

open_show() { # from the Folders tab root: open the fixture folder
    e2e_wait_text "recents_show" 15 || fail "sync/vids root not listed"
    e2e_tap_text "recents_show"
    e2e_wait_text "01-short.mp4" 15 || fail "recents_show did not open"
}

# --- setup -------------------------------------------------------------------
adb_e shell cmd connectivity airplane-mode enable >/dev/null 2>&1 || true
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
# reset whatever a crashed run left on the AVD
adb_e shell wm size reset >/dev/null 2>&1 || true
adb_e shell wm density reset >/dev/null 2>&1 || true

SHORT="$ASSETS/e2e-recents-finished-short.mp4"   # 30s: ends on its own, yet
LONG="$ASSETS/e2e-recents-finished-long.mp4"     # 90s: survives the 5s save
for f in "$SHORT" "$LONG"; do                    # loop + pause on a rewatch
    if [ ! -f "$f" ]; then
        dur=$([ "$f" = "$SHORT" ] && echo 30 || echo 90)
        note "generating $f (ffmpeg, ${dur}s)"
        mkdir -p "$(dirname "$f")"
        ffmpeg -y -loglevel error -f lavfi -i "testsrc2=size=1280x720:rate=30:duration=$dur" \
            -f lavfi -i "sine=frequency=440:duration=$dur" \
            -c:v libx264 -preset veryfast -pix_fmt yuv420p -c:a aac -shortest "$f" \
            || fail "ffmpeg could not generate $f"
    fi
done

adb_e shell mkdir -p "$SHOW"
adb_e push "$SHORT" "$SHOW/01-short.mp4" >/dev/null
adb_e push "$LONG" "$SHOW/02-long.mp4" >/dev/null

adb_e shell am force-stop "$PKG"
e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30
e2e_dismiss_cling
e2e_tap_text "Folders"
sleep 2
if ! e2e_text_on_screen "recents_show"; then
    # fresh install: grant the sync/vids folder through the SAF picker
    e2e_wait_text "Add folder" 15
    e2e_tap_text "Add folder"
    sleep 2
    e2e_wait_text "USE THIS FOLDER" 20 || fail "folder picker did not open"
    if ! e2e_text_on_screen "recents_show"; then
        e2e_scroll_to_text "sync" 6 || fail "picker lists no 'sync'"
        e2e_tap_text "sync"; sleep 1.5
        e2e_scroll_to_text "vids" 6 || fail "picker lists no 'vids'"
        e2e_tap_text "vids"; sleep 1.5
        e2e_wait_text "recents_show" 15
    fi
    e2e_tap_text "USE THIS FOLDER"
    e2e_wait_text "ALLOW" 10
    e2e_tap_text "ALLOW"
    e2e_wait_text "recents_show" 20
fi
open_show

# --- setup: selective downloads on (Search lives behind that setting) --------
# Seeded straight into the settings prefs before launch: on a pristine AVD
# the toggle is three screens deep, and the debug build allows run-as.
# The sparse map is fine — every other key reads through a default.
adb_e shell "run-as $PKG sh -c 'mkdir -p shared_prefs && cat > shared_prefs/settings.xml'" <<'XML' >/dev/null
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <boolean name="show_undownloaded" value="true" />
</map>
XML
adb_e shell am force-stop "$PKG"
e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30
# The seeded setting shows the Search button in the home app bar.
for i in $(seq 1 10); do
    e2e_node_center "Search" >/dev/null 2>&1 && break
    sleep 1
done
e2e_node_center "Search" >/dev/null 2>&1 \
    || fail "seeded selective-downloads setting did not surface Search"
e2e_dismiss_cling
e2e_tap_text "Folders"
sleep 2
open_show

# --- leg 1: baseline — nothing played, the Recent tab is empty ---------------
goto_tab "Recent" || exit 1
e2e_wait_text "Nothing played yet" 15 || fail "Recent tab did not show its empty state"
list_lacks "01-short.mp4" || fail "Recent listed 01-short.mp4 without a play"
list_lacks "02-long.mp4" || fail "Recent listed 02-long.mp4 without a play"
shot 01-nothing-played

# --- leg 2: 01 plays to its natural end -> still no Recent row ---------------
goto_tab "Folders" || exit 1
e2e_tap_text "01-short.mp4" || fail "row not tappable: 01-short.mp4"
e2e_session_wait PLAYING 20 || fail "01 never started playing"
wait_not_playing 45 || fail "01 (30s) was still playing after 45s"
exit_player || exit 1
e2e_dismiss_cling
goto_tab "Recent" || exit 1
e2e_wait_text "Nothing played yet" 15 || fail "finished 01 stayed in Recent"
list_lacks "01-short.mp4" 20 || fail "finished 01-short.mp4 is still listed in Recent"
shot 02-recents-hides-finished

# --- leg 3: the Folders listing keeps the finished file ----------------------
goto_tab "Folders" || exit 1
list_has "01-short.mp4" 15 || fail "finished 01 vanished from Folders"
shot 03-folder-keeps-finished

# --- leg 4: search still finds the finished file -----------------------------
e2e_tap_desc "Search" || fail "no Search button"
e2e_wait_text "Search videos" 15 || fail "search screen did not open"
adb_e shell input text "short"
list_has "01-short.mp4" 15 || fail "search did not find finished 01"
shot 04-search-finds-finished
adb_e shell input keyevent KEYCODE_BACK   # dismiss the keyboard
sleep 1
adb_e shell input keyevent KEYCODE_BACK   # leave Search
sleep 1
e2e_wait_text "recents_show" 15 || fail "back from search did not land in Folders"

# --- leg 5: 02 paused partway keeps its Recent slot; 01 stays hidden ---------
e2e_tap_text "02-long.mp4" || fail "row not tappable: 02-long.mp4"
e2e_session_wait PLAYING 20 || fail "02 never started playing"
exit_player || exit 1
h=$(wait_hint "02-long.mp4" 25) || fail "02's row never showed a resume hint"
e2e_tap_desc "Pause" || fail "mini player has no Pause button"
e2e_session_wait PAUSED 10 || fail "02 did not pause (state: $(e2e_session_state))"
note "02 paused partway: $h"
goto_tab "Recent" || exit 1
h=$(wait_hint "02-long.mp4" 15) || fail "in-progress 02 missing from Recent (no resume hint row)"
list_lacks "01-short.mp4" 15 || fail "finished 01-short.mp4 reappeared in Recent"
shot 05-recents-keeps-in-progress

# --- leg 6: rewatching 01 (paused past the resume threshold) returns it ------
goto_tab "Folders" || exit 1
e2e_tap_text "01-short.mp4" || fail "row not tappable: 01-short.mp4"
e2e_session_wait PLAYING 20 || fail "01 rewatch never started"
exit_player || exit 1
h=$(wait_hint "01-short.mp4" 25) || fail "01's row never showed a resume hint on rewatch"
e2e_tap_desc "Pause" || fail "mini player has no Pause button"
e2e_session_wait PAUSED 10 || fail "01 rewatch did not pause (state: $(e2e_session_state))"
note "01 paused on rewatch: $h"
goto_tab "Recent" || exit 1
h=$(wait_hint "01-short.mp4" 15) || fail "rewatched 01 did not return to Recent (no resume hint row)"
list_has "02-long.mp4" 10 || fail "02 lost its Recent slot"
shot 06-rewatch-returns

echo "ok: finished videos leave Recents; folders, search and rewatch still find them"

#!/usr/bin/env bash
# movie_player sd-card — the "Download to SD card" setting writes new
# downloads to the app's own folder on the removable SD card volume, and
# falls back to internal storage when the toggle is off or the card is
# gone. The emulator's physical SD card is the card — the scenario needs
# an API 29 image, because API 30+ emulator images fuse the card into
# shared storage and have no removable volume at all. Legs:
#   1 on-card       toggle on + card present: the setting's summary names
#                   the card, the download lands under
#                   /storage/<uuid>/Android/data/<pkg>/files/ and plays
#   2 off-internal  toggle off: the summary says internal storage, the
#                   next download lands under the granted library folder
#                   and plays, and both rows show in the Downloaded tab
#                   (a library spanning both locations)
#   3 remove        Remove download on the card copy deletes it from the
#                   card only; the internal copy stays
#   4 no-card       `sm unmount` (pull the card) with the toggle on: the
#                   summary says no card was found and the next download
#                   falls back to internal storage and plays
#
# The catalog is a static stub HTTP server on the host (10.0.2.2 from the
# emulator) whose /api/app/download serves the bytes regardless of the
# requested path. Nothing is baked into the app: the sync username and
# password are entered once through the Settings UI, exactly as a user
# would (the catalog validates against them, so they must be set).
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

PKG="${E2E_PKG:?}"
SHOW=/sdcard/sync/vids/sd_show
ASSETS="$(dirname "${BASH_SOURCE[0]}")/assets"
CPORT=15987          # catalog stub
TESTPW='e2e-sd-card-pw'

fail() { echo "FAIL: $*" >&2; exit 1; }

STUB_PID=""
cleanup() {
    adb_e shell "run-as $PKG cat files/telemetry/events.jsonl" > "$E2E_OUT/telemetry-events.jsonl" 2>/dev/null || true
    adb_e shell "run-as $PKG cat shared_prefs/settings.xml" > "$E2E_OUT/settings-final.xml" 2>/dev/null || true
    adb_e logcat -d > "$E2E_OUT/logcat.log" 2>/dev/null || true
    [ -n "$STUB_PID" ] && kill "$STUB_PID" 2>/dev/null
    adb_e shell am force-stop "$PKG" >/dev/null 2>&1 || true
}
trap cleanup EXIT

# --- catalog stub: listing + download bytes -----------------------------------
STUBDIR=$(mktemp -d)
mkdir -p "$STUBDIR/api/app"
SIZE=$(stat -c %s "$ASSETS/e2e-sd.mp4")
cp "$ASSETS/e2e-sd.mp4" "$STUBDIR/api/app/bytes.mp4"
python3 - "$SIZE" <<'PYEOF' > "$STUBDIR/api/app/catalog"
import json, sys
items = [
    {"relpath": "01-card.mp4", "size": int(sys.argv[1]), "durationMs": 60000, "thumb": False},
    {"relpath": "02-internal.mp4", "size": int(sys.argv[1]), "durationMs": 60000, "thumb": False},
    {"relpath": "03-fallback.mp4", "size": int(sys.argv[1]), "durationMs": 60000, "thumb": False},
]
print(json.dumps({"generatedAt": "e2e", "probing": False, "movies": items}))
PYEOF
# http.server cannot map a query string to a file, so rewrite the download
# route onto the bytes file; every other path serves from the tree.
cat > "$STUBDIR/serve.py" <<'PYEOF'
import http.server, os, sys, urllib.parse
root = sys.argv[1]
os.chdir(root)
class H(http.server.SimpleHTTPRequestHandler):
    def translate_path(self, path):
        p = urllib.parse.urlparse(path).path
        if p == "/api/app/download":
            return os.path.join(root, "api", "app", "bytes.mp4")
        return super().translate_path(path)
    def log_message(self, *a):
        pass
http.server.ThreadingHTTPServer(("127.0.0.1", int(sys.argv[2])), H).serve_forever()
PYEOF
python3 "$STUBDIR/serve.py" "$STUBDIR" "$CPORT" > "$E2E_OUT/catalog-stub.log" 2>&1 &
STUB_PID=$!
sleep 1
curl -s -m 5 "http://127.0.0.1:$CPORT/api/app/catalog" | grep -q 01-card.mp4 \
    || fail "catalog stub never served the catalog"
curl -s -m 5 -o /dev/null -w "%{http_code} %{size_download}\n" \
    "http://127.0.0.1:$CPORT/api/app/download?path=01-card.mp4" \
    | grep -q "200 $SIZE" || fail "stub never served download bytes"

# --- fixtures + prefs, cold ----------------------------------------------------
# Guard against a foreign install: this scenario needs the build under
# test, not whatever another session left on the device.
if [ -n "${E2E_EXPECTED_VERSION:-}" ]; then
    got=$(adb_e shell dumpsys package "$PKG" | tr -d '\r' \
        | grep -m1 versionName | grep -oE '[0-9]+' || true)
    [ "$got" = "$E2E_EXPECTED_VERSION" ] \
        || fail "device runs movie_player v$got, expected v$E2E_EXPECTED_VERSION"
fi
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
adb_e shell wm size reset >/dev/null 2>&1 || true
adb_e shell wm density reset >/dev/null 2>&1 || true
e2e_set_night no

# The removable card volume, by uuid — the app writes here with the toggle on.
CARD_VOL=$(adb_e shell sm list-volumes | grep '^public:' | awk '{print $1}' | head -1)
CARD_UUID=$(adb_e shell sm list-volumes | grep '^public:' | awk '{print $3}' | head -1)
[ -n "$CARD_UUID" ] || fail "emulator has no removable SD card volume (needs an API <= 29 image)"
CARD_BASE="/storage/$CARD_UUID"
adb_e shell "test -d $CARD_BASE/Android/data" || fail "no Android/data on card: $CARD_BASE"

adb_e shell mkdir -p "$SHOW"
# Stale fixtures from an earlier run of this scenario must not count as
# downloaded (the queue checks both roots before enqueueing). Root adb
# (an emulator image) can remove the app's card dir; without root a
# first run is clean anyway, and a stale one fails loudly below.
adb_e shell "rm -rf $CARD_BASE/Android/data/$PKG/files $SHOW" >/dev/null 2>&1 || true
adb_e shell mkdir -p "$SHOW"
if adb_e shell "test -e $CARD_BASE/Android/data/$PKG/files/sd_show"; then
    fail "stale card fixture present: wipe the app or run adb root first"
fi
adb_e shell am force-stop "$PKG"
# Catalog url points at the stub; no api_base, so sync itself stays idle
# (its API client never gets a server URL). Sync is still switched on: the
# Settings UI only shows the Server username/password fields when it is,
# and the catalog needs those to authenticate. Wi-Fi-only is off so queued
# downloads start at once. The sync username/password are entered through
# the Settings UI below.
adb_e shell "run-as $PKG sh -c 'mkdir -p shared_prefs && cat > shared_prefs/settings.xml'" <<XML
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <boolean name="sync_enabled" value="true" />
    <boolean name="logging_enabled" value="true" />
    <boolean name="wifi_only_downloads" value="false" />
    <string name="catalog_url">http://10.0.2.2:$CPORT</string>
</map>
XML
adb_e shell "run-as $PKG sh -c 'rm -f shared_prefs/movie_positions.xml shared_prefs/movie_catalog.xml shared_prefs/movie_downloads.xml'" >/dev/null 2>&1

# --- on-device catalog setup: username/password through the Settings UI ------
e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30
e2e_dismiss_cling
e2e_tap_text "Settings"
e2e_wait_text "Accent color" 15 || fail "settings did not open"
e2e_scroll_to_text "Server username" 24 || fail "username field never appeared"
e2e_tap_text "Server username"
sleep 1
adb_e shell input text 'connor'
adb_e shell input keyevent KEYCODE_BACK
sleep 1
e2e_scroll_to_text "Server password" 24 || fail "password field never appeared"
e2e_tap_text "Server password"
sleep 1
adb_e shell input text "$TESTPW"
sleep 2
adb_e shell input keyevent KEYCODE_BACK
sleep 1
adb_e shell input keyevent KEYCODE_HOME
sleep 2

# --- SAF grant for the sync/vids tree -----------------------------------------
adb_e shell am force-stop "$PKG"
e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30
tap_exact() { # TEXT — tap the node whose visible text is exactly this
    local center
    center=$(e2e_dump | E2E_TARGET="$1" python3 -c '
import os, re, sys
xml = sys.stdin.read()
target = os.environ["E2E_TARGET"]
for node in re.finditer(r"<node [^>]*>", xml):
    tag = node.group(0)
    # uiautomator single-quotes an attribute whose value contains
    # double quotes (the Q grant button text), so match both shapes.
    q = chr(39)
    tm = re.search("text=" + q + "([^" + q + "]*)" + q, tag) \
        or re.search(r"text=\"([^\"]*)\"", tag)
    if not tm or tm.group(1) != target: continue
    bm = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", tag)
    if not bm: continue
    print((int(bm.group(1)) + int(bm.group(3))) // 2,
          (int(bm.group(2)) + int(bm.group(4))) // 2)
    break') || return 1
    [ -n "$center" ] || return 1
    adb_e shell input tap $center
}
e2e_dismiss_cling
e2e_tap_text "Folders"
sleep 2
if ! e2e_text_on_screen "sd_show"; then
    e2e_wait_text "Add folder" 15
    e2e_tap_text "Add folder"
    sleep 2
    # Q names the grant button after the folder (ALLOW ACCESS TO
    # "SD_SHOW"); newer releases say USE THIS FOLDER.
    opened=""
    for i in $(seq 1 20); do
        if e2e_text_on_screen 'ALLOW ACCESS TO' || e2e_text_on_screen "USE THIS FOLDER"; then
            opened=1
            break
        fi
        sleep 1
    done
    [ -n "$opened" ] || fail "folder picker did not open"
    if ! e2e_text_on_screen "sd_show"; then
        # API 30+ opens the tree picker at the internal root. Q opens it
        # at Downloads with the internal storage root hidden; switch the
        # root on (a persisted DocumentsUI setting) and enter it from
        # the drawer, so the walk below has a path to sync.
        if ! e2e_text_on_screen "sync"; then
            e2e_tap_text "More options"
            if e2e_text_on_screen "Show internal storage"; then
                e2e_tap_text "Show internal storage"
                sleep 1
            fi
            e2e_tap_text "Show roots"
            e2e_tap_text "Android SDK built" || fail "picker lists no internal storage root"
            sleep 1.5
        fi
        e2e_scroll_to_text "sync" 6 || fail "picker lists no 'sync'"
        e2e_tap_text "sync"
        sleep 1.5
        e2e_scroll_to_text "vids" 6 || fail "picker lists no 'vids'"
        e2e_tap_text "vids"
        sleep 1.5
    fi
    # Walk into sd_show and grant exactly it: catalog relpaths are bare
    # filenames, so the grant root must be the fixture folder itself.
    # A stale dump can misdirect a row tap, so verify before entering.
    if ! e2e_text_on_screen "No items"; then
        e2e_tap_text "sd_show" || fail "fixture folder not in vids"
        sleep 1.5
    fi
    if ! tap_exact 'ALLOW ACCESS TO "SD_SHOW"'; then
        e2e_tap_text "USE THIS FOLDER"
    fi
    e2e_wait_text "ALLOW" 10
    tap_exact "ALLOW" || e2e_tap_text "ALLOW"
    e2e_wait_text "sd_show" 20 || fail "sync/vids grant did not land"
fi

# --- helpers -------------------------------------------------------------------
shot() { # NAME — screenshot (+ the dump it pairs with)
    e2e_screenshot "$1"
    e2e_dump > "$E2E_OUT/$1.xml" || true
    SHOT="$1"
}
# A long Settings screen: flings overshoot and a dump can land stale or
# partial, so walk by section anchors — down while the sync section is
# in view, hard back up when the agent/logging sections show up — and
# settle before each dump.
find_toggle_row() { # — "Download to SD card" on screen
    local i d step
    step="$E2E_OUT/toggle-walk.log"
    : > "$step"
    for i in $(seq 1 30); do
        d=$(e2e_dump)
        if printf '%s' "$d" | grep -q "Download to SD card"; then
            echo "step $i: FOUND" >> "$step"
            return 0
        fi
        if printf '%s' "$d" | grep -Eq "Ask agent|Diagnostic logging|Clips folder"; then
            echo "step $i: past-section (overshot)" >> "$step"
            adb_e shell input swipe 540 800 540 2200 400   # overshot: hard back up
        elif printf '%s' "$d" | grep -Eq "Download on Wi-Fi only|Waiting downloads"; then
            echo "step $i: in-section" >> "$step"
            adb_e shell input swipe 540 1800 540 1500 300  # section in view: small step
        elif printf '%s' "$d" | grep -q "Settings"; then
            echo "step $i: settings-other ($(printf '%s' "$d" | grep -oE 'text="[^"]{1,24}"' | head -3 | tr '\n' ' '))" >> "$step"
            adb_e shell input swipe 540 1700 540 900 300   # still above: step down
        else
            echo "step $i: no-settings-dump ($(printf '%s' "$d" | wc -c) bytes)" >> "$step"
            adb_e shell input swipe 540 1700 540 900 300
        fi
        sleep 1.5
    done
    return 1
}
goto_downloaded() {
    # A misdirected tap (stale dump bounds) can land on a row and open
    # the player; BACK out of it, relaunch if BACK left the app, and
    # retry the tab.
    local i
    for i in 1 2 3; do
        if e2e_tap_text "Downloaded"; then sleep 1; return 0; fi
        adb_e shell input keyevent KEYCODE_BACK
        sleep 1.5
        if ! e2e_text_on_screen "Movie Player"; then
            e2e_launch "$PKG" >/dev/null 2>&1 || true
            sleep 3
            e2e_dismiss_cling
        fi
        sleep 1
    done
    fail "no Downloaded tab"
}
goto_new() {
    e2e_tap_text "New" || fail "no New tab"
    sleep 1
}
wait_file() { # DEVICE-PATH [TRIES] — a file exists on the device filesystem
    local i
    for i in $(seq 1 "${2:-30}"); do
        if adb_e shell "test -f '$1'" 2>/dev/null; then return 0; fi
        sleep 2
    done
    fail "file never landed: $1"
}
wait_gone_file() { # DEVICE-PATH — a file is really gone
    for i in $(seq 1 15); do
        adb_e shell "test -f '$1'" || return 0
        sleep 2
    done
    fail "file is still there: $1"
}
set_toggle() { # ON|OFF — flip "Download to SD card" from wherever we are,
    # ending back on the Downloaded tab with the flip applied
    local want="$1" state target
    target="sd_card_downloads\" value=\"$([ "$want" = ON ] && echo true || echo false)\""
    e2e_tap_text "Settings" || fail "no Settings tab"
    e2e_wait_text "Accent color" 15
    find_toggle_row || fail "'Download to SD card' never appeared"
    # Toggling the row recomposes the summary; read the pref back from
    # the store until the flip landed (the on-disk copy lags briefly).
    for i in 1 2 3 4 5; do
        state=$(adb_e shell "run-as $PKG cat shared_prefs/settings.xml" | tr -d '\r')
        case "$state" in
            *"$target"*) break ;;
        esac
        e2e_tap_text "Download to SD card"
        sleep 2
    done
    adb_e shell "run-as $PKG cat shared_prefs/settings.xml" | tr -d '\r' \
        | grep -q "$target" || fail "toggle did not land ($want)"
    adb_e shell input keyevent KEYCODE_BACK
    sleep 1.5
    goto_downloaded
}
download_row() { # NAME DEVICE-PATH — queue the download from the New tab
    # (where undownloaded rows carry the download button) and wait for
    # the file to land
    goto_new
    e2e_tap_desc "Download $1" || fail "no download button for $1"
    wait_file "$2" 45
}
play_row() { # NAME — wait until the row's local copy is in the listing
    # (the Play affordance appears; the tap lands as a re-enqueue no-op
    # while the queue record is still dissolving), tap the row, wait for
    # PLAYING, then back out to the Downloaded list
    local tries
    for tries in $(seq 1 15); do
        if e2e_dump | grep -q 'content-desc="Play"'; then break; fi
        sleep 2
        if [ "$tries" = 15 ]; then
            fail "$1 never showed a Play affordance"
        fi
    done
    sleep 1
    e2e_tap_text "$1" || fail "$1 row not tappable"
    e2e_session_wait PLAYING 30 || fail "$1 never played"
    sleep 1
    adb_e shell input keyevent KEYCODE_BACK
    sleep 1.5
    adb_e shell input keyevent KEYCODE_BACK
    sleep 2
    goto_downloaded
}

# --- leg 1: toggle on + card present -> download to the card -------------------
e2e_tap_text "Settings"
e2e_wait_text "Accent color" 15
find_toggle_row || fail "toggle row never appeared"
e2e_dump > "$E2E_OUT/summary-off.xml"
grep -q "Off: new downloads go to internal storage" "$E2E_OUT/summary-off.xml" \
    || fail "off summary not shown before the first flip"
e2e_tap_text "Download to SD card"
sleep 2
e2e_dump > "$E2E_OUT/summary-card.xml"
# The apostrophe in "app's" is XML-escaped in the dump, so match around it.
grep -q "downloads go to the app" "$E2E_OUT/summary-card.xml" \
    && grep -q "folder on the SD card" "$E2E_OUT/summary-card.xml" \
    || fail "card summary not shown with the toggle on"
shot 01-summary-card
adb_e shell input keyevent KEYCODE_BACK
sleep 1.5

e2e_tap_text "New"
sleep 1
e2e_wait_text "01-card.mp4" 30 || fail "catalog row for 01-card.mp4 missing"
download_row "01-card.mp4" "$CARD_BASE/Android/data/$PKG/files/01-card.mp4"
if adb_e shell "test -f $SHOW/01-card.mp4"; then
    fail "card download leaked into internal storage"
fi
shot 02-card-downloaded
goto_downloaded
play_row "01-card.mp4"

# --- leg 2: toggle off -> download to internal storage -------------------------
set_toggle OFF
download_row "02-internal.mp4" "$SHOW/02-internal.mp4"
if adb_e shell "test -f $CARD_BASE/Android/data/$PKG/files/02-internal.mp4"; then
    fail "internal download leaked onto the card"
fi
# Both locations visible at once, and both play.
e2e_tap_text "Downloaded"
e2e_wait_text "01-card.mp4" 20 || fail "card row missing from the Downloaded tab"
e2e_wait_text "02-internal.mp4" 20 || fail "internal row missing from the Downloaded tab"
shot 03-both-locations
play_row "02-internal.mp4"

# --- leg 3: Remove download deletes only its own copy --------------------------
center=$(e2e_node_center "01-card.mp4") || fail "01-card.mp4 not on screen"
x=$(echo "$center" | cut -d' ' -f1); y=$(echo "$center" | cut -d' ' -f2)
adb_e shell input swipe "$x" "$y" "$x" "$y" 1200
e2e_wait_text "Remove download" 10 || fail "no 'Remove download' in the menu"
e2e_tap_text "Remove download"
sleep 2
wait_gone_file "$CARD_BASE/Android/data/$PKG/files/01-card.mp4"
adb_e shell "test -f $SHOW/02-internal.mp4" || fail "internal copy was deleted too"
shot 04-after-remove

# --- leg 4: card pulled with the toggle on -> plain fallback --------------------
set_toggle ON
adb_e shell sm unmount "$CARD_VOL" || fail "sm unmount failed"
sleep 3
e2e_tap_text "Settings"
e2e_wait_text "Accent color" 15
find_toggle_row
e2e_dump > "$E2E_OUT/summary-no-card.xml"
grep -q "No SD card found" "$E2E_OUT/summary-no-card.xml" \
    || fail "no-card fallback summary not shown"
shot 05-summary-no-card
goto_downloaded

e2e_tap_text "New"
sleep 1
e2e_wait_text "03-fallback.mp4" 20 || fail "catalog row for 03-fallback.mp4 missing"
download_row "03-fallback.mp4" "$SHOW/03-fallback.mp4"
if adb_e shell "test -f $CARD_BASE/Android/data/$PKG/files/03-fallback.mp4" 2>/dev/null; then
    fail "fallback download wrote to the pulled card"
fi
goto_downloaded
play_row "03-fallback.mp4"

echo "OK: the SD card toggle writes to the card, falls back to internal storage when off or when the card is gone, and deletes stay per-location"

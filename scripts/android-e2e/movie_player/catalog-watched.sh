#!/usr/bin/env bash
# movie_player catalog-watched — rows for catalog videos NOT on this device
# render the same watched dim as downloaded rows, driven by the synced
# playback records in the document store, and folder rows take a star from
# the long-press menu. The evidence shot (02-watched-rows) shows the three
# row kinds side by side:
#   01-down-watched.mp4   downloaded + watched     -> dimmed
#   02-und-watched.mp4    NOT downloaded + watched -> dimmed, still
#                                                  "Not downloaded"
#   03-und-fresh.mp4      NOT downloaded + never watched -> full strength
#
# Watched records live in a throwaway CouchDB container on the build host
# (rootless podman, --userns=keep-id), reached through the Server URL
# setting (10.0.2.2 = the emulator's host loopback); the catalog comes from
# a static stub HTTP server the same way. The app bakes no credentials: the
# scenario gives the container its own password and enters it once through
# the app's Settings, exactly as a user would. Legs:
#   1 baseline    catalog rows render unwatched: nothing fetched (no docs yet)
#   2 adopted     seed finished docs for 01 + 02, cold relaunch: both dim,
#                 03 keeps full ink, 02 still reads "Not downloaded"
#   3 restart     force-stop + relaunch: the watched marks persisted
#   4 star        long-press a folder row: "Star folder" among the existing
#                 actions; tapped, the row shows the filled orange star
#                 right-justified, LEFT of the folder's Download-all button
#   5 restart     the stars survive a relaunch; the menu now reads
#                 "Unstar folder"; unstarring removes the indicator
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

PKG="${E2E_PKG:?}"
SHOW=/sdcard/sync/vids/watched_show
ASSETS="$(dirname "${BASH_SOURCE[0]}")/assets"
PORT=15985           # CouchDB
CPORT=15986          # catalog stub
CDB=couchdb-e2e-catalog_watched
BASE="http://127.0.0.1:$PORT"
TESTPW='e2e-catalog-watched-pw'

fail() { echo "FAIL: $*" >&2; exit 1; }

CATALOG_STUB_PID=""
cleanup() {
    [ -n "$CATALOG_STUB_PID" ] && kill "$CATALOG_STUB_PID" 2>/dev/null
    podman logs "$CDB" > "$E2E_OUT/couchdb.log" 2>&1 || true
    adb_e shell "run-as $PKG cat files/telemetry/events.jsonl" > "$E2E_OUT/telemetry-events.jsonl" 2>/dev/null || true
    adb_e logcat -d > "$E2E_OUT/logcat.log" 2>/dev/null || true
    podman rm -f "$CDB" >/dev/null 2>&1 || true
    adb_e shell am force-stop "$PKG" >/dev/null 2>&1 || true
    # A leftover Server URL / catalog URL would send other scenarios'
    # best-effort sync at dead ports; wipe the stores for a clean slate.
    adb_e shell "run-as $PKG sh -c 'rm -f shared_prefs/settings.xml shared_prefs/movie_positions.xml shared_prefs/movie_remote_watch.xml shared_prefs/movie_starred_folders.xml shared_prefs/movie_catalog.xml'" >/dev/null 2>&1 || true
    adb_e shell wm size reset >/dev/null 2>&1 || true
    adb_e shell wm density reset >/dev/null 2>&1 || true
    e2e_set_night no
}
trap cleanup EXIT

# --- throwaway CouchDB --------------------------------------------------------
API() { curl -s -m 8 -u "connor:$TESTPW" "$@"; }

podman rm -f "$CDB" >/dev/null 2>&1 || true
podman run -d --name "$CDB" --userns=keep-id \
    -p "127.0.0.1:$PORT:5984" \
    -e COUCHDB_USER=connor -e COUCHDB_PASSWORD="$TESTPW" \
    docker.io/library/couchdb:3 >/dev/null || fail "couchdb container did not start"

for i in $(seq 1 20); do
    API "$BASE/" | grep -q couchdb && break
    [ "$i" = 20 ] && fail "couchdb never came up"
    sleep 2
done
API -X PUT "$BASE/media-playback_history" >/dev/null

seed() { # RELPATH POSITIONMS FINISHED UPDATED_AT — the app's deterministic
    #       doc id (rp-md5(relpath)), the same shape its put() writes
    local rp="$1" id
    id=$(printf '%s' "$rp" | md5sum | cut -d' ' -f1)
    API -X PUT "$BASE/media-playback_history/rp-$id" \
        -H 'Content-Type: application/json' \
        -d "{\"_id\":\"rp-$id\",\"relpath\":\"$rp\",\"positionMs\":$2,\"finished\":$3,\"updatedAt\":\"$4\",\"snapshots\":[]}" \
        | grep -q '"ok":true' || fail "seed failed: $rp"
}
R1="watched_show/01-down-watched.mp4"
R2="watched_show/02-und-watched.mp4"
R3="watched_show/03-und-fresh.mp4"

# --- catalog stub: static layout, GET /api/app/catalog serves the JSON -------
STUBDIR=$(mktemp -d)
mkdir -p "$STUBDIR/api/app"
python3 - "$STUBDIR" <<'PYEOF' > "$STUBDIR/api/app/catalog"
import json, sys, pathlib
root = pathlib.Path(sys.argv[1])
items = [
    {"relpath": "watched_show/01-down-watched.mp4", "size": 105560, "durationMs": 8000, "thumb": False},
    {"relpath": "watched_show/02-und-watched.mp4", "size": 2400000, "durationMs": 240000, "thumb": False},
    {"relpath": "watched_show/03-und-fresh.mp4", "size": 2400000, "durationMs": 240000, "thumb": False},
    {"relpath": "course_star/lesson-01.mp4", "size": 2400000, "durationMs": 240000, "thumb": False},
    {"relpath": "course_star/lesson-02.mp4", "size": 2400000, "durationMs": 240000, "thumb": False},
]
print(json.dumps({"generatedAt": "e2e", "probing": False, "movies": items}))
PYEOF
python3 -m http.server "$CPORT" --bind 127.0.0.1 --directory "$STUBDIR" \
    > "$E2E_OUT/catalog-stub.log" 2>&1 &
CATALOG_STUB_PID=$!
sleep 1
curl -s -m 5 "http://127.0.0.1:$CPORT/api/app/catalog" | grep -q watched_show \
    || fail "catalog stub never served the catalog"

# --- fixtures + prefs, cold ----------------------------------------------------
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
adb_e shell wm size reset >/dev/null 2>&1 || true
adb_e shell wm density reset >/dev/null 2>&1 || true
e2e_set_night no

adb_e shell mkdir -p "$SHOW"
# ONLY 01 is on the device; 02/03 exist as catalog entries only.
adb_e push "$ASSETS/e2e-short.mp4" "$SHOW/01-down-watched.mp4" >/dev/null

adb_e shell am force-stop "$PKG"
# show_undownloaded turns the unified library on; catalog_url points at the
# stub; api_base at the throwaway CouchDB. Nothing baked in: the password
# half of the setup is entered through the Settings UI below.
adb_e shell "run-as $PKG sh -c 'mkdir -p shared_prefs && cat > shared_prefs/settings.xml'" <<XML
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <boolean name="sync_enabled" value="true" />
    <boolean name="logging_enabled" value="true" />
    <boolean name="show_undownloaded" value="true" />
    <string name="api_base">http://10.0.2.2:$PORT</string>
    <string name="catalog_url">http://10.0.2.2:$CPORT</string>
</map>
XML
adb_e shell "run-as $PKG sh -c 'rm -f shared_prefs/movie_positions.xml shared_prefs/movie_remote_watch.xml shared_prefs/movie_starred_folders.xml shared_prefs/movie_catalog.xml'" >/dev/null 2>&1

# --- on-device sync setup: username/password through the Settings UI ----------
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
e2e_dismiss_cling
e2e_tap_text "Folders"
sleep 2
if ! e2e_text_on_screen "watched_show"; then
    e2e_wait_text "Add folder" 15
    e2e_tap_text "Add folder"
    sleep 2
    e2e_wait_text "USE THIS FOLDER" 20 || fail "folder picker did not open"
    if ! e2e_text_on_screen "watched_show"; then
        e2e_scroll_to_text "vids" 6 || fail "picker lists no 'vids'"
        e2e_tap_text "vids"
        sleep 1.5
        e2e_wait_text "watched_show" 15 || fail "fixture folder not in vids"
    fi
    e2e_tap_text "USE THIS FOLDER"
    e2e_wait_text "ALLOW" 10
    e2e_tap_text "ALLOW"
    e2e_wait_text "watched_show" 20 || fail "sync/vids grant did not land"
fi

# --- helpers -------------------------------------------------------------------
shot() { # NAME — screenshot (+ the dump it pairs with), status bar legibility
    e2e_screenshot "$1"
    e2e_dump > "$E2E_OUT/$1.xml" || true
    e2e_assert_status_bar_legible "$E2E_OUT/$1.png" "$1" || fail "status bar not legible ($1)"
    SHOT="$1"
}
ink() { # NODE — label ink on the SHOT screenshot; topmost match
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
wait_dimmed() { # ROW-LABEL REFERENCE-LABEL [TRIES] — re-screenshot each poll:
    # the dim is pixels, so the comparison needs the CURRENT render, not the
    # shot taken before the marks landed
    local tries="${3:-20}" i
    for i in $(seq 1 "$tries"); do
        e2e_screenshot "poll" >/dev/null 2>&1 || true
        SHOT="poll"
        if assert_dimmed "$1" "$2" >/dev/null 2>&1; then
            assert_dimmed "$1" "$2"
            return 0
        fi
        sleep 1
    done
    fail "'$1' never dimmed against '$2'"
}
open_show() { # cold launch into the fixture folder
    adb_e shell am force-stop "$PKG"
    e2e_launch "$PKG"
    e2e_wait_text "Movie Player" 30
    e2e_dismiss_cling
    e2e_tap_text "Folders"
    e2e_wait_text "watched_show" 30 || fail "sync/vids root not listed"
    e2e_tap_text "watched_show"
    e2e_wait_text "01-down-watched.mp4" 30 || fail "watched_show did not open"
    sleep 1
}
row_text_present() { # SUBSTRING — any text node contains it
    e2e_text_on_screen "$1"
}
long_press() { # TEXT — same-coords swipe = long press on the exact-text row
    adb_e shell uiautomator dump /data/local/tmp/e2e_dump.xml >/dev/null 2>&1
    local c
    c=$(adb_e shell cat /data/local/tmp/e2e_dump.xml | E2E_TARGET="$1" python3 -c '
import os, re, sys
target = os.environ["E2E_TARGET"]
for node in re.finditer(r"<node [^>]*>", sys.stdin.read()):
    tag = node.group(0)
    t = re.search(r"text=\"([^\"]*)\"", tag)
    b = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", tag)
    if t and b and t.group(1) == target:
        x1, y1, x2, y2 = map(int, b.groups())
        print((x1 + x2) // 2, (y1 + y2) // 2)
        sys.exit(0)
sys.exit(1)') || fail "row not on screen: $1"
    adb_e shell input swipe ${c% *} ${c#* } ${c% *} ${c#* } 650
}
star_count() { # number of "Starred" content-desc nodes on screen
    e2e_dump | grep -oE 'content-desc="Starred"' | wc -l | tr -d ' '
}
bounds_desc() { # DESC [ORDINAL] — "x1 y1 x2 y2" of the ORDINALth (1-based,
    #               default 1 = topmost) content-desc node matching DESC
    e2e_dump | E2E_TARGET="$1" E2E_N="${2:-1}" python3 -c '
import os, re, sys
n = int(os.environ["E2E_N"]); seen = 0
for node in re.finditer(r"<node [^>]*>", sys.stdin.read()):
    tag = node.group(0)
    d = re.search(r"content-desc=\"([^\"]*)\"", tag)
    b = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", tag)
    if d and b and d.group(1) == os.environ["E2E_TARGET"]:
        seen += 1
        if seen == n:
            print(*map(int, b.groups())); sys.exit(0)
sys.exit(1)'
}

# --- leg 1: baseline — catalog rows render unwatched ---------------------------
open_show
shot 01-baseline
assert_full "01-down-watched.mp4" "03-und-fresh.mp4"
assert_full "02-und-watched.mp4" "03-und-fresh.mp4"
row_text_present "Not downloaded" || fail "02 lost its 'Not downloaded' line"
echo "ok: baseline renders the catalog rows unwatched"

# --- leg 2: adopted — watched records dim 01 and 02, not 03 --------------------
seed "$R1" 0      true  "2030-01-02T00:00:00Z"
seed "$R2" 0      true  "2030-01-02T00:00:00Z"
# Host-side probe: the container must answer the app's own query shape
# before the app is blamed for not adopting.
API -X POST "$BASE/media-playback_history/_find" \
    -H 'Content-Type: application/json' \
    -d "{\"selector\":{\"relpath\":{\"\$in\":[\"$R2\"]}}}" | grep -q "$R2" \
    || fail "container does not answer _find for the seeded doc as connor"

open_show
SHOT=02-watched-rows
wait_dimmed "01-down-watched.mp4" "03-und-fresh.mp4"
wait_dimmed "02-und-watched.mp4" "03-und-fresh.mp4"
shot 02-watched-rows
assert_full "03-und-fresh.mp4" "03-und-fresh.mp4"
row_text_present "Not downloaded" || fail "02 lost its 'Not downloaded' line"
echo "ok: watched records dim both rows, watched-or-not-download independent"

# --- leg 3: restart — the watched marks persisted ------------------------------
open_show
wait_dimmed "02-und-watched.mp4" "03-und-fresh.mp4" 25
shot 03-restart
assert_dimmed "01-down-watched.mp4" "03-und-fresh.mp4"
echo "ok: watched marks survive a restart"

# --- leg 4: star a folder from the long-press menu -----------------------------
adb_e shell input keyevent KEYCODE_BACK
sleep 1.5
e2e_wait_text "course_star" 15 || fail "root folder list did not come back"

long_press "watched_show"
e2e_wait_text "Star folder" 10 || fail "menu has no Star folder item"
e2e_text_on_screen "Delete folder everywhere" \
    || fail "existing folder menu actions are gone"
e2e_text_on_screen "Download all" || fail "Download all action is gone"
shot 04a-star-menu
e2e_tap_text "Star folder"
for i in $(seq 1 10); do
    [ "$(star_count)" -ge 1 ] && break
    sleep 1
done
[ "$(star_count)" -ge 1 ] || fail "star indicator never appeared on watched_show"
shot 04-folder-star
echo "ok: watched_show starred; indicator visible"

# course_star: a catalog-only folder, so its row carries a Download-all
# button — the star must sit right-justified LEFT of it.
long_press "course_star"
e2e_wait_text "Star folder" 10 || fail "course_star menu has no Star folder item"
e2e_tap_text "Star folder"
for i in $(seq 1 10); do
    [ "$(star_count)" -ge 2 ] && break
    sleep 1
done
[ "$(star_count)" -ge 2 ] || fail "star indicator never appeared on course_star"
sleep 1
# Rows sort alphabetically: course_star is the FIRST (topmost) starred row.
star=$(bounds_desc "Starred" 1) || fail "course_star's star node not found"
dl=$(bounds_desc "Download all in course_star") \
    || fail "course_star lost its Download-all button"
set -- $star; sx3=$3   # the star's right edge
set -- $dl; dx1=$1     # the button's left edge
[ "$sx3" -le "$dx1" ] || fail "star (right=$sx3) overlaps the Download-all button (left=$dx1)"
shot 05-star-left-of-download
echo "ok: star right=$sx3 sits left of the download button left=$dx1"

# --- leg 5: restart — stars persist; the menu reflects the state ----------------
adb_e shell am force-stop "$PKG"
e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30
e2e_dismiss_cling
e2e_tap_text "Folders"
e2e_wait_text "course_star" 30 || fail "root folder list did not come back"
for i in $(seq 1 10); do
    [ "$(star_count)" -ge 2 ] && break
    sleep 1
done
[ "$(star_count)" -ge 2 ] || fail "stars did not survive the relaunch"
shot 06-stars-persist
echo "ok: stars survive a relaunch"

long_press "watched_show"
e2e_wait_text "Unstar folder" 10 || fail "menu does not read Unstar folder"
shot 07-unstar-menu
e2e_tap_text "Unstar folder"
for i in $(seq 1 10); do
    [ "$(star_count)" -le 1 ] && break
    sleep 1
done
[ "$(star_count)" -le 1 ] || fail "unstar did not remove the indicator"
echo "ok: unstar removes the indicator; the menu named the state"

echo "PASS: catalog-watched"

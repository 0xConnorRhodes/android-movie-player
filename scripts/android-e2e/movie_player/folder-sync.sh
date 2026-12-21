#!/usr/bin/env bash
# movie_player folder-sync — a folder open adopts newer SERVER state into the
# rows without opening the files. Written on the server by another client
# (mpv / the web app), a finished file must gray out and an in-progress one
# must show its "Resume at" line right in the list; an OLDER server doc must
# never regress a newer local position.
#
# Fixtures under folder_sync_show/: 01-e2e-finished.mp4 (server: finished),
# 02-e2e-resume.mp4 (server: in progress at 2:30), 03-e2e-local-newer.mp4
# (local in progress at 2:00 with a NEWER last-sync than the server's old
# 4:00 doc — the no-regression case).
#
# Server state lives in a throwaway CouchDB container on the build host
# (rootless podman, --userns=keep-id — the default userns fails to exec the
# Debian image on this NixOS host), reached by the app through the Server URL
# setting (10.0.2.2 = the emulator's host loopback), so the real
# db.example.com is never touched by a test. The app bakes no
# credentials: the scenario gives the container its own password and
# enters it once through the app's on-device sync setup (Settings),
# exactly as a user would. Legs:
#   1 baseline   cold open with NO server docs: listing renders local state
#                only (nothing blocks on the server) — 03 keeps its local
#                2:00 hint, 01/02 show nothing
#   2 adopted    seed the three server docs, relaunch, reopen the folder:
#                seconds later, without touching anything, 01 is dimmed with
#                no hint, 02 shows "Resume at 2:30", 03 still "Resume at
#                2:00" (the older server doc is ignored)
#   3 playback   opening 02 resumes from the adopted ~2:30, not 0:00
#   4 restart    force-stop + relaunch: adoption survived, 01 still dimmed,
#                03 still unregressed
#   5 unfolded, dark 2076x2152 @480 night mode: same states
#
# Everything is asserted on what a user sees (uiautomator dump + ink
# contrast); the prefs file is never read back through run-as (its on-disk
# copy lags the app). The app IS online here — that is the feature.
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

PKG="${E2E_PKG:?}"
SHOW=/sdcard/sync/vids/folder_sync_show
ASSETS="$(dirname "${BASH_SOURCE[0]}")/assets"
PORT=15984
CDB=couchdb-e2e-folder_sync
BASE="http://127.0.0.1:$PORT"

fail() { echo "FAIL: $*" >&2; exit 1; }

# --- throwaway CouchDB -------------------------------------------------------
TESTPW='e2e-folder-sync-pw'
API() { curl -s -m 8 -u "connor:$TESTPW" "$@"; }

podman rm -f "$CDB" >/dev/null 2>&1 || true
podman run -d --name "$CDB" --userns=keep-id \
    -p "127.0.0.1:$PORT:5984" \
    -e COUCHDB_USER=connor -e COUCHDB_PASSWORD="$TESTPW" \
    docker.io/library/couchdb:3 >/dev/null || fail "couchdb container did not start"

cleanup() {
    podman logs "$CDB" > "$E2E_OUT/couchdb.log" 2>&1 || true
    adb_e shell "run-as $PKG cat files/telemetry/events.jsonl" > "$E2E_OUT/telemetry-events.jsonl" 2>/dev/null || true
    adb_e shell "run-as $PKG cat shared_prefs/settings.xml" > "$E2E_OUT/settings-final.xml" 2>/dev/null || true
    adb_e logcat -d > "$E2E_OUT/logcat.log" 2>/dev/null || true
    podman rm -f "$CDB" >/dev/null 2>&1 || true
    adb_e shell am force-stop "$PKG" >/dev/null 2>&1 || true
    # A leftover Server URL would send other scenarios' best-effort sync at a
    # dead port; wipe both stores for a clean slate.
    adb_e shell "run-as $PKG sh -c 'rm -f shared_prefs/settings.xml shared_prefs/movie_positions.xml'" >/dev/null 2>&1 || true
    adb_e shell wm size reset >/dev/null 2>&1 || true
    adb_e shell wm density reset >/dev/null 2>&1 || true
    e2e_set_night no
}
trap cleanup EXIT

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
R1=folder_sync_show/01-e2e-finished.mp4
R2=folder_sync_show/02-e2e-resume.mp4
R3=folder_sync_show/03-e2e-local-newer.mp4

uri_for() { # FILE — SAF document uri of a file in the fixture folder
    printf 'content://com.android.externalstorage.documents/tree/primary%%3Async%%2Fvids/document/primary%%3Async%%2Fvids%%2Ffolder_sync_show%%2F%s' "$1"
}
U1=$(uri_for 01-e2e-finished.mp4); U2=$(uri_for 02-e2e-resume.mp4); U3=$(uri_for 03-e2e-local-newer.mp4)

# --- fixtures + prefs, cold ---------------------------------------------------
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
adb_e shell mkdir -p "$SHOW"
adb_e push "$ASSETS/e2e-short.mp4" "$SHOW/01-e2e-finished.mp4" >/dev/null
adb_e push "$ASSETS/e2e-testsrc.mp4" "$SHOW/02-e2e-resume.mp4" >/dev/null
adb_e push "$ASSETS/e2e-testsrc.mp4" "$SHOW/03-e2e-local-newer.mp4" >/dev/null

adb_e shell am force-stop "$PKG"
# Server URL at the throwaway CouchDB (10.0.2.2 = host loopback from the AVD);
# 03's local state is NEWER than its (later-seeded) server doc: watched to
# 2:00, last-sync 2030-06-01 > the doc's 2030-01-01. A buggy reconcile would
# rewind the row to the doc's 4:00 (mid-file values on purpose: a position at
# or past the 4:00 end is finished by design — see played-gray leg 6 — and
# would read as a finish, not a regression).
adb_e shell "run-as $PKG sh -c 'mkdir -p shared_prefs && cat > shared_prefs/settings.xml'" <<XML
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <boolean name="sync_enabled" value="true" />
    <boolean name="logging_enabled" value="true" />
    <string name="api_base">http://10.0.2.2:$PORT</string>
</map>
XML
adb_e shell "run-as $PKG sh -c 'mkdir -p shared_prefs && cat > shared_prefs/movie_positions.xml'" <<XML
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <long name="pos:$U3" value="120000" />
    <long name="syp:$U3" value="120000" />
    <string name="syn:$U3">2030-06-01T00:00:00Z</string>
</map>
XML

# --- helpers ------------------------------------------------------------------
row_hint() { # NAME — the "Resume at ..." line in NAME's row, empty when none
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
# In the unified (downloads-only) row the hint is a segment of the meta
# line, so match it anywhere in the text.
_, y2 = titles[0]
print(next((t for t, h1, _ in nodes if "Resume at" in t and y2 - 6 <= h1 <= y2 + 90), ""))'
}
assert_hint() { # NAME [empty] — the row has a "Resume at" line, or none
    local h
    h=$(row_hint "$1") || fail "row not on screen: $1"
    if [ "${2:-}" = empty ]; then
        [ -z "$h" ] || fail "'$1' shows unexpected hint: $h"
        echo "ok: '$1' has no resume hint"
    else
        # substring: the hint shares the meta line with duration and size
        [[ "$h" == *"$2"* ]] || fail "'$1' hint is '$h', want '$2'"
        echo "ok: '$1' -> $h"
    fi
}
wait_hint() { # NAME TEXT [TIMEOUT_S] — poll until the row's hint reads TEXT
    # (TEXT matches anywhere in the meta line: duration and size share it)
    local t="${3:-25}" i h
    for i in $(seq 1 "$t"); do
        h=$(row_hint "$1" 2>/dev/null) && [[ "$h" == *"$2"* ]] && return 0
        sleep 1
    done
    fail "'$1' never showed hint '$2' (last: '$(row_hint "$1" 2>/dev/null || echo NONE)')"
}
hint_seconds() { # "... Resume at m:ss" — seconds
    python3 -c '
import sys
parts = [int(p) for p in sys.argv[1].split("Resume at ")[-1].split(":")]
print(sum(v * 60 ** i for i, v in enumerate(reversed(parts))))' "$1"
}
shot() { # NAME — screenshot + dump + status bar check (played-gray pattern)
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
assert_dimmed() { # ROW-LABEL REFERENCE-LABEL — at most 0.8x the reference ink
    local a b
    a=$(ink "$1"); b=$(ink "$2")
    [ "$b" -ge 60 ] || fail "reference '$2' ink too faint to compare: $b"
    [ $((a * 100)) -le $((b * 80)) ] || fail "'$1' is not dimmed: ink $a vs '$2' ink $b"
    echo "ok: '$1' ink $a <= 0.8 x '$2' ink $b"
}
assert_full() { # ROW-LABEL REFERENCE-LABEL — at least 0.8x the reference ink
    local a b
    a=$(ink "$1"); b=$(ink "$2")
    [ "$a" -ge 60 ] || fail "'$1' ink too faint to be a drawn label: $a"
    [ $((a * 100)) -ge $((b * 80)) ] || fail "'$1' is dimmed: ink $a vs '$2' ink $b"
    echo "ok: '$1' ink $a >= 0.8 x '$2' ink $b"
}
open_show() { # cold launch into the fixture folder
    adb_e shell am force-stop "$PKG"
    e2e_launch "$PKG"
    e2e_wait_text "Movie Player" 30
    e2e_dismiss_cling
    e2e_tap_text "Folders"
    e2e_wait_text "folder_sync_show" 15 || fail "sync/vids root not listed"
    e2e_tap_text "folder_sync_show"
    e2e_wait_text "01-e2e-finished.mp4" 15 || fail "folder_sync_show did not open"
}
back_to_list() { # leave the player; the folder is still open behind it
    local i
    for i in 1 2 3 4 5; do
        if e2e_text_on_screen "01-e2e-finished.mp4"; then e2e_dismiss_cling; return 0; fi
        if e2e_text_on_screen "Got it"; then e2e_tap_text "Got it" || true; sleep 1; continue; fi
        adb_e shell input keyevent KEYCODE_BACK
        sleep 1.5
    done
    fail "never left the player"
}

# --- on-device sync setup -----------------------------------------------------
# The sync URL is already in prefs (written above); the username/password
# half of the once-only setup goes through the real Settings UI.
adb_e shell am force-stop "$PKG"
e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30
e2e_dismiss_cling
e2e_tap_text "Settings"
e2e_wait_text "Accent color" 15 || fail "settings did not open"
e2e_scroll_to_text "Server username" 24 || fail "username field never appeared"
e2e_tap_text "Server username"
sleep 1
adb_e shell input text 'connor'
# Dismiss the IME before scrolling on: with the keyboard up, a scroll
# swipe can start on the keyboard and glide-type a word into the still
# focused username field (one run stored the username as "connor to"
# and every sync call then 401'd).
adb_e shell input keyevent KEYCODE_BACK
sleep 1
e2e_scroll_to_text "Server password" 24 || fail "password field never appeared"
e2e_tap_text "Server password"
sleep 1
adb_e shell input text "$TESTPW"
sleep 2
adb_e shell input keyevent KEYCODE_BACK
sleep 1
adb_e shell input keyevent KEYCODE_BACK
sleep 1
# Background the app before any force-stop: SharedPreferences apply()
# writes flush deterministically when the activity stops (QueuedWork),
# while a kill can race the async disk write and lose the setup.
adb_e shell input keyevent KEYCODE_HOME
sleep 2
# Verify the setup persisted across a relaunch before relying on it: the
# section's not-set-up note must be gone and the username value present.
adb_e shell am force-stop "$PKG"
e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30
e2e_dismiss_cling
e2e_tap_text "Settings"
e2e_wait_text "Accent color" 15 || fail "settings did not reopen"
e2e_scroll_to_text "Server username" 24 || fail "username field missing after relaunch"
if e2e_text_on_screen "Sync is not set up yet"; then
    adb_e shell "run-as $PKG cat shared_prefs/settings.xml" > "$E2E_OUT/settings-after-relaunch.xml" || true
    adb_e logcat -d -t 400 > "$E2E_OUT/logcat-after-relaunch.txt" || true
    fail "sync setup did not persist across relaunch"
fi
e2e_text_on_screen "connor" || fail "username value missing after relaunch"
e2e_dump | grep -q 'text="connor ' && fail "username value mangled (IME glide-typed into it)"
adb_e shell "run-as $PKG cat shared_prefs/settings.xml" > "$E2E_OUT/settings-verified.xml" || true
adb_e shell input keyevent KEYCODE_BACK
sleep 1

# First launch: grant the sync/vids folder through the SAF picker if needed.
adb_e shell am force-stop "$PKG"
e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30
e2e_dismiss_cling
e2e_tap_text "Folders"
sleep 2
if ! e2e_text_on_screen "folder_sync_show"; then
    e2e_wait_text "Add folder" 15
    e2e_tap_text "Add folder"
    sleep 2
    e2e_wait_text "USE THIS FOLDER" 20 || fail "folder picker did not open"
    # Grant the sync/vids TREE itself (the app's browse target), not the
    # fixture folder: navigate the picker into vids, confirm the fixture is
    # visible there, then USE THIS FOLDER on the current folder.
    if ! e2e_text_on_screen "folder_sync_show"; then
        e2e_scroll_to_text "sync" 6 || fail "picker lists no 'sync'"
        e2e_tap_text "sync"; sleep 1.5
        e2e_scroll_to_text "vids" 6 || fail "picker lists no 'vids'"
        e2e_tap_text "vids"; sleep 1.5
        e2e_wait_text "folder_sync_show" 15 || fail "fixture folder not in vids"
    fi
    e2e_tap_text "USE THIS FOLDER"
    e2e_wait_text "ALLOW" 10
    e2e_tap_text "ALLOW"
    e2e_wait_text "folder_sync_show" 20 || fail "sync/vids grant did not land"
fi

# Cold relaunch with the grant in place; from here every open is open_show.
open_show

# --- leg 1: baseline — the listing renders local state only -------------------
# No server docs exist yet, so this open's reconcile fetches nothing: rows
# show exactly the local state, and the list never waited on the server.
assert_hint "01-e2e-finished.mp4" empty
assert_hint "02-e2e-resume.mp4" empty
assert_hint "03-e2e-local-newer.mp4" "Resume at 2:00"
shot 01-baseline
assert_full "01-e2e-finished.mp4" "03-e2e-local-newer.mp4"
echo "ok: baseline renders local state only"

# --- leg 2: adopted — server state lands in the rows, no file opened ----------
seed "$R1" 0      true  "2030-01-02T00:00:00Z"
seed "$R2" 150000 false "2030-01-02T00:00:01Z"
# 03's server doc is deliberately OLD: the device's last-sync is newer.
seed "$R3" 240000 false "2030-01-01T00:00:00Z"  # 4:00, old

# Host-side probe: the container must answer the app's own query shape
# with the app's credentials before the app is blamed for not adopting.
API -X POST "$BASE/media-playback_history/_find" \
    -H 'Content-Type: application/json' \
    -d "{\"selector\":{\"relpath\":\"$R2\"}}" | grep -q "$R2" \
    || fail "container does not answer _find for the seeded doc as connor"

open_show
wait_hint "02-e2e-resume.mp4" "Resume at 2:30" 25 \
    || fail "folder reconcile never adopted the server resume position"
sleep 1
shot 02-adopted
assert_hint "01-e2e-finished.mp4" empty
assert_hint "02-e2e-resume.mp4" "Resume at 2:30"
assert_hint "03-e2e-local-newer.mp4" "Resume at 2:00"
assert_dimmed "01-e2e-finished.mp4" "03-e2e-local-newer.mp4"
assert_full "03-e2e-local-newer.mp4" "02-e2e-resume.mp4"

# --- leg 3: playback honors the adopted position -------------------------------
e2e_tap_text "02-e2e-resume.mp4" || fail "02 not tappable"
e2e_session_wait PLAYING 20 || fail "02 never started playing"
back_to_list
# Resume from ~2:30 plus a few played seconds; a no-adopt build would sit near 0:00.
h=$(row_hint "02-e2e-resume.mp4") || fail "02's row vanished"
[ -n "$h" ] || fail "02 lost its resume hint after resuming"
secs=$(hint_seconds "$h")
[ "$secs" -ge 150 ] && [ "$secs" -le 195 ] \
    || fail "02 resumed at ${secs}s — the adopted 2:30 was not honored"
echo "ok: 02 resumed from the adopted position (${secs}s)"

# --- leg 4: restart — adoption is durable, no regression -----------------------
open_show
shot 03-restart
assert_hint "01-e2e-finished.mp4" empty
assert_dimmed "01-e2e-finished.mp4" "03-e2e-local-newer.mp4"
assert_hint "03-e2e-local-newer.mp4" "Resume at 2:00"
# 02 now carries the position leg 3 produced locally; just confirm the row.
row_hint "02-e2e-resume.mp4" >/dev/null || fail "02's row missing after restart"

# --- leg 5: unfolded, dark ------------------------------------------------------
adb_e shell wm size 2076x2152
adb_e shell wm density 480
sleep 3
e2e_set_night yes
sleep 1
if ! e2e_text_on_screen "01-e2e-finished.mp4"; then
    e2e_wait_text "Movie Player" 15 || fail "app not back after the configuration change"
    e2e_tap_text "Folders"
    sleep 2
    e2e_tap_text "folder_sync_show"
    e2e_wait_text "01-e2e-finished.mp4" 15 || fail "folder list not back after the configuration change"
fi
sleep 1
shot 04-unfolded-dark
assert_hint "01-e2e-finished.mp4" empty
h=$(row_hint "02-e2e-resume.mp4") || fail "02's row missing (unfolded)"
case "$h" in *"Resume at "*) ;; *) fail "02 has no resume hint (unfolded): '$h'";; esac
assert_hint "03-e2e-local-newer.mp4" "Resume at 2:00"
assert_dimmed "01-e2e-finished.mp4" "03-e2e-local-newer.mp4"

adb_e shell wm size reset
adb_e shell wm density reset
e2e_set_night no

echo "OK: a folder open adopts newer server state into the rows (finished grays out, resume line appears) without opening anything; older server docs never regress newer local positions"

#!/usr/bin/env bash
# movie_player pip — the PiP button on the player's bottom toolbar pops the
# video out into the system picture-in-picture window (built-in Android PiP,
# same system surface as YouTube / Google Maps):
#
#   1. button enters PiP (paused is fine — explicit user intent)
#   2. pressing HOME while playing auto-enters PiP (S+ setAutoEnterEnabled,
#      kept in sync with play state by PlayerScreen)
#   3. playback keeps running and advancing while floating
#   4. expanding back returns a working player, controls re-shown
#   5. HOME while paused does NOT enter PiP
#
# Deterministic signals:
#   - "is the activity in PiP": dumpsys activity <pkg> mWindowingMode=pinned
#     (the activity's last-reported merged configuration; fullscreen tasks
#     report mWindowingMode=fullscreen)
#   - "is playback running / where": the ACTIVE media session record in
#     dumpsys media_session (state=PLAYING + advancing position)
# uiautomator dumps take ~2.5s on this emulator, which races the 3s OSD
# auto-hide while playing — so every OSD interaction uses the one-dump
# pattern (single dump captures node + coords, then tap coords directly,
# never dump-then-dump-again). While paused the OSD never auto-hides.
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

PKG="${E2E_PKG:?}"
CENTER_X=540; CENTER_Y=1150
VID=/sdcard/sync/vids/e2e-testsrc.mp4
ASSET="$(dirname "${BASH_SOURCE[0]}")/assets/e2e-testsrc.mp4"

adb_e shell cmd connectivity airplane-mode enable >/dev/null 2>&1 || true
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true

fail() { echo "FAIL: $1"; exit 1; }

# --- exact-text node center (dump text equality, not substring) ---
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
tap_exact() { # TEXT/DESC — retried: dumps intermittently return empty on a
    # loaded host (broken pipe / partial trees), and a single miss reads as a
    # missing button.
    local c i
    for i in 1 2 3; do
        c=$(node_exact "$1") && adb_e shell input tap $c && return 0
        sleep 1.2
    done
    return 1
}

scroll_and_tap() { # TEXT MAX_SWIPES
    local text="$1" max="$2" i
    for i in $(seq 1 "$max"); do
        if e2e_text_on_screen "$text"; then tap_exact "$text"; return 0; fi
        adb_e shell input swipe 540 1800 540 600 400
        sleep 1
    done
    e2e_text_on_screen "$text" && { tap_exact "$text"; return 0; }
    return 1
}

# pip_active — the app's activity window is the system PiP window. Polled:
# a single grep after a fixed sleep loses on a loaded host (the pinned-window
# state takes seconds to settle under emulator load, and the transition out
# of pip on expand has its own latency).
pip_active() {
    local i
    for i in 1 2 3 4 5 6 7 8; do
        adb_e shell dumpsys activity "$PKG" | grep -q "mWindowingMode=pinned" && return 0
        sleep 1
    done
    return 1
}

# pip_inactive — polled complement for the "no longer pinned" asserts.
pip_inactive() {
    local i
    for i in 1 2 3 4 5 6 7 8; do
        adb_e shell dumpsys activity "$PKG" | grep -q "mWindowingMode=pinned" || return 0
        sleep 1
    done
    return 1
}

# sess — "STATE POSITION" of the app's active media session record (e.g.
# "PLAYING 3162"). The ACTIVE record is the one with active=true.
sess() {
    adb_e shell dumpsys media_session | python3 -c '
import re, sys
dump = sys.stdin.read()
for block in dump.split("package="):
    if not block.startswith("com.connor.movieplayer"): continue
    if "active=true" not in block: continue
    m = re.search(r"state=PlaybackState \{state=([A-Z]+)\(\d+\), position=(\d+)", block)
    if m:
        print(m.group(1), m.group(2))
    break'
}

# osd_up — the bottom toolbar (transport controls) is on screen. Polled:
# right after expanding from PiP the controls fade in while the dump takes
# seconds on a loaded host.
osd_up() {
    local i
    for i in 1 2 3 4 5 6; do
        if e2e_text_on_screen "Got it"; then
            e2e_dismiss_cling || true   # immersive re-entry re-arms the cling
        fi
        e2e_text_on_screen "Back 30s" && return 0
        sleep 1.2
    done
    return 1
}

# settle_paused — leave the player PAUSED with the OSD visible, using ONE
# dump per step (pause via the OSD button; re-show the OSD with a center tap
# whenever the 3s auto-hide — it only fires while playing — beats us).
settle_paused() {
    local i xml play pb
    tap_exact "Got it" 2>/dev/null || true   # dismiss immersive tutorial
    # Pause deterministically first (lib.sh primitive): while PLAYING the OSD
    # auto-hides after 3s and dumps land too late; the primitive dispatches a
    # session pause, falls back to the shade card / gutter-tap-kept OSD, and
    # seeds the cached Pause coordinate. The loop below still handles the
    # cling and verifies Play-desc + Back 30s.
    e2e_player_pause "$E2E_OUT/pip-pause-center.txt" || true
    for i in 1 2 3 4 5 6; do
        xml=$(e2e_dump) || continue
        play=$(echo "$xml" | grep -oE 'content-desc="(Play|Pause)"' | head -1 | cut -d'"' -f2)
        pb=$(echo "$xml" | E2E_PB=1 python3 -c '
import re, sys
xml = sys.stdin.read()
for node in re.finditer(r"<node [^>]*>", xml):
    tag = node.group(0)
    dm = re.search(r"content-desc=\"([^\"]*)\"", tag)
    if not dm or dm.group(1) not in ("Play", "Pause"): continue
    bm = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", tag)
    if not bm: continue
    x1,y1,x2,y2 = map(int, bm.groups()); print((x1+x2)//2,(y1+y2)//2); sys.exit(0)
sys.exit(1)')
        [ "$play" = "Play" ] && [ -n "$pb" ] && return 0   # paused, controls up
        if [ -z "$play" ]; then                             # OSD hidden
            adb_e shell input tap $CENTER_X $CENTER_Y
            sleep 1.2
        elif [ -n "$pb" ]; then                             # playing — pause it
            adb_e shell input tap $pb
            sleep 0.8
        fi
    done
    return 1
}

# --- seed the video + open the player (idempotent across scenarios) ---
adb_e shell mkdir -p /sdcard/sync/vids
if ! adb_e shell "ls $VID" >/dev/null 2>&1; then
    adb_e push "$ASSET" "$VID" >/dev/null
fi

adb_e shell am force-stop "$PKG"
e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30

if ! e2e_text_on_screen "e2e-testsrc.mp4"; then
    e2e_tap_text "Folders"
    sleep 2
    # persisted system SAF grant (per-app AVD survives runs) -> the
    # Folders tab lists the video directly; the picker flow below is the
    # fresh-install path
    if ! e2e_text_on_screen "e2e-testsrc.mp4"; then
    # fresh install: grant the sync/vids folder through the SAF picker
    # (same flow as gesture-defaults)
    e2e_wait_text "Add folder" 15
    tap_exact "Add folder"
    sleep 2
    e2e_wait_text "USE THIS FOLDER" 20
    if ! e2e_text_on_screen "e2e-testsrc.mp4"; then
        sleep 2   # let the picker's entry animation settle
        scroll_and_tap "sync" 5
        sleep 1.5
        scroll_and_tap "vids" 5
        sleep 1.5
        e2e_wait_text "e2e-testsrc.mp4" 15
    fi
    tap_exact "USE THIS FOLDER"
    e2e_wait_text "ALLOW" 10
    tap_exact "ALLOW"
    e2e_wait_text "e2e-testsrc.mp4" 20
    fi
fi
tap_exact "e2e-testsrc.mp4"
sleep 3

settle_paused || fail "could not reach paused+OSD state at start"
# If the previous run watched to the end, the resume sits at the last frame —
# seek back a minute so assertions about "playback advances" have room.
tap_exact "Back 30s" || fail "seek back 1/2"
sleep 0.6
tap_exact "Back 30s" || fail "seek back 2/2"
sleep 0.6
e2e_screenshot 01-paused-osd

# --- 1. PiP button pops the video out (paused is fine — explicit intent) ---
tap_exact "Picture in picture" || fail "PiP button not on the bottom toolbar"
sleep 3
pip_active || fail "PiP button did not enter picture-in-picture"
e2e_text_on_screen "Back 30s" && fail "OSD chrome visible inside PiP window"
e2e_screenshot 02-pip-window
echo "sess in pip (paused): $(sess)"

# --- 2. expand back: controls re-appear (paused -> no auto-hide race) ---
adb_e shell am start -n "$PKG/.MainActivity" >/dev/null
sleep 2.5
pip_inactive || fail "still pinned after expand"
osd_up || fail "player controls not shown after expanding from PiP"
e2e_screenshot 03-expanded-controls

# --- 3. resume + HOME -> auto-enter PiP, playback keeps running ---
tap_exact "Play" || fail "Play button missing"
sleep 1
sess | grep -q "^PLAYING" || fail "not playing before HOME"
adb_e shell input keyevent KEYCODE_HOME
sleep 3
pip_active || fail "HOME while playing did not auto-enter PiP"
P1=$(sess); sleep 3; P2=$(sess)
echo "sess in pip: $P1 -> $P2"
[ "$P1" != "$P2" ] || fail "session state frozen in PiP"
echo "$P1" | grep -q "^PLAYING" || fail "playback not running in PiP"
echo "$P2" | grep -q "^PLAYING" || fail "playback not running in PiP (+3s)"
[ "${P1#* }" -lt "${P2#* }" ] || fail "position not advancing in PiP"
e2e_screenshot 04-pip-home-auto

# --- 4. expand back mid-play: player functional, then pause it ---
adb_e shell am start -n "$PKG/.MainActivity" >/dev/null
sleep 2.5
pip_inactive || fail "still pinned after expand (playing)"
sess | grep -q "^PLAYING" || fail "playback interrupted by expand"
# settle_paused re-shows the OSD (taps the video) and pauses via the
# transport button — proving the player UI is fully functional after
# expanding from PiP mid-play. A direct "tap center then dump" assert
# would race the 3s auto-hide (a dump takes ~2.5s).
settle_paused || fail "player not usable after expanding from PiP mid-play"
e2e_screenshot 05-expanded-playing

# --- 5. HOME while paused -> no PiP ---
adb_e shell input keyevent KEYCODE_HOME
sleep 3
pip_inactive || fail "HOME while paused entered PiP (should not)"
e2e_screenshot 06-home-paused-no-pip

echo "PASS: pip"

#!/usr/bin/env bash
# movie_player gesture-settings — the Settings "Player gestures" section must
# actually drive the player: remap single tap from show/hide-controls to
# play/pause, verify the player obeys (live, and after a process restart),
# then reset to defaults and verify the default mapping returns.
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

PKG="${E2E_PKG:?}"
CENTER_X=540; CENTER_Y=1150

adb_e shell cmd connectivity airplane-mode enable >/dev/null 2>&1 || true
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true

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

# --- seed the video + folder grant (fresh emulators have neither) ---
VID=/sdcard/sync/vids/e2e-testsrc.mp4
ASSET="$(dirname "${BASH_SOURCE[0]}")/assets/e2e-testsrc.mp4"
adb_e shell mkdir -p /sdcard/sync/vids
if ! adb_e shell "ls $VID" >/dev/null 2>&1; then
    adb_e push "$ASSET" "$VID" >/dev/null
fi

# ensure_row ROW_LABEL — scroll the settings column until the row label
# is on screen WITH its chips (label at least ~600px above the bottom so
# the wrapped FlowRow lines below it are visible too). Scrolls down first,
# then up (the row may be above the viewport after earlier scrolling).
# SWIPE SHAPE MATTERS: short 500px injected drags repeatedly fail to
# scroll this list when the start point lands on a chip line or the
# preamp slider (the drag is claimed instead of handed to the scroll
# container), and which line sits at a given y shifts with the section's
# content — one run wedged 30 iterations that way. So: ~800px drags,
# start points cycling (1900/1600/2200 down, 1000/1300/700 up), which
# empirically moved the list from every position tried.
ensure_row() { # ROW_LABEL [MAX_Y=1700] — scroll until the label sits
    # above MAX_Y (default leaves room for the row's wrapped chips below)
    local i y maxy="${2:-1700}" sy
    for i in $(seq 1 30); do
        y=$(e2e_dump | E2E_TARGET="$1" python3 -c '
import os, re, sys
xml = sys.stdin.read(); target = os.environ["E2E_TARGET"]
for n in re.finditer(r"<node [^>]*>", xml):
    t = n.group(0)
    tm = re.search(r"text=\"([^\"]*)\"", t)
    if tm and tm.group(1) == target:
        bm = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", t)
        if bm: print(bm.group(2)); sys.exit(0)
sys.exit(1)
') || true
        if [ -n "$y" ] && [ "$y" -lt "$maxy" ] 2>/dev/null; then return 0; fi
        if [ "$i" -le 16 ]; then
            # scroll down, start point cycled (see header comment)
            case $((i % 3)) in
                0) sy=2200 ;;
                1) sy=1900 ;;
                2) sy=1600 ;;
            esac
            adb_e shell input swipe 540 $sy 540 $((sy - 800)) 400
        else
            # scroll back up (the label may be above after overshoot);
            # start point cycled for the same reason
            case $((i % 3)) in
                0) sy=700 ;;
                1) sy=1000 ;;
                2) sy=1300 ;;
            esac
            adb_e shell input swipe 540 $sy 540 $((sy + 800)) 400
        fi
        sleep 1
    done
    return 1
}

# chip_state ROW_LABEL CHIP_LABEL — prints "x y checked" for the chip whose
# label matches exactly and which sits below the row label (chips repeat
# across rows; only position disambiguates). The checked state lives on the
# chip's checkable ancestor, not on the label text node, so parse the real
# XML tree.
chip_state() {
    local i
    for i in 1 2 3; do
        if e2e_dump | E2E_ROW="$1" E2E_CHIP="$2" E2E_ROWS="Show / hide controls|Toggle zoom|Play / pause|Seek back 30s|Seek forward 30s|Brightness up|Brightness down|Playback sync" python3 -c '
import os, sys
import xml.etree.ElementTree as ET
xml = sys.stdin.read(); row = os.environ["E2E_ROW"]; chip = os.environ["E2E_CHIP"]
rows = os.environ["E2E_ROWS"].split("|")
try:
    root = ET.fromstring(xml)
except ET.ParseError:
    sys.exit("dump unparseable")
def center(n):
    b = n.get("bounds", "[0,0][0,0]").strip("[]").split("][")
    x1, y1 = map(int, b[0].split(",")); x2, y2 = map(int, b[1].split(","))
    return (x1 + x2) // 2, (y1 + y2) // 2
def text_of(n):
    return n.get("text") or n.get("content-desc") or ""
row_y = next((center(n)[1] for n in root.iter("node") if text_of(n) == row), None)
if row_y is None:
    sys.exit("row label not found: " + row)
# ceiling: the next action row label below ours (chips of a row can wrap
# onto several FlowRow lines, so a fixed window is unreliable)
ceiling = min(
    [center(n)[1] for n in root.iter("node")
     if text_of(n) in rows and center(n)[1] > row_y + 50] or [10**9])
for n in root.iter("node"):
    if text_of(n) != chip:
        continue
    x, y = center(n)
    if row_y < y < ceiling:
        # walk up to the checkable chip container for the state
        def find_ancestor(target, node=root):
            for c in node:
                if c is target:
                    return node
                r = find_ancestor(target, c)
                if r is not None:
                    return r
            return None
        a = find_ancestor(n)
        checked = "?"
        while a is not None and a.get("checkable") != "true":
            a = find_ancestor(a)
        if a is not None:
            checked = a.get("checked", checked)
        print(x, y, checked)
        sys.exit(0)
sys.exit("chip not found under row: " + chip)
'; then return 0; fi
        sleep 1
    done
    return 1
}

tap_chip() { # ROW_LABEL CHIP_LABEL
    local out; out=$(chip_state "$1" "$2") || return 1
    adb_e shell input tap $(echo "$out" | cut -d' ' -f1,2)
}

play_state() {
    local i out
    for i in 1 2 3 4 5; do
        out=$(e2e_dump | grep -oE 'content-desc="(Play|Pause)"' | head -1 | cut -d'"' -f2)
        [ -n "$out" ] && { echo "$out"; return 0; }
        sleep 1
    done
    return 1
}
osd_visible() { e2e_text_on_screen "Back 30s"; }

# dump_state — ONE dump snapshot into globals: OSD=1 if controls visible,
# PLAY="Play" (paused) / "Pause" (playing) / "" (OSD hidden), PB="x y" center
# of the play/pause button. One dump per check avoids races between separate
# dumps (the OSD auto-hides 3s after showing while playing).
dump_state() {
    local xml
    xml=$(e2e_dump) || { OSD=0; PLAY=""; PB=""; return 1; }
    if echo "$xml" | grep -qF "Back 30s"; then OSD=1; else OSD=0; fi
    PLAY=$(echo "$xml" | grep -oE 'content-desc="(Play|Pause)"' | head -1 | cut -d'"' -f2)
    PB=$(echo "$xml" | E2E_PB=1 python3 -c '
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
    return 0
}

# settle_paused — leave the player PAUSED with the OSD visible. Media key
# events never reach the app's session, so pause via the OSD button; the
# OSD is re-shown with a single tap when the 3s auto-hide beats us.
settle_paused() {
    local i
    tap_exact "Got it" 2>/dev/null || true   # dismiss immersive tutorial
    for i in 1 2 3 4 5; do
        dump_state || continue
        if [ "$OSD" = "1" ] && [ "$PLAY" = "Play" ]; then return 0; fi
        if [ "$OSD" = "0" ]; then
            adb_e shell input tap $CENTER_X $CENTER_Y
            sleep 1
            dump_state || continue
        fi
        if [ "$PLAY" = "Pause" ] && [ -n "$PB" ]; then
            adb_e shell input tap $PB
            sleep 0.5
            dump_state || continue
        fi
        if [ "$OSD" = "1" ] && [ "$PLAY" = "Play" ]; then return 0; fi
    done
    echo "settle debug, screen texts:" >&2
    e2e_dump | grep -oE '(text|content-desc)="[^"]+"' | sort -u | head -14 >&2
    return 1
}

open_player() { # from Home: open the test video, leave it PAUSED with OSD up
    adb_e shell am force-stop "$PKG"
    e2e_launch "$PKG"
    e2e_wait_text "e2e-testsrc.mp4" 30
    tap_exact "e2e-testsrc.mp4"
    sleep 3
    settle_paused
}

open_gesture_settings() { # from Home: Settings → Gestures row → the page
    tap_exact "Settings"
    e2e_wait_text "Gestures" 10
    tap_exact "Gestures"
    e2e_wait_text "Player gestures" 10
    local i sy
    for i in 1 2 3 4 5 6; do
        e2e_text_on_screen "Show / hide controls" && return 0
        # ~800px drags with cycled starts — short drags can be claimed by
        # the chip/slider they start on (see ensure_row header)
        case $((i % 3)) in
            0) sy=2200 ;;
            1) sy=1900 ;;
            2) sy=1600 ;;
        esac
        adb_e shell input swipe 540 $sy 540 $((sy - 800)) 400
        sleep 1
    done
    e2e_wait_text "Show / hide controls" 5
}


# playback truth from the MediaSession state string (no OSD needed —
# after remapping, no gesture shows the controls; the dumpsys position
# field is stale and never advances, only the state is reliable)
is_playing() {
    local st
    st=$(adb_e shell dumpsys media_session | grep -oE "state=(PLAYING|PAUSED)\([0-9]+\)" | head -1 | tr -d "\r")
    [ "$st" = "state=PLAYING(3)" ]
}

open_player_raw() { # open the video, no settle (gesture map may be remapped)
    adb_e shell am force-stop "$PKG"
    e2e_launch "$PKG"
    e2e_wait_text "e2e-testsrc.mp4" 30
    tap_exact "e2e-testsrc.mp4"
    sleep 2
    # The OSD shows for ~3s after open (each seek-button tap refreshes the
    # timer) — rewind well away from the end of the video: position is
    # restored across runs and an ended clip never reads as playing.
    local i t m sec pos
    for i in 1 2 3 4 5 6; do
        pos=$(e2e_dump | grep -oE 'text="[0-9]+:[0-9]{2}"' | head -1 | cut -d'"' -f2)
        case "$pos" in
            [0-9]*:[0-9][0-9]) m=$((10#${pos%%:*})); sec=$((10#${pos##*:})) ;;
            *) break ;;
        esac
        t=$((m * 60 + sec))
        [ "$t" -lt 180 ] && break
        tap_exact "Back 30s" || break
        sleep 0.6
    done
    tap_exact "Got it" 2>/dev/null || true
}

# ---------------------------------------------------------------- defaults ok
adb_e shell am force-stop "$PKG"
# start from the default gesture map even if a previous scenario run
# remapped it (wipe prefs; the SAF grant lives in the system, not prefs)
adb_e shell "run-as $PKG rm shared_prefs/settings.xml" >/dev/null 2>&1 || true
e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30

if ! e2e_text_on_screen "e2e-testsrc.mp4"; then
    e2e_tap_text "Folders"
    sleep 2
    # persisted system SAF grant (per-app AVD survives runs) -> the
    # Folders tab lists the video directly; the picker flow below is the
    # fresh-install path
    if ! e2e_text_on_screen "e2e-testsrc.mp4"; then
    # fresh emulator: grant the sync/vids folder through the SAF picker
    # (same flow as gesture-defaults)
    e2e_wait_text "Add folder" 15
    tap_exact "Add folder"
    sleep 2
    e2e_wait_text "USE THIS FOLDER" 20
    if ! e2e_text_on_screen "e2e-testsrc.mp4"; then
        sleep 2
        scroll_and_tap "sync" 5
        sleep 1.5
        scroll_and_tap "vids" 5
        sleep 1.5
    fi
    tap_exact "USE THIS FOLDER"
    e2e_wait_text "ALLOW" 10 || true
    tap_exact "ALLOW" 2>/dev/null || true
    e2e_wait_text "e2e-testsrc.mp4" 20
    fi
fi
tap_exact "e2e-testsrc.mp4"
sleep 3
settle_paused || { echo "FAIL: could not reach paused+OSD state at start"; exit 1; }
adb_e shell input keyevent 4   # system back: player -> Home (the OSD
                                # Back button races the auto-hide)
e2e_wait_text "Recent" 10

open_gesture_settings
ensure_row "Show / hide controls" || { echo "FAIL: controls row not found"; exit 1; }
chip_state "Show / hide controls" "Single tap" | awk '{print "default controls/single:", $3}'
ensure_row "Toggle zoom" || { echo "FAIL: zoom row not found"; exit 1; }
chip_state "Toggle zoom" "Long press" | awk '{print "default zoom/longpress:", $3}'
ensure_row "Play / pause" || { echo "FAIL: play/pause row not found"; exit 1; }
chip_state "Play / pause" "Two-finger tap" | awk '{print "default play/twofinger:", $3}'
ensure_row "Brightness up" || { echo "FAIL: brightness row not found"; exit 1; }
chip_state "Brightness up" "Two-finger hold + swipe up" | awk '{print "default bright/swipeup:", $3}'
e2e_screenshot 01-gesture-settings-defaults

# ---------------------------------------------------------------- remap
# take Single tap away from Show / hide controls, give it to Play / pause
ensure_row "Show / hide controls" || { echo "FAIL: controls row not found"; exit 1; }
tap_chip "Show / hide controls" "Single tap" || { echo "FAIL: deselect chip not found"; exit 1; }
sleep 0.5
ensure_row "Play / pause" || { echo "FAIL: play/pause row not found"; exit 1; }
tap_chip "Play / pause" "Single tap" || { echo "FAIL: target chip not found"; exit 1; }
sleep 0.5
e2e_screenshot 02-gesture-settings-remapped
chip_state "Play / pause" "Single tap" | awk '{print "remapped play/single:", $3}'

tap_exact "Back"           # settings top-bar back arrow -> Home
sleep 1.5

# ---------------------------------------------------------------- live change
open_player_raw
sleep 1                     # let playback get going
P1=$(is_playing && echo yes || echo no)
adb_e shell input tap $CENTER_X $CENTER_Y
sleep 1.2                   # single-tap-confirmed delay + margin
P2=$(is_playing && echo yes || echo no)
[ "$P1" != "$P2" ] \
    || { echo "FAIL: remapped single tap did not toggle play/pause ($P1 -> $P2)"; exit 1; }
if osd_visible; then
    echo "FAIL: remapped single tap still toggled the controls"; exit 1
fi
e2e_screenshot 03-remap-live-player

# ---------------------------------------------------------------- persistence
open_player_raw
sleep 1
P1=$(is_playing && echo yes || echo no)
adb_e shell input tap $CENTER_X $CENTER_Y
sleep 1.2
P2=$(is_playing && echo yes || echo no)
[ "$P1" != "$P2" ] \
    || { echo "FAIL: remap did not survive restart ($P1 -> $P2)"; exit 1; }
if osd_visible; then
    echo "FAIL: remapped tap toggled controls after restart"; exit 1
fi
e2e_screenshot 04-remap-survived-restart

# ---------------------------------------------------------------- reset
adb_e shell input keyevent 4   # player -> Home
e2e_wait_text "Recent" 10
open_gesture_settings
ensure_row "Reset to defaults" 2200 || { echo "FAIL: reset row not found"; exit 1; }
tap_exact "Reset to defaults" || { echo "FAIL: reset link not found"; exit 1; }
sleep 0.5
e2e_screenshot 05-gesture-settings-reset
tap_exact "Back"
sleep 1.5

open_player
adb_e shell input tap $CENTER_X $CENTER_Y
sleep 1.2
if osd_visible; then echo "FAIL: reset did not restore single-tap controls toggle"; exit 1; fi
adb_e shell input tap $CENTER_X $CENTER_Y
sleep 1.2
osd_visible || { echo "FAIL: default single tap lost after reset round-trip"; exit 1; }
e2e_screenshot 06-defaults-restored

echo "gesture-settings: all assertions passed"

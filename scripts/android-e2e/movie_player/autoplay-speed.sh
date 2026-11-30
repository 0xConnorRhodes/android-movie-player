#!/usr/bin/env bash
# movie_player autoplay-speed — playback speed (and per-file preamp dB)
# stay correct when autoplay advances to the next video:
#   * 01 plays at its seeded per-file speed 1.4x (first item of the
#     session seeds the session speed) and its seeded preamp -5 dB
#   * autoplay ON: 01 ends naturally, 02 starts on its own, and the
#     player's ACTUAL speed — the speed= field of the app's active
#     media session PlaybackState in dumpsys media_session, the e2e
#     equivalent of player.playbackParameters.speed — is still 1.4
#     with NO manual speed interaction after the advance (pre-fix it
#     read 1.0: play() re-applied the new file's own saved speed,
#     the 1x default, while the UI pill kept showing 1.4x)
#   * the preamp on 02 reads back its own per-file -3 dB on the pill
#     (gain is per-file by design: the UI, keyed by uri, and the
#     effect, reapplied in play()/onMediaItemTransition, move to the
#     new file's value together — no display/actual divergence)
#   * unfolded leg repeats the advance and the speed read-back
# Fixture: assets/e2e-silence.mp4 (137s) under three names in
# autoplay_speed_show/. Speed/gain seeded through the app's own
# PositionStore keys (spd:<uri> / db:<uri> in movie_positions.xml,
# the same keys the UI writes — cf. 05-volume.sh).
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

PKG="${E2E_PKG:?}"
SHOW=/sdcard/sync/vids/autoplay_speed_show
ASSET="$(dirname "${BASH_SOURCE[0]}")/assets/e2e-short.mp4"

adb_e shell cmd connectivity airplane-mode enable >/dev/null 2>&1 || true
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
adb_e shell wm size reset >/dev/null 2>&1 || true
adb_e shell wm density reset >/dev/null 2>&1 || true

scr_w() { adb_e shell wm size | grep -oE '[0-9]+x[0-9]+' | tail -1 | cut -dx -f1; }
scr_h() { adb_e shell wm size | grep -oE '[0-9]+x[0-9]+' | tail -1 | cut -dx -f2; }
show_controls() { adb_e shell input tap $(($(scr_w) / 2)) $(($(scr_h) * 48 / 100)); sleep 1; }

node_exact() {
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
scroll_and_tap() {
    local text="$1" max="$2" i
    for i in $(seq 1 "$max"); do
        if e2e_text_on_screen "$text"; then tap_exact "$text"; return 0; fi
        adb_e shell input swipe 540 1800 540 600 400
        sleep 1
    done
    e2e_text_on_screen "$text" && { tap_exact "$text"; return 0; }
    return 1
}

autoplay_node() {
    e2e_dump | python3 -c '
import re, sys
xml = sys.stdin.read()
for node in re.finditer(r"<node [^>]*>", xml):
    tag = node.group(0)
    dm = re.search(r"content-desc=\"(Autoplay[^\"]*)\"", tag)
    if not dm: continue
    bm = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", tag)
    if not bm: continue
    cm = re.search(r"checked=\"(\w+)\"", tag)
    x1,y1,x2,y2 = map(int, bm.groups())
    print((x1+x2)//2, (y1+y2)//2, dm.group(1), cm.group(1) if cm else "?")
    sys.exit(0)
'
}
autoplay_desc() {
    local d i
    for i in 1 2 3 4 5 6 7 8; do
        d=$(autoplay_node | awk '{print $3, $4}')
        [ -n "$d" ] && { printf '%s' "$d"; return 0; }
        show_controls
    done
    printf '%s' "$d"
}
tap_autoplay() {
    local n i xml
    for i in 1 2 3 4 5 6; do
        xml=$(e2e_dump || true)
        if [ -z "$xml" ]; then sleep 1.5; continue; fi
        n=$(printf '%s' "$xml" | python3 -c '
import re, sys
xml = sys.stdin.read()
for node in re.finditer(r"<node [^>]*>", xml):
    tag = node.group(0)
    dm = re.search(r"content-desc=\"(Autoplay[^\"]*)\"", tag)
    if not dm: continue
    bm = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", tag)
    if bm:
        x1,y1,x2,y2 = map(int, bm.groups())
        print((x1+x2)//2, (y1+y2)//2)
        break
')
        if [ -n "$n" ]; then adb_e shell input tap $n; return 0; fi
        show_controls
    done
    return 1
}

latest_title() {
    adb_e shell "run-as $PKG cat shared_prefs/movie_recents.xml" 2>/dev/null \
        | grep -oE '01-first\.mp4|02-second\.mp4|03-third\.mp4' | head -1
}
wait_latest() {
    local name="$1" t="${2:-30}" i
    for i in $(seq 1 "$t"); do
        [ "$(latest_title)" = "$name" ] && return 0
        sleep 0.5
    done
    echo "FAIL: latest played never became: $name (latest: $(latest_title))" >&2
    return 1
}

# sess_speed — actual playback speed of the app's active media session
# (PlaybackState speed=, published by the player itself).
sess_speed() {
    # There can be more than one movieplayer session block (a stale
    # stopped one beside the live one): prefer a PLAYING block's
    # speed, else the largest speed any active block reports.
    adb_e shell dumpsys media_session | python3 -c '
import re, sys
dump = sys.stdin.read()
playing = None; speeds = []
for block in dump.split("package="):
    if not block.startswith("com.connor.movieplayer"): continue
    if "active=true" not in block: continue
    m = re.search(r"state=PlaybackState \{state=([A-Z]+)\(\d+\).*?speed=([0-9.]+)", block, re.S)
    if not m: continue
    speeds.append(float(m.group(2)))
    if m.group(1) == "PLAYING": playing = float(m.group(2))
if playing is not None: print(playing)
elif speeds: print(max(speeds))' | tr -d '\r'
}
wait_speed() { # EXPECTED [TIMEOUT_S] — poll until the actual speed matches
    local want="$1" t="${2:-15}" i got
    for i in $(seq 1 "$t"); do
        got=$(sess_speed)
        if [ -n "$got" ] && python3 -c "exit(0 if abs(float('$got') - float('$want')) < 0.01 else 1)" 2>/dev/null; then
            echo "actual playback speed: $got (expected $want, current: $(latest_title))"
            return 0
        fi
        sleep 0.2
    done
    echo "FAIL: actual playback speed never became $want (last: $got, current: $(latest_title))" >&2
    adb_e shell dumpsys media_session 2>/dev/null | grep -A3 -B1 'movieplayer' | grep -E 'PlaybackState|package=' | head -20 >&2 || true
    return 1
}

# pill_text PATTERN — first dump text matching PATTERN (e.g. '-3dB', '1.4x')
dismiss_cling() { # the immersive full-screen education overlay, once per AVD
    if e2e_text_on_screen "Got it"; then e2e_tap_text "Got it" || true; sleep 1; fi
}
pill_text() {
    # The OSD auto-hides after ~3s and a uiautomator dump on a loaded
    # emulator can take that long, so a dump-then-toggle loop keeps
    # missing the visible window. Tap (toggle) and dump immediately:
    # every other iteration lands on a freshly shown OSD.
    local i v
    dismiss_cling
    for i in $(seq 1 10); do
        show_controls
        v=$(e2e_dump | grep -oE -- "$1" | head -1)
        [ -n "$v" ] && { printf '%s' "$v"; return 0; }
        sleep 0.5
    done
    return 1
}

# --- seed -----------------------------------------------------------------
adb_e shell mkdir -p "$SHOW"
# All three are the 137s silence clip: an 8s first file proved too
# short to read back reliably, since the dumps between the tap and
# the first speed poll can exceed its whole 5.7s at 1.4x on a loaded
# emulator, leaving only the ended state's 0.0 to read.
adb_e push "$(dirname "${BASH_SOURCE[0]}")/assets/e2e-silence.mp4" "$SHOW/01-first.mp4" >/dev/null
adb_e push "$(dirname "${BASH_SOURCE[0]}")/assets/e2e-silence.mp4" "$SHOW/02-second.mp4" >/dev/null
adb_e push "$(dirname "${BASH_SOURCE[0]}")/assets/e2e-silence.mp4" "$SHOW/03-third.mp4" >/dev/null

uri_for() { # FILE — SAF document uri for a file in the seeded folder
    printf 'content://com.android.externalstorage.documents/tree/primary%%3Async%%2Fvids/document/primary%%3Async%%2Fvids%%2Fautoplay_speed_show%%2F%s' "$1"
}
# One cold launch first so the app's shared_prefs directory exists for
# the seed below on a fresh AVD.
e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30
adb_e shell am force-stop "$PKG"
adb_e shell "run-as $PKG sh -c 'cat > shared_prefs/movie_positions.xml'" <<XML
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <float name="spd:$(uri_for 01-first.mp4)" value="1.4" />
    <float name="db:$(uri_for 01-first.mp4)" value="-5.0" />
    <float name="db:$(uri_for 02-second.mp4)" value="-3.0" />
    <float name="db:$(uri_for 03-third.mp4)" value="-3.0" />
</map>
XML
adb_e shell "run-as $PKG rm -f shared_prefs/movie_recents.xml" >/dev/null 2>&1 || true
echo "seeded prefs: $(adb_e shell "run-as $PKG cat shared_prefs/movie_positions.xml" 2>/dev/null | tr -d '\n')"

e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30
e2e_tap_text "Folders"
sleep 2
if ! e2e_text_on_screen "autoplay_speed_show"; then
    e2e_wait_text "Add folder" 15
    tap_exact "Add folder"
    sleep 2
    e2e_wait_text "USE THIS FOLDER" 20
    if ! e2e_text_on_screen "autoplay_speed_show"; then
        sleep 2
        scroll_and_tap "sync" 5
        sleep 1.5
        scroll_and_tap "vids" 5
        sleep 1.5
        e2e_wait_text "autoplay_speed_show" 15
    fi
    tap_exact "USE THIS FOLDER"
    e2e_wait_text "ALLOW" 10
    tap_exact "ALLOW"
    e2e_wait_text "autoplay_speed_show" 20
fi
e2e_screenshot 01-folder-list
e2e_assert_status_bar_legible "$E2E_OUT/01-folder-list.png" "folder list folded" || true

# --- folded leg: 01 at 1.4x, autoplay advance to 02 keeps 1.4x ------------
tap_exact "autoplay_speed_show"
e2e_wait_text "01-first.mp4" 15
tap_exact "01-first.mp4"
dismiss_cling
wait_latest "01-first.mp4" 20
# Each dumpsys poll takes ~1s on a loaded emulator, so poll tight.
wait_speed 1.4 40 || { echo "FAIL: first video did not play at its seeded 1.4x" >&2; exit 1; }
show_controls
[ "$(pill_text '-5dB')" = "-5dB" ] || { echo "FAIL: preamp pill on 01 is not its seeded -5dB" >&2; e2e_dump | grep -oE '(text|content-desc)="[^"]+"' | sort -u | head -50 >&2; exit 1; }
echo "preamp on 01-first.mp4: -5dB (per-file seed)"
e2e_screenshot 02-first-at-1.4x
[ "$(autoplay_desc)" = "Autoplay off" ] || { echo "FAIL: autoplay not off on cold start: $(autoplay_desc)" >&2; exit 1; }
tap_autoplay
[ "$(autoplay_desc)" = "Autoplay on" ] || { echo "FAIL: autoplay did not turn on: $(autoplay_desc)" >&2; exit 1; }
# No speed interaction from here: the advance must keep 1.4x on its own.
wait_latest "02-second.mp4" 300 || { echo "FAIL: autoplay did not advance to 02" >&2; exit 1; }
wait_speed 1.4 10 || { echo "FAIL: speed reset on autoplay advance" >&2; exit 1; }
show_controls
got_db=$(pill_text '-3dB') || true # assignment would trip set -e on pill_text failure before the check below can report it
[ "$got_db" = "-3dB" ] || { echo "FAIL: preamp pill after advance is not the new file's -3dB (got: $got_db)" >&2; e2e_dump | grep -oE '(text|content-desc)="[^"]+"' | sort -u | head -50 >&2; exit 1; }
echo "preamp after advance: -3dB (new file's per-file value, applied and displayed together)"
e2e_screenshot 03-advanced-speed-kept

# --- unfolded leg: 02 keeps playing across the fold change, then the
# advance to 03 (~98s later) must also keep 1.4x ---------------------------
adb_e shell wm size 2076x2152
adb_e shell wm density 480
sleep 3
e2e_screenshot 04-playing-unfolded
e2e_assert_status_bar_legible "$E2E_OUT/04-playing-unfolded.png" "player unfolded" || true
wait_latest "03-third.mp4" 300 || { echo "FAIL: autoplay did not advance to 03 unfolded" >&2; exit 1; }
wait_speed 1.4 10 || { echo "FAIL: speed reset on the unfolded autoplay advance" >&2; exit 1; }
e2e_screenshot 05-advanced-unfolded
adb_e shell wm size reset
adb_e shell wm density reset

echo "OK: autoplay advance kept actual playback speed at 1.4x with no manual speed interaction (folded and unfolded); preamp read back -5dB on 01 and the new file's -3dB after the advance"

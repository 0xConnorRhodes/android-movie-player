#!/usr/bin/env bash
# movie_player autoplay-screen-off — autoplay advance with the screen OFF:
#   * folder with three 8s videos, autoplay ON, play the first
#   * turn the emulator screen OFF (KEYCODE_POWER, keyguard) before the
#     first video ends
#   * while the screen is STILL off, the first video ending must start
#     the second on its own (ground truth: the app's recents store,
#     written synchronously by play(), plus dumpsys media_session state)
#   * wake the screen afterwards and record the state (if the advance
#     only happens on wake, the screen-off assertions above fail)
# Ground truth while asleep follows pip-screen-off.sh: uiautomator dumps
# and screenshots are black/noise then, so use dumpsys media_session and
# run-as shared_prefs reads, which work with the display asleep.
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

PKG="${E2E_PKG:?}"
SHOW=/sdcard/sync/vids/autoplay_show
OTHER=/sdcard/sync/vids/autoplay_other
ASSET="$(dirname "${BASH_SOURCE[0]}")/assets/e2e-short.mp4"

adb_e shell cmd connectivity airplane-mode enable >/dev/null 2>&1 || true
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true

fail() { echo "FAIL: $1" >&2; exit 1; }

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
        adb_e shell input swipe 540 1800 540 600 400; sleep 1
    done
    e2e_text_on_screen "$text" && { tap_exact "$text"; return 0; }
    return 1
}
tap_autoplay() {
    local n i xml
    for i in 1 2 3 4 5 6; do
        xml=$(e2e_dump || true)
        if [ -z "$xml" ]; then sleep 1.5; continue; fi
        if printf '%s' "$xml" | grep -qF '"Got it"'; then tap_exact "Got it" || true; sleep 1; continue; fi
        n=$(printf '%s' "$xml" | python3 -c '
import re, sys
xml = sys.stdin.read()
for node in re.finditer(r"<node [^>]*>", xml):
    tag = node.group(0)
    dm = re.search(r"content-desc=\"(Autoplay[^\"]*)\"", tag)
    if not dm: continue
    bm = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", tag)
    if bm:
        x1,y1,x2,y2 = map(int, bm.groups()); print((x1+x2)//2, (y1+y2)//2); break
')
        if [ -n "$n" ]; then adb_e shell input tap $n; return 0; fi
        show_controls
    done
    return 1
}
latest_title() {
    adb_e shell "run-as $PKG cat shared_prefs/movie_recents.xml" 2>/dev/null \
        | grep -oE '01-first\.mp4|02-second\.mp4|03-third\.mp4|01-other\.mp4' | head -1
}
sess_state() {
    adb_e shell dumpsys media_session | python3 -c '
import re, sys
dump = sys.stdin.read()
for block in dump.split("package="):
    if not block.startswith("com.connor.movieplayer"): continue
    if "active=true" not in block: continue
    m = re.search(r"state=PlaybackState \{state=([A-Z]+)\(\d+\)", block)
    if m: print(m.group(1))
    break' | tr -d '\r'
}
screen_asleep() { adb_e shell dumpsys power | grep -q "mWakefulness=Asleep"; }
screen_off() {
    adb_e shell svc power stayon false >/dev/null 2>&1 || true
    local i=0
    while ! screen_asleep && [ $i -lt 4 ]; do
        adb_e shell input keyevent KEYCODE_POWER; sleep 2; i=$((i+1))
    done
    screen_asleep
}
wake_unlock() {
    local i
    for i in 1 2 3 4; do adb_e shell input keyevent KEYCODE_POWER; sleep 2; screen_asleep || break; done
    for i in 1 2 3; do
        if adb_e shell dumpsys window policy 2>/dev/null | grep -q "showing=true"; then
            adb_e shell input swipe 540 2200 540 600 200; sleep 1
        else break; fi
    done
    adb_e shell svc power stayon true >/dev/null 2>&1 || true
}

# --- seed ---
adb_e shell mkdir -p "$SHOW" "$OTHER"
for f in 01-first.mp4 02-second.mp4 03-third.mp4; do adb_e push "$ASSET" "$SHOW/$f" >/dev/null; done
adb_e push "$ASSET" "$OTHER/01-other.mp4" >/dev/null
adb_e shell am force-stop "$PKG"
e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30
e2e_tap_text "Folders"
sleep 2
if ! e2e_text_on_screen "autoplay_show"; then
    e2e_wait_text "Add folder" 15; tap_exact "Add folder"; sleep 2
    e2e_wait_text "USE THIS FOLDER" 20
    if ! e2e_text_on_screen "autoplay_show"; then
        sleep 2; scroll_and_tap "sync" 5; sleep 1.5; scroll_and_tap "vids" 5; sleep 1.5
        e2e_wait_text "autoplay_show" 15
    fi
    tap_exact "USE THIS FOLDER"; e2e_wait_text "ALLOW" 10; tap_exact "ALLOW"
    e2e_wait_text "autoplay_show" 20
fi
tap_exact "autoplay_show"
e2e_wait_text "01-first.mp4" 15
tap_exact "01-first.mp4"
sleep 2
[ "$(sess_state)" = "PLAYING" ] || fail "first video not playing (state: $(sess_state))"
# Pause deterministically via the media session so the slow toggle
# hunt below cannot run past the end of the 8s fixture.
adb_e shell cmd media_session dispatch pause >/dev/null 2>&1 || true
sleep 1
[ "$(sess_state)" != "PLAYING" ] || fail "dispatch pause did not pause"
# Turn autoplay ON while paused (arms autoplay; no advance until end).
tap_autoplay || fail "autoplay toggle not found"
sleep 1
[ "$(sess_state)" != "PLAYING" ] || fail "toggling autoplay started playback"
adb_e shell cmd media_session dispatch play >/dev/null 2>&1 || true
sleep 1
[ "$(sess_state)" = "PLAYING" ] || fail "dispatch play did not resume (state: $(sess_state))"
# --- screen OFF before the 8s first video ends ---
screen_off || fail "screen did not sleep after KEYCODE_POWER"
echo "screen asleep; latest=$(latest_title) state=$(sess_state)"
# Poll while STILL asleep, past the end of 01 (8s) and into 02.
ADV=""
for i in $(seq 1 30); do
    screen_asleep || fail "screen woke mid-leg (test artifact)"
    if [ "$(latest_title)" = "02-second.mp4" ]; then ADV=1; break; fi
    sleep 1
done
STATE_OFF=$(sess_state); LATEST_OFF=$(latest_title)
echo "screen-off check: latest=$LATEST_OFF state=$STATE_OFF asleep=$(screen_asleep && echo yes || echo no)"
[ -n "$ADV" ] || fail "autoplay did NOT advance with screen off (latest while asleep: $LATEST_OFF, state: $STATE_OFF)"
[ "$STATE_OFF" = "PLAYING" ] || fail "second video not PLAYING with screen off (state: $STATE_OFF)"
e2e_screenshot 01-advanced-screen-off || true
# --- wake: state after wake, for the record ---
wake_unlock
sleep 1
echo "after wake: latest=$(latest_title) state=$(sess_state)"
echo "OK: autoplay advanced 01 -> 02 and kept playing with the screen off (state while asleep: $STATE_OFF)"

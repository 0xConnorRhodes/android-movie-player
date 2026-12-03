#!/usr/bin/env bash
# movie_player pip-screen-off — the PiP lock/screen-off bug (2026-11 fix):
# locking the phone / screen-off while floating in PiP must NOT stop
# playback. Before the fix MainActivity.onStop() treated every onStop while
# still flagged as PiP as an X-dismissal and stopped the player — screen
# off included. The fix gates that stop on PowerManager.isInteractive, and
# the ExoPlayer builder sets WAKE_MODE_LOCAL so decode keeps running with
# the display asleep.
#
# 2026-12-03: the dismissal behavior changed at Connor's request. A lit-
# screen dismissal no longer stops playback either: MainActivity.onStop
# hands off to the background service (PipDismissal), keeping the position
# bookkeeping stop() did. Leg 4 asserts the new behavior.
#
#   1. playing -> HOME auto-enters PiP (playing)            [regression prep]
#   2. KEYCODE_POWER: screen sleeps. Session stays PLAYING, the app's own
#      saved position (5s saveCurrent loop, movie_positions.xml) keeps
#      advancing, process keeps the same pid          [the fix, deterministic]
#   3. wake + (keyguard) unlock: PiP window still pinned, still playing
#   4. DISMISSING the PiP window on a LIT screen hands off to background
#      audio: window gone, session stays PLAYING, the app's saved position
#      keeps advancing                  [2026-12-03 behavior change]
#
# Ground truth while the display is asleep (uiautomator dumps and
# screenshots are black/noise then — apps/android/learnings/
# e2e-screen-sleep-black-screenshots.md):
#   - dumpsys media_session: the app's ACTIVE session record reads
#     state=PLAYING with an advancing position
#   - `run-as $PKG cat shared_prefs/movie_positions.xml`: only a live,
#     decoding player advances this — a stale PlaybackState record can
#     extrapolate forever, this cannot lie
#   - pidof: same pid across the screen-off window
#
# The runner pins `svc power stayon true`; this scenario must unset it for
# the power leg (and restores it after) or the screen refuses to sleep.
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

PKG="${E2E_PKG:?}"
CENTER_X=540; CENTER_Y=1150
VID=/sdcard/sync/vids/e2e-testsrc.mp4
ASSET="$(dirname "${BASH_SOURCE[0]}")/assets/e2e-testsrc.mp4"

# Offline like every other movie_player scenario (pip.sh): the granted
# sync/vids folder makes this file sync-active, and an online app races
# the position assertions with its own pushes/reconciles (and would push
# fixture progress to the real sync server).
adb_e shell cmd connectivity airplane-mode enable >/dev/null 2>&1 || true
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true

fail() { echo "FAIL: $1"; exit 1; }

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

# pip_active — the app's activity is the system PiP window. Reads the LIVE
# task list, not dumpsys activity <pkg>: after a dismissal the activity's
# stale mLastReportedMergedConfiguration still carries
# mWindowingMode=pinned forever, which would make every post-dismiss
# assertion fail against a window that no longer exists.
pip_active() {
    adb_e shell dumpsys activity activities | grep -q "Task{.*$PKG.*mode=pinned"
}

# sess — "STATE POSITION" of the app's active media session record.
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

# saved_pos — the playback position the app itself persisted (ms) for the
# fixture video. Written by PlayerConnection.saveCurrent every 5s while
# playing; a dead/paused player leaves it frozen.
saved_pos() {
    adb_e shell "run-as $PKG cat shared_prefs/movie_positions.xml" | python3 -c '
import re, sys
xml = sys.stdin.read()
for m in re.finditer(r"<long name=\"pos:[^\"]*e2e-testsrc\.mp4\" value=\"(\d+)\"", xml):
    print(m.group(1)); sys.exit(0)
print("none")'
}

screen_asleep() {
    adb_e shell dumpsys power | grep -q "mWakefulness=Asleep"
}

settle_paused() {
    local i xml play pb
    tap_exact "Got it" 2>/dev/null || true   # dismiss immersive tutorial
    # Deterministic pause first (lib.sh primitive): while PLAYING the OSD
    # auto-hides after 3s and dumps land too late to catch it.
    e2e_player_pause "$E2E_OUT/pso-pause-center.txt" || true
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

wake_unlock() { # wake the screen and swipe a non-secure keyguard away if shown
    local i
    for i in 1 2 3 4; do
        adb_e shell input keyevent KEYCODE_POWER
        sleep 2
        screen_asleep || break
    done
    screen_asleep && return 0
    for i in 1 2 3; do
        if adb_e shell dumpsys window policy 2>/dev/null | grep -q "showing=true"; then
            adb_e shell input swipe 540 2200 540 600 200
            sleep 1
        else
            return 0
        fi
    done
    return 0
}

# dismiss_pip — dismiss the PiP window the way the user does: tap the
# window once to surface the SystemUI PiP overlay, then hit the Dismiss
# (X) button. The overlay is NOT in the uiautomator tree (SystemUI window,
# invisible to dumps), so the X is tapped by geometry: SystemUI pins the
# menu buttons at fixed 24dp insets from the pinned task's corners.
pip_pin_bounds() { # prints "l t r b" of the pinned task, empty if none
    adb_e shell dumpsys activity activities | python3 -c '
import sys, re
for line in sys.stdin:
    if "mWindowingMode=pinned" not in line: continue
    m = re.search(r"mBounds=Rect\((\d+), ?(\d+) - (\d+), ?(\d+)\)", line)
    if m: print(*m.groups()); break'
}
dismiss_pip() {
    local b dens x y
    b=$(pip_pin_bounds) || true
    [ -n "$b" ] || fail "no pinned task to dismiss"
    dens=$(adb_e shell wm density | grep -oE "[0-9]+" | head -1); dens=${dens:-440}
    set -- $b
    adb_e shell input tap $(( ( $1 + $3 ) / 2 )) $(( ( $2 + $4 ) / 2 ))   # surface the overlay
    sleep 2.5                                                            # menu must settle — a tap
                                                                         # during the open animation is eaten
    x=$(( $3 - 24 * dens / 160 )); y=$(( $2 + 24 * dens / 160 ))          # the X button
    adb_e shell input tap $x $y
    sleep 1.5
    if pip_active; then   # one retry; never re-tap center while the menu
                          # is open — that hits its EXPAND button instead
        b=$(pip_pin_bounds)
        if [ -n "$b" ]; then
            set -- $b
            adb_e shell input tap $(( ( $1 + $3 ) / 2 )) $(( ( $2 + $4 ) / 2 ))
            sleep 2.5
            adb_e shell input tap $x $y
            sleep 1.5
        fi
    fi
}

# --- seed the video + open the player (same fixture as pip.sh) ---
adb_e shell mkdir -p /sdcard/sync/vids
if ! adb_e shell "ls $VID" >/dev/null 2>&1; then
    adb_e push "$ASSET" "$VID" >/dev/null
fi

adb_e shell am force-stop "$PKG"
e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30

# Home screen carries the status bar (the player is immersive) — posture
# screenshots for the status-bar checks come from here.
e2e_screenshot 00-home-library
e2e_assert_status_bar_legible "$E2E_OUT/00-home-library.png" home-library

if ! e2e_text_on_screen "e2e-testsrc.mp4"; then
    e2e_tap_text "Folders"
    sleep 2
    if ! e2e_text_on_screen "e2e-testsrc.mp4"; then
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
            e2e_wait_text "e2e-testsrc.mp4" 15
        fi
        tap_exact "USE THIS FOLDER"
        e2e_wait_text "ALLOW" 10
        tap_exact "ALLOW"
        e2e_wait_text "e2e-testsrc.mp4" 20
    fi
fi
e2e_screenshot 01-home-with-video
tap_exact "e2e-testsrc.mp4"
sleep 3

settle_paused || fail "could not reach paused+OSD state at start"
# Room for the screen-off playback window: seek back a minute into the
# 4-minute fixture so nothing runs off the end mid-test.
tap_exact "Back 30s" || fail "seek back 1/2"
sleep 0.6
tap_exact "Back 30s" || fail "seek back 2/2"
sleep 0.6
e2e_screenshot 02-player-paused-osd

# --- 1. play + HOME -> auto-enter PiP, playing ---
tap_exact "Play" || fail "Play button missing"
sleep 1
sess | grep -q "^PLAYING" || fail "not playing before HOME"
adb_e shell input keyevent KEYCODE_HOME
sleep 3
pip_active || fail "HOME while playing did not auto-enter PiP"
sess | grep -q "^PLAYING" || fail "not playing in PiP"
e2e_screenshot 03-pip-playing

# --- 2. screen off while floating: playback must survive ---
adb_e shell svc power stayon false >/dev/null 2>&1 || true
# The sleep can lag under concurrent e2e load; only press while awake so a
# landed-but-slow press is never toggled back awake.
i=0
while ! screen_asleep && [ $i -lt 4 ]; do
    adb_e shell input keyevent KEYCODE_POWER
    sleep 2
    i=$((i+1))
done
screen_asleep || fail "screen did not sleep after KEYCODE_POWER"

PID1=$(adb_e shell pidof "$PKG" | tr -d '\r ')
S1=$(sess); POS1=$(saved_pos)
[ -n "$PID1" ] || fail "process died on screen-off entry"
echo "$S1" | grep -q "^PLAYING" || fail "not playing at screen-off (state: '$S1')"
sleep 14   # > 2x the 5s saveCurrent interval
PID2=$(adb_e shell pidof "$PKG" | tr -d '\r ')
S2=$(sess); POS2=$(saved_pos)
screen_asleep || fail "screen woke mid-leg (test artifact)"
[ "$PID1" = "$PID2" ] || fail "process restarted during screen-off ($PID1 -> $PID2)"
echo "$S2" | grep -q "^PLAYING" || fail "session left PLAYING during screen-off ('$S1' -> '$S2')"
[ "${S2#* }" -gt "${S1#* }" ] || fail "session position frozen during screen-off ('$S1' -> '$S2')"
case "$POS1$POS2" in *none*) fail "saved position unreadable ('$POS1'/'$POS2')";; esac
POS_DIFF=$(( POS2 - POS1 ))
[ "$POS_DIFF" -ge 5000 ] || fail "app-saved position did not advance during screen-off (${POS1} -> ${POS2})"
echo "screen-off leg: session '$S1' -> '$S2', saved pos ${POS1} -> ${POS2} (pid $PID1)"
# informational: AudioFlinger's view of the app's player while asleep
adb_e shell dumpsys audio | grep -i "movieplayer" | grep -i "state" | head -3 || true

# --- 3. wake + unlock: PiP window returns, still playing ---
wake_unlock
sleep 1.5
screen_asleep && fail "screen did not wake"
pip_active || fail "PiP window lost across screen-off"
S3=$(sess)
echo "$S3" | grep -q "^PLAYING" || fail "not playing after wake ('$S3')"
e2e_screenshot 04-awake-pip-again
adb_e shell svc power stayon true >/dev/null 2>&1 || true

# --- 4. dismissing PiP on a LIT screen hands off to background audio ---
# Connor (2026-12-03): the X must not stop playback — the audio continues
# in PlaybackService. Assert the window is gone, the session stays
# PLAYING, and the app's own saved position keeps advancing (only a
# live, decoding player moves it).
dismiss_pip
pip_active && fail "PiP window not dismissed"
S4=$(sess)
echo "$S4" | grep -q "^PLAYING" || fail "playback stopped on PiP dismissal ('$S4')"
POS3=$(saved_pos)
sleep 7
S5=$(sess)
POS4=$(saved_pos)
echo "$S5" | grep -q "^PLAYING" || fail "session left PLAYING after dismissal ('$S4' -> '$S5')"
case "$POS3$POS4" in *none*) fail "saved position unreadable ('$POS3'/'$POS4')";; esac
POS_DIFF=$(( POS4 - POS3 ))
[ "$POS_DIFF" -ge 3000 ] || fail "saved position did not advance in background after dismissal (${POS3} -> ${POS4})"
echo "dismissal leg: session '$S4' -> '$S5', saved pos ${POS3} -> ${POS4} (background audio)"
e2e_screenshot 05-after-dismiss

echo "PASS: pip-screen-off"

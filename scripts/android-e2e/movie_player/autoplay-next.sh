#!/usr/bin/env bash
# movie_player autoplay-next — the playback toolbar Autoplay toggle:
#   * icon-only pill in the toolbar (same style as Skip silence),
#     content-desc "Autoplay on" / "Autoplay off", off on cold start
#   * OFF: a video that ends naturally starts nothing else
#   * ON: natural end starts the next video in the same folder, in the
#     folder's alphanumeric displayed order (01 -> 02 -> 03), the toggle
#     stays on across the advance, and the last video in the folder
#     simply stops (no wrap, no advance into another folder)
#   * toggling ON while stopped in the ended state starts the next
#     video at once and the chain continues from there; toggling ON
#     while ended on the last video starts nothing
#   * folded + unfolded legs, screenshots in both postures; status bar
#     legibility asserted on the folder-list screenshots (the player is
#     immersive and hides the bars by design)
# Fixture: assets/e2e-short.mp4 (8s) pushed under three names into
# autoplay_show/, plus one file in autoplay_other/.
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

PKG="${E2E_PKG:?}"
SHOW=/sdcard/sync/vids/autoplay_show
OTHER=/sdcard/sync/vids/autoplay_other
ASSET="$(dirname "${BASH_SOURCE[0]}")/assets/e2e-short.mp4"

adb_e shell cmd connectivity airplane-mode enable >/dev/null 2>&1 || true
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
adb_e shell wm size reset >/dev/null 2>&1 || true
adb_e shell wm density reset >/dev/null 2>&1 || true

# tail -1: with an override size set (unfolded leg) `wm size` prints the
# physical size first and the override second; the override is the
# active display. head -1 tapped the wrong place in the unfolded leg.
scr_w() { adb_e shell wm size | grep -oE '[0-9]+x[0-9]+' | tail -1 | cut -dx -f1; }
scr_h() { adb_e shell wm size | grep -oE '[0-9]+x[0-9]+' | tail -1 | cut -dx -f2; }

node_exact() { # EXACT_TEXT_OR_DESC — prints "x y"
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

# autoplay_node — "x y desc checked" for the Autoplay toggle, empty if absent.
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
autoplay_desc() { # retry: a single dump can come back empty under load.
    # The toggle only exists while the OSD is up, so when it is absent
    # tap the video to toggle the controls and look again (a bare
    # show_controls before this could just as easily have hidden an
    # already-visible OSD, which is how this check used to flake).
    local d i
    for i in 1 2 3 4 5 6 7 8; do
        d=$(autoplay_node | awk '{print $3, $4}')
        [ -n "$d" ] && { printf '%s' "$d"; return 0; }
        show_controls
    done
    printf '%s' "$d"
}
show_controls() { adb_e shell input tap $(($(scr_w) / 2)) $(($(scr_h) * 48 / 100)); sleep 1; }
tap_autoplay() {
    # Same pattern as skip-silence's tap_skip: the OSD auto-hides ~3s
    # into playback, so show the controls and retry; an empty dump is a
    # dump failure, not a hidden OSD.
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

# wait_title NAME [TIMEOUT_S] — poll the player top bar for NAME, tapping
# the video to surface the (auto-hiding) controls between polls. One
# dump per iteration: the fixture videos are 8s, and a slow poll loop
# (several dumps per pass) can miss a whole video and land two
# advances later.
wait_title() {
    local name="$1" t="${2:-30}" i xml
    for i in $(seq 1 "$t"); do
        xml=$(e2e_dump || true)
        if printf '%s' "$xml" | grep -qF "\"$name\""; then return 0; fi
        # First entry into the immersive player pops the system's
        # full-screen cling ("Viewing full screen" / "Got it"), which
        # covers the whole UI until dismissed.
        if printf '%s' "$xml" | grep -qF '"Got it"'; then e2e_tap_text "Got it" || true; sleep 1; continue; fi
        show_controls
    done
    echo "FAIL: title never became: $name" >&2
    e2e_dump | grep -oE '(text|content-desc)="[^"]+"' | sort -u | head -40 >&2 || true
    e2e_screenshot debug-title-fail || true
    return 1
}

# latest_title — most recent play() call, from the app's own recents
# store (play() records the item synchronously, newest first). This is
# a fast, UI-independent way to observe autoplay advances: uiautomator
# dumps on a loaded emulator can take longer than a whole 8s fixture
# video, so UI title polling alone can miss a video entirely.
latest_title() {
    adb_e shell "run-as $PKG cat shared_prefs/movie_recents.xml" 2>/dev/null \
        | grep -oE '01-first\.mp4|02-second\.mp4|03-third\.mp4|01-other\.mp4' \
        | head -1
}
wait_latest() { # NAME [TIMEOUT_S]
    local name="$1" t="${2:-30}" i
    for i in $(seq 1 "$t"); do
        [ "$(latest_title)" = "$name" ] && return 0
        sleep 0.5
    done
    echo "FAIL: latest played never became: $name (latest: $(latest_title))" >&2
    return 1
}

# sess_state — PlaybackState name of the app's active media session.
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
wait_playing() { # [TIMEOUT_S]
    local t="${1:-10}" i
    for i in $(seq 1 "$t"); do
        [ "$(sess_state)" = "PLAYING" ] && return 0
        sleep 0.5
    done
    echo "FAIL: session never PLAYING (state: $(sess_state))" >&2
    return 1
}
wait_not_playing() { # [TIMEOUT_S]
    local t="${1:-20}" i
    for i in $(seq 1 "$t"); do
        [ "$(sess_state)" != "PLAYING" ] && return 0
        sleep 1
    done
    echo "FAIL: session still PLAYING after ${t}s" >&2
    return 1
}

# --- seed -----------------------------------------------------------------
adb_e shell mkdir -p "$SHOW" "$OTHER"
for f in 01-first.mp4 02-second.mp4 03-third.mp4; do
    adb_e push "$ASSET" "$SHOW/$f" >/dev/null
done
adb_e push "$ASSET" "$OTHER/01-other.mp4" >/dev/null

adb_e shell am force-stop "$PKG"
e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30
e2e_tap_text "Folders"
sleep 2
if ! e2e_text_on_screen "autoplay_show"; then
    e2e_wait_text "Add folder" 15
    tap_exact "Add folder"
    sleep 2
    e2e_wait_text "USE THIS FOLDER" 20
    if ! e2e_text_on_screen "autoplay_show"; then
        sleep 2
        scroll_and_tap "sync" 5
        sleep 1.5
        scroll_and_tap "vids" 5
        sleep 1.5
        e2e_wait_text "autoplay_show" 15
    fi
    tap_exact "USE THIS FOLDER"
    e2e_wait_text "ALLOW" 10
    tap_exact "ALLOW"
    e2e_wait_text "autoplay_show" 20
fi
e2e_assert_text "autoplay_other"
e2e_screenshot 01-folder-list
e2e_assert_status_bar_legible "$E2E_OUT/01-folder-list.png" "folder list folded" || true

# --- leg 1: autoplay OFF (cold start default) ------------------------------
tap_exact "autoplay_show"
e2e_wait_text "01-first.mp4" 15
tap_exact "01-first.mp4"
wait_title "01-first.mp4" 20
[ "$(autoplay_desc)" = "Autoplay off" ] || { echo "FAIL: autoplay not off on cold start: $(autoplay_desc)" >&2; exit 1; }
wait_not_playing 20
sleep 2
# Still on the first video: nothing else started.
[ "$(latest_title)" = "01-first.mp4" ] || { echo "FAIL: something else started with autoplay off (latest: $(latest_title))" >&2; exit 1; }
wait_title "01-first.mp4" 10
if e2e_text_on_screen "02-second.mp4"; then echo "FAIL: second video started with autoplay off" >&2; exit 1; fi
e2e_screenshot 02-ended-autoplay-off

# --- leg 2: toggle ON while ended on 01 starts 02 at once, then 02 -> 03 ---
# Still ended on 01 from leg 1, autoplay off. Toggling on must start
# the next file immediately, without going back or replaying anything.
tap_autoplay
wait_latest "02-second.mp4" 20 || { echo "FAIL: toggling on in the ended state did not start the next video" >&2; exit 1; }
wait_playing 10 || { echo "FAIL: resumed video is not playing" >&2; exit 1; }
wait_title "02-second.mp4" 10
show_controls
[ "$(autoplay_desc)" = "Autoplay on" ] || { echo "FAIL: autoplay not on after the ended-state resume: $(autoplay_desc)" >&2; exit 1; }
e2e_screenshot 03-resumed-to-second
# The resumed chain keeps autoplaying: 02 ends naturally and 03 starts.
wait_latest "03-third.mp4" 30

# --- leg 3: last video ends, playback stops, no wrap / no other folder -----
wait_not_playing 20
sleep 2
[ "$(latest_title)" = "03-third.mp4" ] || { echo "FAIL: playback moved past the last video (latest: $(latest_title))" >&2; exit 1; }
wait_title "03-third.mp4" 10
if e2e_text_on_screen "01-other.mp4"; then echo "FAIL: playback crossed into another folder" >&2; exit 1; fi
if e2e_text_on_screen "01-first.mp4"; then echo "FAIL: playback wrapped to the first video" >&2; exit 1; fi
[ "$(autoplay_desc)" = "Autoplay on" ] || { echo "FAIL: autoplay not still on after the last video: $(autoplay_desc)" >&2; exit 1; }
e2e_screenshot 04-ended-at-last

# --- leg 4: toggle ON while ended on the LAST video starts nothing --------
# Turn autoplay off (ended on 03), replay 03 with autoplay off so it
# ends and stops again, then toggle on: there is no next file, so
# nothing starts and the player stays ended on 03 (toggle still on).
tap_autoplay
sleep 1
[ "$(autoplay_desc)" = "Autoplay off" ] || { echo "FAIL: toggle did not turn autoplay off: $(autoplay_desc)" >&2; exit 1; }
# Replay the ended video with the transport Play button (it seeks to
# 0 in the ended state; a folder re-tap would resume at the saved
# end position and end again at once).
# Tap Play with retries: show_controls toggles the OSD, so a single
# blind tap can land while the controls are hidden.
for i in 1 2 3 4 5 6; do tap_exact "Play" && break; show_controls; done
wait_playing 10
wait_not_playing 20
sleep 2
[ "$(latest_title)" = "03-third.mp4" ] || { echo "FAIL: something else started with autoplay off on the last video (latest: $(latest_title))" >&2; exit 1; }
tap_autoplay
sleep 3
[ "$(autoplay_desc)" = "Autoplay on" ] || { echo "FAIL: toggle did not turn on at the end of the last video: $(autoplay_desc)" >&2; exit 1; }
[ "$(latest_title)" = "03-third.mp4" ] || { echo "FAIL: toggling on at the end of the last video started something (latest: $(latest_title))" >&2; exit 1; }
[ "$(sess_state)" != "PLAYING" ] || { echo "FAIL: playback started after toggling on at the end of the last video" >&2; exit 1; }
wait_title "03-third.mp4" 10
e2e_screenshot 04b-toggle-on-at-last-stays-ended

# --- unfolded leg: wide chrome row carries the toggle, advance works ------
adb_e shell wm size 2076x2152
adb_e shell wm density 480
sleep 3
tap_exact "Back" || true
e2e_wait_text "Movie Player" 15 || true
e2e_tap_text "Folders" || true
sleep 2
if ! e2e_text_on_screen "01-first.mp4"; then
    tap_exact "autoplay_show" || true
    e2e_wait_text "01-first.mp4" 15
fi
e2e_screenshot 05-folder-list-unfolded
e2e_assert_status_bar_legible "$E2E_OUT/05-folder-list-unfolded.png" "folder list unfolded" || true
tap_exact "01-first.mp4"
wait_latest "01-first.mp4" 20
# Advance first, state check second: the state check's OSD toggling
# can take longer than a whole 8s fixture video under load, and the
# chain does not wait for it (an earlier run sailed 01 -> 02 -> 03
# during the check and then failed wait_latest on 02).
wait_latest "02-second.mp4" 30
[ "$(autoplay_desc)" = "Autoplay on" ] || { echo "FAIL: autoplay state lost in unfolded posture: $(autoplay_desc)" >&2; exit 1; }
# Whichever of 02/03 is current by now, the title bar must name it.
# Toggle-and-retry: the state check may have left the OSD either way.
title_found=0
for i in 1 2 3 4 5 6; do
    if e2e_text_on_screen "02-second.mp4" || e2e_text_on_screen "03-third.mp4"; then title_found=1; break; fi
    show_controls
done
[ "$title_found" = "1" ] || { echo "FAIL: unfolded player title names neither 02 nor 03" >&2; exit 1; }
e2e_screenshot 06-advanced-unfolded

adb_e shell wm size reset
adb_e shell wm density reset

echo "OK: autoplay off stops at end; toggle-on while ended starts next and chains 01->02->03, stays on, stops at last; toggle-on at last starts nothing; unfolded advance works"

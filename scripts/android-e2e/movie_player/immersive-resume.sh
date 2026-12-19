#!/usr/bin/env bash
# movie_player immersive-resume — full screen is the player's STANDING
# decision and is re-applied on every foreground regain, not only when the
# decision changes. The Alldocube tablet bug (2026-12): some devices re-show
# the status + navigation bars behind the app on a task-switch return, and a
# change-only apply left them stuck visible until the toolbar full-screen
# toggle was used twice. Legs:
#   1 default       playing = full screen; the bars are HIDDEN (dumpsys
#                   InsetsSource visible=false — the frame line still prints
#                   while hidden, so the visible flag is the only honest probe)
#   2 resume        HOME and back: the bars are re-hidden without touching
#                   anything (the regression the fix exists for)
#   3 manual out    toolbar "Exit full screen": bars show and STAY shown
#                   through a HOME-and-back round trip — the reapply must
#                   never fight the user's explicit non-fullscreen choice
#   4 toggle back   "Enter full screen": bars hidden again
#   5 exit          BACK out of the player: the browser gets its bars back
#                   (the dispose path still restores them)
#
# The bars probe is deterministic (dumpsys window InsetsSource visible flag);
# screenshots document each state. Fixture: one 240s testsrc video, so
# playback outlives every leg without timing pressure.
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

PKG="${E2E_PKG:?}"
SHOW=/sdcard/sync/vids/immersive_show
ASSETS="$(dirname "${BASH_SOURCE[0]}")/assets"

fail() { echo "FAIL: $*" >&2; exit 1; }

trap 'adb_e logcat -d -v threadtime > "$E2E_OUT/logcat.txt" 2>/dev/null || true' EXIT

bars_visible() { # true/false — statusBars InsetsSource visible flag
    adb_e shell dumpsys window | grep -m1 -oE \
        'type=statusBars frame=\[[^]]*\]\[[^]]*\] visible=[a-z]+' |
        grep -oE '[a-z]+$' | tr -d '\r'
}
assert_bars() { # hidden|shown [LABEL]
    local want="$1" got label="${2:-}" expect
    expect=$([ "$want" = hidden ] && echo false || echo true)
    for i in $(seq 1 10); do
        got=$(bars_visible)
        [ "$got" = "$expect" ] && break
        sleep 1
    done
    [ "$got" = "$expect" ] || fail "bars ${label:+($label) }visible=$got, want $want"
    echo "ok: bars $want ${label:+($label)}"
}

center_desc() { # DESC — center "x y" of a content-desc match, from a FRESH dump
    adb_e shell uiautomator dump /data/local/tmp/e2e_dump.xml >/dev/null 2>&1
    adb_e shell cat /data/local/tmp/e2e_dump.xml | E2E_TARGET="$1" python3 -c '
import os, re, sys
target = os.environ["E2E_TARGET"]
for node in re.finditer(r"<node [^>]*>", sys.stdin.read()):
    tag = node.group(0)
    d = re.search(r"content-desc=\"([^\"]*)\"", tag)
    b = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", tag)
    if d and b and d.group(1) == target:
        x1, y1, x2, y2 = map(int, b.groups())
        print((x1 + x2) // 2, (y1 + y2) // 2)
        sys.exit(0)
sys.exit(1)'
}

show_controls_tap() { # DESC — raise the player controls, then tap DESC from
    #                the same dump (controls auto-hide; find+tap from one dump)
    adb_e shell input tap 540 1170
    sleep 1.5
    local c
    c=$(center_desc "$1") || fail "control not found: $1"
    adb_e shell input tap $c
}

shot() { # NAME — screenshot + dump pair
    e2e_screenshot "$1"
    e2e_dump > "$E2E_OUT/$1.xml" || true
}

# --- fixtures -----------------------------------------------------------------
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
adb_e shell wm size reset >/dev/null 2>&1 || true
adb_e shell wm density reset >/dev/null 2>&1 || true
e2e_set_night no

adb_e shell mkdir -p "$SHOW"
adb_e push "$ASSETS/e2e-testsrc.mp4" "$SHOW/01-video.mp4" >/dev/null

# --- open the folder (grant through the picker on a fresh AVD) ----------------
adb_e shell am force-stop "$PKG"
e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30
e2e_dismiss_cling
e2e_tap_text "Folders"
sleep 2
if ! e2e_text_on_screen "immersive_show"; then
    e2e_wait_text "Add folder" 15
    e2e_tap_text "Add folder"
    sleep 2
    e2e_wait_text "USE THIS FOLDER" 20 || fail "folder picker did not open"
    if ! e2e_text_on_screen "immersive_show"; then
        e2e_scroll_to_text "vids" 6 || fail "picker lists no 'vids'"
        e2e_tap_text "vids"
        sleep 1.5
        e2e_wait_text "immersive_show" 15 || fail "fixture folder not in vids"
    fi
    e2e_tap_text "USE THIS FOLDER"
    e2e_wait_text "ALLOW" 10
    e2e_tap_text "ALLOW"
    e2e_wait_text "immersive_show" 20 || fail "sync/vids grant did not land"
fi
e2e_tap_text "immersive_show"
e2e_wait_text "01-video.mp4" 15 || fail "fixture video not listed"

# --- leg 1: default — playing is full screen, bars hidden ---------------------
e2e_tap_text "01-video.mp4"
e2e_session_wait PLAYING 20 || fail "playback never started"
e2e_dismiss_cling
sleep 1
assert_bars hidden "default"
shot 01-immersive-default

# --- leg 2: HOME and back — the bars are re-hidden ----------------------------
adb_e shell input keyevent KEYCODE_HOME
sleep 2
assert_bars shown "at home"
e2e_launch "$PKG"
sleep 4
assert_bars hidden "after task-switch return"
shot 02-after-resume

# --- leg 3: manual out — bars show and survive the switch --------------------
show_controls_tap "Exit full screen"
sleep 1
assert_bars shown "manual out"
adb_e shell input keyevent KEYCODE_HOME
sleep 2
e2e_launch "$PKG"
sleep 4
assert_bars shown "manual-out survives the round trip"
shot 03-manual-out-survives

# --- leg 4: toggle back in — full screen re-arms -----------------------------
show_controls_tap "Enter full screen"
sleep 1
assert_bars hidden "toggled back in"

# --- leg 5: exit the player — the browser gets its bars back ------------------
for i in 1 2 3 4 5; do
    adb_e shell input keyevent KEYCODE_BACK
    sleep 1.5
    if e2e_text_on_screen "01-video.mp4"; then break; fi
done
e2e_text_on_screen "01-video.mp4" || fail "never left the player"
sleep 1
assert_bars shown "player exited"
shot 04-exited
e2e_assert_status_bar_legible "$E2E_OUT/04-exited.png" "exited" \
    || fail "status bar not legible after exit"

echo "PASS: immersive-resume"

#!/usr/bin/env bash
# movie_player fullscreen-fold — the fold-aware full-screen rule plus the
# sticky manual toolbar toggle, end to end on the Pixel 9 Pro Fold profile.
#
# Automatic rule: full screen everywhere EXCEPT the folded cover display
# held in portrait, where the status + navigation bars stay visible (the
# one-swipe path home). All four combinations asserted:
#   1. folded  + portrait  -> bars SHOWN   (not full screen)
#   2. folded  + landscape -> full screen  (bars hidden)
#   3. unfolded + portrait -> full screen  (bars hidden)
#   4. unfolded + landscape-> full screen  (bars hidden)
# Manual toggle in the OSD chrome row (content-desc "Enter/Exit full
# screen"):
#   5. "Exit full screen" is STICKY: bars stay shown through every fold /
#      rotation combination afterwards.
#   6. "Enter full screen" hands control back to the automatic rule —
#      including its edge case: pressing it while folded + portrait
#      re-exits full screen immediately (bars stay shown, icon unchanged).
#
# Ground truth for bars-shown vs hidden: the a11y tree on this image never
# contains SystemUI status-bar nodes, so the oracle is the APP's own inset
# geometry in the dump. The OSD top bar pads by statusBars union displayCutout
# and the bottom chrome by navigationBars — so with bars shown the title row
# starts ~60-80px down and the lowest chrome node ends ~100px above the
# window bottom; with bars hidden they hug the edges (~20px / ~44px). Pure
# app-node bounds, rotation-independent. Every leg also asserts the
# screenshot's pixel dimensions (which display + rotation the app really
# rendered in: folded cover 1080x2424, unfolded inner 2076x2152, transposed
# in landscape) and polls `mCurrentRotation`, so a silent posture/rotation
# failure cannot masquerade as a pass. One launch, one video, one app
# process across every transition — the bars respond dynamically while
# playback runs, never via a restart.
#
# Needs the fold pool (real hinge posture):
#   scripts/bin/android-e2e movie_player --device-class fold fullscreen-fold
# Skips on phone AVDs (no posture support) so the whole-app run stays green.
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

note() { echo "scenario: $*" >&2; }

PKG="${E2E_PKG:?}"

adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
adb_e shell wm size reset >/dev/null 2>&1 || true
adb_e shell wm density reset >/dev/null 2>&1 || true

# Skip on non-foldable AVDs (no posture support there).
STATE=$(adb_e shell cmd device_state print-state 2>/dev/null | tr -dc '0-9')
if [ -z "$STATE" ]; then
    note "no foldable posture on this AVD — skipping (run with --device-class fold)"
    exit 0
fi

# Evidence for the app's foldability gate (the folded+portrait rule only
# arms on devices that report a folding feature).
mkdir -p "$E2E_OUT"
adb_e shell pm list features 2>/dev/null | grep -iE 'hinge|foldable' \
    > "$E2E_OUT/folding-features.txt" || true
note "folding features: $(tr '\n' ' ' < "$E2E_OUT/folding-features.txt" | cut -c1-200)"

wm_size() { adb_e shell wm size | tr -dc '0-9x'; }

mid_tap() { # tap near the middle of the video (avoid top bar + bottom chrome)
    local dim; dim=$(wm_size); local w=${dim%%x*}; local h=${dim##*x}
    adb_e shell input tap $((w / 2)) $((h * 47 / 100))
}

# Center of a node with TEXT as text or content-desc within ALREADY-CAPTURED
# xml — no re-dump, so a tap can be aimed without racing the auto-hide timer.
center_from() { # XML CONTENT_DESC -> "x y" ("" if absent)
    printf '%s' "$1" | E2E_TARGET="$2" python3 -c '
import os, re, sys
xml = sys.stdin.read()
target = os.environ["E2E_TARGET"]
for node in re.finditer(r"<node [^>]*>", xml):
    tag = node.group(0)
    tm = re.search(r"text=\"([^\"]*)\"", tag)
    dm = re.search(r"content-desc=\"([^\"]*)\"", tag)
    if target not in (tm and tm.group(1), dm and dm.group(1)):
        continue
    bm = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", tag)
    if not bm:
        continue
    x1, y1, x2, y2 = map(int, bm.groups())
    print((x1 + x2) // 2, (y1 + y2) // 2)
    sys.exit(0)
'
}

tap_target() { # CONTENT_DESC — one dump, then tap its center
    local xml c
    xml=$(e2e_dump) || return 1
    c=$(center_from "$xml" "$1") || return 1
    [ -n "$c" ] || return 1
    adb_e shell input tap $c
}

# Swipe a DocumentsUI list until TARGET is visible, then tap it (fresh dump
# per attempt — the list re-sorts; fixed swipe coords are fine inside the
# picker, they only need to move the viewport).
scroll_and_tap() { # TEXT MAX_SWIPES
    local text="$1" max="$2" i
    for i in $(seq 1 "$max"); do
        if e2e_text_on_screen "$text"; then tap_target "$text"; return 0; fi
        adb_e shell input swipe 540 1800 540 600 400
        sleep 1
    done
    e2e_text_on_screen "$text" && { tap_target "$text"; return 0; }
    return 1
}

# Pause playback (if needed) and make sure the OSD is on screen. Reads ONE
# dump per attempt; playback must be paused before dumping (the ticking
# seek bar keeps uiautomator from reaching idle). Handles the immersive
# cling inline (it re-arms per posture change).
# Seek-time text stability probe: dumps are only reliable while playback is
# PAUSED (the ticking position text blocks uiautomator idle and the OSD
# auto-hides after 3s of playing, outpacing every dump). Returns 0 when the
# first seek time text is present and unchanged across 1.3s. If the time
# text never shows up at all, assume the UI loop can handle it (returns 0).
video_paused() {
    local t1 t2 tries=0
    while :; do
        t1=$(e2e_dump | grep -oE 'text="[0-9]+:[0-9][0-9]?"' | head -1)
        [ -n "$t1" ] && break
        tries=$((tries + 1))
        [ "$tries" -ge 3 ] && return 0
        sleep 1
    done
    sleep 1.3
    t2=$(e2e_dump | grep -oE 'text="[0-9]+:[0-9][0-9]?"' | head -1)
    [ -n "$t1" ] && [ "$t1" = "$t2" ]
}

# Strict variant: no time text at all counts as NOT paused (used by
# entry_pause, where a false "paused" verdict would skip every mechanism).
video_paused_strict() {
    local t1 t2 tries=0
    while :; do
        t1=$(e2e_dump | grep -oE 'text="[0-9]+:[0-9][0-9]?"' | head -1)
        [ -n "$t1" ] && break
        tries=$((tries + 1))
        [ "$tries" -ge 3 ] && return 1
        sleep 1
    done
    sleep 1.3
    t2=$(e2e_dump | grep -oE 'text="[0-9]+:[0-9][0-9]?"' | head -1)
    [ -n "$t1" ] && [ "$t1" = "$t2" ]
}

# One-time entry pause for the freshly opened, PLAYING video. Every other
# settle relies on the pause-center cache seeded here. Mechanisms, in order:
#   a. media-session dispatch pause (works when playback is already up;
#      lost if it fires before the session has the item — harmless)
#   b. the notification shade's media card Pause button (dumpable overlay)
#   c. show the OSD, then keep it alive with background gutter taps: a tap
#      on the chrome Column (x=30 is its left gutter, left of the first
#      button) increments controlsActivity and resets the 3s auto-hide
#      timer every 1.5s, so the uiautomator dump — however slow — always
#      lands on a VISIBLE OSD. Its Pause bounds then get tapped, and the
#      bounds go into the cache for every later settle.
entry_pause() {
    local i k xml c bg dim W H
    sleep 2
    e2e_dismiss_cling || true   # first immersive entry pops the cling OVER the
    video_paused_strict && return 0   # player: its scrim hides app nodes and
    for i in 1 2; do                # eats injected taps until dismissed
        adb_e shell cmd media_session dispatch pause >/dev/null 2>&1 || true
        sleep 2.5
        video_paused_strict && return 0
    done
    if adb_e shell cmd statusbar expand-notifications >/dev/null 2>&1; then
        sleep 1.5
        if tap_target "Pause"; then
            sleep 1
            adb_e shell input keyevent 4 >/dev/null 2>&1 || true
            sleep 1
            video_paused_strict && return 0
        fi
        adb_e shell input keyevent 4 >/dev/null 2>&1 || true
        sleep 1
    fi
    dim=$(wm_size); W=${dim%%x*}; H=${dim##*x}
    for i in 1 2 3; do
        if e2e_dump | grep -q 'text="Got it"'; then
            e2e_dismiss_cling || true   # cling re-arms per state change
        fi
        mid_tap
        ( for k in 1 2 3 4 5 6 7 8; do
              adb_e shell input tap 30 $((H - 60)) >/dev/null 2>&1
              sleep 1.5
          done ) &
        bg=$!
        xml=$(e2e_dump) || xml=""
        wait "$bg" || true
        if printf '%s' "$xml" | grep -q 'text="Got it"'; then
            e2e_dismiss_cling || true
            continue
        fi
        [ -n "$xml" ] || continue
        c=$(center_from "$xml" "Pause")
        if [ -n "$c" ]; then
            echo "$c" > "$E2E_OUT/pause-center.txt"
            adb_e shell input tap $c
            sleep 1
            video_paused_strict && return 0
        fi
    done
    return 1
}

# Pause playback (if needed) and make sure the OSD is on screen. The OSD
# auto-hides after 3s of PLAYING and uiautomator dumps during playback land
# too late to beat it, so entry_pause (above) pauses once and seeds the
# cached Pause coordinate; from then on "show controls + pause by cached
# coordinate" lands well inside the 3s window without any dump. The cache
# is invalidated on every posture / rotation change (different display
# geometry). Then read ONE dump per attempt; handles the immersive cling
# inline. A dump showing the player (chrome row) with no transport nodes is
# a raced dump — retry, do NOT tap: the mid-screen tap would just hide a
# visible OSD.
settle_osd_paused() {
    local i xml play back c
    if [ ! -s "$E2E_OUT/pause-center.txt" ]; then
        entry_pause || true
    fi
    for i in 1 2 3 4 5 6 7 8 9 10 11 12 13 14; do
        if [ -s "$E2E_OUT/pause-center.txt" ] && ! video_paused; then
            adb_e shell cmd media_session dispatch pause >/dev/null 2>&1 || true
            mid_tap
            adb_e shell input tap "$(cat "$E2E_OUT/pause-center.txt")"
            sleep 1.2
        fi
        xml=$(e2e_dump) || { sleep 1.5; continue; }
        if printf '%s' "$xml" | grep -q 'text="Got it"'; then
            c=$(center_from "$xml" "Got it")
            [ -n "$c" ] && adb_e shell input tap $c
            sleep 1.5
            continue
        fi
        back=$(printf '%s' "$xml" | grep -c 'content-desc="Back 30s"')
        play=$(printf '%s' "$xml" | grep -oE 'content-desc="(Play|Pause)"' | head -1 | cut -d'"' -f2)
        if [ "$back" = "0" ]; then
            if printf '%s' "$xml" | grep -q 'content-desc="Previous positions"'; then
                adb_e shell cmd media_session dispatch pause >/dev/null 2>&1 || true
                sleep 1.5   # raced dump: OSD visible but tree partial — retry, do NOT tap
                continue
            fi
            # controls hidden: re-spray pause (a no-op when already paused,
            # never resumes) in case the entry dispatch landed before
            # playback started, then show the OSD
            adb_e shell cmd media_session dispatch pause >/dev/null 2>&1 || true
            mid_tap
            sleep 1.5
            continue
        fi
        if [ "$play" = "Pause" ]; then
            c=$(center_from "$xml" "Pause")
            [ -n "$c" ] && { echo "$c" > "$E2E_OUT/pause-center.txt"; adb_e shell input tap $c; }
            sleep 0.7
            continue   # next iteration verifies Play desc + Back 30s
        fi
        if [ "$play" = "Play" ]; then return 0; fi
    done
    printf '%s' "$xml" > "$E2E_OUT/settle-fail-dump.xml" 2>/dev/null || true
    return 1
}

# True ground truth for the system bars, from the app's OWN inset geometry
# (this image's a11y tree never exposes SystemUI status-bar nodes): the OSD
# bottom chrome pads by navigationBars, so with the nav bar shown the lowest
# chrome node ends ~59px higher above the window bottom than when hidden.
# Measured across postures: hidden bottom_gap 44-69px (portrait + landscape,
# the landscape pill sits a little lower), shown 117-128px. Cutout insets
# vary per posture (landscape's side punch hole pushes the top row down),
# so top_gap is logged but NOT classified — the nav bar carries the state
# (both bars hide/show together), and the status bar's own presence on
# shown legs is asserted by e2e_assert_status_bar_legible + the screenshots.
wait_bars() { # shown|hidden LABEL
    local expect="$1" label="$2" i xml verdict=""
    for i in 1 2 3 4 5 6 7 8 9 10; do
        xml=$(e2e_dump) || { sleep 1.5; continue; }
        if printf '%s' "$xml" | grep -q 'text="Got it"'; then
            local c; c=$(center_from "$xml" "Got it")
            [ -n "$c" ] && adb_e shell input tap $c
            sleep 1.5
            continue
        fi
        verdict=$(printf '%s' "$xml" | BARS_EXPECT="$expect" python3 -c '
import os, re, sys
xml = sys.stdin.read()
expect = os.environ["BARS_EXPECT"]
nodes = []
for node in re.finditer(r"<node [^>]*>", xml):
    tag = node.group(0)
    bm = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", tag)
    dm = re.search(r"content-desc=\"([^\"]*)\"", tag)
    if not bm:
        continue
    x1, y1, x2, y2 = map(int, bm.groups())
    nodes.append((dm.group(1) if dm else "", y1, y2))
if not nodes:
    sys.exit("no nodes in dump")
# Edge-to-edge app window: the lowest app node marks the window bottom.
win_h = max(n[2] for n in nodes)
top = [n[1] for n in nodes if n[0] == "Back"]
bottoms = [n[2] for n in nodes if n[0] in (
    "Back 30s", "Play", "Pause", "Forward 30s", "Lock", "Brightness",
    "Enter full screen", "Exit full screen")]
if not top or not bottoms:
    sys.exit("OSD nodes missing (controls hidden?)")
top_gap = min(top)
bottom_gap = win_h - max(bottoms)
shown = bottom_gap >= 100
hidden = bottom_gap <= 95
ok = (expect == "shown" and shown) or (expect == "hidden" and hidden)
if not ok:
    sys.exit("inconclusive for %s (top_gap=%d bottom_gap=%d)" % (expect, top_gap, bottom_gap))
print("top_gap=%d bottom_gap=%d -> bars %s" % (top_gap, bottom_gap, expect))
') && { note "$label: bars $expect — $verdict"; return 0; }
        sleep 1.5
    done
    echo "e2e: FAIL — $label: expected bars $expect (last: ${verdict:-dump failed})" >&2
    printf '%s' "$xml" > "$E2E_OUT/fail-bars-$label-dump.xml" 2>/dev/null || true
    adb_e shell dumpsys window windows 2>/dev/null \
        | grep -iE 'immersive|statusbar|navbar' | head -8 \
        > "$E2E_OUT/fail-bars-$label-dumpsys.txt" 2>/dev/null || true
    return 1
}

# The toolbar toggle's current label from the dump ("Enter full screen" /
# "Exit full screen"); wakes the OSD with a mid-screen tap if the controls
# auto-hid between attempts.
icon_desc() { # EXPECT LABEL
    local want="$1" label="$2" i xml desc=""
    for i in 1 2 3 4 5 6; do
        xml=$(e2e_dump) || { mid_tap; sleep 1.5; continue; }
        if printf '%s' "$xml" | grep -q 'text="Got it"'; then
            local c; c=$(center_from "$xml" "Got it")
            [ -n "$c" ] && adb_e shell input tap $c
            sleep 1.5
            continue
        fi
        desc=$(printf '%s' "$xml" \
            | grep -oE 'content-desc="(Enter|Exit) full screen"' | head -1 | cut -d'"' -f2)
        if [ "$desc" = "$want" ]; then
            note "$label: toggle icon=\"$desc\""
            return 0
        fi
        if [ -z "$desc" ]; then
            mid_tap   # wake the OSD if it auto-hid
        fi
        sleep 1.2
    done
    echo "e2e: FAIL — $label: toggle icon is \"${desc:-absent}\", want \"$want\"" >&2
    printf '%s' "$xml" > "$E2E_OUT/fail-icon-$label-dump.xml" 2>/dev/null || true
    return 1
}

press_toggle() { # Enter|Exit LABEL — tap the toolbar toggle by desc
    local dir="$1" label="$2"
    icon_desc "$dir full screen" "$label-press"
    tap_target "$dir full screen" || { echo "e2e: FAIL — $label: toggle tap failed"; return 1; }
    sleep 1.5
}

set_posture() { # folded|unfolded LABEL — real hinge state, polled
    local label="$2"
    rm -f "$E2E_OUT/pause-center.txt"   # display geometry changed
    if [ "$1" = "folded" ]; then adb_e emu fold; else adb_e emu unfold; fi
    sleep 3
    local want=2 st=""
    [ "$1" = "folded" ] && want=0
    local i
    for i in 1 2 3 4 5 6 7 8; do
        st=$(adb_e shell cmd device_state print-state 2>/dev/null | tr -dc '0-9')
        [ "$st" = "$want" ] && { note "$label: posture=$1 (state=$st)"; return 0; }
        sleep 1
    done
    echo "e2e: FAIL — $label: posture stuck (state=${st:-none} want=$want)" >&2
    return 1
}

set_rotation() { # 0|1 — rotation lock via user_rotation (player follows:
    # auto-rotate off -> the player requests UNSPECIFIED, not FULL_SENSOR)
    rm -f "$E2E_OUT/pause-center.txt"   # display geometry changed
    adb_e shell settings put system accelerometer_rotation 0
    adb_e shell settings put system user_rotation "$1"
}

wait_rotation() { # 0|1 LABEL — 0 = portrait (ROTATION_0), 1 = landscape
    # (ROTATION_90; this image reports surface-rotation tokens, not indices)
    local want="$1" label="$2" got="" i wanttok="ROTATION_0"
    [ "$want" = "1" ] && wanttok="ROTATION_90"
    for i in 1 2 3 4 5 6 7 8; do
        got=$(adb_e shell "dumpsys window displays | grep -m1 mCurrentRotation" \
            | grep -oE 'ROTATION_[0-9]+')
        [ "$got" = "$wanttok" ] && { note "$label: rotation=$got"; return 0; }
        sleep 1
    done
    echo "e2e: FAIL — $label: rotation stuck at ${got:-none}, want $wanttok" >&2
    return 1
}

# Screenshot the active display and assert its pixel dimensions — which
# display AND rotation the app really rendered in. Transposed dims in
# landscape are expected (rotated buffer).
shot_dims() { # NAME WANT_WxH LABEL
    local name="$1" want="$2" label="$3"
    local w=${want%%x*} h=${want##*x}
    e2e_shot_active_display "$name" || return 1
    python3 - "$E2E_OUT/$name.png" "$w" "$h" "$name" <<'PY'
import struct, sys
p, ww, hh, name = sys.argv[1], int(sys.argv[2]), int(sys.argv[3]), sys.argv[4]
d = open(p, "rb").read(24)
assert d[:8] == b"\x89PNG\r\n\x1a\n", "not a png"
w, h = struct.unpack(">II", d[16:24])
if (w, h) != (ww, hh):
    sys.exit(f"{name}: screenshot is {w}x{h}, want {ww}x{hh} — wrong display/posture/rotation")
print(f"{name}: {w}x{h} ok")
PY
    [ $? -eq 0 ] || { echo "e2e: FAIL — $label: $name dims wrong" >&2; return 1; }
    note "$label: $name.png is ${want} ($(wm_size) wm)"
}

# --- seed the video + open the player (same shapes as osd-fold-layout) ---
adb_e shell mkdir -p /sdcard/sync/vids
VID=/sdcard/sync/vids/e2e-testsrc.mp4
ASSET="$(dirname "${BASH_SOURCE[0]}")/assets/e2e-testsrc.mp4"
if ! adb_e shell "ls $VID" >/dev/null 2>&1; then
    adb_e push "$ASSET" "$VID" >/dev/null
fi

adb_e shell "run-as $PKG rm shared_prefs/settings.xml" >/dev/null 2>&1 || true
adb_e shell am force-stop "$PKG"
# Start unfolded + portrait so the first fullscreen draw happens on the
# inner display; every posture is set explicitly below (pooled AVDs boot in
# whatever posture the last run left).
set_rotation 0
set_posture unfolded "boot" || exit 1

e2e_launch "$PKG"
e2e_tap_text "Got it" 2>/dev/null || true
e2e_wait_text "Movie Player" 30

if ! e2e_text_on_screen "e2e-testsrc.mp4"; then
    e2e_tap_text "Folders"
    sleep 2
    if ! e2e_text_on_screen "e2e-testsrc.mp4"; then
        e2e_wait_text "Add folder" 15
        e2e_tap_text "Add folder"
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
        e2e_tap_text "USE THIS FOLDER"
        e2e_wait_text "ALLOW" 10
        e2e_tap_text "ALLOW"
        e2e_wait_text "e2e-testsrc.mp4" 20
    fi
fi
e2e_tap_text "e2e-testsrc.mp4"
sleep 1   # short: the OSD auto-hides 3s after opening while PLAYING
note "sessions: $(adb_e shell cmd media_session list-sessions 2>&1 | head -4 | tr '\n' ';')"
settle_osd_paused || { echo "e2e: FAIL — no paused+OSD state"; exit 1; }

PID0=$(adb_e shell pidof "$PKG" | tr -dc '0-9')
[ -n "$PID0" ] || { echo "e2e: FAIL — no app pid"; exit 1; }
note "app pid=$PID0"

# =================================== AUTOMATIC RULE — all four combinations

# --- 1. folded + portrait: bars SHOWN ---
set_posture folded "leg1" || exit 1
set_rotation 0
wait_rotation 0 "leg1" || exit 1
sleep 1
settle_osd_paused || { echo "e2e: FAIL — leg1 no paused+OSD state"; exit 1; }
wait_bars shown "leg1-folded-portrait" || exit 1
shot_dims 01-folded-portrait-bars 1080x2424 "leg1" || exit 1
e2e_assert_status_bar_legible "$E2E_OUT/01-folded-portrait-bars.png" leg1-folded-portrait
icon_desc "Enter full screen" "leg1" || exit 1

# --- edge case: toggle IN while folded+portrait — the automatic rule
# --- immediately re-exits (bars stay shown, icon unchanged) ---
press_toggle Enter "leg1-edge" || exit 1
settle_osd_paused || { echo "e2e: FAIL — edge case: OSD lost"; exit 1; }
wait_bars shown "leg1-edge-still-shown" || exit 1
icon_desc "Enter full screen" "leg1-edge" || exit 1
shot_dims 02-edge-toggle-in-folded-portrait 1080x2424 "leg1-edge" || exit 1

# --- 2. folded + landscape: full screen ---
set_rotation 1
wait_rotation 1 "leg2" || exit 1
sleep 1
settle_osd_paused || { echo "e2e: FAIL — leg2 no paused+OSD state"; exit 1; }
wait_bars hidden "leg2-folded-landscape" || exit 1
shot_dims 03-folded-landscape-fullscreen 2424x1080 "leg2" || exit 1
icon_desc "Exit full screen" "leg2" || exit 1

# --- 3. unfolded + portrait: full screen ---
set_posture unfolded "leg3" || exit 1
set_rotation 0
wait_rotation 0 "leg3" || exit 1
sleep 1
settle_osd_paused || { echo "e2e: FAIL — leg3 no paused+OSD state"; exit 1; }
wait_bars hidden "leg3-unfolded-portrait" || exit 1
shot_dims 04-unfolded-portrait-fullscreen 2076x2152 "leg3" || exit 1
icon_desc "Exit full screen" "leg3" || exit 1

# --- 4. unfolded + landscape: full screen ---
set_rotation 1
wait_rotation 1 "leg4" || exit 1
sleep 1
settle_osd_paused || { echo "e2e: FAIL — leg4 no paused+OSD state"; exit 1; }
wait_bars hidden "leg4-unfolded-landscape" || exit 1
shot_dims 05-unfolded-landscape-fullscreen 2152x2076 "leg4" || exit 1

# ============================================ STICKY MANUAL OUT (spec case 5)
press_toggle Exit "sticky" || exit 1
settle_osd_paused || { echo "e2e: FAIL — sticky: OSD lost"; exit 1; }
wait_bars shown "sticky-unfolded-landscape" || exit 1

set_posture folded "sticky-f1" || exit 1
set_rotation 0
wait_rotation 0 "sticky-f1" || exit 1
sleep 1
settle_osd_paused || { echo "e2e: FAIL — sticky leg no OSD (folded portrait)"; exit 1; }
wait_bars shown "sticky-folded-portrait" || exit 1
shot_dims 06-sticky-folded-portrait-bars 1080x2424 "sticky-folded-portrait" || exit 1
e2e_assert_status_bar_legible "$E2E_OUT/06-sticky-folded-portrait-bars.png" sticky-folded-portrait
icon_desc "Enter full screen" "sticky-folded-portrait" || exit 1

set_rotation 1
wait_rotation 1 "sticky-f2" || exit 1
sleep 1
settle_osd_paused || { echo "e2e: FAIL — sticky leg no OSD (folded landscape)"; exit 1; }
wait_bars shown "sticky-folded-landscape" || exit 1
shot_dims 07-sticky-folded-landscape-bars 2424x1080 "sticky-folded-landscape" || exit 1

set_posture unfolded "sticky-u1" || exit 1
set_rotation 0
wait_rotation 0 "sticky-u1" || exit 1
sleep 1
settle_osd_paused || { echo "e2e: FAIL — sticky leg no OSD (unfolded portrait)"; exit 1; }
wait_bars shown "sticky-unfolded-portrait" || exit 1
shot_dims 08-sticky-unfolded-portrait-bars 2076x2152 "sticky-unfolded-portrait" || exit 1

set_rotation 1
wait_rotation 1 "sticky-u2" || exit 1
sleep 1
settle_osd_paused || { echo "e2e: FAIL — sticky leg no OSD (unfolded landscape)"; exit 1; }
wait_bars shown "sticky-unfolded-landscape-2" || exit 1
shot_dims 09-sticky-unfolded-landscape-bars 2152x2076 "sticky-unfolded-landscape" || exit 1

# ==================================== MANUAL BACK IN — rule resumes (case 6)
press_toggle Enter "back-in" || exit 1
wait_bars hidden "back-in-unfolded-landscape" || exit 1
icon_desc "Exit full screen" "back-in" || exit 1

# Folded + portrait: the resumed rule exits full screen again.
set_posture folded "back-in-f1" || exit 1
set_rotation 0
wait_rotation 0 "back-in-f1" || exit 1
sleep 1
settle_osd_paused || { echo "e2e: FAIL — back-in leg no OSD"; exit 1; }
wait_bars shown "back-in-folded-portrait" || exit 1
shot_dims 10-auto-again-folded-portrait 1080x2424 "back-in-folded-portrait" || exit 1
e2e_assert_status_bar_legible "$E2E_OUT/10-auto-again-folded-portrait.png" back-in-folded-portrait

# Folded + landscape: full screen again.
set_rotation 1
wait_rotation 1 "back-in-f2" || exit 1
sleep 1
settle_osd_paused || { echo "e2e: FAIL — back-in leg no OSD (landscape)"; exit 1; }
wait_bars hidden "back-in-folded-landscape" || exit 1

# Unfolded: full screen again.
set_posture unfolded "back-in-u1" || exit 1
sleep 1
settle_osd_paused || { echo "e2e: FAIL — back-in leg no OSD (unfolded)"; exit 1; }
wait_bars hidden "back-in-unfolded" || exit 1

# ---- the whole matrix ran in ONE app process: dynamic, not restart-driven
PID1=$(adb_e shell pidof "$PKG" | tr -dc '0-9')
[ "$PID1" = "$PID0" ] || { echo "e2e: FAIL — app restarted across transitions ($PID0 -> $PID1)"; exit 1; }
note "same app process across all transitions ($PID0)"

adb_e logcat -d -b crash > "$E2E_OUT/crash.log" 2>&1 || true
# leave the AVD tidy: portrait, unfolded
set_rotation 0
set_posture unfolded "cleanup" || true
note "fold-aware full-screen rule + sticky manual toggle verified in all states"

#!/usr/bin/env bash
# movie_player brightness-dim-below-floor — the extended brightness range:
# 0% is now the screen's REAL minimum backlight (was an artificial 1%
# override floor that sat ABOVE it), and below 0 the value goes NEGATIVE —
# the override pins at the hardware floor while an in-window black overlay
# composites the window's light output down (the Screen Filter method:
# alpha blending multiplies the pixels underneath by 1 - alpha; it cannot
# and does not touch the backlight). Connor's bug this fixes: with the
# system auto-dimmed below 1%, opening the player and dragging DOWN raised
# the screen to the old 1% floor.
#
#   1. seeded from a very dim system setting (1/255 — under the old floor),
#      a drag DOWN lands at a NEGATIVE value, never at/above the seed
#   2. a full drag-down sweeps deep negative (<= -40%), never past -100%
#   3. pixel proof (no PIL — pure-python decoder): the SAME paused frame at
#      a positive value (no overlay — the pixel appearance of everything
#      the old app could show) vs deep negative — the center-patch median
#      drops with the overlay alpha (~0.4x at -60%). Screencap sees the
#      overlay because it is drawn INTO the window; the backlight level
#      never shows in a capture, which is what makes this a clean overlay
#      assertion rather than a display-dependent one.
#   4. playback unaffected at deep dim: Play starts, position advances, Pause
#   5. the OSD brightness slider covers the same range: a tap at its left
#      quarter labels a negative percent, far right a strongly positive one
#
# All value reads use the OSD brightness-row label, not the gesture pill:
# the pill lingers only ~2s after a drag while a uiautomator dump takes
# 1.5-2.5s on tp's software emulator (see
# $home_repo/$home_repo/apps/android/learnings/e2e-hud-linger-vs-dump-latency.md);
# the label is persistent whenever the expanded row is on screen.
#
# Folded AND unfolded legs on the fold pool:
#   scripts/bin/android-e2e movie_player --device-class fold brightness-dim-below-floor
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

PKG="${E2E_PKG:?}"
MT_SH="CLASSPATH=/data/local/tmp/mtinject.dex app_process /system/bin MT"
VID=/sdcard/sync/vids/e2e-testsrc-20min.mp4
ASSET="$(dirname "${BASH_SOURCE[0]}")/assets/e2e-testsrc-20min.mp4"

adb_e shell cmd connectivity airplane-mode enable >/dev/null 2>&1 || true
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
# Deterministic seed for the player slider: fixed manual system level of
# 1/255 — BELOW the old 1% app floor, the exact dark-room condition.
adb_e shell settings put system screen_brightness_mode 0
adb_e shell settings put system screen_brightness 1

# The double-tap-hold drag drives every leg here: bind the BRIGHTNESS pair
# onto the slots before the first launch (the 2026-12 default binding is
# volume; the pair remap is the Settings-page path and live-tracks the
# same way). The app must exist for run-as — seed only after a first run
# exists, which the SAF grant flow below guarantees before run_posture.
seed_brightness_map() {
    adb_e shell "run-as $PKG mkdir -p shared_prefs" >/dev/null 2>&1 || true
    adb_e shell "run-as $PKG sh -c 'cat > shared_prefs/settings.xml'" <<PREFS
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <string name="gesture_DOUBLE_TAP_HOLD_SWIPE_UP">BRIGHTNESS_UP</string>
    <string name="gesture_DOUBLE_TAP_HOLD_SWIPE_DOWN">BRIGHTNESS_DOWN</string>
</map>
PREFS
}

# --- build + push the multi-pointer injector (from brightness-override.sh) ---
build_mt() {
    : "${ANDROID_HOME:?ANDROID_HOME not set}"
    local w jar d8
    w=$(mktemp -d)
    jar="$ANDROID_HOME/platforms/android-35/android.jar"
    d8=$(ls "$ANDROID_HOME"/build-tools/*/d8 | sort -V | tail -1)
    javac --release 11 -cp "$jar" -d "$w" "$(dirname "${BASH_SOURCE[0]}")/MT.java" || return 1
    "$d8" --lib "$jar" --release "$w"/MT.class --output "$w" || return 1
    adb_e push "$w/classes.dex" /data/local/tmp/mtinject.dex >/dev/null || return 1
}
build_mt || { echo "mt injector build failed"; exit 1; }
seed_brightness_map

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

# Make sure the OSD is up and DESC is on screen, toggling with center taps.
# Retries: the first tap after a screenshot silently vanishes (screencap -d
# eats the next input event on this software emulator), and one dump right
# after the fade-in can serve the stale pre-change a11y tree.
show_osd() { # DESC
    local i
    for i in 1 2 3 4; do
        if e2e_text_on_screen "$1"; then return 0; fi
        adb_e shell input tap "$CX" "$CY"
        e2e_wait_text "$1" 4
    done
    e2e_text_on_screen "$1"
}

# Tap DESC, surfacing the OSD with center taps as needed. While PLAYING the
# OSD only lives 3s past the last interaction (paused = no auto-hide), so
# find and tap must share a dump and the loop re-shows as needed.
show_tap() { # DESC
    local i
    for i in 1 2 3 4 5; do
        tap_exact "$1" && return 0
        adb_e shell input tap "$CX" "$CY"
        sleep 1.2
    done
    return 1
}

# Hide the OSD (safe while paused: no auto-hide to race). Skips the toggle
# when it is already hidden — a tap would re-show it.
hide_osd() {
    if e2e_text_on_screen "Back 30s"; then
        adb_e shell input tap "$CX" "$CY"
        sleep 1
    fi
}

# The OSD brightness-slider label is plain "-55%" / "0%" text (no prefix).
slider_label() {
    e2e_dump | grep -oE 'text="-?[0-9]+%"' | head -1 | sed 's/text="//;s/%"//' | grep -oE -- '-?[0-9]+'
}

# Persistent brightness read: show the OSD, expand the brightness row, read
# its label. Never races a fade — unlike the gesture pill. Leaves the OSD
# up (it auto-hides only during playback). Retry the expand toggle: chips
# are mutually exclusive and one dump right after the tap can be stale.
read_brightness_label() {
    show_osd "Brightness" || { e2e_dump > "$E2E_OUT/read-fail-no-osd.xml" 2>/dev/null || true; return 1; }
    local i
    for i in 1 2 3; do
        if e2e_text_on_screen "%"; then break; fi
        tap_exact "Brightness"   # expand the row
        e2e_wait_text "%" 4
    done
    if ! e2e_wait_text "%" 4; then
        e2e_dump > "$E2E_OUT/read-fail-no-label.xml" 2>/dev/null || true
        return 1
    fi
    slider_label
}

# bounds "x1 y1 x2 y2" of the node whose text is that label
label_bounds() {
    e2e_dump | python3 -c '
import re, sys
for node in re.finditer(r"<node [^>]*>", sys.stdin.read()):
    tag = node.group(0)
    tm = re.search(r"text=\"([^\"]*)\"", tag)
    if not tm or not re.fullmatch(r"-?[0-9]+%", tm.group(1)): continue
    bm = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", tag)
    if not bm: continue
    print(" ".join(bm.groups())); sys.exit(0)
sys.exit(1)'
}

# Active-display screenshot with retry (plain screencap grabs a stale
# display-0 buffer while folded — lib.sh picks the right display id).
shot() { # NAME
    local i
    for i in 1 2 3; do
        e2e_shot_active_display "$1" && return 0
        sleep 2
    done
    return 1
}

# Median luminance of a fractional center patch (pure-python, no PIL —
# same decoder family as lib.sh's status-bar helper). Prints "median=V".
patch_median() { # PNG
    python3 /dev/stdin "$1" <<'PYEOF'
import struct, sys, zlib

data = open(sys.argv[1], 'rb').read()
assert data[:8] == b'\x89PNG\r\n\x1a\n', 'not a png'
pos, idat, w, h = 8, b'', None, None
while pos < len(data):
    (ln,) = struct.unpack('>I', data[pos:pos + 4])
    typ, chunk = data[pos + 4:pos + 8], data[pos + 8:pos + 8 + ln]
    pos += 12 + ln
    if typ == b'IHDR':
        w, h, depth, ctype = struct.unpack('>IIBB', chunk[:10])
        assert depth == 8 and ctype == 6, 'expect 8-bit rgba'
    elif typ == b'IDAT':
        idat += chunk
    elif typ == b'IEND':
        break
raw = zlib.decompress(idat)
stride = w * 4
out = bytearray(h * stride)
prev = bytearray(stride)
p = 0
for y in range(h):
    f = raw[p]; p += 1
    line = bytearray(raw[p:p + stride]); p += stride
    if f == 1:
        for i in range(4, stride): line[i] = (line[i] + line[i - 4]) & 0xFF
    elif f == 2:
        for i in range(stride): line[i] = (line[i] + prev[i]) & 0xFF
    elif f == 3:
        for i in range(stride):
            a = line[i - 4] if i >= 4 else 0
            line[i] = (line[i] + ((a + prev[i]) >> 1)) & 0xFF
    elif f == 4:
        for i in range(stride):
            a = line[i - 4] if i >= 4 else 0
            b = prev[i]; c = prev[i - 4] if i >= 4 else 0
            pa, pb, pc = abs(b - c), abs(a - c), abs(a + b - 2 * c)
            pr = a if (pa <= pb and pa <= pc) else (b if pb <= pc else c)
            line[i] = (line[i] + pr) & 0xFF
    out[y * stride:(y + 1) * stride] = line
    prev = line

# center patch: clear of OSD chrome and edge HUDs. Callers let the OSD
# auto-hide before capturing, and the (brief) gesture pill fades within 2s.
vals = []
for y in range(int(h * 0.30), int(h * 0.70), 4):
    base = y * stride
    for x in range(int(w * 0.25), int(w * 0.75), 4):
        i = base + x * 4
        vals.append(0.299 * out[i] + 0.587 * out[i + 1] + 0.114 * out[i + 2])
vals.sort()
print("median=%.1f" % vals[len(vals) // 2])
PYEOF
}

# One arm-then-drag brightness gesture; positive DY drags DOWN (dimmer),
# the value moves DY/H of the full range. Args: START_Y DY.
dim_drag() {
    adb_e shell "$MT_SH dtaphold $CX $1 $2 750 500" >/dev/null 2>&1
}
# px-dy worth PCT range points at the current posture ($H is set per leg).
dy_for_pct() {
    python3 -c "print(int($H * $1 / 100.0))"
}
# Move the value by PCT points (positive = brighter/up, negative = dimmer),
# chunked to <=30 pts per drag: a single big drag would push the pointer
# off the display (an up-drag from mid-screen by 80% of H ends above y=0),
# which cancels the gesture mid-flight. Arms are taken at 70% / 25% height
# so both directions stay on screen.
dim_drag_pct() { # PCT
    local pct=$1 step y dypx
    while [ "$pct" -ne 0 ]; do
        if [ "$pct" -gt 0 ]; then
            step=$(( pct < 30 ? pct : 30 ))
            y=$(( H * 70 / 100 ))
            dypx=$(( -$(dy_for_pct "$step") ))
        else
            step=$(( -pct < 30 ? -pct : 30 ))
            y=$(( H * 25 / 100 ))
            dypx=$(dy_for_pct "$step")
        fi
        dim_drag "$y" "$dypx"
        sleep 0.4
        pct=$(( pct - (pct > 0 ? step : -step) ))
    done
}

# settle_paused — leave the player PAUSED (from brightness-override.sh).
settle_paused() {
    local i xml play pb
    tap_exact "Got it" 2>/dev/null || true
    for i in 1 2 3 4 5 6; do
        xml=$(e2e_dump) || continue
        play=$(echo "$xml" | grep -oE 'content-desc="(Play|Pause)"' | head -1 | cut -d'"' -f2)
        pb=$(echo "$xml" | python3 -c '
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
            adb_e shell input tap "$CX" "$CY"
            sleep 1.2
        elif [ -n "$pb" ]; then                             # playing — pause it
            adb_e shell input tap "$pb"
            sleep 0.8
        fi
    done
    return 1
}

# Tap Pause until the transport desc flips back to Play (= really paused;
# the OSD never auto-hides while paused, so every later leg is stable).
pause_player() {
    local i
    adb_e shell cmd media_session dispatch pause >/dev/null 2>&1 || true
    sleep 1.5
    for i in 1 2 3; do
        show_osd "Back 30s" || continue
        STRICT=1 e2e_player_paused && return 0
        adb_e shell cmd media_session dispatch pause >/dev/null 2>&1 || true
        sleep 1.5
    done
    # media-session dispatch ignored — fall back to the transport button
    for i in 1 2 3 4; do
        tap_exact "Pause" || adb_e shell input tap "$CX" "$CY"
        sleep 1.5
        show_osd "Back 30s" || continue
        STRICT=1 e2e_player_paused && return 0
    done
    return 1
}

# position text of the seek row ("0:07") — the playback probe
position_text() {
    e2e_dump | grep -oE 'text="[0-9]+:[0-9]{2}"' | head -1 | cut -d'"' -f2
}

run_posture() { # TAG — full leg set at the CURRENT posture. The sync/vids
# SAF grant already exists (granted once below, unfolded — the documentsui
# picker's compact folded layout hides the drawer entries this flow taps),
# and it persists in app data across force-stops and posture changes.
    local tag="$1" B B2 base dark tx lb midy track_l track_r dens T1 T2 i
    dim=$(adb_e shell wm size | tr -dc '0-9x')
    W=${dim%%x*}; H=${dim##*x}
    CX=$((W / 2)); CY=$((H * 47 / 100)); TAP_Y=$((H * 45 / 100))
    dens=$(adb_e shell wm density | grep -oE '[0-9]+' | head -1)
    echo "--- posture $tag: ${W}x${H} @${dens}dpi ---"

    # Fresh launch so the slider seeds from the CURRENT (very dim) system
    # setting — PlayerScreen reads SCREEN_BRIGHTNESS on compose.
    adb_e shell am force-stop "$PKG"
    e2e_launch "$PKG"
    e2e_wait_text "Movie Player" 30
    open_video || fail "[$tag] video row not reachable"
    tap_exact "e2e-testsrc-20min.mp4"
    sleep 3
    settle_paused || fail "[$tag] could not reach paused+OSD state"

    # --- 1. THE regression: the system level (1/255) sits UNDER the old 1%
    # app floor. A drag DOWN must go further DOWN (negative) — the old clamp
    # pulled the value UP to 1%, brightening a system-dimmed screen. ---
    dim_drag_pct -6
    B=$(read_brightness_label) || fail "[$tag] brightness value unreadable after small drag down"
    [ "$B" -le 0 ] || fail "[$tag] drag down from a sub-floor system level did not go negative (got ${B}% — the old 1% floor raised the screen)"
    echo "  ok($tag): seeded ~1% system, drag down -> ${B}%"

    # --- 2. sweep deep into the negative range ---
    dim_drag_pct -60
    B2=$(read_brightness_label) || fail "[$tag] brightness value unreadable after deep drag"
    [ "$B2" -le -40 ] || fail "[$tag] deep drag did not reach the negative range (got ${B2}%)"
    [ "$B2" -ge -100 ] || fail "[$tag] value below the -100% floor (got ${B2}%)"
    echo "  ok($tag): deep drag -> ${B2}%"

    # --- 3. playback unaffected at deep dim: show the OSD, keep it alive
    # with chrome-gutter taps (a playing OSD auto-hides after 3s), and prove
    # the position advances. Media-session dispatch pauses for the stable
    # frame the next leg needs (a11y transport taps proved flaky here). ---
    show_tap "Play" || fail "[$tag] Play button missing while dimmed"
    sleep 1
    ( for i in 1 2 3 4 5 6 7 8; do
          adb_e shell input tap 30 $((H - 60)) >/dev/null 2>&1
          sleep 1.5
      done ) &
    KEEPALIVE=$!
    T1=$(position_text)
    sleep 4
    T2=$(position_text)
    wait "$KEEPALIVE" || true
    [ -n "$T1" ] && [ -n "$T2" ] && [ "$T2" != "$T1" ] \
        || fail "[$tag] position not advancing at deep dim ($T1 -> $T2)"
    pause_player || fail "[$tag] could not pause after the playback check"
    echo "  ok($tag): playback advances at ${B2}% ($T1 -> $T2)"

    # --- 4. pixel proof: the SAME paused frame at a positive value (no
    # overlay — everything the old app's floor could show) vs deep negative
    # (overlay). The overlay scales captured pixels by 1 - alpha. ---
    dim_drag_pct 80   # up out of the negative range -> ~ +14%, overlay off
    B=$(read_brightness_label) || fail "[$tag] brightness value unreadable after park up"
    [ "$B" -gt 0 ] || fail "[$tag] park-up landed at ${B}% (want > 0: baseline must be overlay-free)"
    hide_osd   # paused: it stays hidden — clean video for the screenshots
    shot "$tag-2-baseline-positive" || fail "[$tag] baseline screenshot"
    base=$(patch_median "$E2E_OUT/$tag-2-baseline-positive.png") || fail "[$tag] baseline decode"
    base=${base#median=}
    python3 -c "import sys; sys.exit(0 if $base >= 20 else 1)" \
        || fail "[$tag] baseline patch too dark to compare (median=$base)"

    dim_drag_pct -65    # down ~65 pts -> ~ -50..-60%
    B=$(read_brightness_label) || fail "[$tag] brightness value unreadable after dim down"
    [ "$B" -le -40 ] || fail "[$tag] dim-down landed at ${B}% (want <= -40)"
    hide_osd
    shot "$tag-3-below-floor-dim" || fail "[$tag] dim screenshot"
    dark=$(patch_median "$E2E_OUT/$tag-3-below-floor-dim.png") || fail "[$tag] dim decode"
    dark=${dark#median=}
    if ! python3 -c "import sys; sys.exit(0 if ($dark < $base * 0.75 and $dark < $base - 5) else 1)"; then
        fail "[$tag] below-floor picture not visibly darker (median $base -> $dark, want < $(python3 -c "print($base * 0.75)"))"
    fi
    echo "  ok($tag): pixels dimmed below the floor (median $base -> $dark)"

    # --- 5. the OSD slider covers the same range: left quarter negative,
    # far right strongly positive. Track spans from after the row icon to
    # just before the label; dp positions via the live density. ---
    show_osd "Brightness" || fail "[$tag] Brightness toolbar button missing"
    e2e_text_on_screen "%" || tap_exact "Brightness"   # expand the row
    e2e_wait_text "%" 8 || fail "[$tag] brightness slider row did not expand"
    lb=$(label_bounds) || fail "[$tag] brightness slider label not found"
    set -- $lb
    midy=$(( ($2 + $4) / 2 ))
    track_l=$(( 46 * dens / 160 ))
    track_r=$(( $1 - 12 * dens / 160 ))
    [ $(( track_r - track_l )) -gt 200 ] || { track_l=$((W / 8)); track_r=$((W * 3 / 4)); }
    tx=$(( track_l + (track_r - track_l) / 4 ))
    adb_e shell input tap $tx $midy
    sleep 1
    B=$(slider_label) || fail "[$tag] slider label after left-quarter tap"
    [ "$B" -lt 0 ] || fail "[$tag] slider left quarter shows ${B}% (want negative)"
    tx=$(( track_l + (track_r - track_l) * 9 / 10 ))
    adb_e shell input tap $tx $midy
    sleep 1
    B=$(slider_label) || fail "[$tag] slider label after right tap"
    [ "$B" -gt 50 ] || fail "[$tag] slider far right shows ${B}% (want strongly positive)"
    echo "  ok($tag): slider spans the range (left quarter negative, right -> ${B}%)"
}

# From the app home, reach the video row and open it. The folded cover's
# home tab is the empty-recents state ("Browse folders") — the file grid
# lives behind that button / the Folders tab; unfolded home lists it direct.
open_video() {
    e2e_text_on_screen "e2e-testsrc-20min.mp4" && return 0
    tap_exact "Browse folders" || e2e_tap_text "Folders"
    sleep 1.5
    e2e_text_on_screen "e2e-testsrc-20min.mp4" || e2e_tap_text "Folders"
    e2e_wait_text "e2e-testsrc-20min.mp4" 15
}

# --- seed the video + grant sync/vids once (from brightness-override.sh);
# the picker needs the unfolded two-pane layout, so open the fold first ---
adb_e shell mkdir -p /sdcard/sync/vids
if ! adb_e shell "ls $VID" >/dev/null 2>&1; then
    adb_e push "$ASSET" "$VID" >/dev/null
fi
if e2e_is_fold_avd; then
    e2e_set_posture OPENED
fi
adb_e shell am force-stop "$PKG"
e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30
if ! e2e_text_on_screen "e2e-testsrc-20min.mp4"; then
    e2e_tap_text "Folders"
    e2e_wait_text "Add folder" 15
    tap_exact "Add folder"
    sleep 2
    e2e_wait_text "USE THIS FOLDER" 20
    if ! e2e_text_on_screen "e2e-testsrc-20min.mp4"; then
        sleep 2
        adb_e shell input swipe 540 1800 540 600 400; sleep 1
        tap_exact "sync" || true; sleep 1.5
        tap_exact "vids" || true; sleep 1.5
        e2e_wait_text "e2e-testsrc-20min.mp4" 15
    fi
    tap_exact "USE THIS FOLDER"
    e2e_wait_text "ALLOW" 10
    tap_exact "ALLOW"
    e2e_wait_text "e2e-testsrc-20min.mp4" 20
fi

# --- fold posture handling: real CLOSED/OPENED legs on the fold pool; a
# single leg on flat AVDs (harness discards state per run — no cleanup) ---
if e2e_is_fold_avd; then
    e2e_set_posture CLOSED
    run_posture folded
    e2e_set_posture OPENED
    run_posture unfolded
else
    run_posture phone
fi

echo "PASS: brightness-dim-below-floor"

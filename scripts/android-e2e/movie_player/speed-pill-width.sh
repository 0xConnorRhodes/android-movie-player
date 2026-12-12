#!/usr/bin/env bash
# movie_player speed-pill-width — the chrome row's speed pill must keep ONE
# width across every speed label ("1x" … "2x"): a label-sized pill resizes
# on each speed step and shifts the preamp readout, clip and PiP controls
# to its right (the bar jiggles during speed drags). Opens the OSD speed
# slider panel, then steps through 1x / 1.15x / 1.35x / 2x by tapping the
# slider's quantized 0.05x ticks and diffs the uiautomator bounds of every
# chrome-row node (brightness, speed icon and label, preamp icon and
# readout, clip, PiP) against the 1x baseline; every bound must be
# identical at every speed. Screenshots each speed for the visual record,
# both fold postures (cover first, then inner display).
#
# Needs the real-device-profile fold AVD:
#   scripts/bin/android-e2e movie_player speed-pill-width --device-class fold
# On a standard phone AVD (no foldable posture) this scenario skips, so a
# whole-app run stays green.
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

note() { echo "scenario: $*" >&2; }

mkdir -p "$E2E_OUT"

PKG="${E2E_PKG:?}"

adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
# Clean start: a prior failed run may leave overrides stuck.
adb_e shell wm size reset >/dev/null 2>&1 || true
adb_e shell wm density reset >/dev/null 2>&1 || true

# Skip on non-foldable AVDs (no posture support there).
STATE=$(adb_e shell cmd device_state print-state 2>/dev/null | tr -dc '0-9')
if [ -z "$STATE" ]; then
    note "no foldable posture on this AVD — skipping (run with --device-class fold)"
    exit 0
fi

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

wm_size() { adb_e shell wm size | tr -dc '0-9x'; }
screen_w() { wm_size | cut -dx -f1; }
screen_h() { wm_size | cut -dx -f2; }

speed_number() { # speed value from the pill, the panel readout or the HUD
    e2e_dump | grep -oE 'Speed [0-9.]+x|text="[0-9]+(\.[0-9]+)?x"' | head -1 | grep -oE '[0-9.]+' | head -1
}
speed_retry() {
    local i v
    for i in 1 2 3; do v=$(speed_number) && { echo "$v"; return 0; }; sleep 0.4; done
    return 1
}

# Posture switch with a display-resize poll: `emu fold` can be silently
# dropped right after boot (seen once on the pooled fold AVD —
# device_state flipped to CLOSED but the display stayed at the inner
# size), so re-send it until the size actually changes.
wait_posture() { # fold|unfold — console command is lowercase
    local mode="$1" before i w
    before=$(screen_w)
    for i in $(seq 1 10); do
        adb_e emu "$mode" >/dev/null 2>&1 || true
        sleep 1.5
        w=$(screen_w)
        [ -n "$w" ] && [ "$w" != "$before" ] && return 0
    done
    return 1
}

play_state() {
    local i out
    for i in 1 2 3 4 5; do
        out=$(e2e_dump | grep -oE 'content-desc="(Play|Pause)"' | head -1 | cut -d'"' -f2)
        [ -n "$out" ] && { echo "$out"; return 0; }; sleep 1
    done
    return 1
}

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

settle_paused() {
    local i
    tap_exact "Got it" 2>/dev/null || true
    for i in 1 2 3 4 5; do
        dump_state || continue
        if [ "$OSD" = "1" ] && [ "$PLAY" = "Play" ]; then return 0; fi
        if [ "$OSD" = "0" ]; then
            adb_e shell input tap 540 1150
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
    return 1
}

# --- speed control: the OSD speed slider ----------------------------------
# The panel's M3 Slider quantizes to 0.05x (19 steps), and a tap on the
# track jumps straight to the tapped tick — deterministic across postures,
# unlike the tap-swipe gesture whose sweep depends on width and density.
# Thumb insets shift the mapping a little, so a mis-read tap is corrected
# once from the tick delta (the mapping is linear mid-track).

slider_node() { # — prints "x1 y1 x2 y2" of the speed slider
    e2e_dump | python3 -c '
import re, sys
xml = sys.stdin.read()
bars = []
label = None
for node in re.finditer(r"<node [^>]*>", xml):
    tag = node.group(0)
    cls = re.search(r"class=\"([^\"]*)\"", tag)
    tm = re.search(r"text=\"([^\"]*)\"", tag)
    bm = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", tag)
    if not bm:
        continue
    x1, y1, x2, y2 = map(int, bm.groups())
    if cls and ("SeekBar" in cls.group(1) or "ProgressBar" in cls.group(1)):
        bars.append((x1, y1, x2, y2))
    elif tm and tm.group(1) == "Speed":
        label = (x1, y1, x2, y2)
if bars:
    if label:
        ly = (label[1] + label[3]) // 2
        bars.sort(key=lambda b: abs((b[1] + b[3]) // 2 - ly))
    b = bars[0]
    print(b[0], b[1], b[2], b[3]); sys.exit(0)
if not label:
    sys.exit(1)
# Fallback: the slider spans from the "Speed" label to the readout text in
# the same panel row.
lx2, ly = label[2], (label[1] + label[3]) // 2
best = None
for node in re.finditer(r"<node [^>]*>", xml):
    tag = node.group(0)
    tm = re.search(r"text=\"([^\"]*)\"", tag)
    bm = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", tag)
    if not tm or not bm:
        continue
    if not re.fullmatch(r"-?\d+(\.\d+)?x", tm.group(1)):
        continue
    x1, y1, x2, y2 = map(int, bm.groups())
    if abs((y1 + y2) // 2 - ly) > 60 or x1 <= lx2:
        continue
    best = (lx2 + 10, y1, x1 - 10, y2)
if not best:
    sys.exit(1)
print(*best)
'
}

slider_set() { # IDX WANT POSTURE — tap tick IDX (0.05x steps above 1x)
    local idx="$1" want="$2" posture="$3"
    local n x1 y1 x2 y2 w y f v ticks delta i
    for i in 1 2 3; do
        n=$(slider_node) || { echo "e2e: FAIL — $posture: speed slider not found"; exit 1; }
        x1=$(echo "$n" | cut -d' ' -f1); y1=$(echo "$n" | cut -d' ' -f2)
        x2=$(echo "$n" | cut -d' ' -f3); y2=$(echo "$n" | cut -d' ' -f4)
        w=$((x2 - x1)); y=$(((y1 + y2) / 2))
        # Thumb-inset-aware tick position: the track runs thumbRadius in
        # from each edge (~24px at the AVD's ~2.4x density).
        f=$(awk "BEGIN{printf \"%.4f\", ($idx / 20.0 * ($w - 48) + 24) / $w}")
        X=$(awk "BEGIN{printf \"%.0f\", $x1 + $f * $w}")
        adb_e shell input tap "$X" "$y"
        sleep 0.8
        v=$(speed_retry) || { echo "e2e: FAIL — $posture: no speed read after slider tap"; exit 1; }
        [ "$v" = "$want" ] && return 0
        # Correct once from the tick delta (a tick is (w-48)/20 px wide).
        ticks=$(awk "BEGIN{printf \"%.0f\", ($want - 1) * 20}")
        delta=$(awk "BEGIN{printf \"%.0f\", ($ticks - ($v - 1) * 20) * ($w - 48) / 20.0}")
        note "$posture: slider tap read ${v}x, want ${want}x — nudging $delta px"
        X=$((X + delta))
        adb_e shell input tap "$X" "$y"
        sleep 0.8
        v=$(speed_retry) || { echo "e2e: FAIL — $posture: no speed read after nudge"; exit 1; }
        [ "$v" = "$want" ] && return 0
    done
    echo "e2e: FAIL — $posture: pill shows ${v}x, want ${want}x"
    exit 1
}

open_speed_panel() { # POSTURE — tap the Speed pill; only the pill exists now
    local posture="$1" i
    for i in 1 2 3; do
        tap_exact "Speed"
        sleep 1.2   # the panel animates in and adds its row above the chrome
        if [ -n "$(slider_node)" ]; then return 0; fi
    done
    echo "e2e: FAIL — $posture: speed slider panel did not open"
    exit 1
}

# --- chrome-row bounds capture + comparison -------------------------------
# One dump → sorted "kind|bounds" lines for every chrome-row node: the
# icon descs (Brightness, Speed, Preamp, Make a clip, Picture in picture)
# plus every pill-shaped readout text ("1x", "0dB", "-25dB"). Readout text
# lines key on KIND ONLY, not the label: the label is supposed to change
# (that is the speed changing); only its bounds may not.
chrome_bounds() {
    e2e_dump | E2E_TARGETS="Brightness|Speed|Preamp|Make a clip|Picture in picture" python3 -c '
import os, re, sys
xml = sys.stdin.read()
descs = set(os.environ["E2E_TARGETS"].split("|"))
rows = []
for node in re.finditer(r"<node [^>]*>", xml):
    tag = node.group(0)
    dm = re.search(r"content-desc=\"([^\"]*)\"", tag)
    tm = re.search(r"text=\"([^\"]*)\"", tag)
    bm = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", tag)
    if not bm:
        continue
    b = "[%s,%s][%s,%s]" % bm.groups()
    if dm and dm.group(1) in descs:
        rows.append("desc=%s|%s" % (dm.group(1), b))
    elif tm:
        t = tm.group(1)
        if re.fullmatch(r"-?\d+(\.\d+)?x", t) or re.fullmatch(r"-?\d+dB", t):
            rows.append("text|%s" % b)
missing = [d for d in descs if not any(r.startswith("desc=" + d + "|") for r in rows)]
if missing:
    sys.exit("missing chrome nodes: %s" % missing)
for r in sorted(rows):
    print(r)
'
}

capture_chrome() { # — dumps and prints chrome bounds; retries while the OSD settles
    local i cb
    for i in 1 2 3; do
        cb=$(chrome_bounds) && { printf '%s\n' "$cb"; return 0; }
        sleep 1.5
    done
    mkdir -p "$E2E_OUT"
    e2e_dump > "$E2E_OUT/chrome-capture-fail.xml" 2>/dev/null || true
    return 1
}

# Baseline with the panel open and the speed parked at 1x.
baseline_chrome() { # POSTURE
    local posture="$1" i base ntext
    for i in 1 2 3; do
        base=$(capture_chrome) && break
        sleep 1
    done
    [ -n "$base" ] || { echo "e2e: FAIL — $posture: no chrome bounds capture"; exit 1; }
    ntext=$(printf '%s\n' "$base" | grep -c '^text|')
    [ "$ntext" -ge 2 ] \
        || { echo "e2e: FAIL — $posture: pill readouts missing from capture ($ntext text nodes)"; exit 1; }
    printf '%s\n' "$base"
}

# One speed step: set the speed, verify the pill label, and diff the
# chrome bounds against the baseline.
speed_step() { # POSTURE IDX WANT LABEL SHOT
    local posture="$1" idx="$2" want="$3" label="$4" shot="$5"
    local cap
    slider_set "$idx" "$want" "$posture"
    cap=$(capture_chrome) || { echo "e2e: FAIL — $posture: bounds capture at $want"; exit 1; }
    if [ "$cap" != "$BASE" ]; then
        sleep 1.5
        cap=$(capture_chrome) || { echo "e2e: FAIL — $posture: bounds recapture at $want"; exit 1; }
    fi
    if [ "$cap" != "$BASE" ]; then
        mkdir -p "$E2E_OUT"
        printf '%s\n' "$BASE" > "$E2E_OUT/$posture-bounds-baseline.txt"
        printf '%s\n' "$cap" > "$E2E_OUT/$posture-bounds-at-$label.txt"
        diff "$E2E_OUT/$posture-bounds-baseline.txt" "$E2E_OUT/$posture-bounds-at-$label.txt"
        echo "e2e: FAIL — $posture: chrome row moved between 1x and $want"
        exit 1
    fi
    note "$posture: pill $want — chrome row bounds identical to 1x"
    e2e_screenshot_matching_display "$shot"
}

# Folded devices: plain screencap grabs a stale display-0 buffer — capture
# every display and keep the one matching wm size (osd-fold-layout pattern).
e2e_screenshot_matching_display() { # NAME
    local name="$1" want f
    want=$(wm_size | head -c 12)
    adb_e shell "rm -f /data/local/tmp/e2e_cap*.png" >/dev/null 2>&1 || true
    for d in $(adb_e shell dumpsys SurfaceFlinger --display-id 2>/dev/null \
        | grep -oE 'Display [0-9]+' | grep -oE '[0-9]+'); do
        adb_e shell screencap -d "$d" -p "/data/local/tmp/e2e_cap-$d.png" >/dev/null 2>&1 || true
    done
    for f in $(adb_e shell "ls /data/local/tmp/e2e_cap*.png 2>/dev/null" | tr -d '\r'); do
        adb_e pull "$f" "$E2E_OUT/$(basename "$f")" >/dev/null 2>&1 || true
    done
    python3 - "$E2E_OUT" "$want" "$name" <<'PY'
import os, struct, sys
out, want, name = sys.argv[1], sys.argv[2], sys.argv[3]
wx, wy = map(int, want.split("x"))
match = None
for fn in sorted(os.listdir(out)):
    if not (fn.startswith("e2e_cap-") and fn.endswith(".png")):
        continue
    p = os.path.join(out, fn)
    with open(p, "rb") as f:
        head = f.read(24)
    if not head.startswith(b"\x89PNG"):
        continue  # "[Warning]"-prefixed stream — not a clean PNG
    w, h = struct.unpack(">II", head[16:24])
    if (w, h) == (wx, wy):
        match = p
        break
if not match:
    sys.exit(f"no display screenshot matches {want}")
os.replace(match, os.path.join(out, name + ".png"))
PY
}

# --- seed the video + open the player (idempotent across scenarios) ---
adb_e shell mkdir -p /sdcard/sync/vids
VID=/sdcard/sync/vids/e2e-testsrc.mp4
ASSET="$(dirname "${BASH_SOURCE[0]}")/assets/e2e-testsrc.mp4"
if ! adb_e shell "ls $VID" >/dev/null 2>&1; then
    adb_e push "$ASSET" "$VID" >/dev/null
fi

adb_e shell "run-as $PKG rm shared_prefs/settings.xml" >/dev/null 2>&1 || true
adb_e shell am force-stop "$PKG"
e2e_launch "$PKG"
tap_exact "Got it" 2>/dev/null || true   # first-run immersive tutorial
e2e_wait_text "Movie Player" 30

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
tap_exact "e2e-testsrc.mp4"
sleep 3

# ------------------------------------------------------------------ FOLDED
wait_posture fold || { echo "e2e: FAIL — device did not fold"; exit 1; }
STATE=$(adb_e shell cmd device_state print-state 2>/dev/null | tr -dc '0-9')
[ "$STATE" = "0" ] || { echo "e2e: FAIL — device did not fold (state=${STATE:-none})"; exit 1; }
note "folded: $(wm_size)"
settle_paused || { echo "e2e: FAIL — no paused+OSD state while folded"; exit 1; }
open_speed_panel folded
slider_set 0 1 folded
BASE=$(baseline_chrome folded)
e2e_screenshot_matching_display 01-folded-1x
speed_step folded 3  1.15 1.15x 02-folded-1.15x
speed_step folded 7  1.35 1.35x 03-folded-1.35x
speed_step folded 20 2   2x    04-folded-2x

# ------------------------------------------------------------- UNFOLDED
wait_posture unfold || { echo "e2e: FAIL — device did not unfold"; exit 1; }
note "unfolded: $(wm_size)"
settle_paused || { echo "e2e: FAIL — no paused+OSD state after unfold"; exit 1; }
open_speed_panel unfolded
slider_set 0 1 unfolded
BASE=$(baseline_chrome unfolded)
e2e_screenshot_matching_display 05-unfolded-1x
speed_step unfolded 3  1.15 1.15x 06-unfolded-1.15x
speed_step unfolded 7  1.35 1.35x 07-unfolded-1.35x
speed_step unfolded 20 2   2x    08-unfolded-2x

adb_e logcat -d -b crash > "$E2E_OUT/crash.log" 2>&1 || true
note "chrome row stable across all speeds in both postures; left the device unfolded"

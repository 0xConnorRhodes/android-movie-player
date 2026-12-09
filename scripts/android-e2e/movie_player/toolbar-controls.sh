#!/usr/bin/env bash
# movie_player toolbar-controls — the chrome-row controls to the right
# of the toggles must respond, and every pill in the row must render
# at the same height.
#
# Regression coverage for v123: adding the autoplay pill to the
# toolbar rows killed the three controls right of it in the wide
# (single) row — the preamp (0dB) pill stopped opening the gain
# panel, the Make a clip (scissors) icon stopped opening the trim
# overlay, and the Picture in picture icon stopped entering PiP —
# and the two toggle pills (Skip silence, Autoplay) rendered shorter
# than the speed / preamp pills next to them.
#
# v126: the folded leg now folds for real (`adb emu fold` on the
# pooled fold AVD). The v124 version of this scenario never folded:
# the pooled AVD boots unfolded, so its "folded" leg silently
# re-tested the wide single-row layout and the narrow two-row
# chrome row was never exercised at all. The unfolded leg likewise
# runs at the AVD's native density now instead of a wm density
# override (480dpi still yields a >600dp smallest width, so it was
# the same single-row layout a third time).
#
# v133: the whole scenario now runs at 480dpi — Connor's real
# unfolded Pixel 9 Pro Fold geometry (2076x2152@480 = 692dp
# smallest width, still single-row) — because the v132 recurrence
# happened at exactly that width, not at the pool's 851dp. And
# every posture taps preamp / clip / PiP twice: once cleanly
# (`input tap`, never drifts) and once with a thumb-shaped jab
# (`input swipe` with ~13dp of horizontal drift past touch slop).
# The v132 bug was invisible to clean taps: the chrome row's
# horizontalScroll claimed every horizontally-drifted touch and
# silently cancelled the click while the content fit the row (zero
# travel, zero feedback). A drift tap that produces no effect is
# exactly what Connor's finger did.
#
# Per posture (unfolded wide first, as booted, then folded):
#   1. pill heights: skip-silence toggle, autoplay toggle, speed
#      pill and preamp pill all render at the same height, measured
#      on a screenshot (a11y bounds are useless here: every
#      clickable reports the 48dp minimum touch target).
#   2. preamp: tapping the 0dB pill opens the gain panel; dragging
#      the slider changes the dB readout; tapping Default resets it.
#   3. trim: tapping Make a clip opens the trim overlay (START/END).
#   4. pip: tapping Picture in picture shrinks the app window (the
#      a11y root bounds leave full screen).
# Failures accumulate and are all reported; exit is nonzero if any
# check failed.
. "${BASH_SOURCE[0]%/*}/../lib.sh"
PKG="${E2E_PKG:?}"
SHOW=/sdcard/sync/vids/toolbar_show
ASSET="$(dirname "${BASH_SOURCE[0]}")/assets/e2e-silence.mp4"

cleanup() {
    adb_e shell wm density "${ORIG_DENSITY:-390}" >/dev/null 2>&1 || true
}
trap 'cleanup; echo "toolbar-controls: EXIT rc=$? at line $LINENO" >&2' EXIT
FAILURES=""
check() { # LABEL CONDITION(0/1)
    if [ "$2" = "0" ]; then echo "toolbar-controls: ok - $1"
    else echo "toolbar-controls: FAIL - $1"; FAILURES="$FAILURES; $1"; fi
}

# --- node queries ------------------------------------------------------------
# All uiautomator XML parsing lives in one python helper, written to
# a temp file once (quoted heredoc: no shell-quoting hazards, unlike
# inline python3 -c blocks). Modes:
#   center TEXT       "x y" of the first node with that text/desc
#   centers           "skip cx cy / auto cx cy / speed cx cy / db cx cy"
#                     anchor points for the screenshot height scan
#   dbpill            "x y" of the pill whose text matches -?<n>dB
#   slidergeo         "x1 x2 y" spanning the gain slider
#   rootbounds        bounds of the first (root) node
#   row               human-readable list of clickable/text nodes
NODES_PY="$(mktemp /tmp/e2e-nodes-XXXXXX.py)"
cat > "$NODES_PY" <<'PYEOF'
import re, sys

def load(path):
    with open(path, encoding='utf-8', errors='replace') as f:
        return f.read()

def nodes(xml):
    out = []
    for m in re.finditer(r'<node [^>]*>', xml):
        tag = m.group(0)
        def a(k):
            mm = re.search(k + r'="([^"]*)"', tag)
            return mm.group(1) if mm else ''
        bm = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', tag)
        if not bm:
            continue
        x1, y1, x2, y2 = map(int, bm.groups())
        out.append({'text': a('text'), 'desc': a('content-desc'),
                    'click': a('clickable'), 'x1': x1, 'y1': y1,
                    'x2': x2, 'y2': y2})
    return out

def centre(n):
    return ((n['x1'] + n['x2']) // 2, (n['y1'] + n['y2']) // 2)

mode = sys.argv[1]
ns = nodes(load(sys.argv[2]))

if mode == 'center':
    target = sys.argv[3]
    for n in ns:
        if n['text'] == target or n['desc'] == target:
            print(*centre(n)); sys.exit(0)
    sys.exit(1)

if mode == 'postime':
    for n in ns:
        if re.fullmatch(r'\d+:\d\d', n['text']):
            print(*centre(n)); sys.exit(0)
    sys.exit(1)

if mode == 'centers':
    def anchor(n):
        cx, cy = centre(n)
        return (cx, cy, n['x1'], n['x2'])
    found = {}
    for n in ns:
        if n['desc'].startswith('Skip silence'):
            found.setdefault('skip', anchor(n))
        if n['desc'].startswith('Autoplay'):
            found.setdefault('auto', anchor(n))
        if re.fullmatch(r'[0-9.]+x', n['text']):
            found.setdefault('speed', anchor(n))
        if re.fullmatch(r'-?\d+dB', n['text']):
            found.setdefault('db', anchor(n))
    for k in ('skip', 'auto', 'speed', 'db'):
        if k not in found:
            sys.exit(1)
        print(k, found[k][0], found[k][1], found[k][2], found[k][3])
    sys.exit(0)

if mode == 'dbpill':
    for n in ns:
        if re.fullmatch(r'-?\d+dB', n['text']):
            print(*centre(n)); sys.exit(0)
    sys.exit(1)

if mode == 'slidergeo':
    d = r = lab = None
    for n in ns:
        if n['text'] == 'Default':
            d = n
        if re.fullmatch(r'-?\d+ dB', n['text']):
            r = n
        if n['text'] == 'Preamp':
            lab = n
    if d and r and lab:
        print(d['x2'], r['x1'], (d['y1'] + d['y2']) // 2,
              *centre(lab)); sys.exit(0)
    sys.exit(1)

if mode == 'rootbounds':
    if ns:
        n = ns[0]
        print(f"[{n['x1']},{n['y1']}][{n['x2']},{n['y2']}]"); sys.exit(0)
    sys.exit(1)

if mode == 'row':
    for n in ns:
        if n['click'] == 'true' or n['text']:
            print("node text=%r desc=%r clickable=%s bounds=[%d,%d][%d,%d]"
                  % (n['text'], n['desc'], n['click'],
                     n['x1'], n['y1'], n['x2'], n['y2']))
    sys.exit(0)

sys.exit(2)
PYEOF

DUMPFILE="$(mktemp /tmp/e2e-dump-XXXXXX.xml)"
refresh_dump() { e2e_dump > "$DUMPFILE" 2>/dev/null; }
node_exact() { refresh_dump && python3 "$NODES_PY" center "$DUMPFILE" "$1"; }
tap_exact() { local c; c=$(node_exact "$1") && adb_e shell input tap $c; }
scroll_and_tap() { # TEXT MAX_SWIPES
    local text="$1" max="$2" i
    for i in $(seq 1 "$max"); do
        if e2e_text_on_screen "$text"; then tap_exact "$text"; return 0; fi
        adb_e shell input swipe 540 1800 540 600 400; sleep 1
    done
    e2e_text_on_screen "$text" && { tap_exact "$text"; return 0; }
    return 1
}
scr_w() { adb_e shell wm size | grep -oE '[0-9]+x[0-9]+' | tail -1 | cut -dx -f1; }
scr_h() { adb_e shell wm size | grep -oE '[0-9]+x[0-9]+' | tail -1 | cut -dx -f2; }
show_controls() {
    local w h; w=$(scr_w); h=$(scr_h)
    adb_e shell input tap $(( w / 2 )) $(( h * 48 / 100 ))
}
# wait_recents NAME SECONDS — the app's recents store records a
# play() call synchronously; UI-independent proof the player opened
# (uiautomator dumps under load are slower than the OSD auto-hide,
# so title polling can miss a playing video entirely).
wait_recents() { # NAME SECONDS
    local deadline=$(( $(date +%s) + $2 ))
    while [ "$(date +%s)" -lt "$deadline" ]; do
        if adb_e shell "run-as $PKG cat shared_prefs/movie_recents.xml" 2>/dev/null | grep -q "$1"; then
            return 0
        fi
        sleep 1
    done
    echo "toolbar-controls: recents never recorded: $1" >&2; return 1
}
# Pause via the media key: the OSD auto-hide only runs while
# playback is playing (PlayerScreen's auto-hide effect requires
# isPlaying), so a paused player pins the OSD up indefinitely and
# every dump/tap/screenshot below stops racing the 3s auto-hide.
# A keyevent needs no dump and no coordinates, so it cannot itself
# lose the race.
pause_playback() {
    adb_e shell input keyevent 127; sleep 1
    if refresh_dump && grep -q 'content-desc="Play"' "$DUMPFILE"; then
        echo "toolbar-controls: playback paused (OSD pinned)"
    else
        echo "toolbar-controls: pause keyevent sent; state unconfirmed" >&2
    fi
}
# Turn a toggle on, verifying from dumps. With playback paused the
# OSD stays up, so a centre taken from the same dump is still live
# when the tap lands (an earlier guard-dump + tap_exact pair lost
# the toggle to the auto-hide more than once).
enable_toggle() { # OFF_DESC ON_DESC
    local i xy
    for i in 1 2 3 4; do
        refresh_dump || { show_controls; sleep 1; continue; }
        grep -q "content-desc=\"$2\"" "$DUMPFILE" && return 0
        if grep -q "content-desc=\"$1\"" "$DUMPFILE"; then
            xy=$(python3 "$NODES_PY" center "$DUMPFILE" "$1" || true)
            [ -n "$xy" ] && adb_e shell input tap $xy
            sleep 1
        else
            show_controls; sleep 1
        fi
    done
    return 0
}
# Tap a node that only exists while the OSD is up, toggling the OSD
# until the node shows up.
tap_when_ready() { # EXACT_TEXT_OR_DESC
    local i xy
    for i in $(seq 1 10); do
        xy=$(node_exact "$1") && { adb_e shell input tap $xy; return 0; }
        show_controls; sleep 1
    done
    return 1
}

# drift_tap EXACT_TEXT_OR_DESC — a real-finger-shaped tap: down, ~13dp
# of horizontal drift past touch slop, up (40px clears the ~8dp slop at
# 390-480dpi). Synthetic `input tap` never drifts, which is exactly why
# every toolbar e2e before v133 stayed green while the real phone's
# thumb-roll taps died: a horizontally-drifted touch on the chrome row
# belongs to the row's scrollable, which cancels the click of the
# control under the finger. The post-fix row only arms its scroller on
# true overflow, so a drifted tap lands as a click here.
drift_tap() { # EXACT_TEXT_OR_DESC
    local i xy
    for i in $(seq 1 10); do
        xy=$(node_exact "$1") && {
            set -- $xy
            adb_e shell input swipe "$1" "$2" "$(( $1 + 40 ))" "$2" 70
            return 0
        }
        show_controls; sleep 1
    done
    return 1
}
# Wait for a text to appear, re-showing the OSD as needed (the panel
# lives in the OSD, which auto-hides).
text_eventually() { # TEXT
    local i
    for i in $(seq 1 8); do
        e2e_text_on_screen "$1" && return 0
        show_controls; sleep 1
    done
    return 1
}

# Dismiss the first-launch notifications permission dialog when it
# appears (it blocks the home screen otherwise).
dismiss_notif_dialog() {
    local i
    for i in 1 2 3 4 5; do
        if e2e_text_on_screen "send you notifications"; then
            tap_exact "Don't allow" || tap_exact "Don’t allow" || true
            sleep 1; return 0
        fi
        sleep 1
    done
    return 0
}

# --- seed + grant -----------------------------------------------------------
# Run at Connor's real unfolded geometry (see header): the pooled AVD
# boots at 390dpi (851dp smallest width) where the chrome row fits with
# room to spare; at 480dpi (692dp) it is the width the v132 bug bit at.
# The override lives in this emulator instance's copy-on-write overlay
# only; cleanup restores it for --keep-emulator sessions.
ORIG_DENSITY=$(adb_e shell wm density | grep -oE '[0-9]+$' | tail -1)
[ -n "$ORIG_DENSITY" ] || ORIG_DENSITY=390
adb_e shell wm density 480 >/dev/null; sleep 2
adb_e shell mkdir -p "$SHOW"
adb_e push "$ASSET" "$SHOW/long.mp4" >/dev/null
adb_e shell am force-stop "$PKG"
e2e_launch "$PKG"
dismiss_notif_dialog
e2e_wait_text "Movie Player" 30
e2e_wait_text "Folders" 20
e2e_tap_text "Folders"
sleep 2
if ! e2e_text_on_screen "toolbar_show"; then
    e2e_wait_text "Add folder" 15
    tap_exact "Add folder"; sleep 2
    e2e_wait_text "USE THIS FOLDER" 20
    if ! e2e_text_on_screen "toolbar_show"; then
        sleep 2; scroll_and_tap "sync" 5; sleep 1.5; scroll_and_tap "vids" 5; sleep 1.5
        e2e_wait_text "toolbar_show" 15
    fi
    tap_exact "USE THIS FOLDER"
    e2e_wait_text "ALLOW" 10
    tap_exact "ALLOW"
    e2e_wait_text "toolbar_show" 20
fi

# Open long.mp4 in the player, retrying through empty/failed dumps:
# under host load a single dump can come back empty for tens of
# seconds, and one-shot taps against a stale dump silently no-op.
# One dump per pass; tap whatever stage is on screen. A non-empty
# dump with neither folder nor file in it means the player is most
# likely open with the OSD auto-hidden (title and Back only exist
# while the OSD is up), so surface the OSD for the next pass.
open_player() { # SECONDS
    local deadline=$(( $(date +%s) + $1 )) xml
    while [ "$(date +%s)" -lt "$deadline" ]; do
        xml=$(e2e_dump || true)
        if [ -z "$xml" ]; then sleep 2; continue; fi
        if printf '%s' "$xml" | grep -q 'text="long.mp4"' && printf '%s' "$xml" | grep -q 'content-desc="Back"'; then
            return 0
        fi
        if printf '%s' "$xml" | grep -q 'text="Got it"'; then e2e_tap_text "Got it" || true; sleep 1; continue; fi
        if printf '%s' "$xml" | grep -q 'text="long.mp4"'; then tap_exact "long.mp4" || true; sleep 2; continue; fi
        if printf '%s' "$xml" | grep -q 'text="toolbar_show"'; then tap_exact "toolbar_show" || true; sleep 2; continue; fi
        show_controls
        sleep 2
    done
    return 1
}

# measure_heights TAG — screenshot pill-height comparison. Prints
# "skip auto speed db" heights in px, or nothing if a pill could
# not be measured. Retries while the OSD is down.
measure_heights() { # TAG
    local tag="$1" tries centers
    for tries in 1 2 3 4 5 6; do
        refresh_dump || { echo "toolbar-controls: heights try $tries: dump failed" >&2; show_controls; sleep 1; continue; }
        centers=$(python3 "$NODES_PY" centers "$DUMPFILE") || { echo "toolbar-controls: heights try $tries: centres not found" >&2; show_controls; sleep 1; continue; }
        # Playback is paused (see pause_playback), so the OSD is
        # pinned up and the screenshot cannot catch it mid-fade.
        e2e_screenshot "heights-$tag"
        python3 - "$E2E_OUT/heights-$tag.png" $centers <<'PYEOF' && return 0
import struct, sys, zlib
# Pure-python PNG decode (RGBA8), same approach as lib.sh's
# status-bar legibility check — PIL is not installed here.
data = open(sys.argv[1], 'rb').read()
assert data[:8] == b"\x89PNG\r\n\x1a\n", "not a png"
pos, idat, w, h = 8, b'', None, None
while pos < len(data):
    (ln,) = struct.unpack(">I", data[pos:pos + 4])
    typ, chunk = data[pos + 4:pos + 8], data[pos + 8:pos + 8 + ln]
    pos += 12 + ln
    if typ == b'IHDR':
        w, h, depth, ctype = struct.unpack(">IIBB", chunk[:10])
        assert depth == 8 and ctype == 6, "expect 8-bit rgba"
    elif typ == b'IDAT':
        idat += chunk
    elif typ == b'IEND':
        break
raw = zlib.decompress(idat)
stride = w * 4
rows = []
prev = bytearray(stride)
p = 0
for y in range(h):
    f = raw[p]; p += 1
    line = bytearray(raw[p:p + stride]); p += stride
    if f == 1:
        for i in range(4, stride):
            line[i] = (line[i] + line[i - 4]) & 0xFF
    elif f == 2:
        for i in range(stride):
            line[i] = (line[i] + prev[i]) & 0xFF
    elif f == 3:
        for i in range(stride):
            a = line[i - 4] if i >= 4 else 0
            line[i] = (line[i] + ((a + prev[i]) >> 1)) & 0xFF
    elif f == 4:
        for i in range(stride):
            a = line[i - 4] if i >= 4 else 0
            b = prev[i]
            c = prev[i - 4] if i >= 4 else 0
            pa, pb, pc = abs(b - c), abs(a - c), abs(a + b - 2 * c)
            pr = a if (pa <= pb and pa <= pc) else (b if pb <= pc else c)
            line[i] = (line[i] + pr) & 0xFF
    rows.append(line)
    prev = line
def bright(x, y):
    # Pill backgrounds are 20% white (or the primary colour) over a
    # near-black OSD backdrop: their RED channel is ~50+, while the
    # backdrop and the fixture's blue/black video stay near 0 in red
    # (blue video fools a max-channel test, hence red only).
    i = x * 4
    return rows[y][i] > 25
args = sys.argv[2:]
pts = {}
for i in range(0, len(args), 5):
    pts[args[i]] = tuple(int(v) for v in args[i + 1:i + 5])
def run_height(x, y):
    if not (0 <= x < w and 0 <= y < h) or not bright(x, y):
        # anchor may sit on a dark glyph gap: search a few px around
        found = None
        for dx in range(-6, 7, 3):
            for dy in range(-6, 7, 3):
                xx, yy = x + dx, y + dy
                if 0 <= xx < w and 0 <= yy < h and bright(xx, yy):
                    found = (xx, yy); break
            if found: break
        if not found:
            return 0
        x, y = found
    top = y
    while top > 0 and bright(x, top - 1):
        top -= 1
    bot = y
    while bot < h - 1 and bright(x, bot + 1):
        bot += 1
    return bot - top + 1
def pill_height(name):
    # A single column at the anchor can cross the pill's icon glyph,
    # whose dark strokes truncate the bright run (the skip toggle's
    # ear glyph measured 16px against a 108px pill). Scan the centre
    # half of the pill's width and keep the longest run: glyphs only
    # ever shorten a column's run, never lengthen it.
    cx, cy, x1, x2 = pts[name]
    w4 = max(3, (x2 - x1) // 4)
    best = 0
    for x in range(cx - w4, cx + w4 + 1, 3):
        best = max(best, run_height(x, cy))
    return best
hs = [pill_height(k) for k in ('skip', 'auto', 'speed', 'db')]
if 0 in hs:
    sys.exit(1)
print(*hs)
PYEOF
        echo "toolbar-controls: heights try $tries: scan found no complete pill set" >&2
        show_controls; sleep 1
    done
    return 1
}

run_checks() { # TAG
    local tag="$1"
    open_player 90 || true
    wait_recents "long.mp4" 45 || { check "$tag: player opens" 1; return; }
    check "$tag: player opens" 0
    # Pin the OSD up for the whole leg by pausing playback (the
    # auto-hide only runs while playing), then match the state the
    # regression was reported in: autoplay ON, skip silence ON.
    pause_playback
    enable_toggle "Autoplay off" "Autoplay on"
    enable_toggle "Skip silence off" "Skip silence on"
    sleep 1
    echo "toolbar-controls: row nodes ($tag):"
    refresh_dump && python3 "$NODES_PY" row "$DUMPFILE" || true
    # 1. pill heights ------------------------------------------------
    local heights h_skip h_auto h_speed h_db
    heights=$(measure_heights "$tag" || true)
    echo "toolbar-controls: pill heights ($tag): $heights"
    local heights_ok=1
    if [ -n "$heights" ]; then
        set -- $heights; h_skip=$1; h_auto=$2; h_speed=$3; h_db=$4
        heights_ok=0
        for h in "$h_skip" "$h_auto" "$h_speed"; do
            d=$(( h - h_db )); [ $d -lt 0 ] && d=$(( -d )); [ $d -gt 4 ] && heights_ok=1
        done
    fi
    check "$tag: all pills same height" $heights_ok
    # 2d. preamp, drifted tap — a thumb-shaped jab must still open the
    # gain panel. This is the v132 recurrence check: the pre-fix row
    # arms its scroller over the pill at this width and eats exactly
    # this gesture.
    drift_tap "0dB" || { check "$tag: preamp pill drift-tappable" 1; }
    # "Default" exists only inside the OPEN gain panel — the pill's icon
    # carries content-desc="Preamp", so polling for that matches the
    # closed row and the check passes vacuously (it did, on the pre-fix
    # build, while the jab was being eaten).
    if text_eventually "Default"; then
        check "$tag: preamp opens from a drifted tap" 0
        e2e_screenshot "$tag-preamp-drift"
        tap_when_ready "0dB" || true; sleep 1
    else
        check "$tag: preamp opens from a drifted tap" 1
        show_controls; sleep 1
    fi
    # 2. preamp ------------------------------------------------------
    tap_when_ready "0dB" || { check "$tag: preamp pill tappable" 1; }
    if text_eventually "Default"; then
        check "$tag: preamp panel opens" 0
        e2e_screenshot "$tag-preamp-panel"
        # Tap near the right end of the gain slider track: a tap on
        # the track sets the value directly (a fast swipe can be
        # lost under load). Playback is paused, so the panel cannot
        # auto-hide while the geometry is read or the readout is
        # polled; no timer refresh is needed between dump and tap.
        local geo="" tries
        for tries in 1 2 3 4 5 6; do
            refresh_dump && geo=$(python3 "$NODES_PY" slidergeo "$DUMPFILE") || geo=""
            [ -n "$geo" ] && break
            show_controls; sleep 1
        done
        if [ -n "$geo" ]; then
            set -- $geo
            adb_e shell input tap $(( $1 + ( $2 - $1 ) * 85 / 100 )) $3
            sleep 1
            e2e_screenshot "$tag-preamp-after-tap"
            local changed=1
            for tries in 1 2 3 4 5 6 7 8; do
                if refresh_dump && grep -q 'text="Preamp"' "$DUMPFILE"; then
                    if grep -qE 'text="-?[0-9]+ dB"' "$DUMPFILE" && ! grep -q 'text="0 dB"' "$DUMPFILE"; then
                        changed=0
                    fi
                    break
                fi
                sleep 1
            done
            check "$tag: gain slider changes the readout" $changed
            tap_exact "Default" || true; sleep 1
        else
            check "$tag: gain slider changes the readout" 1
        fi
    else
        check "$tag: preamp panel opens" 1
    fi
    # close the panel again (tap the pill, whatever its label now is)
    local pillxy=""
    for tries in 1 2 3 4 5 6; do
        refresh_dump && pillxy=$(python3 "$NODES_PY" dbpill "$DUMPFILE") || pillxy=""
        [ -n "$pillxy" ] && break
        show_controls; sleep 1
    done
    [ -n "$pillxy" ] && adb_e shell input tap $pillxy; sleep 1
    # 3d. trim, drifted tap — the scissors icon must open the trim
    # overlay for a drifted thumb too.
    drift_tap "Make a clip" || { check "$tag: trim icon drift-tappable" 1; }
    trim_drift_ok=1
    for tries in 1 2 3 4 5; do
        if refresh_dump && grep -q 'text="START"' "$DUMPFILE"; then trim_drift_ok=0; break; fi
        sleep 1
    done
    check "$tag: trim opens from a drifted tap" $trim_drift_ok
    e2e_screenshot "$tag-trim-drift"
    back_to_player
    # 3. trim ---------------------------------------------------------
    # The overlay does not auto-hide, so poll dumps for it without
    # tapping (a stray centre tap is one less variable).
    local trim_ok=1 attempt
    for attempt in 1 2 3; do
        tap_when_ready "Make a clip" || { check "$tag: trim icon tappable" 1; }
        for tries in 1 2 3 4 5; do
            if refresh_dump && grep -q 'text="START"' "$DUMPFILE"; then trim_ok=0; break; fi
            sleep 1
        done
        [ $trim_ok = 0 ] && break
    done
    check "$tag: trim overlay opens" $trim_ok
    e2e_screenshot "$tag-trim-overlay"
    back_to_player
    # 4. pip ----------------------------------------------------------
    tap_when_ready "Picture in picture" || { check "$tag: pip icon tappable" 1; }
    local pip_ok=1 i
    for i in 1 2 3 4 5 6 7 8; do
        if adb_e shell dumpsys activity "$PKG" | grep -q "mWindowingMode=pinned"; then pip_ok=0; break; fi
        sleep 1
    done
    check "$tag: pip enters picture-in-picture" $pip_ok
    e2e_screenshot "$tag-after-pip"
    adb_e shell am force-stop "$PKG"; sleep 1
    # 5. pip, drifted tap — re-open the player (leg 4 force-stopped
    # it) and jab the PiP icon the way a thumb does. Before the fix
    # this gesture belonged to the row's scroller and PiP never
    # engaged; the pip telemetry events in this leg's window should
    # carry a toolbar_click control=pip again.
    e2e_launch "$PKG"
    dismiss_notif_dialog
    e2e_wait_text "Movie Player" 30
    e2e_wait_text "Folders" 20
    e2e_tap_text "Folders"
    sleep 2
    open_player 90 || true
    pause_playback
    drift_tap "Picture in picture" || { check "$tag: pip icon drift-tappable" 1; }
    pip_drift_ok=1
    local i
    for i in 1 2 3 4 5 6 7 8; do
        if adb_e shell dumpsys activity "$PKG" | grep -q "mWindowingMode=pinned"; then pip_drift_ok=0; break; fi
        sleep 1
    done
    check "$tag: pip enters from a drifted tap" $pip_drift_ok
    e2e_screenshot "$tag-after-drift-pip"
    adb_e shell am force-stop "$PKG"; sleep 1
}

# back_to_player — after the trim leg, get back to the plain player
# (dismiss the overlay if it is up; re-open the video if Back left
# the player entirely) so the PiP leg starts from a known place.
back_to_player() {
    local i
    for i in 1 2 3 4 5 6; do
        refresh_dump || { sleep 1; continue; }
        if grep -q 'text="START"' "$DUMPFILE"; then
            adb_e shell input keyevent 4; sleep 1; continue
        fi
        if grep -q 'Make a clip' "$DUMPFILE" || grep -q '0dB' "$DUMPFILE"; then
            return 0
        fi
        if grep -q 'text="Recent"' "$DUMPFILE" && grep -q 'text="Folders"' "$DUMPFILE"; then
            open_player 60 || true; return 0
        fi
        show_controls; sleep 1
    done
    return 0
}

run_checks unfolded

# --- folded (real posture change) -------------------------------------------
adb_e emu fold >/dev/null 2>&1 || adb_e shell cmd device_state state set 0
sleep 3
adb_e shell am force-stop "$PKG"
sleep 1
e2e_launch "$PKG"
dismiss_notif_dialog
e2e_wait_text "Movie Player" 60
e2e_wait_text "Folders" 20
e2e_tap_text "Folders"
sleep 2
run_checks folded
adb_e emu unfold >/dev/null 2>&1 || adb_e shell cmd device_state state set 2
sleep 3

if [ -n "$FAILURES" ]; then
    echo "toolbar-controls: FAILURES:$FAILURES" >&2
    exit 1
fi
echo "OK: toolbar pills same height; preamp panel opens and its slider responds; trim overlay opens; pip enters — folded and unfolded"

#!/usr/bin/env bash
# movie_player skip-silence — the player OSD's Skip silence toggle (bottom
# toolbar, icon-only pill since the tuning follow-up; long press opens
# the tuning sheet):
#   * present in the bottom toolbar, in a row with the other controls
#   * defaults ON (matching the podcasts app) on a fresh prefs file, and
#     its on/off state is visibly distinct (desc flips on <-> off)
#   * tapping it flips the persisted `skipSilence` boolean in
#     shared_prefs/settings.xml, live, while playback continues on the
#     same item without restarting (position keeps advancing, no reset)
#   * functional check on assets/e2e-silence.mp4 (120s tone, 12s
#     digital silence, 5s tone; the OFF leg seeks to the silence with
#     seek taps instead of playing the lead): with the toggle OFF
#     playback plays through the silence in real time. The ON leg
#     seeks back before the silence in the same
#     session and watches the session position pull ahead of the
#     wall clock when the silence is skipped (ExoPlayer
#     skipSilenceEnabled)
#   * folded + unfolded legs (real fold AVD via emu fold/unfold when the
#     AVD has posture support, wm-size override otherwise), with status
#     bar contrast asserted on Home screenshots in each posture (the
#     player is immersive: it hides the system bars by design).
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

PKG="${E2E_PKG:?}"
FILE=e2e-silence.mp4

adb_e shell cmd connectivity airplane-mode enable >/dev/null 2>&1 || true
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
adb_e shell wm size reset >/dev/null 2>&1 || true
adb_e shell wm density reset >/dev/null 2>&1 || true

scr_w() { adb_e shell wm size | grep -oE '[0-9]+x[0-9]+' | head -1 | cut -dx -f1; }
scr_h() { adb_e shell wm size | grep -oE '[0-9]+x[0-9]+' | head -1 | cut -dx -f2; }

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

# skip_node — prints "x y y1 y2 desc checked" for the Skip silence toggle
# (content-desc is "Skip silence on" / "Skip silence off"), empty if absent.
skip_node() {
    e2e_dump | python3 -c '
import re, sys
xml = sys.stdin.read()
for node in re.finditer(r"<node [^>]*>", xml):
    tag = node.group(0)
    dm = re.search(r"content-desc=\"(Skip silence[^\"]*)\"", tag)
    if not dm: continue
    bm = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", tag)
    if not bm: continue
    cm = re.search(r"checked=\"(\w+)\"", tag)
    x1,y1,x2,y2 = map(int, bm.groups())
    print((x1+x2)//2, (y1+y2)//2, y1, y2, dm.group(1), cm.group(1) if cm else "?")
    sys.exit(0)
'
}
skip_desc() { # retry: a single dump can come back empty under load
    local d i
    for i in 1 2 3 4; do
        d=$(skip_node | awk '{print $5, $6, $7}')
        [ -n "$d" ] && { printf '%s' "$d"; return 0; }
        sleep 1
    done
    printf '%s' "$d"
}
tap_skip() {
    # The OSD auto-hides ~3s into playback: if the toggle is not in the
    # dump, show the controls with a center tap and retry. An EMPTY dump
    # is a dump failure, not a hidden OSD: retry without tapping (a tap
    # would hide a visible OSD again).
    local n i xml
    for i in 1 2 3 4 5 6; do
        xml=$(e2e_dump || true)
        if [ -z "$xml" ]; then sleep 1.5; continue; fi
        n=$(printf '%s' "$xml" | python3 -c '
import re, sys
xml = sys.stdin.read()
for node in re.finditer(r"<node [^>]*>", xml):
    tag = node.group(0)
    dm = re.search(r"content-desc=\"(Skip silence[^\"]*)\"", tag)
    if not dm: continue
    bm = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", tag)
    if bm:
        x1,y1,x2,y2 = map(int, bm.groups())
        print((x1+x2)//2, (y1+y2)//2)
        break
')
        if [ -n "$n" ]; then
            adb_e shell input tap $n
            return 0
        fi
        adb_e shell input tap $(($(scr_w) / 2)) $(($(scr_h) * 48 / 100))
        sleep 1.5
    done
    return 1
}

pref_skip() { # -> true / false / absent
    local v
    v=$(adb_e shell "run-as $PKG cat shared_prefs/settings.xml" 2>/dev/null \
        | sed -E 's/.*name="skipSilence" value="(true|false)".*/\1/' | grep -E '^(true|false)$')
    echo "${v:-absent}"
}

wait_pref_n() { # EXPECTED COUNT
    local i
    for i in $(seq 1 "$2"); do
        [ "$(pref_skip)" = "$1" ] && return 0
        sleep 1
    done
    return 1
}
wait_pref() { wait_pref_n "$1" 10; }

tap_until_pref() { # EXPECTED_BOOL [ROUNDS] — tap the toggle and
    # verify via the persisted pref (ground truth, needs no OSD). The
    # OSD auto-hides while playing, so a tap can land on the hidden
    # surface and only re-show it: the next round taps again.
    local want="$1" rounds="${2:-3}" i n c
    for i in $(seq 1 "$rounds"); do
        n=$(skip_node) || n=""
        if [ -z "$n" ]; then
            adb_e shell input tap $(($(scr_w) / 2)) $(($(scr_h) * 48 / 100))
            sleep 1
            n=$(skip_node) || n=""
        fi
        if [ -n "$n" ]; then
            c=$(echo "$n" | cut -d' ' -f1,2)
            echo "tap_until_pref round $i: node [$n] tap $c"
            # A short swipe at one point registers as a press more
            # reliably than input tap on a loaded emulator.
            adb_e shell input swipe $c $c 250
        fi
        wait_pref_n "$want" 5 && return 0
    done
    echo "pref never became $want (got $(pref_skip))"
    return 1
}

is_playing() {
    local st
    st=$(adb_e shell dumpsys media_session | grep -oE "state=(PLAYING|PAUSED)\([0-9]+\)" | head -1 | tr -d "\r")
    [ "$st" = "state=PLAYING(3)" ]
}

session_pos() { # -> "<pos_ms> <state>" for the movieplayer session
    adb_e shell dumpsys media_session 2>/dev/null | python3 -c '
import re, sys
txt = sys.stdin.read()
i = txt.find("Media button session is com.connor.movieplayer")
seg = txt[i:i+3000] if i >= 0 else txt
m = re.search(r"state=PlaybackState \{state=(\w+).*?position=(\d+)", seg, re.S)
print(f"{m.group(2)} {m.group(1)}" if m else "")'
}

# pos_sec — playback position in seconds from the OSD time text. Shows the
# OSD first if it auto-hid (a center tap toggles it; retry until a time
# text lands). Prints empty on failure.
pos_sec() {
    local i t m s xml
    for i in 1 2 3 4; do
        xml=$(e2e_dump) || { sleep 1; continue; }
        t=$(printf '%s' "$xml" | grep -oE 'text="[0-9]+:[0-9]{2}"' | head -1 | cut -d'"' -f2)
        case "$t" in
            [0-9]*:[0-9][0-9]) m=$((10#${t%%:*})); s=$((10#${t##*:})); echo $((m * 60 + s)); return 0 ;;
        esac
        adb_e shell input tap $(($(scr_w) / 2)) $(($(scr_h) * 48 / 100))
        sleep 1
    done
    return 1
}

# dump_state / settle_paused — same shapes as gesture-settings.sh: leave
# the player PAUSED with the OSD visible, deciding from ONE dump per try.
dump_state() {
    local xml
    xml=$(e2e_dump) || { OSD=0; PLAY=""; PB=""; return 1; }
    if echo "$xml" | grep -qF "Back 30s"; then OSD=1; else OSD=0; fi
    PLAY=$(echo "$xml" | grep -oE 'content-desc="(Play|Pause)"' | head -1 | cut -d'"' -f2)
    PB=$(echo "$xml" | python3 -c '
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
    for i in 1 2 3 4 5 6 7 8 9 10; do
        dump_state || continue
        if [ "$OSD" = "1" ] && [ "$PLAY" = "Play" ]; then return 0; fi
        if [ "$OSD" = "0" ]; then
            adb_e shell input tap $(($(scr_w) / 2)) $(($(scr_h) * 48 / 100))
            sleep 1
            continue
        fi
        if [ "$PLAY" = "Pause" ] && [ -n "$PB" ]; then
            adb_e shell input tap $PB
            sleep 0.5
        fi
    done
    return 1
}
press_play() { dump_state && [ -n "$PB" ] && adb_e shell input tap $PB || true; }

wait_pos_ge() { # TARGET_SEC TIMEOUT_SEC
    local target="$1" timeout="$2" i p
    for i in $(seq 1 "$timeout"); do
        p=$(pos_sec || true) && [ -n "$p" ] && [ "$p" -ge "$target" ] && { echo "$p"; return 0; }
        sleep 1
    done
    return 1
}

# --- seed the silence asset + folder grant -------------------------------
VID=/sdcard/sync/vids/$FILE
ASSET="$(dirname "${BASH_SOURCE[0]}")/assets/$FILE"
adb_e shell mkdir -p /sdcard/sync/vids
adb_e push "$ASSET" "$VID" >/dev/null

adb_e shell am force-stop "$PKG"
adb_e shell "run-as $PKG rm shared_prefs/settings.xml" >/dev/null 2>&1 || true
# positions are per-file and survive: start this file from 0
adb_e shell "run-as $PKG rm shared_prefs/movie_positions.xml" >/dev/null 2>&1 || true
e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30
# Status bar contrast is asserted on the Home screen: the player itself
# is immersive full screen (system bars hidden by design), so a player
# screenshot has no status bar icons to judge.
e2e_screenshot 00-home
e2e_assert_status_bar_legible "$E2E_OUT/00-home.png" home

if ! e2e_text_on_screen "$FILE"; then
    e2e_tap_text "Folders"
    sleep 2
    if ! e2e_text_on_screen "$FILE"; then
        e2e_wait_text "Add folder" 15
        tap_exact "Add folder"
        sleep 2
        e2e_wait_text "USE THIS FOLDER" 20
        if ! e2e_text_on_screen "$FILE"; then
            sleep 2
            scroll_and_tap "sync" 5
            sleep 1.5
            scroll_and_tap "vids" 5
            sleep 1.5
        fi
        tap_exact "USE THIS FOLDER"
        e2e_wait_text "ALLOW" 10 || true
        tap_exact "ALLOW" 2>/dev/null || true
        e2e_wait_text "$FILE" 20
    fi
fi
# Open the player, retrying the tap: a tap aimed before the list settled
# is silently dropped, and settle then taps around the Home screen.
for i in 1 2 3 4 5; do
    tap_exact "$FILE" || true
    sleep 3
    e2e_dump | grep -q '2:17' && break
done
# Pause FAST: a slow settle lets the asset play far into its lead tone
# the end, where the transport state stops behaving like mid-playback.
for i in $(seq 1 15); do
    if dump_state && [ "$OSD" = 1 ] && [ "$PLAY" = "Pause" ] && [ -n "$PB" ]; then
        adb_e shell input tap $PB; break
    fi
    sleep 0.7
done
settle_paused || { echo "FAIL: could not reach paused+OSD state"; exit 1; }
# The asset autoplays while settle works, so it can sit far from 0
# already: rewind to 0 before every leg below reasons about position.
tap_exact "Back 30s" || true; sleep 0.5

# --- toggle present, in the bottom toolbar row, default ON ---------------
# ONE dump for presence + row band: a second dump can race the OSD
# auto-hide and read a different (emptier) tree.
N=$(e2e_dump | python3 -c '
import re, sys
xml = sys.stdin.read()
bands = {}
skip = None
for node in re.finditer(r"<node [^>]*>", xml):
    tag = node.group(0)
    dm = re.search(r"content-desc=\"([^\"]*)\"", tag)
    if not dm: continue
    name = dm.group(1)
    bm = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", tag)
    if not bm: continue
    x1,y1,x2,y2 = map(int, bm.groups())
    if name.startswith("Skip silence"):
        skip = ((x1+x2)//2, (y1+y2)//2, y1, y2, name)
        bands[name] = (y1, y2)
    elif name in ("Lock", "Back 30s", "Forward 30s"):
        bands[name] = (y1, y2)
if skip is None: sys.exit("toggle not found")
others = [v for k, v in bands.items() if not k.startswith("Skip silence")]
if not others: sys.exit("no other controls in dump: %s" % bands)
if not any(skip[2] < o[1] and o[0] < skip[3] for o in others):
    sys.exit("toggle shares no row band: skip=%s others=%s" % (skip, others))
print(skip[0], skip[1], skip[2], skip[3], skip[4])
print("row band ok: skip=%s others=%s" % (bands[skip[4]], others), file=sys.stderr)
') || { echo "FAIL: toggle missing or shares a row with no other control"; exit 1; }
echo "toggle node: $N"
Y1=$(echo "$N" | cut -d' ' -f3)
H=$(scr_h)
[ "$Y1" -gt $((H * 55 / 100)) ] || { echo "FAIL: toggle not in bottom toolbar (y1=$Y1 h=$H)"; exit 1; }
# State from the SAME dump as the presence check ($N): by the time a
# fresh dump lands, the OSD may have auto-hidden again.
[ "$(echo "$N" | cut -d' ' -f5-7)" = "Skip silence on" ] \
    || { echo "FAIL: default state is not on (node: $N)"; exit 1; }
e2e_screenshot 01-skip-silence-on
# Icon only: no node may carry the old "Skip silence" text label (the
# content-desc "Skip silence on/off" is not a text attribute).
if e2e_dump | grep -q 'text="Skip silence"'; then
    echo "FAIL: toggle still has a text label"; exit 1
fi
echo "toggle is icon-only (no text label)"

# --- tap flips the persisted setting, playback continues -----------------
press_play
sleep 1.5
is_playing || { echo "FAIL: not playing before toggle"; exit 1; }
P1=$(pos_sec || true); [ -n "$P1" ] || { echo "FAIL: no position before toggle"; exit 1; }
# Best effort mid-playback first (two rounds); if the OSD hide race
# eats both taps on a loaded emulator, pause (OSD stable), toggle
# there, and resume the same item. Either way the assertions below
# prove the flip landed mid-item and playback continued unrestarted.
if ! tap_until_pref false 2; then
    echo "mid-playback tap missed; toggling while paused"
    settle_paused || { echo "FAIL: could not settle for paused toggle"; exit 1; }
    tap_until_pref false || { echo "FAIL: toggle tap did not turn it off"; exit 1; }
    press_play
    sleep 1
    is_playing || { echo "FAIL: not playing after paused toggle"; exit 1; }
fi
sleep 1
# Read the position IMMEDIATELY: a settle here can burn ~20s of playing
# time in slow dumps under load, which is indistinguishable from a jump.
P2=$(pos_sec || true); [ -n "$P2" ] || { echo "FAIL: no position after toggle"; exit 1; }
echo "continuity: pos $P1 -> $P2 across toggle"
[ "$P2" -ge "$P1" ] && [ $((P2 - P1)) -le 75 ] && [ "$P2" -le 136 ] \
    || { echo "FAIL: position jumped across toggle ($P1 -> $P2): playback restarted"; exit 1; }
# state now visibly off (re-open OSD if settle hid it)
settle_paused || { echo "FAIL: could not settle after toggle"; exit 1; }
[ "$(skip_desc)" = "Skip silence off" ] \
    || { echo "FAIL: state not off after tap (desc: $(skip_desc))"; exit 1; }
wait_pref false \
    || { echo "FAIL: persisted skipSilence not false after tap (got $(pref_skip)); settings.xml:"; adb_e shell "run-as $PKG cat shared_prefs/settings.xml" 2>&1 | head -30; exit 1; }
e2e_screenshot 02-skip-silence-off

# --- OFF leg: plays through the silence in real time ---------------------
# asset: tone 0-120s, silence 120-132s, tone 132-137s. Seek (paused)
# to the silence start, play, and 6s of wall time must land inside the
# silence (~126s), nowhere near its end.
# The OSD auto-hides even when paused, and a dump of the hidden
# OSD is a skeleton tree with no control nodes: re-show before
# each seek tap (same dump-then-center-tap pattern as pos_sec).
tap_seek() { # DESC
    local t c
    for t in 1 2 3; do
        c=$(node_exact "$1") && { adb_e shell input tap $c; return 0; }
        adb_e shell input tap $(($(scr_w) / 2)) $(($(scr_h) * 48 / 100))
        sleep 1
    done
    return 1
}
seek_to_silence() { # paused seeks to ~120s, verified via the OSD
    # time text (pos_sec; the session's published position can lag a
    # session switch after reopening the item). Stepping by 30 from a
    # resumed position can oscillate around the window (101 <-> 131),
    # so: rewind to ~0 (verified), then step forward from 0, where
    # 4x30 lands exactly on 120.
    local i p
    for i in $(seq 1 14); do
        p=$(pos_sec || true); [ -n "$p" ] || p=999
        [ "$p" -le 5 ] && break
        tap_seek "Back 30s" || true; sleep 2
    done
    if [ "$p" -gt 5 ]; then
        echo "seek_to_silence: rewind stuck at ${p}s"
        { e2e_dump || true; } > "$E2E_OUT/seek-fail-dump.xml"
        grep -oE 'text="[0-9]+:[0-9]{2}"' "$E2E_OUT/seek-fail-dump.xml" | head -5 || true
        grep -oE 'content-desc="(Back|Forward) 30s"[^>]*bounds="[^"]*"' "$E2E_OUT/seek-fail-dump.xml" | head -4 || true
        e2e_screenshot seek-fail || true
        return 1
    fi
    for i in $(seq 1 8); do
        p=$(pos_sec || true); [ -n "$p" ] || p=0
        [ "$p" -ge 115 ] && [ "$p" -le 125 ] && { echo "seek_to_silence: at ${p}s"; return 0; }
        [ "$p" -gt 125 ] && { echo "seek_to_silence: overshot to ${p}s"; return 1; }
        tap_seek "Forward 30s" || true; sleep 2
    done
    echo "seek_to_silence: could not land in 115..125 (at ${p:-?}s)"
    return 1
}
seek_to_silence
press_play
sleep 6
POFF=$(pos_sec || true); [ -n "$POFF" ] || { echo "FAIL: OFF leg position unreadable"; exit 1; }
echo "OFF leg: position after 6s from ~120s = ${POFF}s"
[ "$POFF" -ge 122 ] && [ "$POFF" -le 131 ] \
    || { echo "FAIL: OFF leg should play through silence (~126s), got ${POFF}s"; exit 1; }
settle_paused || { echo "FAIL: settle after OFF leg"; exit 1; }

# --- ON leg: the silent segment is skipped -------------------------------
tap_until_pref true || { echo "FAIL: toggle tap did not turn it on for ON leg"; exit 1; }
sleep 0.5
[ "$(skip_desc)" = "Skip silence on" ] || { echo "FAIL: state not on for ON leg"; exit 1; }
# ON leg stays in the same player session (leaving and reopening
# proved fragile: Back lands unpredictably and a reopened item
# resumes mid-silence). Seek back to a start window before the
# silence, play, and sample the session position (dumpsys, no
# screen taps): with skipping, position pulls ahead of the wall
# clock by ~12s when the playhead crosses the silence.
seek_back_to_window() { # LO HI — paused Back/Forward taps, verified
    local lo="$1" hi="$2" i p
    for i in $(seq 1 8); do
        p=$(pos_sec || true); [ -n "$p" ] || p=999
        if [ "$p" -ge "$lo" ] && [ "$p" -le "$hi" ]; then
            echo "seek_back_to_window: at ${p}s"; return 0
        fi
        if [ "$p" -gt "$hi" ]; then tap_seek "Back 30s" || true; else tap_seek "Forward 30s" || true; fi
        sleep 1.5
    done
    echo "seek_back_to_window: stuck at ${p}s (want $lo..$hi)"
    return 1
}
seek_back_to_window 95 125 || { echo "FAIL: ON leg: could not seek back before the silence"; exit 1; }
adb_e logcat -c >/dev/null 2>&1 || true
press_play
ON_START=$SECONDS
ON_MAX=0; ON_SKIP=""; ON_P0=""; ON_T0=""
for i in $(seq 1 10); do
    sleep 2
    SP=$(session_pos || true)
    [ -n "$SP" ] || continue
    PSEC=$(( ${SP%% *} / 1000 ))
    WALL=$((SECONDS - ON_START))
    [ -z "$ON_P0" ] && { ON_P0=$PSEC; ON_T0=$WALL; }
    [ "$PSEC" -gt "$ON_MAX" ] && ON_MAX=$PSEC
    echo "ON leg sample: pos=${PSEC}s at wall ${WALL}s (state ${SP##* })"
    # Position ahead of its own wall-clock advance by >=5s: only
    # possible if the 12s silence was (partly) skipped.
    if [ $(( (PSEC - ON_P0) - (WALL - ON_T0) )) -ge 5 ]; then ON_SKIP=1; break; fi
    # Item ended well inside its remaining real time also proves it.
    if [ "${SP##* }" != "PLAYING" ] && [ "$PSEC" -ge 135 ]; then ON_SKIP=1; break; fi
    [ "$WALL" -ge 26 ] && break
done
adb_e logcat -d 2>/dev/null | grep -iE 'exoplayer|audiotrack|CCodec|movieplayer' | tail -40 > "$E2E_OUT/on-leg-logcat.txt" || true
e2e_screenshot on-leg-end || true
[ -n "$ON_SKIP" ] || { echo "FAIL: ON leg did not skip the silence (max pos=${ON_MAX}s)"; exit 1; }
echo "ON leg: silence skipped (max pos=${ON_MAX}s)"
settle_paused || true


# --- tuning sheet: long press, presets, persistence, gentle vs aggressive
pref_tuning() { # -> "<kept> <shortest>" floats or "absent"
    adb_e shell "run-as $PKG cat shared_prefs/settings.xml" 2>/dev/null \
        | python3 -c '
import re, sys
xml = sys.stdin.read()
k = re.search(r"name=\"skipSilenceKeptSeconds\" value=\"([0-9.]+)\"", xml)
s = re.search(r"name=\"skipSilenceShortestSeconds\" value=\"([0-9.]+)\"", xml)
print(f"{k.group(1)} {s.group(1)}" if k and s else "absent")'
}
long_press_skip() {
    local n c i
    for i in 1 2 3 4; do
        n=$(skip_node) || n=""
        if [ -n "$n" ]; then
            c=$(echo "$n" | cut -d' ' -f1,2)
            adb_e shell input swipe $c $c 900
            sleep 1.5
            e2e_text_on_screen "Shortest pause worth skipping" && return 0
        fi
        adb_e shell input tap $(($(scr_w) / 2)) $(($(scr_h) * 48 / 100))
        sleep 1
    done
    return 1
}
dismiss_sheet() {
    adb_e shell input keyevent 4
    sleep 1.5
    if e2e_text_on_screen "Shortest pause worth skipping"; then
        # scrim tap (top of the screen, above the sheet)
        adb_e shell input tap $(($(scr_w) / 2)) $(( $(scr_h) * 15 / 100 ))
        sleep 1.5
    fi
    ! e2e_text_on_screen "Shortest pause worth skipping"
}
slider_drag_to_fraction() { # CONTENT_DESC FRACTION
    local bounds x1 y1 x2 y2 y tx
    bounds=$(e2e_dump | E2E_TARGET="$1" python3 -c '
import os, re, sys
xml = sys.stdin.read(); target = os.environ["E2E_TARGET"]
for node in re.finditer(r"<node [^>]*>", xml):
    tag = node.group(0)
    dm = re.search(r"content-desc=\"([^\"]*)\"", tag)
    if not dm or dm.group(1) != target: continue
    bm = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", tag)
    if bm: print(*bm.groups()); sys.exit(0)
sys.exit(1)') || return 1
    read -r x1 y1 x2 y2 <<< "$bounds"
    y=$(( (y1 + y2) / 2 ))
    tx=$(python3 -c "print(int($x1 + ($x2 - $x1) * $2))")
    adb_e shell input swipe $(( (x1 + x2) / 2 )) $y $tx $y 500
    sleep 1
}

settle_paused || { echo "FAIL: settle before tuning legs"; exit 1; }
long_press_skip || { echo "FAIL: long press did not open the tuning sheet"; exit 1; }
e2e_text_on_screen "Silence kept" || { echo "FAIL: sheet missing Silence kept slider"; exit 1; }
e2e_text_on_screen "Gentle" && e2e_text_on_screen "Balanced" && e2e_text_on_screen "Aggressive" \
    || { echo "FAIL: sheet missing preset chips"; exit 1; }
e2e_screenshot 05-tuning-sheet
# Preset tap sets and persists both values (Aggressive: 0.05 / 0.10).
tap_exact "Aggressive" || { echo "FAIL: could not tap Aggressive preset"; exit 1; }
sleep 1
[ "$(pref_tuning)" = "0.05 0.1" ] || [ "$(pref_tuning)" = "0.05 0.10" ] \
    || { echo "FAIL: aggressive preset not persisted (got $(pref_tuning))"; exit 1; }
echo "aggressive preset persisted: $(pref_tuning)"
# Dragging the shortest-pause slider off the preset shows Custom and
# changes the persisted value.
slider_drag_to_fraction "Shortest pause slider" 0.5 \
    || { echo "FAIL: shortest pause slider not found"; exit 1; }
[ "$(pref_tuning)" != "0.05 0.1" ] && [ "$(pref_tuning)" != "absent" ] \
    || { echo "FAIL: slider drag did not change persisted tuning (got $(pref_tuning))"; exit 1; }
e2e_text_on_screen "Custom" || { echo "FAIL: sheet does not show Custom after slider move"; exit 1; }
echo "slider drag persisted custom tuning: $(pref_tuning)"
# Back to Aggressive for the restart + functional legs.
tap_exact "Aggressive" || { echo "FAIL: could not re-tap Aggressive"; exit 1; }
sleep 1
dismiss_sheet || { echo "FAIL: tuning sheet did not dismiss"; exit 1; }
settle_paused || { echo "FAIL: settle after tuning sheet"; exit 1; }

# --- changed tuning persists across an app restart -----------------------
adb_e shell am force-stop "$PKG"
sleep 1
e2e_launch "$PKG"
e2e_wait_text "Movie Player" 20
tap_exact "$FILE" || { echo "FAIL: could not reopen video after restart"; exit 1; }
sleep 3
settle_paused || { echo "FAIL: settle after restart"; exit 1; }
[ "$(pref_tuning)" = "0.05 0.1" ] || [ "$(pref_tuning)" = "0.05 0.10" ] \
    || { echo "FAIL: tuning did not survive restart (got $(pref_tuning))"; exit 1; }
long_press_skip || { echo "FAIL: sheet did not reopen after restart"; exit 1; }
e2e_text_on_screen "0.10s" || { echo "FAIL: sheet readout does not show persisted 0.10s after restart"; exit 1; }
e2e_screenshot 06-tuning-sheet-after-restart
dismiss_sheet || { echo "FAIL: sheet did not dismiss after restart"; exit 1; }
settle_paused || { echo "FAIL: settle after restart sheet"; exit 1; }
echo "tuning persisted across restart: $(pref_tuning)"

# --- aggressive skips more of the silence than gentle --------------------
stable_session_pos() { # session position read twice until it stops
    # moving: a single dumpsys read can lag a seek by one step, which
    # made the 30s stepping overshoot the window in earlier runs
    local a b i
    a=$(session_pos || true)
    for i in 1 2 3 4; do
        sleep 1
        b=$(session_pos || true)
        if [ -n "$a" ] && [ -n "$b" ] && [ "${a%% *}" = "${b%% *}" ]; then
            echo "$b"; return 0
        fi
        a="$b"
    done
    echo "$a"
}
restart_item_fresh() { # force-stop, drop the saved position, reopen
    # at 0: after the restart leg the item resumes near the end and
    # runs into the STOPPED state, where seek stepping misbehaves
    adb_e shell am force-stop "$PKG"
    adb_e shell "run-as $PKG rm -f shared_prefs/movie_positions.xml" || true
    sleep 1
    e2e_launch "$PKG"
    e2e_wait_text "Movie Player" 20
    tap_exact "$FILE" || return 1
    sleep 3
    settle_paused
}
seek_to_120_paused() { # fresh item, then paused seek into the window
    # before the silence, verified against a stable session position
    local sp pos i
    restart_item_fresh || return 1
    for i in $(seq 1 14); do
        sp=$(stable_session_pos || true); pos=${sp%% *}
        [ -n "$pos" ] && [ "$pos" -le 6000 ] && break
        tap_seek "Back 30s" || return 1; sleep 1.5
    done
    sp=$(stable_session_pos || true); pos=${sp%% *}
    [ -n "$pos" ] && [ "$pos" -le 6000 ] || { echo "seek_to_120: rewind stuck at ${pos}ms" >&2; return 1; }
    for i in $(seq 1 8); do
        sp=$(stable_session_pos || true); pos=${sp%% *}
        [ -n "$pos" ] || continue
        if [ "$pos" -ge 108000 ] && [ "$pos" -le 129000 ]; then
            SEEK_POS_MS=$pos
            echo "seek_to_120: at $((pos / 1000))s" >&2; return 0
        fi
        [ "$pos" -gt 129000 ] && { echo "seek_to_120: overshot to $((pos / 1000))s" >&2; return 1; }
        tap_seek "Forward 30s" || return 1; sleep 1.5
    done
    echo "seek_to_120: could not land in window (at ${pos}ms)" >&2
    return 1
}
session_pos_x() { # -> position (ms) extrapolated to now: the raw
    # PlaybackState position is only republished about every 3s, but
    # its 'updated' stamp (elapsedRealtime) lets a PLAYING position be
    # projected to the current uptime
    local raw up
    raw=$(adb_e shell dumpsys media_session 2>/dev/null) || return 1
    up=$(adb_e shell cat /proc/uptime | cut -d' ' -f1) || return 1
    printf '%s' "$raw" | E2E_UP="$up" python3 -c '
import os, re, sys
txt = sys.stdin.read()
i = txt.find("Media button session is com.connor.movieplayer")
seg = txt[i:i+3000] if i >= 0 else txt
m = re.search(r"state=PlaybackState \{state=(\w+).*?position=(\d+).*?speed=([0-9.]+), updated=(\d+)", seg, re.S)
if not m: sys.exit(1)
state, pos, speed, updated = m.group(1), int(m.group(2)), float(m.group(3)), int(m.group(4))
if state == "PLAYING":
    now_ms = int(float(os.environ["E2E_UP"]) * 1000)
    pos += int((now_ms - updated) * speed)
print(pos)'
}
measure_pos_at_wall() { # WALL_SECONDS -> position (ms) at that wall
    # time after pressing play just before the silence. Comparing
    # positions at a fixed wall time beats timing the crossing:
    # dumpsys sampling latency is 1-2s per call, which swamped the
    # crossing-time difference in earlier runs.
    local wall="$1" sp
    seek_to_120_paused || return 1
    press_play
    sleep "$wall"
    sp=$(session_pos_x || true)
    settle_paused || true
    [ -n "$sp" ] || return 1
    echo "$sp"
}
# Aggressive is already selected (0.05s kept).
# Two runs per preset, summed: single extrapolated samples on this
# emulator carry a few hundred ms of noise (the session republishes
# position only every ~3s), while the exact kept amounts (1.5s vs
# 0.05s) are pinned by SkipSilenceProcessorTest at the processor
# level. The e2e leg asserts the direction and rough size.
AGG1=$(measure_pos_at_wall 6) || { echo "FAIL: aggressive leg 1 position unreadable"; exit 1; }
AGG2=$(measure_pos_at_wall 6) || { echo "FAIL: aggressive leg 2 position unreadable"; exit 1; }
AGG=$((AGG1 + AGG2))
echo "aggressive: positions 6s after play start = ${AGG1}ms, ${AGG2}ms"
long_press_skip || { echo "FAIL: sheet did not open for gentle leg"; exit 1; }
tap_exact "Gentle" || { echo "FAIL: could not tap Gentle preset"; exit 1; }
sleep 1
[ "$(pref_tuning)" = "1.5 2.0" ] \
    || { echo "FAIL: gentle preset not persisted (got $(pref_tuning))"; exit 1; }
echo "gentle preset persisted: $(pref_tuning)"
dismiss_sheet || { echo "FAIL: sheet did not dismiss for gentle leg"; exit 1; }
settle_paused || { echo "FAIL: settle before gentle leg"; exit 1; }
[ "$(skip_desc)" = "Skip silence on" ] \
    || { echo "FAIL: skip not on before gentle leg (desc: $(skip_desc))"; exit 1; }
GEN1=$(measure_pos_at_wall 6) || { echo "FAIL: gentle leg 1 position unreadable"; exit 1; }
GEN2=$(measure_pos_at_wall 6) || { echo "FAIL: gentle leg 2 position unreadable"; exit 1; }
GEN=$((GEN1 + GEN2))
echo "gentle: positions 6s after play start = ${GEN1}ms, ${GEN2}ms"
python3 -c "
import sys
agg, gen = int('$AGG'), int('$GEN')
print(f'aggressive sum {agg}ms vs gentle sum {gen}ms at the same wall time: aggressive is {(agg - gen) / 2:.0f}ms further per run')
sys.exit(0 if agg - gen >= 300 else 1)" \
    || { echo "FAIL: aggressive did not skip more than gentle (aggressive ${AGG}ms, gentle ${GEN}ms)"; exit 1; }
# Leave the tuning on Aggressive (the more useful default state for
# the folded legs below, which only assert the toggle itself).
long_press_skip || { echo "FAIL: sheet did not open to restore aggressive"; exit 1; }
tap_exact "Aggressive" || true
sleep 1
dismiss_sheet || true
settle_paused || true

# --- folded / unfolded ----------------------------------------------------
assert_toggle_here() { # LABEL SHOT
    settle_paused || { echo "FAIL: $1: no paused+OSD state"; exit 1; }
    [ -n "$(skip_node)" ] || { echo "FAIL: $1: toggle missing"; exit 1; }
    [ "$(skip_desc)" = "Skip silence on" ] || { echo "FAIL: $1: state lost (desc: $(skip_desc))"; exit 1; }
    e2e_screenshot "$2"
    echo "$1: toggle present, state on"
    # status bar contrast in this posture, judged on the Home screen
    # (the player hides the system bars), then back into the player
    adb_e shell am force-stop "$PKG"
    sleep 1
    e2e_launch "$PKG"
    e2e_wait_text "Movie Player" 20 || { echo "FAIL: $1: app did not relaunch"; exit 1; }
    # Status bar contrast is judged on the app's own Home screen:
    # the launcher's white clock over its bright wallpaper fails
    # the strip metric regardless of the app.
    e2e_screenshot "$2-home"
    e2e_assert_status_bar_legible "$E2E_OUT/$2-home.png" "$1-home"
    tap_exact "$FILE" || { echo "FAIL: $1: could not reopen the video"; exit 1; }
    sleep 3
}
STATE=$(adb_e shell cmd device_state print-state 2>/dev/null | tr -dc '0-9')
if [ -n "$STATE" ]; then
    # real fold AVD: cycle fold -> unfold twice, checking after transitions
    for cycle in 1 2; do
        adb_e emu fold; sleep 3
        assert_toggle_here "folded-$cycle" "03-folded-$cycle"
        adb_e emu unfold; sleep 3
        assert_toggle_here "unfolded-$cycle" "04-unfolded-$cycle"
    done
else
    # phone AVD: unfolded-size override leg, then back to folded size
    adb_e shell wm size 2076x2152; adb_e shell wm density 480; sleep 3
    assert_toggle_here "unfolded-override" "03-unfolded"
    adb_e shell wm size reset; adb_e shell wm density reset; sleep 3
    assert_toggle_here "folded-size" "04-folded"
fi
adb_e shell wm size reset >/dev/null 2>&1 || true
adb_e shell wm density reset >/dev/null 2>&1 || true

echo "skip-silence: all assertions passed"

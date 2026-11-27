#!/usr/bin/env bash
# movie_player skip-silence — the player OSD's Skip silence toggle (bottom
# toolbar, pill style like speed/preamp):
#   * present in the bottom toolbar, in a row with the other controls
#   * defaults ON (matching the podcasts app) on a fresh prefs file, and
#     its on/off state is visibly distinct (desc flips on <-> off)
#   * tapping it flips the persisted `skipSilence` boolean in
#     shared_prefs/settings.xml, live, while playback continues on the
#     same item without restarting (position keeps advancing, no reset)
#   * functional check on assets/e2e-silence.mp4 (120s tone, 12s
#     digital silence, 5s tone; the legs seek to the silence with
#     Forward 30s taps instead of playing the lead, so slow emulator
#     settles cannot run the asset out): with the toggle OFF playback plays through the
#     silence in real time; with it ON the playhead crosses the silent
#     segment far faster than real time (ExoPlayer skipSilenceEnabled)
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
            adb_e shell input swipe $c $c 100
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
seek_to_silence() { # paused seeks to ~120s, verified via the OSD
    # time text (pos_sec; the session's published position can lag a
    # session switch after reopening the item). Stepping by 30 from a
    # resumed position can oscillate around the window (101 <-> 131),
    # so: rewind to ~0 (verified), then step forward from 0, where
    # 4x30 lands exactly on 120.
    local i p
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
    for i in $(seq 1 14); do
        p=$(pos_sec || true); [ -n "$p" ] || p=999
        [ "$p" -le 5 ] && break
        tap_seek "Back 30s" || true; sleep 0.7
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
        tap_seek "Forward 30s" || true; sleep 0.7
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
# ON leg runs the item FRESH with the toggle already on: reopen the
# file from Home so the flag is in force from the item's first frame
# (the same way a user meets it), then seek to the silence and play.
adb_e shell input keyevent 4
    e2e_wait_text "Recent" 10 || { echo "FAIL: ON leg: no Home after back"; exit 1; }
for i in 1 2 3 4 5; do
    tap_exact "$FILE" || true
    sleep 3
    e2e_dump | grep -q '2:17' && break
done
for i in $(seq 1 15); do
    if dump_state && [ "$OSD" = 1 ] && [ "$PLAY" = "Pause" ] && [ -n "$PB" ]; then
        adb_e shell input tap $PB; break
    fi
    sleep 0.7
done
settle_paused || { echo "FAIL: ON leg: could not settle on reopen"; exit 1; }
seek_to_silence
# ON leg measurement uses the media session's own published position
# (dumpsys, no screen taps): OSD position reads need a center tap to
# re-show the OSD, and that tap lands on the transport row. The
# session publishes fresh positions while playing (seen in logcat:
# 128083 -> 132226 in 1.5s of wall time when the skip engaged).
adb_e logcat -c >/dev/null 2>&1 || true
press_play
ON_START=$SECONDS
ON_MAX=0; ON_FIRST=""; ON_LAST=""; ON_SKIP=""
for i in $(seq 1 6); do
    sleep 2
    SP=$(session_pos || true)
    [ -n "$SP" ] || continue
    PMS=${SP%% *}
    PSEC=$((PMS / 1000))
    [ -z "$ON_FIRST" ] && ON_FIRST="$PSEC $((SECONDS - ON_START))"
    ON_LAST="$PSEC $((SECONDS - ON_START))"
    [ "$PSEC" -gt "$ON_MAX" ] && ON_MAX=$PSEC
    echo "ON leg sample: pos=${PSEC}s at wall $((SECONDS - ON_START))s (state ${SP##* })"
    # 133s is 1s past the silence end; reaching it within 9s of wall
    # time from a 120s start is impossible without skipping (13s+).
    if [ "$PSEC" -ge 133 ] && [ $((SECONDS - ON_START)) -le 9 ]; then ON_SKIP=1; break; fi
done
adb_e logcat -d 2>/dev/null | grep -iE 'exoplayer|audiotrack|CCodec|movieplayer' | tail -40 > "$E2E_OUT/on-leg-logcat.txt" || true
e2e_screenshot on-leg-end || true
if [ -z "$ON_SKIP" ] && [ -n "$ON_FIRST" ] && [ -n "$ON_LAST" ]; then
    # rate signature: position advanced at least 3s more than wall time
    F_POS=${ON_FIRST%% *}; F_T=${ON_FIRST##* }
    L_POS=${ON_LAST%% *}; L_T=${ON_LAST##* }
    if [ $(( (L_POS - F_POS) - (L_T - F_T) )) -ge 3 ]; then ON_SKIP=1; fi
    echo "ON leg rate: pos $F_POS->$L_POS over wall $F_T->$L_T"
fi
[ -n "$ON_SKIP" ] || { echo "FAIL: ON leg did not skip the silence (max pos=${ON_MAX}s)"; exit 1; }
echo "ON leg: silence skipped (max pos=${ON_MAX}s)"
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
    adb_e shell input keyevent 4
    e2e_wait_text "Recent" 10 || { echo "FAIL: $1: no Home after back"; exit 1; }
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

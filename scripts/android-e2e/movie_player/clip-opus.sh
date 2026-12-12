#!/usr/bin/env bash
# movie_player clip-opus — clipping a file whose audio the MP4 muxer
# cannot stream-copy (HEVC video + Opus audio in an MP4 container):
#
#   1. open the HEVC+Opus source, open the trim overlay ("New clip")
#   2. Save stream-copies the video and transcodes only the audio to
#      AAC: a clip appears in Clips/ (regression: the export used to
#      pick the WebM muxer from the audio codec and addTrack rejected
#      the HEVC video track — "Failed to add the track to the muxer")
#   3. the pulled clip probes as hevc video + aac audio, ~15s long
#   4. the clip plays in the app (media session PLAYING, position
#      advancing)
#
# Folded AND unfolded legs on the fold pool; a single leg on flat AVDs.
#
# Deterministic signals: uiautomator dump for trim UI text, dumpsys
# media_session for playback, filesystem + ffprobe for the clip.
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

PKG="${E2E_PKG:?}"
VID=/sdcard/sync/vids/e2e-hevc-opus.mp4
ASSET="$(dirname "${BASH_SOURCE[0]}")/assets/e2e-hevc-opus.mp4"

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

scroll_and_tap() { # TEXT MAX_SWIPES — uses the leg's W/H for swipes
    local text="$1" max="$2" i
    for i in $(seq 1 "$max"); do
        if e2e_text_on_screen "$text"; then tap_exact "$text"; return 0; fi
        adb_e shell input swipe $((W / 2)) $((H * 3 / 4)) $((W / 2)) $((H / 4)) 400
        sleep 1
    done
    e2e_text_on_screen "$text" && { tap_exact "$text"; return 0; }
    return 1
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

set_metrics() { # W H CX CY from the ACTIVE display (posture-dependent)
    read -r W H <<<"$(adb_e shell wm size | tr -dc '0-9x\n' | tail -1 | tr 'x' ' ')"
    [ -n "$W" ] && [ -n "$H" ] || fail "could not read wm size"
    CX=$((W / 2)); CY=$((H / 2))
}

settle_paused() {
    local i xml play pb
    tap_exact "Got it" 2>/dev/null || true
    for i in $(seq 1 12); do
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
        if [ -z "$play" ]; then
            adb_e shell input tap $CX $CY
            sleep 1.2
        elif [ -n "$pb" ]; then
            adb_e shell input tap $pb
            sleep 0.8
        fi
    done
    e2e_screenshot 00-settle-failed || true
    return 1
}

rewind_to_start() {
    local i S P
    for i in $(seq 1 12); do
        read -r S P <<<"$(sess)"
        P=${P:-999999}
        [ "$P" -lt 5000 ] && break
        if ! tap_exact "Back 30s"; then
            adb_e shell input tap $CX $CY
            sleep 1.2
            tap_exact "Back 30s" || true
        fi
        sleep 1
    done
    read -r S P <<<"$(sess)"
    [ "${P:-999999}" -lt 8000 ] || fail "could not rewind to start (pos=$P)"
}

open_video() {
    e2e_text_on_screen "e2e-hevc-opus.mp4" && return 0
    tap_exact "Browse folders" || e2e_tap_text "Folders"
    sleep 1.5
    e2e_text_on_screen "e2e-hevc-opus.mp4" || e2e_tap_text "Folders"
    e2e_wait_text "e2e-hevc-opus.mp4" 15
}

open_trim() {
    local i c
    for i in $(seq 1 10); do
        c=$(node_exact "Make a clip") && { adb_e shell input tap $c; return 0; }
        adb_e shell input tap $CX $CY
        sleep 1.5
    done
    e2e_screenshot 00-trim-open-failed || true
    return 1
}

clear_clips() { adb_e shell rm -f /sdcard/sync/vids/Clips/*.mp4 2>/dev/null || true; }

wait_for_clip() { # PATTERN TIMEOUT_S — prints the matching filename
    local pat="$1" t="${2:-20}" saved i
    for i in $(seq 1 "$t"); do
        saved=$( (adb_e shell "ls /sdcard/sync/vids/Clips/ 2>/dev/null" 2>/dev/null || true) | grep -E "$pat" | head -1 || true)
        [ -n "$saved" ] && { echo "$saved"; return 0; }
        sleep 1
    done
    return 1
}

screen_text() {
    e2e_dump | grep -oE '(text|content-desc)="[^"]*"' | cut -d'"' -f2 | grep -v '^$' | head -40 || true
}

# ---- one posture leg: clip the HEVC+Opus file, verify, play the clip ----
leg() { # TAG
    local tag="$1" saved dur streams S1 P1 S2 P2
    set_metrics

    adb_e shell am force-stop "$PKG"
    e2e_launch "$PKG"
    e2e_wait_text "Movie Player" 30
    open_video || fail "[$tag] video not reachable in app home"
    e2e_tap_text "e2e-hevc-opus.mp4"
    sleep 2
    settle_paused || fail "[$tag] player did not settle to paused with OSD visible"
    rewind_to_start

    open_trim || fail "[$tag] scissors (Make a clip) button not found in OSD"
    e2e_wait_text "New clip" 15 || fail "[$tag] trim overlay did not open"

    clear_clips
    tap_exact "Save" || fail "[$tag] Save button missing"
    saved=$(wait_for_clip '^e2e-hevc-opus_[0-9]{2}-[0-9]{2}-[0-9]{2}_[0-9]{2}-[0-9]{2}-[0-9]{2}\.mp4$') || {
        e2e_screenshot "${tag}-01-save-failed" || true
        echo "--- screen text at save failure ---"
        screen_text
        echo "--- Clips dir ---"
        adb_e shell "ls -la /sdcard/sync/vids/Clips/ 2>/dev/null" || true
        fail "[$tag] save: no clip appeared in Clips/"
    }
    echo "  [$tag] save -> $saved"
    # The clip file exists from createFile, before the export finishes;
    # poll for the overlay to dismiss (export complete) instead of an
    # instant check — a transcoding export is not instant like a copy.
    e2e_wait_gone "New clip" 30 || fail "[$tag] trim overlay did not dismiss after save"
    e2e_screenshot "${tag}-after-save"

    # --- the clip on disk: HEVC video stream-copied, audio now AAC ---
    adb_e pull "/sdcard/sync/vids/Clips/$saved" "$E2E_OUT/${tag}-clip.mp4" >/dev/null
    # ffprobe's csv writer emits codec_name before codec_type regardless
    # of the -show_entries order; probe in the order it prints.
    streams=$(ffprobe -v error -show_entries stream=codec_name,codec_type -of csv=p=0 "$E2E_OUT/${tag}-clip.mp4" | sort | tr '\n' ' ')
    echo "  [$tag] clip streams: $streams"
    [ "$streams" = "aac,audio hevc,video " ] \
        || fail "[$tag] clip streams wrong ($streams) — want hevc video + aac audio"
    dur=$(ffprobe -v error -show_entries format=duration -of csv=p=0 "$E2E_OUT/${tag}-clip.mp4" 2>/dev/null || echo 0)
    python3 - "$dur" <<'PYEOF' || fail "[$tag] clip duration out of range ($dur)"
import sys
d = float(sys.argv[1])
assert 10.0 <= d <= 20.0, f"clip duration {d}s not in [10,20]"
PYEOF

    # --- the clip plays in the app ---
    adb_e shell input keyevent 4   # back to the browser
    sleep 1.5
    if ! e2e_text_on_screen "$saved"; then
        tap_exact "Browse folders" || e2e_tap_text "Folders"
        sleep 1.5
        e2e_text_on_screen "Clips" && { e2e_tap_text "Clips"; sleep 1.5; }
    fi
    e2e_wait_text "$saved" 15 || fail "[$tag] saved clip not listed in the app"
    e2e_tap_text "$saved"
    sleep 2
    read -r S1 P1 <<<"$(sess)"
    sleep 3
    read -r S2 P2 <<<"$(sess)"
    echo "  [$tag] clip playback: state=$S2 pos $P1 -> $P2"
    [ "$S2" = "PLAYING" ] || fail "[$tag] clip did not reach PLAYING (state=$S2)"
    [ "${P2:-0}" -gt "${P1:-0}" ] || fail "[$tag] clip position did not advance ($P1 -> $P2)"
    e2e_screenshot "${tag}-clip-playing"
    echo "  ok($tag): HEVC+Opus clip saved as HEVC+AAC and plays"
}

# --- seed the video + grant sync/vids once ---
# The SAF picker needs the unfolded two-pane layout, so grant OPENED.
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
if ! e2e_text_on_screen "e2e-hevc-opus.mp4"; then
    e2e_tap_text "Folders"
    sleep 1.5
fi
if ! e2e_text_on_screen "e2e-hevc-opus.mp4"; then
    # fresh install: grant the sync/vids folder through the SAF picker
    set_metrics
    e2e_wait_text "Add folder" 15
    tap_exact "Add folder"
    sleep 2
    e2e_wait_text "USE THIS FOLDER" 20
    if ! e2e_text_on_screen "e2e-hevc-opus.mp4"; then
        sleep 2
        scroll_and_tap "sync" 5
        sleep 1.5
        scroll_and_tap "vids" 5
        sleep 1.5
    fi
    tap_exact "USE THIS FOLDER"
    sleep 1
    e2e_wait_text "ALLOW" 10 && tap_exact "ALLOW"
    sleep 2
fi

# --- fold posture handling: real CLOSED/OPENED legs on the fold pool; a
# single leg on flat AVDs ---
if e2e_is_fold_avd; then
    e2e_set_posture CLOSED
    leg folded
    e2e_set_posture OPENED
    leg unfolded
else
    leg phone
fi

echo "CLIP-OPUS E2E PASS: HEVC+Opus source clips to HEVC+AAC and plays"

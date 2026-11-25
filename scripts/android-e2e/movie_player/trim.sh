#!/usr/bin/env bash
# movie_player trim — the filmstrip clip editor (scissors button in the OSD):
#
#   1. paused player -> scissors opens the trim overlay ("New clip")
#   2. the Clip name field starts EMPTY: placeholder "My clip" visible, the
#      auto-generated default title appears nowhere as text (regression:
#      the field used to be pre-filled with the generated title)
#   3. ±30s shuttle seeks the player while in the overlay
#   4. "From A" plays from the left anchor; playback auto-pauses at the
#      right anchor B (position lands just under B, state PAUSED)
#   5. dragging the A handle moves START (label changes)
#   6. at open the timeline window spans 229s (±5s) on this 240s video:
#      the window edge labels (first two m:ss texts) differ by 229s
#   7. pinch on the filmstrip zooms in (span shrinks) and out (span grows)
#   7. Save with the field left BLANK stream-copies the span using the
#      generated fallback name (<video>_<A>_<B>.mp4) — field stays empty
#   8. typing a title ("Sample Movie") and saving produces Sample Movie.mp4
#
# Folded AND unfolded legs on the fold pool (real CLOSED/OPENED posture);
# a single leg on flat AVDs.
#
# Deterministic signals: uiautomator dump for trim UI text + field text,
# dumpsys media_session for state/position, filesystem + ffprobe for the
# exported clips. Two-finger input via the MT injector (see MT.java).
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

PKG="${E2E_PKG:?}"
VID=/sdcard/sync/vids/e2e-testsrc.mp4
ASSET="$(dirname "${BASH_SOURCE[0]}")/assets/e2e-testsrc.mp4"

adb_e shell cmd connectivity airplane-mode enable >/dev/null 2>&1 || true
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true

# --- build + push the multi-pointer injector (pinch test) ---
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
MT_SH='CLASSPATH=/data/local/tmp/mtinject.dex app_process /system/bin MT'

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

# bounds_raw EXACT_TEXT — prints "x1 y1 x2 y2"
bounds_raw() {
    e2e_dump | E2E_TARGET="$1" python3 -c '
import os, re, sys
xml = sys.stdin.read(); target = os.environ["E2E_TARGET"]
for node in re.finditer(r"<node [^>]*>", xml):
    tag = node.group(0)
    tm = re.search(r"text=\"([^\"]*)\"", tag); dm = re.search(r"content-desc=\"([^\"]*)\"", tag)
    if target not in (tm and tm.group(1), dm and dm.group(1)): continue
    bm = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", tag)
    if not bm: continue
    print(*bm.groups()); sys.exit(0)
sys.exit(1)'
}

# clip_name_field — the trim overlay's editable field: prints
# "x1 y1 x2 y2 TEXT" for the first EditText node (the overlay has exactly
# one; text may contain spaces). Empty TEXT = the empty-field contract.
clip_name_field() {
    e2e_dump | python3 -c '
import re, sys
xml = sys.stdin.read()
for node in re.finditer(r"<node [^>]*>", xml):
    tag = node.group(0)
    if "android.widget.EditText" not in tag: continue
    tm = re.search(r" text=\"([^\"]*)\"", tag)
    bm = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", tag)
    if not tm or not bm: continue
    print(*bm.groups(), tm.group(1)); sys.exit(0)
sys.exit(1)'
}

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

# window_span_seconds — visible span in seconds, from the timeline window
# edge labels: the first two plain m:ss texts in the dump (START/END/length
# use m:ss.t, so they do not match). Prints nothing if fewer than 2 found.
window_span_seconds() {
    e2e_dump | python3 -c '
import re, sys
xml = sys.stdin.read()
labels = []
for node in re.finditer(r"<node [^>]*>", xml):
    tm = re.search(r"text=\"([^\"]*)\"", node.group(0))
    if tm and re.fullmatch(r"[0-9]+:[0-9]{2}", tm.group(1)): labels.append(tm.group(1))
if len(labels) >= 2:
    def sec(t):
        m, s = t.split(":"); return int(m) * 60 + int(s)
    print(sec(labels[1]) - sec(labels[0]))'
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

open_video() {
    e2e_text_on_screen "e2e-testsrc.mp4" && return 0
    tap_exact "Browse folders" || e2e_tap_text "Folders"
    sleep 1.5
    e2e_text_on_screen "e2e-testsrc.mp4" || e2e_tap_text "Folders"
    e2e_wait_text "e2e-testsrc.mp4" 15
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

# open the overlay and assert the empty-name-field contract
open_trim_and_check_field() { # TAG
    local tag="$1" f txt
    open_trim || fail "[$tag] scissors (Make a clip) button not found in OSD"
    e2e_wait_text "New clip" 15 || fail "[$tag] trim overlay did not open"
    e2e_assert_text "From A" || fail "[$tag] From A transport missing"
    e2e_assert_text "Clip name" || fail "[$tag] name field missing"
    e2e_assert_text "START" || fail "[$tag] START label missing"
    e2e_assert_text "END" || fail "[$tag] END label missing"
    f=$(clip_name_field) || fail "[$tag] clip name EditText not in dump"
    read -r _ _ _ _ txt <<<"$f"
    [ -z "$txt" ] || fail "[$tag] clip name field pre-populated ('$txt') — must start empty"
    if e2e_text_on_screen "_00-00"; then
        fail "[$tag] generated title pattern visible on screen"
    fi
    # (the 'My clip' placeholder renders visually but has no a11y node —
    # verified by hand on the emulator; the empty EditText above is the
    # machine-checkable contract)
    e2e_screenshot "${tag}-trim-open"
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

clear_clips() { adb_e shell rm -f /sdcard/sync/vids/Clips/*.mp4 2>/dev/null || true; }

wait_for_clip() { # PATTERN TIMEOUT_S — prints the matching filename
    local pat="$1" t="${2:-15}" saved i
    for i in $(seq 1 "$t"); do
        saved=$( (adb_e shell "ls /sdcard/sync/vids/Clips/ 2>/dev/null" 2>/dev/null || true) | grep -E "$pat" | head -1 || true)
        [ -n "$saved" ] && { echo "$saved"; return 0; }
        sleep 1
    done
    return 1
}

# ---- one posture leg: the full clip flow ----
leg() { # TAG
    local tag="$1" saved dur
    set_metrics

    # --- blank-field save: overlay opens empty, save falls back to default ---
    adb_e shell am force-stop "$PKG"
    e2e_launch "$PKG"
    e2e_wait_text "Movie Player" 30
    open_video || fail "[$tag] video not reachable in app home"
    e2e_tap_text "e2e-testsrc.mp4"
    sleep 2
    settle_paused || fail "[$tag] player did not settle to paused with OSD visible"
    rewind_to_start

    open_trim_and_check_field "$tag"

    # --- initial zoom: 229s visible span (±5s) on this 240s video ---
    span0=$(window_span_seconds)
    echo "  [$tag] initial visible span: ${span0:-?}s"
    [ -n "$span0" ] || fail "[$tag] window edge labels not found at open"
    python3 - "$span0" <<'EOF' || fail "[$tag] initial visible span ${span0}s not 229±5s"
import sys
s = int(sys.argv[1])
assert 224 <= s <= 234, f"initial span {s}s not in [224,234]"
EOF

    # --- ±30s shuttle seeks while in the overlay ---
    tap_exact "Forward 30 seconds" || fail "[$tag] Forward 30s button missing"
    sleep 1.5
    read -r ST POS <<<"$(sess)"
    [ "$ST" != "PLAYING" ] || fail "[$tag] shuttle seek started playback"
    [ "${POS:-0}" -gt 25000 ] || fail "[$tag] Forward 30s did not seek (pos=$POS)"
    tap_exact "Back 30 seconds"
    sleep 1.5

    # --- From A: plays from A, auto-pauses at B (15s) ---
    tap_exact "▶ From A" || fail "[$tag] From A button missing"
    sleep 2
    read -r ST2 POS2 <<<"$(sess)"
    [ "$ST2" = "PLAYING" ] || fail "[$tag] From A did not start playback (state=$ST2 pos=$POS2)"
    auto_paused=""; i=0
    while [ $i -lt 25 ]; do
        read -r S P <<<"$(sess)"
        if [ "$S" != "PLAYING" ]; then auto_paused="$P"; break; fi
        sleep 1; i=$((i+1))
    done
    [ -n "$auto_paused" ] || fail "[$tag] playback never auto-paused at B"
    [ "$auto_paused" -ge 13000 ] && [ "$auto_paused" -le 17000 ] \
        || fail "[$tag] auto-pause position not near B=15s ($auto_paused)"

    # --- dragging the A handle moves START ---
    # Strip sits ~60px above the hint row ("pinch to zoom · drag to pan · tap to seek").
    hint_bounds=$(bounds_raw "pinch to zoom · drag to pan · tap to seek") || fail "[$tag] hint row not found"
    read -r HX1 HY1 HX2 HY2 <<<"$hint_bounds"
    STRIP_Y=$((HY1 - 60))
    # A is at x~0; its 34dp touch zone reaches ~120px. Drag right by 120px.
    adb_e shell input swipe 80 $STRIP_Y 220 $STRIP_Y 400
    sleep 1
    e2e_screenshot "${tag}-after-handle-drag"
    # START label no longer 0:00.0
    start_lbl=$(e2e_dump | python3 -c '
import re, sys
xml = sys.stdin.read()
for node in re.finditer(r"<node [^>]*>", xml):
    tm = re.search(r"text=\"([^\"]*)\"", node.group(0))
    if not tm: continue
    t = tm.group(1)
    if re.fullmatch(r"[0-9]+:[0-9]{2}\.[0-9]", t):
        print(t); sys.exit(0)
sys.exit(1)')
    [ -n "$start_lbl" ] && [ "$start_lbl" != "0:00.0" ] \
        || fail "[$tag] START label unchanged after A drag ($start_lbl)"

    # --- pinch zooms the timeline window ---
    win_before=$(e2e_dump | python3 -c '
import re, sys
xml = sys.stdin.read()
labels = []
for node in re.finditer(r"<node [^>]*>", xml):
    tm = re.search(r"text=\"([^\"]*)\"", node.group(0))
    if tm and re.fullmatch(r"[0-9]+:[0-9]{2}", tm.group(1)): labels.append(tm.group(1))
print(" ".join(labels[:2]))')
    STRIP_CX=$(( (HX1 + HX2) / 2 ))
    adb_e shell "$MT_SH pinch2 $((STRIP_CX-150)) $STRIP_Y $((STRIP_CX+150)) $STRIP_Y 2.0 600"
    sleep 1.5
    e2e_screenshot "${tag}-after-pinch-zoom"
    win_after=$(e2e_dump | python3 -c '
import re, sys
xml = sys.stdin.read()
labels = []
for node in re.finditer(r"<node [^>]*>", xml):
    tm = re.search(r"text=\"([^\"]*)\"", node.group(0))
    if tm and re.fullmatch(r"[0-9]+:[0-9]{2}", tm.group(1)): labels.append(tm.group(1))
print(" ".join(labels[:2]))')
    [ -n "$win_before" ] && [ "$win_before" != "$win_after" ] \
        || fail "[$tag] window labels unchanged after pinch (before='$win_before' after='$win_after')"
    span_in=$(window_span_seconds)
    echo "  [$tag] visible span after pinch in: ${span_in:-?}s (was ${span0}s at open)"
    [ -n "$span_in" ] && [ "$span_in" -lt "$span0" ] \
        || fail "[$tag] pinch in did not shrink visible span (open=${span0}s after=${span_in})"
    # pinch back out: span grows again
    adb_e shell "$MT_SH pinch2 $((STRIP_CX-150)) $STRIP_Y $((STRIP_CX+150)) $STRIP_Y 0.5 600"
    sleep 1.5
    span_out=$(window_span_seconds)
    echo "  [$tag] visible span after pinch out: ${span_out:-?}s"
    [ -n "$span_out" ] && [ "$span_out" -gt "$span_in" ] \
        || fail "[$tag] pinch out did not grow visible span (in=${span_in} out=${span_out})"

    # --- save with the field BLANK: fallback name <video>_<A>_<B>.mp4 ---
    clear_clips
    tap_exact "Save" || fail "[$tag] Save button missing"
    saved=$(wait_for_clip '^e2e-testsrc_[0-9]{2}-[0-9]{2}-[0-9]{2}_[0-9]{2}-[0-9]{2}-[0-9]{2}\.mp4$') || {
        e2e_screenshot "${tag}-05-blank-save-failed" || true
        echo "--- screen text at save failure ---"
        e2e_dump | grep -oE '(text|content-desc)="[^"]*"' | cut -d'"' -f2 | grep -v '^$' | head -40 || true
        echo "--- vids dir ---"
        adb_e shell "ls -la /sdcard/sync/vids/ /sdcard/sync/vids/Clips/ 2>/dev/null" || true
        fail "[$tag] blank-field save: no default-named clip appeared"
    }
    echo "  [$tag] blank-field save -> $saved"
    ! e2e_text_on_screen "New clip" || fail "[$tag] trim overlay did not dismiss after blank save"
    e2e_screenshot "${tag}-after-blank-save"
    adb_e pull "/sdcard/sync/vids/Clips/$saved" "$E2E_OUT/${tag}-clip.mp4" >/dev/null
    dur=$(ffprobe -v error -show_entries format=duration -of csv=p=0 "$E2E_OUT/${tag}-clip.mp4" 2>/dev/null || echo 0)
    python3 - "$dur" <<'EOF' || fail "[$tag] clip duration out of range ($dur)"
import sys
d = float(sys.argv[1])
assert 3.0 <= d <= 20.0, f"clip duration {d}s not in [3,20]"
EOF

    # --- typed title: reopened overlay starts empty again, typed name wins ---
    adb_e shell am force-stop "$PKG"
    e2e_launch "$PKG"
    e2e_wait_text "Movie Player" 30
    open_video || fail "[$tag] video not reachable for typed-title leg"
    e2e_tap_text "e2e-testsrc.mp4"
    sleep 2
    settle_paused || fail "[$tag] player did not settle for typed-title leg"
    rewind_to_start
    open_trim_and_check_field "$tag"

    clear_clips
    f=$(clip_name_field) || fail "[$tag] clip name EditText missing before typing"
    read -r bx1 by1 bx2 by2 _ <<<"$f"
    adb_e shell input tap $(( (bx1 + bx2) / 2 )) $(( (by1 + by2) / 2 ))
    sleep 1
    # %s -> space (input text splits on raw spaces)
    adb_e shell input text 'Sample%sbattle'
    sleep 1
    f=$(clip_name_field) || fail "[$tag] clip name EditText missing after typing"
    read -r _ _ _ _ txt <<<"$f"
    [ "$txt" = "Sample Movie" ] || fail "[$tag] typed title not in field ('$txt')"
    tap_exact "Save" || fail "[$tag] Save button missing on typed leg"
    saved=$(wait_for_clip '^Sample Movie\.mp4$') || {
        e2e_screenshot "${tag}-06-typed-save-failed" || true
        echo "--- screen text at typed-save failure ---"
        e2e_dump | grep -oE '(text|content-desc)="[^"]*"' | cut -d'"' -f2 | grep -v '^$' | head -40 || true
        echo "--- Clips dir ---"
        adb_e shell "ls -la /sdcard/sync/vids/Clips/ 2>/dev/null" || true
        fail "[$tag] typed title not used for the saved file"
    }
    echo "  [$tag] typed-title save -> $saved"
    ! e2e_text_on_screen "New clip" || fail "[$tag] trim overlay did not dismiss after typed save"
    e2e_screenshot "${tag}-after-typed-save"
    adb_e pull "/sdcard/sync/vids/Clips/$saved" "$E2E_OUT/${tag}-clip-typed.mp4" >/dev/null
    dur=$(ffprobe -v error -show_entries format=duration -of csv=p=0 "$E2E_OUT/${tag}-clip-typed.mp4" 2>/dev/null || echo 0)
    python3 - "$dur" <<'EOF' || fail "[$tag] typed clip duration out of range ($dur)"
import sys
d = float(sys.argv[1])
assert 3.0 <= d <= 20.0, f"clip duration {d}s not in [3,20]"
EOF
    echo "  ok($tag): empty field contract + blank/typed saves"
}

# --- seed the video + grant sync/vids once ---
# The SAF picker needs the unfolded two-pane layout (the compact folded
# picker hides the drawer entries this flow taps), so grant OPENED.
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
if ! e2e_text_on_screen "e2e-testsrc.mp4"; then
    e2e_tap_text "Folders"
    sleep 1.5
fi
if ! e2e_text_on_screen "e2e-testsrc.mp4"; then
    # fresh install: grant the sync/vids folder through the SAF picker
    set_metrics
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
    fi
    tap_exact "USE THIS FOLDER"
    sleep 1
    # API-35 DocumentsUI shows a confirm dialog after "Use This Folder"
    # (same as brightness-dim-below-floor's seeding)
    e2e_wait_text "ALLOW" 10 && tap_exact "ALLOW"
    sleep 2
fi

# --- fold posture handling: real CLOSED/OPENED legs on the fold pool; a
# single leg on flat AVDs (harness discards state per run — no cleanup) ---
if e2e_is_fold_avd; then
    e2e_set_posture CLOSED
    leg folded
    e2e_set_posture OPENED
    leg unfolded
else
    leg phone
fi

echo "TRIM E2E PASS: name field starts empty; blank save -> default name; typed save -> typed name"

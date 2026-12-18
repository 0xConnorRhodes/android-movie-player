#!/usr/bin/env bash
# movie_player osd-fold-layout — the player OSD's transport group (Back 30s /
# play / Forward 30s) and chrome group (history, lock, brightness, speed,
# preamp, clip, pip) stack on TWO rows on phone-width screens (a single line
# once overlapped: pip sat exactly on top of Back 30s), but share ONE bottom
# bar on wide screens — fold inner displays and large tablets (smallest
# width >= PlayerConfig.OsdSingleRowMinSmallestWidthDp; small tablets get
# the stacked rows too). Asserted via
# uiautomator bounds: folded => the Back 30s node sits entirely ABOVE the
# Lock node; unfolded => they share one vertical band (same row). Both
# states also drive a scrub slide and screenshot the seek delta overlay
# (the one surface that renders identically regardless of row layout).
#
# Needs the real-device-profile fold AVD (two displays, posture support):
#   scripts/bin/android-e2e movie_player osd-fold-layout \
#       --avd forge-test-movie_player-fold
# On a standard phone AVD (no foldable posture) this scenario skips, so a
# whole-app run stays green.
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

note() { echo "scenario: $*" >&2; }

PKG="${E2E_PKG:?}"

adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
# Clean start: a prior failed run may leave overrides stuck.
adb_e shell wm size reset >/dev/null 2>&1 || true
adb_e shell wm density reset >/dev/null 2>&1 || true

# Skip on non-foldable AVDs (no posture support there).
STATE=$(adb_e shell cmd device_state print-state 2>/dev/null | tr -dc '0-9')
if [ -z "$STATE" ]; then
    note "no foldable posture on this AVD — skipping (run with --avd forge-test-movie_player-fold)"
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

# Center of a node with CONTENT_DESC as text or content-desc within
# ALREADY-CAPTURED xml — no re-dump, so a tap can be aimed without racing
# the OSD auto-hide timer.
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

# Folded devices: plain screencap grabs a stale display-0 buffer — capture
# every display and keep the one matching wm size (podcasts'
# 30-fold-queue-icon.sh pattern).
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

# Pause playback if the pause icon is up, and make sure the OSD is on
# screen. Every decision reads ONE dump: a dump-then-re-dump chain races
# the auto-hide timer (dump sees Pause, the coord dump finds the OSD
# hidden). Playback must be paused before dumping: the ticking seek bar
# keeps uiautomator from reaching idle.
settle_osd_paused() {
    local i xml play back c
    for i in 1 2 3 4 5 6 7 8; do
        xml=$(e2e_dump) || { adb_e shell input tap 540 1150; sleep 1.5; continue; }
        if printf '%s' "$xml" | grep -q 'text="Got it"'; then
            c=$(center_from "$xml" "Got it")   # first-run immersive tutorial
            [ -n "$c" ] && adb_e shell input tap $c
            sleep 1.5
            continue
        fi
        back=$(printf '%s' "$xml" | grep -c 'content-desc="Back 30s"')
        play=$(printf '%s' "$xml" | grep -oE 'content-desc="(Play|Pause)"' | head -1 | cut -d'"' -f2)
        if [ "$back" = "0" ]; then
            adb_e shell input tap "$(wm_size | cut -dx -f1 | awk '{print int($1/2)}')" 1150
            sleep 1.5
            continue
        fi
        if [ "$play" = "Pause" ]; then
            c=$(center_from "$xml" "Pause")
            [ -n "$c" ] && adb_e shell input tap $c
            sleep 0.7
            continue   # next iteration verifies Play desc + Back 30s
        fi
        if [ "$play" = "Play" ]; then return 0; fi
    done
    mkdir -p "$E2E_OUT"
    printf '%s' "$xml" > "$E2E_OUT/settle-fail-dump.xml" 2>/dev/null || true
    return 1
}

# Row structure of the OSD from one uiautomator dump. MODE=stacked: Back 30s
# entirely above Lock (two rows). MODE=oneway: Back 30s and Lock share a
# vertical band (one row). Prints the observed bands for the run log.
osd_rows() { # MODE LABEL
    local mode="$1" label="$2" xml out
    xml=$(e2e_dump) || { echo "e2e: FAIL — $label: dump failed"; exit 1; }
    out=$(printf '%s' "$xml" | OSD_MODE="$mode" python3 -c '
import os, re, sys
xml = sys.stdin.read()
mode = os.environ["OSD_MODE"]
want = ("Back 30s", "Lock", "Forward 30s")
b = {}
for node in re.finditer(r"<node [^>]*>", xml):
    tag = node.group(0)
    dm = re.search(r"content-desc=\"([^\"]*)\"", tag)
    if not dm or dm.group(1) not in want:
        continue
    bm = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", tag)
    if not bm:
        continue
    x1, y1, x2, y2 = map(int, bm.groups())
    b.setdefault(dm.group(1), (y1, y2))
missing = [w for w in want if w not in b]
if missing:
    sys.exit(f"missing OSD nodes: {missing}")
back, lock, fwd = b["Back 30s"], b["Lock"], b["Forward 30s"]
if mode == "stacked":
    ok = back[1] <= lock[0]
elif mode == "oneway":
    ok = back[0] < lock[1] and lock[0] < back[1]
else:
    sys.exit(f"bad mode: {mode}")
print("Back 30s y=%s Lock y=%s Fwd 30s y=%s -> %s" % (back, lock, fwd, "ok" if ok else "WRONG"))
sys.exit(0 if ok else 1)
') || {
        mkdir -p "$E2E_OUT"
        printf '%s' "$xml" > "$E2E_OUT/osd-rows-fail-dump.xml" 2>/dev/null || true
        echo "e2e: FAIL — $label: expected $mode OSD rows"
        exit 1
    }
    note "$label: $out"
}

# The seek overlay in THIS fold state: a horizontal slide must show the
# signed delta pill (+5s shape) while the finger is down and nothing
# after it lifts. The screenshot doubles as the form-factor visual.
scrub_overlay() { # LABEL SCREENSHOT_NAME
    local label="$1" name="$2" dim w h x0 x1 y pid
    dim=$(wm_size); w=${dim%%x*}; h=${dim##*x}
    x0=$((w / 5)); x1=$((x0 + w / 2)); y=$((h * 42 / 100))
    sleep 0.7
    adb_e shell input swipe "$x0" "$y" "$x1" "$y" 8000 &
    pid=$!
    sleep 1.4
    # Screenshot FIRST: screencap beats the multi-second uiautomator dump,
    # and both must land while the finger is still down (hence the long slide).
    e2e_screenshot_matching_display "$name"
    if ! e2e_dump | grep -qE '[+][0-9]+(m[0-9]+)?s'; then
        wait $pid
        echo "e2e: FAIL — $label: no delta overlay during scrub"
        exit 1
    fi
    wait $pid
    sleep 0.5
    if e2e_dump | grep -qE '[+-][0-9]+(m[0-9]+)?s'; then
        echo "e2e: FAIL — $label: delta overlay stayed up after lift"
        exit 1
    fi
    note "$label: delta overlay shown + cleared"
}

# --- seed the video + open the player (same shapes as the fold scenario) ---
adb_e shell mkdir -p /sdcard/sync/vids
VID=/sdcard/sync/vids/e2e-testsrc.mp4
ASSET="$(dirname "${BASH_SOURCE[0]}")/assets/e2e-testsrc.mp4"
if ! adb_e shell "ls $VID" >/dev/null 2>&1; then
    adb_e push "$ASSET" "$VID" >/dev/null
fi

adb_e shell "run-as $PKG rm shared_prefs/settings.xml" >/dev/null 2>&1 || true
adb_e shell am force-stop "$PKG"
e2e_launch "$PKG"
e2e_tap_text "Got it" 2>/dev/null || true   # first-run immersive tutorial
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
sleep 3
settle_osd_paused || { echo "e2e: FAIL — no paused+OSD state"; exit 1; }

# ------------------------------------------------------------------ FOLDED
adb_e emu fold
sleep 3
STATE=$(adb_e shell cmd device_state print-state 2>/dev/null | tr -dc '0-9')
[ "$STATE" = "0" ] || { echo "e2e: FAIL — device did not fold (state=${STATE:-none})"; exit 1; }
note "folded: $(wm_size)"
settle_osd_paused || { echo "e2e: FAIL — no paused+OSD state while folded"; exit 1; }
osd_rows stacked "folded"
e2e_screenshot_matching_display 01-folded-two-rows
scrub_overlay folded 03-folded-scrub-overlay

# ------------------------------------------------------------- UNFOLDED
adb_e emu unfold
sleep 3
note "unfolded: $(wm_size)"
settle_osd_paused || { echo "e2e: FAIL — no paused+OSD state after unfold"; exit 1; }
osd_rows oneway "unfolded"
e2e_screenshot_matching_display 02-unfolded-one-row
scrub_overlay unfolded 04-unfolded-scrub-overlay

adb_e logcat -d -b crash > "$E2E_OUT/crash.log" 2>&1 || true
note "both fold states verified; left the device unfolded"

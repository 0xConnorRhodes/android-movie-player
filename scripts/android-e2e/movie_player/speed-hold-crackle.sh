#!/usr/bin/env bash
# movie_player speed-hold-crackle — verifies the tap-swipe speed gesture does
# NOT crackle the audio while the pill is engaged and the thumb holds still.
#
# Bug (user report, v96-v110): tap, swipe to a speed, then REST the thumb on
# the pill while deciding. Even with the speed value visually frozen, audio
# crackled for the whole hold, and stopped the moment the pill dismissed.
#
# Root cause: the live swipe wrote playbackParameters on every pointer move
# event, and the raw pixel->speed Float compared unequal on nearly every
# event — touch digitizers keep reporting ±1-2px jitter moves while a
# resting thumb is perfectly still, so the audio time-stretch pipeline
# (SonicAudioProcessor) was re-rated at pointer-event rate (~60-120 Hz).
#
# Fix: quantize the drag to 0.01x (the pill's 2-decimal label) and coalesce
# player writes to 50ms during the drag, flushing the final value at lift.
#
# Measurement: boot the emulator with the QEMU wav backend (see 05-volume.sh
# header), play the tonesrc fixture, tap+swipe into the speed pill, and HOLD
# with injected jitter moves (MT holdjitter) while capturing the AVD's real
# audio output. Crackle shows up as adjacent-sample discontinuity outliers
# in the wav; player writes show up as debug-logcat "SpeedSwipe apply" lines.
#
# MEASURE_ONLY=1 runs the same phases and prints metrics without the
# post-fix assertions (used for the before-fix baseline run).
#
# Run against a wav-booted emulator (env ANDROID_SERIAL + E2E_OUT set, e.g.
# standalone: ANDROID_SERIAL=emulator-5684 E2E_OUT=/tmp/crack-le \
#   bash speed-hold-crackle.sh)
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"
PKG="${E2E_PKG:?}"
WAV=${WAV:-/tmp/emuaudio-movie-crackle.wav}
MEASURE_ONLY=${MEASURE_ONLY:-0}
MT_SH="CLASSPATH=/data/local/tmp/mtinject.dex app_process /system/bin MT"
CENTER_X=540; CENTER_Y=1000
HOLD_DX=250        # +250px from the down point -> ~1.23x on a 1080-wide AVD
JITTER_MS=6000
JITTER_PX=1.5

diag() { echo "[crackle] $*"; }

[ -f "$WAV" ] || {
    echo "e2e: FAIL — $WAV missing; boot the emulator with QEMU_AUDIO_DRV=wav (see 05-volume.sh header)" >&2
    exit 1
}

wsize() { stat -c %s "$WAV"; }
started() { adb_e shell dumpsys audio 2>/dev/null | grep -q "state:started"; }
wait_captured() {
  local need=$(( $(stat -c %s "$WAV") + $2 * 176400 ))
  for i in $(seq 40); do
    [ "$(stat -c %s "$WAV")" -ge "$need" ] && return 0
    sleep 3
  done
  return 1
}

# 1s-bucket adjacent-sample discontinuity analysis over the last $2 seconds
# of the capture. Returns "median_frac burst_run": median outlier fraction
# across buckets, and the longest run of consecutive buckets whose outlier
# fraction exceeds 8x that median. A steady tone has a tight derivative; the
# speed-pipeline churn of the bug crackles SUSTAINEDLY (6s+) while an
# emulator hiccup is an isolated bucket — hence run-length, not magnitude.
# Bucketing sidesteps the capture tip's wall-clock lag entirely (see
# apps/android/podcasts/learnings and the 05-volume regime_rms note).
crackle_stats() {
  python3 - "$WAV" "$1" <<'EOF'
import struct, sys
path, secs = sys.argv[1], int(sys.argv[2])
sec = 176400
with open(path, "rb") as f:
    d = f.read()
d = d[-(secs * sec):]
d = d[: len(d) // 4 * 4]
smp = struct.unpack(f"<{len(d)//2}h", d)
left = smp[0::2]
per = sec // 2  # samples per 1s bucket (L channel)
buckets = []
for i in range(0, len(left) - per, per):
    c = left[i:i+per]
    delta = [abs(c[j+1] - c[j]) for j in range(len(c) - 1)]
    delta.sort()
    med = delta[len(delta)//2] if delta else 0
    if med <= 0:
        med = 1
    out = sum(1 for v in delta if v > 8 * med)
    buckets.append(out / len(delta) if delta else 0.0)
if not buckets:
    print("0 0"); sys.exit()
bs = sorted(buckets)
med = bs[len(bs)//2]
thr = max(8 * med, 0.0005)
run = best = 0
for b in buckets:
    run = run + 1 if b > thr else 0
    best = max(best, run)
print(f"{med:.6f} {best}")
EOF
}

dump_and_find() { # SUBSTRING — center "x y" or empty
  adb_e shell rm -f /data/local/tmp/u05.xml >/dev/null 2>&1 || true
  sleep 1
  adb_e shell uiautomator dump /data/local/tmp/u05.xml >/dev/null 2>&1 || true
  adb_e shell cat /data/local/tmp/u05.xml > /tmp/u05c.xml 2>/dev/null || true
  python3 - "$1" <<'PY'
import re, sys
try:
    txt = open("/tmp/u05c.xml", errors="replace").read()
except OSError:
    sys.exit(0)
nodes = []
for m in re.finditer(r'(?:text|content-desc)="([^"]*)"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', txt):
    t = m.group(1)
    nodes.append((t, (int(m.group(2))+int(m.group(4)))//2, (int(m.group(3))+int(m.group(5)))//2))
target = sys.argv[1]
for t, x, y in nodes:          # exact match first — a substring like
    if t == target:            # "Folders" also sits inside longer strings
        print(x, y); sys.exit(0)
for t, x, y in nodes:
    if target in t:
        print(x, y); sys.exit(0)
PY
}
taptext() { # SUBSTRING
  C=$(dump_and_find "$1")
  echo "tap '$1' -> $C"
  [ -n "$C" ] && adb_e shell input tap $C || true
  sleep 3
}
scroll_and_tap() { # SUBSTRING MAX_SWIPES
  local text="$1" max="$2" i
  for i in $(seq 1 "$max"); do
    C=$(dump_and_find "$text")
    [ -n "$C" ] && { adb_e shell input tap $C; sleep 2; return 0; }
    adb_e shell input swipe 540 1800 540 600 400
    sleep 1
  done
  return 1
}

# --- fixture + fresh prefs ---------------------------------------------------
adb_e shell cmd connectivity airplane-mode enable >/dev/null 2>&1 || true
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
adb_e shell "run-as $PKG sh -c 'rm -f shared_prefs/movie_positions.xml shared_prefs/movie_recents.xml'" >/dev/null 2>&1 || true
adb_e shell am force-stop "$PKG"
adb_e shell mkdir -p /sdcard/sync/vids
adb_e push "$(dirname "${BASH_SOURCE[0]}")/assets/e2e-tonesrc.m4a" /sdcard/sync/vids/e2e-tonesrc.m4a >/dev/null

e2e_launch "$PKG/.MainActivity" 2>/dev/null || e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30

if ! dump_and_find "e2e-tonesrc.m4a" | grep -q .; then
  taptext "Folders"
  if ! dump_and_find "e2e-tonesrc.m4a" | grep -q .; then
    # fresh AVD: no grant yet — open the picker (label differs per screen:
    # "Add folder" from an empty library, "Browse folders" on first run)
    taptext "Add folder"
    if ! dump_and_find "Recordings" | grep -q .; then
      taptext "Browse folders"
    fi
    for i in $(seq 10); do
      C=$(dump_and_find "Recordings"); [ -n "$C" ] && break
      sleep 2
    done
    scroll_and_tap "sync" 8
    sleep 2
    scroll_and_tap "vids" 8
    sleep 2
    C=$(dump_and_find "USE THIS FOLDER"); [ -z "$C" ] && C=$(dump_and_find "Use This Folder")
    [ -n "$C" ] && { adb_e shell input tap $C; sleep 3; }
    for i in $(seq 8); do
      C=$(dump_and_find "ALLOW")
      [ -n "$C" ] && { adb_e shell input tap $C; break; }
      sleep 2
    done
    sleep 6
  fi
fi
for i in $(seq 10); do
  C=$(dump_and_find "e2e-tonesrc.m4a"); [ -n "$C" ] && break
  sleep 2
done
taptext "e2e-tonesrc.m4a"
for i in $(seq 15); do started && break; sleep 2; done
started || { echo "e2e: FAIL — playback never started" >&2; exit 1; }
C=$(dump_and_find "Got it")
[ -n "$C" ] && { diag "dismissing immersive overlay"; adb_e shell input tap $C; sleep 2; }

# --- phase A: baseline (no gesture) ------------------------------------------
L=$(wsize)
wait_captured "$L" 30 || { echo "e2e: FAIL — capture stalled (baseline)" >&2; exit 1; }
e2e_screenshot 01-baseline

# --- phase B: tap+swipe into the speed pill, HOLD with jitter -----------------
build_mt() {
    : "${ANDROID_HOME:?ANDROID_HOME not set}"
    local w jar d8
    w=$(mktemp -d)
    jar="$ANDROID_HOME/platforms/android-35/android.jar"
    d8=$(ls "$ANDROID_HOME"/build-tools/*/d8 | sort -V | tail -1)
    javac --release 11 -cp "$jar" -d "$w" "$(dirname "${BASH_SOURCE[0]}")/MT.java" || return 1
    "$d8" --lib "$jar" --release "$w"/MT.class --output "$w" || return 1
    adb_e push "$w/classes.dex" /data/local/tmp/mtinject.dex >/dev/null
}
build_mt || { echo "e2e: FAIL — mt injector build failed" >&2; exit 1; }
adb_e logcat -c
L=$(wsize)
adb_e shell "$MT_SH holdjitter $CENTER_X $CENTER_Y $HOLD_DX 80 $JITTER_MS $JITTER_PX" &
MT_PID=$!
# The commit swipe (tap + 250px drag) legitimately tracks the speed change
# (throttled writes are fine); the HOLD is what must be silent. Clear the
# log once the commit segment is over (~1.2s) so only jitter-phase and
# flush writes are counted.
sleep 2
adb_e logcat -c || true
# mid-hold: pill must be up (the whole point of the repro is pill-engaged)
sleep 1
PILL_ON=$(dump_and_find "Speed 1.2" | grep -c . || true)
e2e_screenshot 02-hold-pill
wait "$MT_PID" || true
# pull plenty of audio past the hold so its (lagged) samples are all on disk
wait_captured "$L" 40 || { echo "e2e: FAIL — capture stalled (hold)" >&2; exit 1; }
APPLIES=$(adb_e logcat -d -s SpeedSwipe 2>/dev/null | grep -c "apply=" || true)

# --- phase C: post-lift (pill gone, thumb up) ---------------------------------
sleep 3   # pill linger expires
L=$(wsize)
wait_captured "$L" 30 || true
e2e_screenshot 03-post-lift
read -r MED BURST <<< "$(crackle_stats 100)"
diag "1s-bucket outlier median: $MED ; longest high-crackle burst: ${BURST}s ; SpeedSwipe applies during gesture: $APPLIES ; pill-on-screen: $PILL_ON"

if [ "$MEASURE_ONLY" = "1" ]; then
  diag "MEASURE_ONLY — median=$MED burst=${BURST}s applies=$APPLIES pill=$PILL_ON"
  exit 0
fi

# --- post-fix assertions -------------------------------------------------------
fail=0
[ "$PILL_ON" -ge 1 ] || { diag "FAIL — speed pill not on screen during hold"; fail=1; }
# During the hold, jitter (±1.5px over a 1080px sweep = ±0.0014x) must not
# cross the 0.01x quantum at all; the lift flush writes at most once. The
# pre-fix build wrote playbackParameters on essentially every jitter move
# (~264 during the same gesture).
[ "$APPLIES" -le 3 ] || { diag "FAIL — $APPLIES player writes during the hold (storm)"; fail=1; }
# no sustained crackle burst anywhere in the capture (the bug's hold is a
# 6s+ burst; an isolated emulator hiccup is a single bucket)
[ "$BURST" -lt 3 ] || { diag "FAIL — ${BURST}s sustained crackle burst in captured audio"; fail=1; }

[ "$fail" = "0" ] && diag "PASS — pill engaged, audio clean: burst ${BURST}s, $APPLIES player writes"
exit $fail

#!/usr/bin/env bash
# movie_player: perceived-volume equivalence for the per-file preamp
# slider, measured from the AVD's REAL audio output (QEMU wav backend).
#
# The user's standard: the same number must produce the same loudness
# regardless of which app's slider it is dialed on, when used
# independently. audio_preamp is the benchmark (1.00 dB per unit, pinned
# by scripts/android-e2e/audio_preamp/05-volume.sh); this scenario plays
# a served tone+video file, dials the per-file preamp to ≈-5 through the
# real UI, and asserts the captured RMS drops by the dialed amount.
#
# Run like the other movie_player scenarios (the harness handles build +
# emulator), but the emulator must be a wav-backend boot:
#   QEMU_AUDIO_DRV=wav QEMU_WAV_PATH=/tmp/emuaudio-movie.wav \
#     emulator -avd forge-test-movie_player-vol -no-window -no-boot-anim \
#       -gpu swiftshader_indirect -no-snapshot-save -port 5682 &
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"
PKG="${E2E_PKG:?}"
WAV=/tmp/emuaudio-movie.wav

vol_diag() { echo "[05-volume] $*"; }
[ -f "$WAV" ] || {
    echo "e2e: FAIL — $WAV missing; boot the emulator with QEMU_AUDIO_DRV=wav (see header)" >&2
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
regime_rms() {
  python3 - "$WAV" "$1" <<'EOF'
import struct, math, sys, statistics
path, pos = sys.argv[1], int(sys.argv[2])
sec = 176400
with open(path, "rb") as f:
    f.seek(44 + max(0, pos - 44 - 60 * sec))
    d = f.read(60 * sec)
smp = struct.unpack(f"<{len(d)//2}h", d[: len(d)//2*2])
buckets = []
for i in range(0, len(smp) - sec, sec):
    c = smp[i:i+sec]
    buckets.append(math.sqrt(sum(x*x for x in c) / len(c)))
if not buckets:
    print(0.000001); sys.exit()
run = [buckets[-1]]
for v in reversed(buckets[:-1]):
    med = statistics.median(run)
    if med > 0 and abs(20 * math.log10(v / med)) <= 0.6:
        run.append(v)
    else:
        break
print(f"{statistics.median(run):.6f}")
EOF
}
dump_and_find() {
  adb_e shell rm -f /data/local/tmp/u05.xml
  sleep 1
  adb_e shell uiautomator dump /data/local/tmp/u05.xml >/dev/null 2>&1
  adb_e shell cat /data/local/tmp/u05.xml > /tmp/u05m.xml 2>/dev/null
  python3 - "$1" <<'PY'
import re, sys
txt = open("/tmp/u05m.xml", errors="replace").read()
m = re.search(r'(?:text|content-desc)="' + re.escape(sys.argv[1]) + r'"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', txt)
if m:
    print((int(m.group(1))+int(m.group(3)))//2, (int(m.group(2))+int(m.group(4)))//2)
PY
}
taptext() {
  C=$(dump_and_find "$1")
  echo "tap '$1' -> $C"
  [ -n "$C" ] && adb_e shell input tap $C
  sleep 3
}
scroll_and_tap() { # TEXT MAX_SWIPES — find after scrolling, or fail soft
  local text="$1" max="$2" i
  for i in $(seq 1 "$max"); do
    C=$(dump_and_find "$text")
    [ -n "$C" ] && { adb_e shell input tap $C; sleep 2; return 0; }
    adb_e shell input swipe 540 1800 540 600 400
    sleep 1
  done
  return 1
}

adb_e shell cmd connectivity airplane-mode enable >/dev/null 2>&1 || true
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
# wipe prefs (persisted tap-swipe volume, gain overrides, resume position)
# WITHOUT pm clear — pm clear would drop the system SAF folder grant. Keep
# movie_library.xml (the SAF roots). Same trick tap-swipe uses.
adb_e shell "run-as $PKG sh -c 'rm -f shared_prefs/movie_positions.xml shared_prefs/movie_recents.xml'" >/dev/null 2>&1 || true
adb_e shell am force-stop "$PKG"
adb_e shell mkdir -p /sdcard/sync/vids
adb_e push "$(dirname "${BASH_SOURCE[0]}")/assets/e2e-tonesrc.m4a" /sdcard/sync/vids/e2e-tonesrc.m4a >/dev/null

node_center() { # SUBSTRING — prints "x y" or empty (dump_and_find with substring match)
  dump_and_find "$1"
}

e2e_launch "$PKG/.MainActivity" 2>/dev/null || e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30

# browse to the fixture: Folders tab (SAF grant on this AVD) or the
# fresh-install picker flow
if ! dump_and_find "e2e-tonesrc.m4a" | grep -q .; then
  taptext "Folders"
  if ! dump_and_find "e2e-tonesrc.m4a" | grep -q .; then
    taptext "Add folder"
    # DocumentsUI first launch is slow — wait for the root list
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
    # the system permission dialog can lag the grant by several seconds
    for i in $(seq 8); do
      C=$(dump_and_find "ALLOW")
      [ -n "$C" ] && { adb_e shell input tap $C; break; }
      sleep 2
    done
    sleep 6
  fi
fi
# wait for the fixture to appear in the granted folder list
for i in $(seq 10); do
  C=$(dump_and_find "e2e-tonesrc.m4a"); [ -n "$C" ] && break
  sleep 2
done
taptext "e2e-tonesrc.m4a"
for i in $(seq 15); do started && break; sleep 2; done
started || { echo "e2e: FAIL — playback never started" >&2; exit 1; }
# SystemUI immersive-education overlay ("Viewing full screen … Got it")
# shows once and sits on top of everything — dismiss it if present.
C=$(dump_and_find "Got it")
[ -n "$C" ] && { vol_diag "dismissing immersive overlay"; adb_e shell input tap $C; sleep 2; }

# baseline: per-file gain unset -> app default 0
L1=$(wsize)
wait_captured "$L1" 30 || { echo "e2e: FAIL — capture stalled" >&2; exit 1; }
R1=$(regime_rms "$(wsize)")
[ "$(python3 -c "print(1 if $R1 > 1 else 0)")" = "1" ] || {
    echo "e2e: FAIL — captured audio silent while video should play" >&2; exit 1
}
vol_diag "preamp 0: rms $R1"
e2e_screenshot 01-baseline

# expand the Preamp row. Single tap TOGGLES the OSD, so if the pill is not
# visible, tap center again (it was hidden) and re-dump.
find_prepill() {
  for i in 1 2 3; do
    adb_e shell input tap 540 1000
    sleep 2
    C=$(dump_and_find "Preamp")
    [ -n "$C" ] && { echo "$C"; return 0; }
  done
  return 1
}
C=$(find_prepill) || { echo "e2e: FAIL — Preamp pill not found (OSD toggle race)" >&2; exit 1; }
adb_e shell input tap $C
sleep 3

# gain slider = first SeekBar AFTER the Preamp label in the dump
adb_e shell input tap 540 1000
sleep 2
adb_e shell rm -f /data/local/tmp/u05.xml
sleep 1
adb_e shell uiautomator dump /data/local/tmp/u05.xml >/dev/null 2>&1
adb_e shell cat /data/local/tmp/u05.xml > /tmp/u05m.xml 2>/dev/null
read SX SY <<< "$(python3 - <<'PY'
import re
txt = open("/tmp/u05m.xml", errors="replace").read()
bars = list(re.finditer(r'class="android.widget.SeekBar"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', txt))
label = txt.find("Preamp")
pick = None
for m in bars:
    if m.start() > label:
        pick = m
        break
if pick is None and bars:
    pick = bars[-1]
left, top, right, bot = map(int, pick.groups())
print(left + int((right-left)*0.4), (top+bot)//2)
PY
)"
adb_e shell input tap $SX $SY
sleep 3

# read the dialed value from the label
adb_e shell input tap 540 1000
sleep 2
adb_e shell rm -f /data/local/tmp/u05.xml
sleep 1
adb_e shell uiautomator dump /data/local/tmp/u05.xml >/dev/null 2>&1
DIALED=$(adb_e shell cat /data/local/tmp/u05.xml | python3 -c "
import re, sys
m = re.search(r'(-?\d+) dB', sys.stdin.read())
print(m.group(1) if m else 'none')")
[ "$DIALED" != "none" ] || { echo "e2e: FAIL — gain label not found" >&2; exit 1; }
vol_diag "movie_player slider dialed: $DIALED dB"
okd=$(python3 -c "print(1 if abs($DIALED + 5) <= 1.5 else 0)")
[ "$okd" = "1" ] || { echo "e2e: FAIL — wanted ≈-5, slider landed at $DIALED" >&2; exit 1; }
L2=$(wsize)
wait_captured "$L2" 30 || { echo "e2e: FAIL — capture stalled" >&2; exit 1; }
R2=$(regime_rms "$(wsize)")
D_MP=$(python3 -c "import math; print(f'{20*math.log10($R1/$R2):.2f}')")
vol_diag "movie_player at ${DIALED} dB: rms $R2 (delta ${D_MP} dB)"
e2e_screenshot 02-gain-applied

# assert against the audio_preamp benchmark (≈1 dB per unit)
EXP=$(python3 -c "print(-float('$DIALED'))")
ok=$(python3 -c "print(1 if abs($D_MP - $EXP) <= 2.0 else 0)")
[ "$ok" = "1" ] || {
    echo "e2e: FAIL — ${DIALED} dB dial changed captured output ${D_MP} dB (expected ${EXP} ±2)" >&2
    exit 1
}

# restore 0 (slider center), verify loudness back
read SX SY <<< "$(python3 - <<'PY'
import re
txt = open("/tmp/u05m.xml", errors="replace").read()
bars = list(re.finditer(r'class="android.widget.SeekBar"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', txt))
label = txt.find("Preamp")
pick = None
for m in bars:
    if m.start() > label:
        pick = m
        break
if pick is None and bars:
    pick = bars[-1]
left, top, right, bot = map(int, pick.groups())
print(left + (right-left)//2, (top+bot)//2)
PY
)"
adb_e shell input tap $SX $SY
sleep 2
L3=$(wsize)
wait_captured "$L3" 30 || { echo "e2e: FAIL — capture stalled" >&2; exit 1; }
R3=$(regime_rms "$(wsize)")
BACK=$(python3 -c "import math; print(f'{abs(20*math.log10($R1/$R3)):.2f}')")
okr=$(python3 -c "print(1 if float('$BACK') <= 2.0 else 0)")
[ "$okr" = "1" ] || { echo "e2e: FAIL — restoring 0 did not recover loudness (|delta| ${BACK} dB)" >&2; exit 1; }
e2e_screenshot 03-restored
vol_diag "PASS — ${DIALED} dB dial attenuated captured output ${D_MP} dB (benchmark ≈1 dB/unit); restore |delta| ${BACK} dB"

#!/usr/bin/env bash
# movie_player speed-adjust-matrix — Phase-0 reproduction matrix for the
# RESIDUAL adjustment crackle reported on-device with v111.
#
# Runs every speed-adjustment interaction pattern against a wav-backend AVD
# and captures the real audio output for the whole pass:
#   control-1x        no-touch playback at 1x
#   control-1.5x      no-touch playback after dragging to ~1.5x
#   hold-jitter       tap+swipe+hold with ±1.5px jitter (v111 hold case)
#   fine              slow ±0.023x back-and-forth corrections over ~7s
#   slow-ramp         1x -> 2x over 8s, settle, 2x -> 1x over 8s
#   fast-ramp         1x -> 2x in 0.6s, settle, 2x -> 1x in 0.6s
#   reversals         commit to ~1.28x then ±0.185x reversals every 400ms
#   slider-fine       OSD speed slider, fine back-and-forth (0.05x steps)
#   slider-taps       discrete slider taps (~0.1x jumps)
#
# The capture self-segments: each scenario is bracketed by silence (app
# relaunch) and/or flat-1x launch windows, and the applied-speed pattern in
# the wav identifies the scenario. crackle_metric.py reports pops/s per
# region; logcat SpeedSwipe lines give the per-scenario playbackParameters
# write count and inter-write timing.
#
# RUNS=2 passes over the whole matrix. Results land in $E2E_OUT.
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"
PKG="${E2E_PKG:?}"
WAV=${WAV:-/tmp/emuaudio-movie-crackle.wav}
RUNS=${RUNS:-2}
MT_SH="CLASSPATH=/data/local/tmp/mtinject.dex app_process /system/bin MT"
X=540; Y=1000

diag() { echo "[matrix] $*"; }

[ -f "$WAV" ] || {
    echo "e2e: FAIL — $WAV missing; boot the emulator with QEMU_AUDIO_DRV=wav (see 05-volume.sh header)" >&2
    exit 1
}

wsize() { stat -c %s "$WAV"; }
started() { adb_e shell dumpsys audio 2>/dev/null | grep -q "state:started"; }
# The QEMU wav sink occasionally stalls (guest keeps playing, file stops
# growing). Restart audioserver when growth halts; if that pauses playback,
# restart the app + fixture so the scenario continues.
ensure_audio_flow() {
  adb_e shell "killall audioserver" >/dev/null 2>&1 || true
  sleep 6
  if ! started; then
    adb_e shell am force-stop "$PKG" 2>/dev/null || true
    e2e_launch "$PKG/.MainActivity" 2>/dev/null || e2e_launch "$PKG"
    sleep 4
    taptext "e2e-tonesrc.m4a"
    for i in $(seq 10); do started && break; sleep 2; done
  fi
}
wait_captured() {
  local need=$(( $(stat -c %s "$WAV") + $2 * 176400 ))
  local last cur tries=0 kicks=0
  last=$(stat -c %s "$WAV")
  while true; do
    cur=$(stat -c %s "$WAV")
    [ "$cur" -ge "$need" ] && return 0
    if [ "$cur" = "$last" ]; then
      tries=$((tries + 1))
      if [ "$tries" -ge 5 ]; then
        kicks=$((kicks + 1))
        if [ "$kicks" -ge 3 ]; then
          echo "e2e: FAIL — wav sink stalled 3x consecutively; aborting (reboot emulator and re-run this pass)" >&2
          exit 2
        fi
        diag "capture stalled — restarting audioserver (kick $kicks)"
        ensure_audio_flow
        tries=0
      fi
    else
      tries=0
      kicks=0
      last=$cur
    fi
    sleep 3
  done
}
dump_and_find() { # EXACT-then-SUBSTRING — center "x y" or empty
  # While playback runs the a11y tree never fully idles and uiautomator
  # sometimes returns a PARTIAL tree (container nodes only, ~5KB). Retry
  # until the dump looks complete (has the app title) before giving up.
  local i out
  for i in 1 2 3 4; do
    adb_e shell rm -f /data/local/tmp/u05.xml >/dev/null 2>&1 || true
    sleep 1
    adb_e shell uiautomator dump /data/local/tmp/u05.xml >/dev/null 2>&1 || true
    out=$(adb_e shell cat /data/local/tmp/u05.xml 2>/dev/null || true)
    if [ "${#out}" -gt 8000 ] && printf '%s' "$out" | grep -q "Movie Player"; then
      printf '%s' "$out" > /tmp/u05m.xml
      break
    fi
    [ "$i" = "4" ] && printf '%s' "$out" > /tmp/u05m.xml
    sleep 2
  done
  python3 - "$1" <<'PY'
import re, sys
try:
    txt = open("/tmp/u05m.xml", errors="replace").read()
except OSError:
    sys.exit(0)
nodes = []
for m in re.finditer(r'<node [^>]*>', txt):
    tag = m.group(0)
    tm = re.search(r'text="([^"]*)"', tag)
    dm = re.search(r'content-desc="([^"]*)"', tag)
    bm = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', tag)
    if not (tm and bm):
        continue
    t = tm.group(1)
    d = dm.group(1) if dm else ""
    nodes.append((t, d, (int(bm.group(1))+int(bm.group(3)))//2, (int(bm.group(2))+int(bm.group(4)))//2))
target = sys.argv[1]
for t, d, x, y in nodes:
    if target in (t, d):
        print(x, y); sys.exit(0)
for t, d, x, y in nodes:
    if target in t or target in d:
        print(x, y); sys.exit(0)
PY
}
taptext() { C=$(dump_and_find "$1"); echo "tap '$1' -> $C"; [ -n "$C" ] && adb_e shell input tap $C || true; sleep 2; }

# slider geometry: class android.widget.SeekBar bounds (Compose Slider);
# same partial-dump retry as dump_and_find (playback keeps the tree busy)
slider_geom() {
  local i
  for i in 1 2 3 4; do
    adb_e shell rm -f /data/local/tmp/u05.xml >/dev/null 2>&1 || true
    adb_e shell uiautomator dump /data/local/tmp/u05.xml >/dev/null 2>&1 || true
    adb_e shell cat /data/local/tmp/u05.xml > /tmp/u05m.xml 2>/dev/null || true
    if [ "$(wc -c < /tmp/u05m.xml 2>/dev/null || echo 0)" -gt 8000 ] && grep -q "Movie Player" /tmp/u05m.xml 2>/dev/null; then
      break
    fi
    sleep 2
  done
  python3 - <<'PY'
import re
try:
    txt = open("/tmp/u05m.xml", errors="replace").read()
except OSError:
    sys.exit(0)
for m in re.finditer(r'<node [^>]*class="android\.widget\.SeekBar"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', txt):
    x1, y1, x2, y2 = map(int, m.groups())
    print((x1 + x2) // 2, (y1 + y2) // 2, (x2 - x1))
    break
PY
}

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

adb_e shell cmd connectivity airplane-mode enable >/dev/null 2>&1 || true
# keep the screen on for the whole pass: a sleeping screen breaks uiautomator
# dumps (empty taps) and stalls playback-driven captures
adb_e shell svc power stayon true >/dev/null 2>&1 || true
adb_e shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1 || true
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
adb_e shell mkdir -p /sdcard/sync/vids
adb_e push "$(dirname "${BASH_SOURCE[0]}")/assets/e2e-tonesrc.m4a" /sdcard/sync/vids/e2e-tonesrc.m4a >/dev/null

writes_for_window() { # prints "count first_last_interval"
  adb_e logcat -d -s SpeedSwipe > /tmp/matrix-logcat.txt 2>/dev/null || true
  local n ts prev min big
  n=$(grep -c "apply=" /tmp/matrix-logcat.txt || true)
  # inter-write intervals in ms from logcat timestamps
  min=""
  big=""
  if [ "$n" -ge 2 ]; then
    min=$(grep "apply=" /tmp/matrix-logcat.txt | awk '{print $2}' | python3 -c '
import sys
ts = []
for line in sys.stdin:
    h, m, s = line.split(":")
    ts.append((int(h)*3600 + int(m)*60 + float(s)) * 1000)
ivals = [b - a for a, b in zip(ts, ts[1:])]
ivals = [i for i in ivals if i > 0]
ivals.sort()
print(f"{ivals[len(ivals)//2]:.0f} {ivals[0]:.0f} {ivals[-1]:.0f}" if ivals else "0 0 0")')
  fi
  echo "$n $min"
}

# one scenario: fresh 1x launch, gesture, capture, report
run_scenario() { # NAME GESTURE_CMDS(settle_after_s)
  local name="$1"; shift
  diag "--- scenario $name (pass $PASS) ---"
  adb_e shell "run-as $PKG sh -c 'rm -f shared_prefs/movie_positions.xml shared_prefs/movie_recents.xml'" >/dev/null 2>&1 || true
  adb_e shell am force-stop "$PKG"
  e2e_launch "$PKG/.MainActivity" 2>/dev/null || e2e_launch "$PKG"
  sleep 4
  # recents were wiped, so the app opens on the Recent tab's empty hero —
  # navigate to the granted folder via the Folders tab
  if ! dump_and_find "e2e-tonesrc.m4a" | grep -q .; then
    taptext "Folders"
    if ! dump_and_find "e2e-tonesrc.m4a" | grep -q .; then
      taptext "vids"
    fi
  fi
  taptext "e2e-tonesrc.m4a"
  for i in $(seq 15); do started && break; sleep 2; done
  started || { echo "e2e: FAIL — playback never started ($name)" >&2; exit 1; }
  sleep 5   # settle at 1x (also the per-scenario control window)
  adb_e logcat -c 2>/dev/null || true
  eval "$@"
  local w=$(wsize)
  wait_captured "$w" 30 || { echo "e2e: FAIL — capture stalled ($name)" >&2; exit 1; }
  local wr
  wr=$(writes_for_window)
  echo "RESULT pass=$PASS scenario=$name writes=$(echo $wr | cut -d' ' -f1) intervals_ms(med_min_max)=$(echo $wr | cut -d' ' -f2)"
}

for PASS in $(seq 1 "$RUNS"); do
  # fresh app state once per pass
  adb_e shell "run-as $PKG sh -c 'rm -f shared_prefs/movie_positions.xml shared_prefs/movie_recents.xml'" >/dev/null 2>&1 || true

  want() { # NAME — scenario subset selector (SCENARIOS env, space-separated,
    # empty = all) so long matrices can be split across emulator boots
    case " $SCENARIOS " in
      *" $1 "*) return 0 ;;
      " all ") return 0 ;;
      *) [ -z "${SCENARIOS:-}" ] && return 0 ;;
    esac
    return 1
  }

  if want control-1x; then run_scenario "control-1x" '
    sleep 10   # pure no-touch playback at 1x
  '
  fi

  if want control-1.5x; then run_scenario "control-1.5x" '
    adb_e shell "$MT_SH tapswipe 162 $Y 486 0 150 900"
    sleep 4    # pill gone (now ~1.45x)
    sleep 10   # no-touch playback at 1.45x
  '
  fi

  if want hold-jitter; then run_scenario "hold-jitter" '
    adb_e shell "$MT_SH holdjitter $X $Y 250 80 6000 1.5"
    sleep 4
  '
  fi

  if want fine; then run_scenario "fine" '
    adb_e shell "$MT_SH oscdrag $X $Y 100 25 10 700"
    sleep 4
  '
  fi

  if want slow-ramp; then run_scenario "slow-ramp" '
    adb_e shell "$MT_SH tapswipe 54 $Y 972 0 150 8000"
    sleep 4
    adb_e shell "$MT_SH tapswipe 1026 $Y -972 0 150 8000"
    sleep 4
  '
  fi

  if want fast-ramp; then run_scenario "fast-ramp" '
    adb_e shell "$MT_SH tapswipe 54 $Y 972 0 150 600"
    sleep 4
    adb_e shell "$MT_SH tapswipe 1026 $Y -972 0 150 600"
    sleep 4
  '
  fi

  if want reversals; then run_scenario "reversals" '
    adb_e shell "$MT_SH oscdrag $X $Y 300 200 8 400"
    sleep 4
  '
  fi

recover_ui() { # SystemUI ANR storms leave Compose's a11y bridge hollow
  # (dumps return container-only trees). Restart SystemUI, then the app,
  # then navigate back into the fixture.
  diag "recovering UI: restarting SystemUI + app"
  adb_e shell "killall com.android.systemui" >/dev/null 2>&1 || true
  sleep 12
  adb_e shell am force-stop "$PKG"
  sleep 2
  e2e_launch "$PKG/.MainActivity" 2>/dev/null || e2e_launch "$PKG"
  sleep 5
  if ! dump_and_find "e2e-tonesrc.m4a" | grep -q .; then
    taptext "Folders"
    dump_and_find "e2e-tonesrc.m4a" | grep -q . || taptext "vids"
  fi
  taptext "e2e-tonesrc.m4a"
  for i in $(seq 10); do started && break; sleep 2; done
  sleep 3
}

show_speed_slider() { # ensures controls open + Speed chip tapped to expand
  local i c
  for i in 1 2 3; do
    c=$(dump_and_find "Speed")
    if [ -n "$c" ]; then
      adb_e shell input tap $c
      sleep 2
      echo "speed chip found (try $i): $c"
      return 0
    fi
    echo "speed chip not found (try $i) — toggling controls"
    adb_e shell input tap $(( X )) 1700
    sleep 2
    [ "$i" = "2" ] && recover_ui
  done
  return 1
}

  if want slider-fine; then run_scenario "slider-fine" '
    if show_speed_slider; then
      G=$(slider_geom); echo "slider: $G"
      SX=$(echo $G | cut -d" " -f1); SY=$(echo $G | cut -d" " -f2); SW=$(echo $G | cut -d" " -f3)
      if [ -n "$SX" ] && [ "$SW" -gt 0 ] 2>/dev/null; then
        # amp = ~4% of track (a few 0.05x steps) back-and-forth
        AMP=$((SW * 4 / 100)); [ "$AMP" -lt 15 ] && AMP=15
        adb_e shell "$MT_SH trackdrag $SX $SY $AMP 10 600"
      else
        echo "slider geometry missing — skipping gesture"
      fi
    else
      echo "speed chip never found — skipping gesture"
    fi
    sleep 4
  '
  fi

  if want slider-taps; then run_scenario "slider-taps" '
    if show_speed_slider; then
      G=$(slider_geom); SX=$(echo $G | cut -d" " -f1); SY=$(echo $G | cut -d" " -f2); SW=$(echo $G | cut -d" " -f3)
      if [ -n "$SX" ] && [ "$SW" -gt 0 ] 2>/dev/null; then
        # 6 discrete taps walking the track (each ~0.05-0.1x step)
        for fx in 30 40 50 60 70 60; do
          TX=$((SX - SW / 2 + SW * fx / 100))
          adb_e shell input tap $TX $SY
          sleep 2
        done
      else
        echo "slider geometry missing — skipping gesture"
      fi
    else
      echo "speed chip never found — skipping gesture"
    fi
    sleep 4
  '
  fi
done

diag "capture complete; analyzing regions"
python3 "$(dirname "${BASH_SOURCE[0]}")/crackle_metric.py" "$WAV" 0 | head -60
diag "PASS"

#!/usr/bin/env python3
"""Crackle detector + applied-speed timeline for movie_player e2e wav captures.

Input: the emulator's QEMU wav backend capture (44-byte header, s16le stereo
44.1kHz), optionally sliced, and the logcat dump of SpeedSwipe debug lines.

The fixture is a 440 Hz sine, so at playback speed s the captured pitch is
440*s Hz. The wav is self-describing: the measured instantaneous frequency
IS the applied-speed timeline, aligned in wav time with zero knowledge of
the capture's wall-clock lag.

Metric definitions
------------------
pop    : a sample where |x[n]-x[n-1]| exceeds POP_K (8x) the LOCAL median
         |delta| (1 s window, so the threshold scales with playback speed)
         and also POP_FLOOR (40, ~-64 dBFS; rejects silence boundaries and
         quantization dither).
pops/s : pops per second over the analyzed span.
glitch : sum over samples of min(|delta|/local_median, POP_K) per second —
         burst energy, complementary to the pop count.
speed  : zero-crossing rate per 100 ms -> Hz -> implied speed (Hz/440).
         The emulator clock runs ~2% slow, so 1x reads ~0.98 — a constant
         bias that does not affect pop detection.

Validation anchors (see speed-adjust-matrix.sh):
  control (no gesture)       -> ~0 pops, flat speed plateau
  pre-v111 hold with jitter  -> sustained tens of pops/s (known bad)
  v111 hold with jitter      -> ~0 pops
"""
import struct
import statistics
import sys

SEC = 44100
FRAME_BYTES = 4  # stereo s16le


def load_span(path, start_sec=0.0, end_sec=None):
    import os
    total = os.path.getsize(path) - 44
    total_frames = total // FRAME_BYTES
    a = max(0, int(start_sec * SEC))
    b = total_frames if end_sec is None else min(total_frames, int(end_sec * SEC))
    span_frames = b - a
    left = [0] * span_frames
    with open(path, "rb") as f:
        f.seek(44 + a * FRAME_BYTES)
        chunk = 1 << 20
        pos = 0
        while pos < span_frames:
            n = min(chunk // FRAME_BYTES, span_frames - pos)
            d = f.read(n * FRAME_BYTES)
            d = d[: len(d) // FRAME_BYTES * FRAME_BYTES]
            smp = struct.unpack(f"<{len(d) // 2}h", d)
            left[pos: pos + len(smp) // 2] = smp[0::2]
            pos += len(smp) // 2
    return left


def analyze_span(left):
    """Bucket-wise pops/glitch + speed timeline for a mono sample list."""
    pops = 0
    pop_buckets = {}
    glitch = 0.0
    n_buckets = max(1, len(left) // SEC)
    for b in range(n_buckets):
        seg = left[b * SEC:(b + 1) * SEC]
        if len(seg) < 2:
            continue
        deltas = [abs(seg[i + 1] - seg[i]) for i in range(len(seg) - 1)]
        med = statistics.median(deltas)
        med = max(med, 1)
        cnt = 0
        for dv in deltas:
            if dv <= 40:
                continue
            r = dv / med
            if r > 8.0:
                cnt += 1
            glitch += min(r, 8.0)
        if cnt:
            pop_buckets[b] = cnt
            pops += cnt
    # speed timeline: zero crossings per 100 ms + window RMS (silence marker
    # for app-relaunch gaps)
    timeline = []
    w = SEC // 10
    for i in range(0, len(left) - w, w):
        seg = left[i: i + w]
        zc = sum(1 for j in range(1, len(seg)) if seg[j - 1] < 0 <= seg[j])
        hz = zc * 10.0
        rms = (sum(v * v for v in seg) / len(seg)) ** 0.5
        timeline.append(((i / SEC), hz / 440.0, rms))
    return pops, pop_buckets, glitch, timeline


def segments(timeline, flat_secs=8.0, tol=0.05):
    """Split the timeline into activity regions separated by flat ~1x runs
    or silence (app-relaunch gaps). Returns [(start_s, end_s, kind)] with
    kind in 'flat' / 'silent' / 'active'. Silence = RMS below 25% of the
    capture's median RMS (captures vary in level with media volume)."""
    import statistics
    rms_all = [r[2] for r in timeline]
    med_rms = statistics.median(rms_all) if rms_all else 1000
    silent_thr = max(med_rms * 0.25, 1.0)
    regions = []
    cur_start = 0.0
    flat_run = 0.0
    silent_run = 0.0
    for i in range(1, len(timeline)):
        t, sp, rms = timeline[i]
        _, prev, _ = timeline[i - 1]
        if rms < silent_thr:
            silent_run += 0.1
            flat_run = 0.0
        elif abs(sp - 1.0) <= tol and abs(sp - prev) <= 0.02:
            flat_run += 0.1
            silent_run = 0.0
        else:
            flat_run = 0.0
            silent_run = 0.0
        if silent_run >= 2.0:
            if t - silent_run - cur_start > 1.0:
                regions.append((cur_start, t - silent_run, "active"))
            regions.append((t - silent_run, t, "silent"))
            cur_start = t
            silent_run = 0.0
        elif flat_run >= flat_secs:
            if t - flat_run - cur_start > 1.0:
                regions.append((cur_start, t - flat_run, "active"))
            regions.append((t - flat_run, t, "flat"))
            cur_start = t
            flat_run = 0.0
    end = timeline[-1][0] if timeline else 0.0
    if end - cur_start > 1.0:
        regions.append((cur_start, end, "active"))
    return regions


def region_stats(left, t0, t1):
    span = left[int(t0 * SEC): int(t1 * SEC)]
    pops, buckets, glitch, tl = analyze_span(span)
    speeds = [row[1] for row in tl]
    return {
        "pops": pops,
        "pops_per_sec": pops / max(0.001, t1 - t0),
        "glitch_per_sec": glitch / max(0.001, t1 - t0),
        "buckets": {round(b, 1): c for b, c in sorted(buckets.items())},
        "heavy_buckets": {round(b, 1): c for b, c in buckets.items() if c >= 3},
        "speed_min": min(speeds) if speeds else 0,
        "speed_max": max(speeds) if speeds else 0,
    }


if __name__ == "__main__":
    path = sys.argv[1]
    start = float(sys.argv[2]) if len(sys.argv) > 2 else 0.0
    end = float(sys.argv[3]) if len(sys.argv) > 3 else None
    left = load_span(path, start, end)
    pops, buckets, glitch, tl = analyze_span(left)
    dur = len(left) / SEC
    print(f"span: {start:.0f}s +{dur:.0f}s")
    print(f"pops/s: {pops / max(0.001, dur):.2f}  total={pops}")
    print(f"glitch/s: {glitch / max(0.001, dur):.1f}")
    heavy = {round(start + b, 1): c for b, c in sorted(buckets.items()) if c >= 3}
    print(f"buckets with >=3 pops: {heavy if heavy else 'none'}")
    # compress timeline to plateaus for readability
    plateaus = []
    last = None
    for row in tl:
        t, s = row[0], row[1]
        if last is None or abs(s - last) >= 0.03:
            plateaus.append((round(t, 1), round(s, 2)))
            last = s
    print(f"speed plateaus: {plateaus[:30]}")
    for (t0, t1, kind) in segments(tl):
        if kind == "active":
            st = region_stats(left, t0, t1)
            print(
                f"region {t0:7.1f}-{t1:7.1f}s active pops/s={st['pops_per_sec']:6.2f} "
                f"glitch/s={st['glitch_per_sec']:7.1f} speed=[{st['speed_min']:.2f}..{st['speed_max']:.2f}] "
                f"heavy={st['heavy_buckets'] if st['heavy_buckets'] else '-'}"
            )
            if st["buckets"]:
                print(f"           pops@sec: {st['buckets']}")

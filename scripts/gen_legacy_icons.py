#!/usr/bin/env python3
"""Generate the legacy launcher icon PNGs from the adaptive icon sources.

The adaptive icon (mipmap-anydpi-v26) needs plain PNG fallbacks for
API 24/25 launchers: mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/
ic_launcher.png and ic_launcher_round.png. This script renders them
from the same sources the adaptive icon uses:

  - background: res/values/colors.xml  -> ic_launcher_background
  - foreground: res/drawable/ic_launcher_foreground.xml (vector)

The legacy PNG shows the full 108x108 viewport composition at native
scale (background full-bleed, glyph where the vector draws it), the
same composition a masked launcher shows on API 26+. Nothing is
zoomed or cropped, so the glyph sits in the launcher's central safe
zone exactly as designed. The round icon is the same render clipped
to the inscribed circle.

Pure stdlib (xml, math, zlib, struct). Deterministic: same inputs ->
byte-identical PNGs. Run from the repo root:

    python3 scripts/gen_legacy_icons.py

Android pathData support: MmLlHhVvAaCcSsQqTtZz. Arcs and Bézier
curves are flattened (<= 22.5 degrees per segment). Fill rule is
nonzero winding, matching VectorDrawable. Fill colors must be opaque
(#RRGGBB or opaque #AARRGGBB); translucent fills would need true
per-pixel compositing, which this renderer does not attempt.
"""

import math
import re
import struct
import sys
import xml.etree.ElementTree as ET
import zlib
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
RES = ROOT / "app" / "src" / "main" / "res"

ANDROID_NS = "http://schemas.android.com/apk/res/android"

# Launcher icon density bucket -> pixel size (48dp baseline).
DENSITIES = {
    "mdpi": 48,
    "hdpi": 72,
    "xhdpi": 96,
    "xxhdpi": 144,
    "xxxhdpi": 192,
}

SUPERSAMPLE = 8  # hi-res render factor; box-filtered down for edge AA
ARC_STEP = math.radians(22.5)  # max angle per flattened arc segment
BEZIER_SEGMENTS = 24  # fixed subdivisions per cubic/quadratic segment


def a(attr: str, elem: ET.Element) -> str:
    return elem.get(f"{{{ANDROID_NS}}}{attr}")


def parse_color(s: str) -> tuple[int, int, int, int]:
    """#RRGGBB or #AARRGGBB -> (r, g, b, a)."""
    s = s.strip()
    if s.startswith("#"):
        s = s[1:]
    if len(s) == 6:
        r, g, b = (int(s[i : i + 2], 16) for i in (0, 2, 4))
        return r, g, b, 255
    if len(s) == 8:
        a_, r, g, b = (int(s[i : i + 2], 16) for i in (0, 2, 4, 6))
        return r, g, b, a_
    raise ValueError(f"unsupported color: {s!r}")


def read_background_color() -> tuple[int, int, int, int]:
    tree = ET.parse(RES / "values" / "colors.xml")
    for color in tree.getroot().findall("color"):
        if color.get("name") == "ic_launcher_background":
            return parse_color(color.text)
    raise SystemExit("ic_launcher_background not found in values/colors.xml")


def read_foreground_paths() -> tuple[float, float, list]:
    """(viewportWidth, viewportHeight, [(rgba, subpaths)...]) from the
    foreground vector. Each path entry is (rgba, [polygon...]) where a
    polygon is a list of (x, y) points."""
    tree = ET.parse(RES / "drawable" / "ic_launcher_foreground.xml")
    vector = tree.getroot()
    vw = float(a("viewportWidth", vector))
    vh = float(a("viewportHeight", vector))
    paths = []
    for path in vector.iter("path"):
        rgba = parse_color(a("fillColor", path))
        if rgba[3] != 255:
            raise SystemExit(f"opaque fills only, got {a('fillColor', path)}")
        poly = flatten_path_data(a("pathData", path))
        paths.append((rgba, poly))
    return vw, vh, paths


_NUM = re.compile(r"[+-]?(?:\d+\.?\d*|\.\d+)(?:[eE][+-]?\d+)?")


def tokenize_path_data(d: str):
    """Yield (command, [params...]) with implicit repeats collapsed."""
    tokens = re.findall(r"[MmLlHhVvAaCcSsQqTtZz]|" + _NUM.pattern, d)
    i = 0
    while i < len(tokens):
        t = tokens[i]
        if t.isalpha():
            cmd = t
            i += 1
        else:
            raise SystemExit(f"pathData must start with a command, got {t!r}")
        counts = {
            "M": 2, "m": 2, "L": 2, "l": 2, "H": 1, "h": 1, "V": 1, "v": 1,
            "A": 7, "a": 7, "C": 6, "c": 6, "S": 4, "s": 4, "Q": 4, "q": 4,
            "T": 2, "t": 2, "Z": 0, "z": 0,
        }
        n = counts[cmd]
        params = []
        while i < len(tokens) and not tokens[i].isalpha():
            params.append(float(tokens[i]))
            i += 1
        if n == 0:
            yield cmd, params
            continue
        if len(params) % n != 0:
            raise SystemExit(f"bad parameter count for {cmd}: {len(params)}")
        for k in range(0, len(params), n):
            yield cmd, params[k : k + n]


def arc_points(x1, y1, rx, ry, phi_deg, large_arc, sweep, x2, y2, out):
    """Flatten an elliptical arc (SVG endpoint parameterization) into
    line segments appended to out (excluding the start point)."""
    if x1 == x2 and y1 == y2:
        return
    rx, ry = abs(rx), abs(ry)
    if rx == 0 or ry == 0:
        out.append((x2, y2))
        return
    phi = math.radians(phi_deg)
    cosp, sinp = math.cos(phi), math.sin(phi)
    dx, dy = (x1 - x2) / 2.0, (y1 - y2) / 2.0
    x1p = cosp * dx + sinp * dy
    y1p = -sinp * dx + cosp * dy
    lam = (x1p / rx) ** 2 + (y1p / ry) ** 2
    if lam > 1:
        s = math.sqrt(lam)
        rx *= s
        ry *= s
    num = rx * rx * ry * ry - rx * rx * y1p * y1p - ry * ry * x1p * x1p
    den = rx * rx * y1p * y1p + ry * ry * x1p * x1p
    if den == 0:
        raise SystemExit("degenerate arc in pathData")
    factor = math.sqrt(max(0.0, num / den))
    if large_arc == sweep:
        factor = -factor
    cxp = factor * rx * y1p / ry
    cyp = -factor * ry * x1p / rx
    cx = cosp * cxp - sinp * cyp + (x1 + x2) / 2.0
    cy = sinp * cxp + cosp * cyp + (y1 + y2) / 2.0

    def angle(ux, uy, vx, vy):
        dot = ux * vx + uy * vy
        n = math.hypot(ux, uy) * math.hypot(vx, vy)
        theta = math.acos(max(-1.0, min(1.0, dot / n)))
        if ux * vy - uy * vx < 0:
            theta = -theta
        return theta

    th1 = angle(1.0, 0.0, (x1p - cxp) / rx, (y1p - cyp) / ry)
    dth = angle((x1p - cxp) / rx, (y1p - cyp) / ry,
                (-x1p - cxp) / rx, (-y1p - cyp) / ry)
    if not sweep and dth > 0:
        dth -= 2 * math.pi
    elif sweep and dth < 0:
        dth += 2 * math.pi
    steps = max(1, math.ceil(abs(dth) / ARC_STEP))
    for k in range(1, steps + 1):
        t = th1 + dth * k / steps
        px = cx + rx * math.cos(t) * cosp - ry * math.sin(t) * sinp
        py = cy + rx * math.cos(t) * sinp + ry * math.sin(t) * cosp
        out.append((px, py))


def cubic_points(p0, p1, p2, p3, out):
    for k in range(1, BEZIER_SEGMENTS + 1):
        t = k / BEZIER_SEGMENTS
        mt = 1 - t
        x = mt**3 * p0[0] + 3 * mt**2 * t * p1[0] + 3 * mt * t**2 * p2[0] + t**3 * p3[0]
        y = mt**3 * p0[1] + 3 * mt**2 * t * p1[1] + 3 * mt * t**2 * p2[1] + t**3 * p3[1]
        out.append((x, y))


def quad_points(p0, p1, p2, out):
    for k in range(1, BEZIER_SEGMENTS + 1):
        t = k / BEZIER_SEGMENTS
        mt = 1 - t
        x = mt**2 * p0[0] + 2 * mt * t * p1[0] + t**2 * p2[0]
        y = mt**2 * p0[1] + 2 * mt * t * p1[1] + t**2 * p2[1]
        out.append((x, y))


def flatten_path_data(d: str) -> list:
    """pathData -> list of closed polygons (list of points)."""
    polys = []
    cur = []
    x = y = 0.0
    sx = sy = 0.0
    last_c = last_q = None  # previous cubic/quadratic control points

    def emit(pt):
        cur.append(pt)

    def finish():
        nonlocal cur
        if len(cur) >= 3:
            polys.append(cur)
        cur = []

    for cmd, p in tokenize_path_data(d):
        rel = cmd.islower()
        c = cmd.lower()
        if c == "m":
            finish()
            x, y = (x + p[0], y + p[1]) if rel else (p[0], p[1])
            sx, sy = x, y
            cur.append((x, y))
            # implicit line-to pairs after the first coordinate pair
            for k in range(2, len(p), 2):
                dx_, dy_ = p[k], p[k + 1]
                x, y = (x + dx_, y + dy_) if rel else (dx_, dy_)
                emit((x, y))
        elif c == "l":
            for k in range(0, len(p), 2):
                dx_, dy_ = p[k], p[k + 1]
                x, y = (x + dx_, y + dy_) if rel else (dx_, dy_)
                emit((x, y))
        elif c == "h":
            for dx_ in p:
                x = x + dx_ if rel else dx_
                emit((x, y))
        elif c == "v":
            for dy_ in p:
                y = y + dy_ if rel else dy_
                emit((x, y))
        elif c == "a":
            for k in range(0, len(p), 7):
                rx, ry, rot, la, sw, dx_, dy_ = p[k : k + 7]
                nx, ny = (x + dx_, y + dy_) if rel else (dx_, dy_)
                arc_points(x, y, rx, ry, rot, int(la), int(sw), nx, ny, cur)
                x, y = nx, ny
        elif c == "c":
            for k in range(0, len(p), 6):
                if rel:
                    p1 = (x + p[k], y + p[k + 1])
                    p2 = (x + p[k + 2], y + p[k + 3])
                    p3 = (x + p[k + 4], y + p[k + 5])
                else:
                    p1, p2, p3 = (p[k], p[k + 1]), (p[k + 2], p[k + 3]), (p[k + 4], p[k + 5])
                last_c = p2
                cubic_points((x, y), p1, p2, p3, cur)
                x, y = p3
        elif c == "s":
            for k in range(0, len(p), 4):
                p1 = ((2 * x - last_c[0], 2 * y - last_c[1])
                      if last_c else (x, y))
                if rel:
                    p2 = (x + p[k], y + p[k + 1])
                    p3 = (x + p[k + 2], y + p[k + 3])
                else:
                    p2, p3 = (p[k], p[k + 1]), (p[k + 2], p[k + 3])
                last_c = p2
                cubic_points((x, y), p1, p2, p3, cur)
                x, y = p3
        elif c == "q":
            for k in range(0, len(p), 4):
                if rel:
                    p1 = (x + p[k], y + p[k + 1])
                    p2 = (x + p[k + 2], y + p[k + 3])
                else:
                    p1, p2 = (p[k], p[k + 1]), (p[k + 2], p[k + 3])
                last_q = p1
                quad_points((x, y), p1, p2, cur)
                x, y = p2
        elif c == "t":
            for k in range(0, len(p), 2):
                p1 = ((2 * x - last_q[0], 2 * y - last_q[1])
                      if last_q else (x, y))
                if rel:
                    p2 = (x + p[k], y + p[k + 1])
                else:
                    p2 = (p[k], p[k + 1])
                last_q = p1
                quad_points((x, y), p1, p2, cur)
                x, y = p2
        elif c == "z":
            cur.append((sx, sy))
            finish()
        if c not in ("c", "s"):
            last_c = None
        if c not in ("q", "t"):
            last_q = None
    finish()
    return polys


def render_hires(polys_by_color, vw, vh, w):
    """Compose the viewport at w x w hi-res pixels. Returns a palette
    (list of rgb tuples, palette[0] = background) and a per-row list of
    bytearray index maps (0 = background, i = palette[i])."""
    scale = w / vw
    palette = [polys_by_color[0][0]]  # background rgb first
    idx_maps = [bytearray(w) for _ in range(w)]
    for rgb, poly_list in polys_by_color[1:]:
        if rgb not in palette:
            palette.append(rgb)
        pi = palette.index(rgb)
        edges = []  # flattened list of all edges (x1,y1,x2,y2)
        for poly in poly_list:
            n = len(poly)
            for i in range(n):
                x1, y1 = poly[i]
                x2, y2 = poly[(i + 1) % n]
                edges.append((x1, y1, x2, y2))
        for row in range(w):
            yv = (row + 0.5) / scale
            crossings = []
            for x1, y1, x2, y2 in edges:
                if (y1 > yv) != (y2 > yv):
                    xi = x1 + (yv - y1) * (x2 - x1) / (y2 - y1)
                    crossings.append((xi, 1 if y2 > y1 else -1))
            if not crossings:
                continue
            crossings.sort()
            idx = idx_maps[row]
            wsum = 0
            prev_x = 0.0
            for xi, d in crossings:
                if wsum != 0:
                    a_img = prev_x * scale
                    b_img = xi * scale
                    i0 = max(0, math.ceil(a_img - 0.5))
                    i1 = min(w, math.ceil(b_img - 0.5))
                    for i in range(i0, i1):
                        idx[i] = pi
                wsum += d
                prev_x = xi
    return palette, idx_maps


def downsample(palette, idx_maps, size, round_mask):
    """Box-filter the hi-res index map to a size x size RGBA image.
    round_mask clips coverage to the inscribed circle."""
    s = SUPERSAMPLE
    w = size * s
    rows = []
    for oy in range(size):
        row_px = []
        for ox in range(size):
            counts = [0] * len(palette)
            inside = 0
            for sy in range(s):
                idx = idx_maps[oy * s + sy]
                base = ox * s
                for sx_ in range(s):
                    if round_mask:
                        px = ox * s + sx_ + 0.5 - w / 2
                        py = oy * s + sy + 0.5 - w / 2
                        if px * px + py * py > (w / 2) ** 2:
                            continue
                        inside += 1
                    counts[idx[base + sx_]] += 1
            if round_mask:
                n = inside
            else:
                n = s * s
            if n == 0:
                row_px.append((0, 0, 0, 0))
                continue
            r = g = b = 0
            for pi, cnt in enumerate(counts):
                if cnt:
                    pr, pg, pb = palette[pi]
                    r += pr * cnt
                    g += pg * cnt
                    b += pb * cnt
            alpha = round(255 * n / (s * s))
            row_px.append((round(r / n), round(g / n), round(b / n), alpha))
        rows.append(row_px)
    return rows


def write_png(path: Path, rows):
    h = len(rows)
    w = len(rows[0])
    raw = b"".join(
        b"\x00" + bytes(v for px in row for v in px) for row in rows
    )

    def chunk(tag: bytes, data: bytes) -> bytes:
        return (struct.pack(">I", len(data)) + tag + data
                + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF))

    ihdr = struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0)
    path.write_bytes(
        b"\x89PNG\r\n\x1a\n"
        + chunk(b"IHDR", ihdr)
        + chunk(b"IDAT", zlib.compress(raw, 9))
        + chunk(b"IEND", b"")
    )


def main() -> int:
    bg = read_background_color()
    vw, vh, paths = read_foreground_paths()
    polys_by_color = [(bg[0:3], [])] + [
        (rgba[0:3], polys) for rgba, polys in paths
    ]

    # Report glyph extent vs the launcher safe zone circle
    # (center 54,54, radius 31 in the 108 viewport).
    max_r = 0.0
    for _, poly_list in paths:
        for poly in poly_list:
            for px, py in poly:
                max_r = max(max_r, math.hypot(px - vw / 2, py - vh / 2))
    print(f"foreground: {len(paths)} path(s), glyph max radius "
          f"{max_r:.1f} of safe zone 31.0 (center {vw/2:.0f},{vh/2:.0f})")

    for density, size in DENSITIES.items():
        w = size * SUPERSAMPLE
        palette, idx_maps = render_hires(polys_by_color, vw, vh, w)
        out_dir = RES / f"mipmap-{density}"
        out_dir.mkdir(exist_ok=True)
        square = downsample(palette, idx_maps, size, round_mask=False)
        write_png(out_dir / "ic_launcher.png", square)
        rnd = downsample(palette, idx_maps, size, round_mask=True)
        write_png(out_dir / "ic_launcher_round.png", rnd)
        print(f"mipmap-{density}: ic_launcher.png ic_launcher_round.png "
              f"({size}x{size})")
    return 0


if __name__ == "__main__":
    sys.exit(main())

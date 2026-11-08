#!/usr/bin/env bash
# movie_player manual-rotate — the SYSTEM's manual rotate suggestion
# (the corner icon Android shows after you rotate the device with
# auto-rotate off), end to end over this app.
#
# Legs:
#   1. auto-rotate OFF: the player must request SCREEN_ORIENTATION_UNSPECIFIED.
#      LOCKED (the old behavior) is a fixed orientation request, which makes
#      the system suppress the suggestion entirely. Asserted via dumpsys.
#   2. auto-rotate OFF: rotating the device must NOT auto-rotate the app
#      (display rotation holds across several emu rotates).
#   3. API >= 36 image only: the system rotate icon appears over the
#      immersive player and tapping it rotates the app once, like any other
#      app. Then auto-rotate ON still follows the device sensor (FULL_SENSOR
#      behavior from the first rotation commit is kept).
#
# The icon leg needs an android-36 google_apis AVD: the android-35
# google_apis image never renders the suggestion for ANY app (launcher and
# Settings get nothing either — its sensor-proposal pipeline is inert; see
# apps/android/learnings/rotate-suggestion-avd-image.md). One-time setup on
# tp (ANDROID_AVD_HOME=/tmp/android-user-home/avd):
#   avdmanager create avd --name forge-test-movie_player-36 --device pixel_6 \
#     --package 'system-images;android-36;google_apis;x86_64'
# then run this scenario on it:
#   scripts/bin/android-e2e movie_player manual-rotate --avd forge-test-movie_player-36
# On the default (android-35) AVD the scenario still covers legs 1-2 and 4
# and skips the icon leg, so the plain suite stays green.
#
# The suggestion button auto-hides 5s after each rotation proposal
# (RotationButtonController#computeRotationProposalTimeout), so the
# detect-tap loop captures and taps within ~3s of each emu rotate. The
# button is not exposed to uiautomator (the a11y tree never contains it),
# so visibility is asserted by pixel analysis of raw screencap frames: the
# button's white glyph is the only near-white content in the bottom-left
# band while the player OSD is hidden.
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

PKG="${E2E_PKG:?}"
TAP_Y=1000          # mid-screen video: taps here toggle/aim at the video
VID=/sdcard/sync/vids/e2e-testsrc.mp4
ASSET="$(dirname "${BASH_SOURCE[0]}")/assets/e2e-testsrc.mp4"

adb_e shell cmd connectivity airplane-mode enable >/dev/null 2>&1 || true
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true

# --- helpers --------------------------------------------------------------

screen_w() { adb_e shell wm size | grep -oE '[0-9]+' | head -1; }
screen_h() { adb_e shell wm size | grep -oE '[0-9]+' | tail -1; }
rotation() { adb_e shell "dumpsys window displays | grep -m1 mCurrentRotation" | grep -oE 'ROTATION_[0-9]+'; }
fail() { echo "FAIL: $*" >&2; exit 1; }

node_exact() { # EXACT_TEXT — prints "x y" (find + tap from ONE dump)
    e2e_dump | E2E_TARGET="$1" python3 -c '
import os, re, sys
xml = sys.stdin.read(); target = os.environ["E2E_TARGET"]
for node in re.finditer(r"<node [^>]*>", xml):
    tag = node.group(0)
    tm = re.search(r"text=\"([^\"]*)\"", tag)
    dm = re.search(r"content-desc=\"([^\"]*)\"", tag)
    if target not in (tm and tm.group(1), dm and dm.group(1)): continue
    bm = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", tag)
    if not bm: continue
    x1,y1,x2,y2 = map(int, bm.groups()); print((x1+x2)//2,(y1+y2)//2); sys.exit(0)
sys.exit(1)'
}
tap_exact() { local c; c=$(node_exact "$1") && adb_e shell input tap $c; }
scroll_to() { # TEXT — swipe up until tappable
    local n=0
    while [ $n -lt 8 ]; do
        tap_exact "$1" && return 0
        adb_e shell input swipe 540 1800 540 600 400
        sleep 1.5
        n=$((n+1))
    done
    tap_exact "$1"
}

# Count near-white pixels in the rotate-suggestion glyph band (bottom-left,
# above the gesture inset) from a raw screencap. Pure stdlib; seeks straight
# into the raw RGBA frame, no PNG decode. The raw header is 16 bytes on API
# 36 (w,h,format,colorspace); detect the offset so older headers also work.
glyph_whites() { # RAW_FILE W H
    adb_e exec-out screencap > "$1" 2>/dev/null
    python3 - "$1" "$2" "$3" <<'PY'
import struct, sys
path, W, H = sys.argv[1], int(sys.argv[2]), int(sys.argv[3])
d = open(path, "rb").read()
# screencap raw = (w, h, format[, colorspace]) header then RGBA pixels.
# Locate the (W, H) pair and derive the pixel offset from the total length
# rather than assuming a fixed header size.
data_off = None
for o in (0, 4, 8, 12, 16):
    if o + 8 <= len(d) and struct.unpack("<II", d[o:o+8]) == (W, H):
        for hdr in (12, 16):
            if o + hdr + W * H * 4 == len(d):
                data_off = o + hdr
                break
        break
if data_off is None:
    print("0"); sys.exit(0)
x1, x2 = 98, 150
y1, y2 = H - 138, H - 106
whites = 0
base = data_off + y1 * W * 4
rowbytes = (x2 - x1) * 4
for y in range(y1, y2):
    row = d[base + (x1) * 4: base + (x1) * 4 + rowbytes]
    for i in range(0, rowbytes, 4):
        if row[i] > 180 and row[i+1] > 180 and row[i+2] > 180:
            whites += 1
print(whites)
PY
}

# --- seed the video + open the player (idempotent across scenarios) -------

adb_e shell mkdir -p /sdcard/sync/vids
if ! adb_e shell "ls $VID" >/dev/null 2>&1; then
    adb_e push "$ASSET" "$VID" >/dev/null
fi

adb_e shell am force-stop "$PKG"
e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30

if ! e2e_text_on_screen "e2e-testsrc.mp4"; then
    tap_exact "Folders" || scroll_to "Folders"
    sleep 2
    if ! e2e_text_on_screen "e2e-testsrc.mp4"; then
        e2e_wait_text "Add folder" 15
        tap_exact "Add folder"
        sleep 2
        e2e_wait_text "USE THIS FOLDER" 20
        if ! e2e_text_on_screen "e2e-testsrc.mp4"; then
            sleep 2
            scroll_to "sync"
            sleep 1.5
            scroll_to "vids"
            sleep 1.5
            e2e_wait_text "e2e-testsrc.mp4" 15
        fi
        tap_exact "USE THIS FOLDER"
        e2e_wait_text "ALLOW" 10
        tap_exact "ALLOW"
        e2e_wait_text "e2e-testsrc.mp4" 20
    fi
fi
tap_exact "e2e-testsrc.mp4"
sleep 3
# settle: dismiss the first-run "Viewing full screen" hint if up
tap_exact "Got it" 2>/dev/null || true
sleep 1
# the player OSD auto-hides ~3s after open; bring it back so the filename
# assert has something to read
if ! e2e_text_on_screen "e2e-testsrc.mp4"; then
    adb_e shell input tap 540 $TAP_Y
    sleep 1.5
fi
e2e_text_on_screen "e2e-testsrc.mp4" || fail "video did not open in the player"
# and hide the controls again: the icon leg's pixel detector needs the
# bottom-left band free of player chrome
if e2e_text_on_screen "e2e-testsrc.mp4"; then
    adb_e shell input tap 540 $TAP_Y
    sleep 1.5
fi

# --- leg 1+2: auto-rotate OFF ---------------------------------------------

adb_e shell settings put system accelerometer_rotation 0
adb_e shell settings put system user_rotation 0
sleep 1

APP_ORIENT=$(adb_e shell "dumpsys window | grep -m1 mCurrentAppOrientation")
case "$APP_ORIENT" in
    *SCREEN_ORIENTATION_UNSPECIFIED*) : ;;
    *) fail "player app orientation with auto-rotate off is not UNSPECIFIED: '$APP_ORIENT' (fixed orientation suppresses the system rotate suggestion)" ;;
esac

BASE_ROT=$(rotation)
[ "$BASE_ROT" = "ROTATION_0" ] || fail "expected portrait start, got $BASE_ROT"
for i in 1 2; do
    adb_e emu rotate >/dev/null 2>&1
    sleep 2
    NOW=$(rotation)
    [ "$NOW" = "ROTATION_0" ] || fail "app auto-rotated with auto-rotate OFF (rotate $i -> $NOW)"
done
e2e_screenshot 01-locked-held

# --- leg 3: system rotate suggestion appears + rotates once (API >= 36) ---

SDK=$(adb_e shell getprop ro.build.version.sdk | tr -d '\r')
W=$(screen_w)
H=$(screen_h)
ICON_LEG=0
if [ "$SDK" -ge 36 ] && [ "$H" -ge 2200 ]; then
    ICON_LEG=1
    SEEN=0
    for i in 1 2 3 4 5 6; do
        adb_e emu rotate >/dev/null 2>&1
        sleep 1.2
        RAW="$E2E_OUT/icon-pose$i.rgba"
        W_=$(glyph_whites "$RAW" "$W" "$H")
        NOW=$(rotation)
        [ "$NOW" = "ROTATION_0" ] || fail "app auto-rotated with auto-rotate OFF (icon-leg pose $i -> $NOW)"
        echo "icon leg: pose $i glyphWhites=$W_"
        if [ "${W_:-0}" -ge 150 ]; then
            SEEN=1
            cp "$RAW" "$E2E_OUT/02-rotate-icon-visible.rgba"
            # convert the captured frame to PNG for the artifact/vision pass
            python3 - "$RAW" "$E2E_OUT/02-rotate-icon-visible.png" "$W" "$H" <<'PY'
import struct, sys, zlib
src, dst, W, H = sys.argv[1], sys.argv[2], int(sys.argv[3]), int(sys.argv[4])
d = open(src, "rb").read()
data_off = None
for o in (0, 4, 8, 12, 16):
    if o + 8 <= len(d) and struct.unpack("<II", d[o:o+8]) == (W, H):
        for hdr in (12, 16):
            if o + hdr + W * H * 4 == len(d):
                data_off = o + hdr
                break
        break
if data_off is None:
    sys.exit("no raw screencap header")
px = d[data_off:data_off + W * H * 4]
stride = W * 4
raw = b"".join(b"\x00" + px[y*stride:(y+1)*stride] for y in range(H))
def chunk(t, data):
    c = struct.pack(">I", len(data)) + t + data
    return c + struct.pack(">I", zlib.crc32(t + data) & 0xFFFFFFFF)
png = (b"\x89PNG\r\n\x1a\n"
       + chunk(b"IHDR", struct.pack(">IIBBBBB", W, H, 8, 6, 0, 0, 0))
       + chunk(b"IDAT", zlib.compress(raw, 6))
       + chunk(b"IEND", b""))
open(dst, "wb").write(png)
PY
            echo "icon leg: button visible -> tapping"
            adb_e shell input tap 121 "$((H - 156))"
            sleep 2.5
            NOW=$(rotation)
            [ "$NOW" != "ROTATION_0" ] || fail "tapping the system rotate suggestion did not rotate the app"
            e2e_screenshot 03-rotated-via-system-icon
            break
        fi
    done
    [ "$SEEN" = "1" ] || fail "system rotate suggestion never appeared over the player (6 poses tried)"
else
    echo "SKIP: icon leg needs an API >= 36 image (forge-test-movie_player-36) — the android-35 image never renders the suggestion for any app"
fi

# --- leg 4: auto-rotate ON still follows the device (FULL_SENSOR kept) ----

adb_e shell settings put system accelerometer_rotation 1
sleep 1.5
FOLLOWED=0
for i in 1 2 3 4; do
    adb_e emu rotate >/dev/null 2>&1
    sleep 2.5
    NOW=$(rotation)
    if [ "$NOW" != "ROTATION_0" ]; then
        FOLLOWED=1
        break
    fi
done
[ "$FOLLOWED" = "1" ] || fail "with auto-rotate ON the app did not follow the device sensor"
sleep 1.5   # let the rotate animation finish so the capture is post-rotation
e2e_screenshot 04-auto-rotate-on-follows

# back to portrait for whoever runs next
for i in 1 2 3 4; do
    [ "$(rotation)" = "ROTATION_0" ] && break
    adb_e emu rotate >/dev/null 2>&1
    sleep 2.5
done

adb_e shell settings delete system user_rotation >/dev/null 2>&1 || true

if [ "$ICON_LEG" = "1" ]; then
    echo "manual-rotate: all assertions passed (icon leg included)"
else
    echo "manual-rotate: behavior assertions passed (icon leg skipped on this image)"
fi

#!/usr/bin/env bash
# movie_player multi-select — tapping a file row's circular icon starts a
# multi-selection; tapping rows toggles; the bottom bulk bar (Delete, the
# only bulk-applicable action from the per-file menu: Rename is single-file)
# deletes the whole selection after one confirmation naming the count.
# Delete means everywhere: the confirm button reads "Delete everywhere" and
# the scenario runs against a stub catalog server listing the fixtures, so
# the deleted videos leave the disk but stay listed as not downloaded (the
# catalog is the truth). Verifies list + disk for exactly the selected
# files, the unselected file remains downloaded, and the bar hides when the
# selection empties (deselect-last and back press). Screenshots folded +
# unfolded.
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

PKG="${E2E_PKG:?}"
DIR=/sdcard/sync/vids/e2e-multiselect
ASSET="$(dirname "${BASH_SOURCE[0]}")/assets/e2e-testsrc.mp4"
A=e2e-ms-a.mp4; B=e2e-ms-b.mp4; C=e2e-ms-c.mp4; KEEP=e2e-ms-keep.mp4
CPORT=15987          # catalog stub

fail() { echo "FAIL: $*" >&2; exit 1; }

CATALOG_STUB_PID=""
cleanup() {
    [ -n "$CATALOG_STUB_PID" ] && kill "$CATALOG_STUB_PID" 2>/dev/null
    # A leftover catalog URL would send other scenarios' background
    # refresh at a dead port; wipe the connection prefs for a clean slate.
    adb_e shell "run-as $PKG sh -c 'rm -f shared_prefs/settings.xml'" >/dev/null 2>&1 || true
    adb_e shell am force-stop "$PKG" >/dev/null 2>&1 || true
    adb_e shell rm -rf "$DIR" >/dev/null 2>&1 || true
}
trap cleanup EXIT

# --- catalog stub: the four fixtures in the catalog, delete answers 200 ----
STUBDIR=$(mktemp -d)
mkdir -p "$STUBDIR/api/app"
python3 - "$STUBDIR" $A $B $C $KEEP <<'PYEOF' > "$STUBDIR/api/app/catalog"
import json, sys
items = [{"relpath": f"e2e-multiselect/{name}", "size": 240000,
          "durationMs": 240000, "thumb": False} for name in sys.argv[2:]]
print(json.dumps({"generatedAt": "e2e", "probing": False, "movies": items}))
PYEOF
cat > "$STUBDIR/delete_handler.py" <<'PYEOF'
import sys
from http.server import HTTPServer, BaseHTTPRequestHandler
root = sys.argv[1]
class H(BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path.startswith("/api/app/catalog"):
            body = open(root + "/api/app/catalog", "rb").read()
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
        else:
            self.send_response(404); self.end_headers()
    def do_POST(self):
        n = int(self.headers.get("Content-Length", 0) or 0)
        if n: self.rfile.read(n)
        self.send_response(200); self.end_headers()
    def log_message(self, *a): pass
HTTPServer(("127.0.0.1", int(sys.argv[2])), H).serve_forever()
PYEOF
python3 "$STUBDIR/delete_handler.py" "$STUBDIR" "$CPORT" \
    > "$E2E_OUT/catalog-stub.log" 2>&1 &
CATALOG_STUB_PID=$!
# Poll, don't assume: under emulator-boot load python startup can lag.
for i in $(seq 1 15); do
    curl -s -m 5 "http://127.0.0.1:$CPORT/api/app/catalog" | grep -q "$A" && break
    [ "$i" = 15 ] && fail "catalog stub never served the catalog"
    sleep 1
done

tap_retry() { # TEXT [TRIES]
    local text=$1 tries=${2:-10} i c
    for i in $(seq 1 "$tries"); do
        c=$(e2e_node_center "$text" 2>/dev/null) && { adb_e shell input tap $c; return 0; }
        sleep 1
    done
    echo "FAIL: node never appeared: $text" >&2; return 1
}

tab_active() { # TEXT
    e2e_dump | E2E_TAB="$1" python3 -c "
import os, sys
import xml.etree.ElementTree as ET
root = ET.fromstring(sys.stdin.read())
tab = os.environ['E2E_TAB']
parents = {c: p for p in root.iter() for c in p}
for el in root.iter():
    if el.get('text') == tab:
        p = el
        while p is not None:
            if p.get('selected') == 'true': sys.exit(0)
            p = parents.get(p)
sys.exit(1)"
}

goto_tab() { # TEXT
    local i
    tap_retry "$1" || return 1
    for i in $(seq 1 10); do tab_active "$1" && return 0; sleep 1; done
    echo "FAIL: tab never activated: $1" >&2; return 1
}

wm_size() { adb_e shell wm size 2>/dev/null | tr -dc '0-9x'; }
wait_wm_size() { # WxH TIMEOUT_S
    local want="$1" t=${2:-20} i
    for i in $(seq 1 "$t"); do case "$(wm_size)" in *"$want"*) return 0;; esac; sleep 1; done
    echo "FAIL: wm size never reached $want" >&2; return 1
}
display_count() { adb_e shell dumpsys SurfaceFlinger --display-id 2>/dev/null | grep -c ':' || true; }

open_ms_folder() {
    goto_tab "Folders" || return 1
    if ! e2e_text_on_screen "e2e-multiselect"; then
        # no SAF grant yet: grant sync/vids through the picker
        e2e_tap_text "Add folder"; sleep 2
        e2e_wait_text "USE THIS FOLDER" 20 || return 1
        if ! e2e_text_on_screen "e2e-multiselect"; then
            sleep 2; e2e_tap_text "sync" || { sleep 1.5; tap_retry "sync"; }
            sleep 1.5; e2e_tap_text "vids" || { sleep 1.5; tap_retry "vids"; }
            sleep 1.5
        fi
        e2e_tap_text "USE THIS FOLDER"
        e2e_wait_text "ALLOW" 10; e2e_tap_text "ALLOW"
    fi
    e2e_wait_text "e2e-multiselect" 20 || return 1
    # The catalog must be live: the folder row reads its downloaded-count
    # from the merged catalog (stub URL + sync credentials).
    e2e_wait_text "of 4 downloaded" 20 \
        || { e2e_dump > "$E2E_OUT/fail-catalog.xml" 2>/dev/null || true; echo "FAIL: catalog never merged (stub URL or sync credentials not set up)"; return 1; }
    tap_retry "e2e-multiselect" || return 1
    e2e_wait_text "$KEEP" 20
}

adb_e shell wm size reset >/dev/null 2>&1 || true
adb_e shell wm density reset >/dev/null 2>&1 || true
FOLDABLE=""; [ "$(display_count)" -ge 2 ] && FOLDABLE=1
if [ -n "$FOLDABLE" ]; then adb_e emu fold >/dev/null 2>&1 || true; wait_wm_size 1080x2424 20; fi
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true

# --- seed: 4 files in a dedicated subfolder ---
adb_e shell rm -rf "$DIR"; adb_e shell mkdir -p "$DIR"
for f in $A $B $C $KEEP; do adb_e push "$ASSET" "$DIR/$f" >/dev/null; done

# catalog_url points at the stub so delete-everywhere reaches a server.
adb_e shell am force-stop "$PKG"
adb_e shell "run-as $PKG sh -c 'mkdir -p shared_prefs && cat > shared_prefs/settings.xml'" <<XML >/dev/null
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <string name="catalog_url">http://10.0.2.2:$CPORT</string>
</map>
XML
e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30
e2e_dismiss_cling

# --- sync credentials: delete-everywhere reuses the sync username and
# --- password for the catalog call, so they must be set (typed once in
# --- Settings; the password is stored Keystore-encrypted, nothing seeded)
TESTPW='e2e-multiselect-pw'
e2e_tap_text "Settings"
e2e_wait_text "Accent color" 15 || fail "settings did not open"
e2e_scroll_to_text "Server username" 24 || fail "username field never appeared"
e2e_tap_text "Server username"
sleep 1
adb_e shell input text 'connor'
adb_e shell input keyevent KEYCODE_BACK
sleep 1
e2e_scroll_to_text "Server password" 24 || fail "password field never appeared"
e2e_tap_text "Server password"
sleep 1
adb_e shell input text "$TESTPW"
sleep 2
adb_e shell input keyevent KEYCODE_BACK
sleep 1
adb_e shell input keyevent KEYCODE_HOME
sleep 2
adb_e shell am force-stop "$PKG"
e2e_launch "$PKG"
e2e_wait_text "Movie Player" 30
e2e_dismiss_cling

open_ms_folder || exit 1

# --- 1. tap file icon: selection starts, bulk bar visible ---
tap_retry "Select $A" || exit 1
e2e_wait_text "1 selected" 10 || { echo "FAIL: no 1 selected after icon tap"; exit 1; }
e2e_assert_text "Delete"
e2e_assert_fully_visible "Delete"
e2e_screenshot 01-selected-1-folded
e2e_assert_status_bar_legible "$E2E_OUT/01-selected-1-folded.png"

# --- 2. tap two more rows: count grows; toggling works ---
e2e_tap_text "$B"; e2e_wait_text "2 selected" 10 || { echo "FAIL: row tap did not select B"; exit 1; }
e2e_tap_text "$C"; e2e_wait_text "3 selected" 10 || { echo "FAIL: row tap did not select C"; exit 1; }
e2e_tap_text "$C"; e2e_wait_text "2 selected" 10 || { echo "FAIL: row tap did not deselect C"; exit 1; }
e2e_tap_text "$C"; e2e_wait_text "3 selected" 10 || { echo "FAIL: row tap did not reselect C"; exit 1; }
e2e_screenshot 02-selected-3-folded
e2e_assert_status_bar_legible "$E2E_OUT/02-selected-3-folded.png"

# --- 3. bulk delete = delete everywhere: one confirmation naming the count ---
e2e_tap_text "Delete"
e2e_wait_text "Delete 3 files?" 10 || { echo "FAIL: bulk confirm did not name count"; exit 1; }
e2e_screenshot 03-bulk-confirm-folded
# dialog confirm: the "Delete everywhere" node highest on screen (the bar's
# Delete sits at the very bottom; the centered dialog's buttons are above it)
c=$(e2e_dump | python3 -c '
import re, sys
xml = sys.stdin.read(); best = None
for node in re.finditer(r"<node [^>]*>", xml):
    t = node.group(0)
    tm = re.search(r"text=\"([^\"]*)\"", t)
    if not tm or tm.group(1) != "Delete everywhere": continue
    bm = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", t)
    if not bm: continue
    x1, y1, x2, y2 = map(int, bm.groups())
    if best is None or y1 < best[1]: best = ((x1 + x2) // 2, y1, (y1 + y2) // 2)
if best is None: sys.exit(1)
print(best[0], best[2])') && adb_e shell input tap $c
e2e_wait_gone "Delete 3 files?" 15 || { echo "FAIL: bulk confirm stayed after Delete tap"; exit 1; }
e2e_wait_gone "selected" 10 || { echo "FAIL: bulk bar still visible after delete"; exit 1; }
# The server delete landed: the rows read as catalog entries without a
# local file now.
e2e_wait_text "Not downloaded" 15 || { e2e_dump > "$E2E_OUT/fail-after-delete.xml" 2>/dev/null || true; echo "FAIL: deleted rows never turned not-downloaded (server delete failed?)"; exit 1; }
# The videos are deleted everywhere: gone from this device, still in the
# catalog, so their rows stay listed as not downloaded. The unselected
# file keeps its downloaded row.
for f in $A $B $C; do
    e2e_text_on_screen "$f" || { echo "FAIL: $f vanished from the list (catalog rows must stay)"; exit 1; }
    adb_e shell "ls $DIR/$f" >/dev/null 2>&1 && { echo "FAIL: $f still on disk"; exit 1; }
done
e2e_text_on_screen "$KEEP" || { echo "FAIL: unselected file vanished from list"; exit 1; }
adb_e shell "ls $DIR/$KEEP" >/dev/null 2>&1 || { echo "FAIL: unselected file deleted from disk"; exit 1; }
e2e_screenshot 04-after-bulk-delete-folded

# --- 4. bar hides when selection empties: deselect last, then back press ---
tap_retry "Select $KEEP" || exit 1
e2e_wait_text "1 selected" 10
e2e_tap_text "$KEEP"; e2e_wait_gone "selected" 10 || { echo "FAIL: bar stayed after deselecting last"; exit 1; }
tap_retry "Select $KEEP" || exit 1
e2e_wait_text "1 selected" 10
adb_e shell input keyevent 4
e2e_wait_gone "selected" 10 || { echo "FAIL: back press did not exit selection"; exit 1; }
e2e_text_on_screen "$KEEP" || { echo "FAIL: back press left the folder instead of exiting selection"; exit 1; }
e2e_screenshot 05-selection-exited-folded

# --- 5. unfolded: selection + bar render, no overlap ---
adb_e shell am force-stop "$PKG"
if [ -n "$FOLDABLE" ]; then adb_e emu unfold >/dev/null 2>&1 || true; wait_wm_size 2076x2152 20
else adb_e shell wm size 2076x2152; adb_e shell wm density 480; sleep 2; fi
e2e_launch "$PKG"; e2e_wait_text "Movie Player" 30; e2e_dismiss_cling
open_ms_folder || exit 1
tap_retry "Select $KEEP" || exit 1
e2e_wait_text "1 selected" 10
e2e_assert_fully_visible "Delete"
e2e_screenshot 06-selected-unfolded
e2e_assert_status_bar_legible "$E2E_OUT/06-selected-unfolded.png"
tap_retry "Clear selection" || exit 1
e2e_wait_gone "selected" 10 || { echo "FAIL: clear did not hide bar unfolded"; exit 1; }

# --- restore posture + cleanup ---
if [ -n "$FOLDABLE" ]; then adb_e emu fold >/dev/null 2>&1 || true; wait_wm_size 1080x2424 20 || true; fi
adb_e shell wm size reset >/dev/null 2>&1 || true
adb_e shell wm density reset >/dev/null 2>&1 || true
adb_e shell rm -rf "$DIR"

echo "PASS: multi-select"

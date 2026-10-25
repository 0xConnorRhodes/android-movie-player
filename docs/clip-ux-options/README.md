# Clip creation UX options

Five UX options were mocked up for making clips (stream copy, no transcode)
from the player. **Option 2 (filmstrip trim editor) was chosen and is
implemented**: `ui/TrimOverlay.kt` + `data/ClipExporter.kt`, with pinch zoom,
transport with auto-stop at the end anchor, and the Settings → Clips folder
picker. The remaining mockups are kept for reference.

| File | Option | Status |
|------|--------|--------|
| opt1.png | Mark A / Mark B while watching | rejected |
| opt2.png | Filmstrip trim editor | **implemented** |
| opt3.png | Live capture + loop & fine-tune | rejected |
| opt4.png | Bottom-sheet editor with steppers | rejected |
| opt5.png | Range select on the real seek bar | rejected |
| settings.png | Settings additions (common to all) | implemented (Clips section) |

Behavior notes beyond the mockup (from the build discussion): pinch zooms the
timeline window from the full file down to 2s across the screen; the window
always keeps the selection in view; transport has play/pause, ±30s and ±1s,
and "▶ From A"; playback started inside the span auto-pauses at B; the stream
copy starts at the key frame at-or-before A (a copy can't start mid-GOP) and
the end is exact.

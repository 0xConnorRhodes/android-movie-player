# Clip creation UX options (design phase)

Five UX options for making clips (stream-copy, no transcode) from the player.
Rendered from `mockups.html` (HTML/CSS mockups, app-accurate: Material 3 dark,
default purple accent `#D0BCFF`, frosted OSD chrome). Status: **awaiting pick**.

| File | Option | Flow |
|------|--------|------|
| opt1.png | Mark A / Mark B while watching | scissors in button row; tap = A, tap again = B, slim pill + Save |
| opt2.png | Filmstrip trim editor | full trim view, drag handles on thumbnail strip, name + Save inline |
| opt3.png | Live capture + loop & fine-tune | tap = A, keep watching, tap = B, segment loops, ±0.1s/±1s nudges + name + save |
| opt4.png | Bottom-sheet editor with steppers | zoomed range slider + per-end nudge stepper rows, most precise, slowest |
| opt5.png | Range select on the real seek bar | bottom bar becomes clip mode: A/B handles on full timeline, pinch to zoom |
| settings.png | Settings additions (common to all) | Clips folder picker + clip name template `{name}_{start}-{end}` |

Common to all: clip file is copied without transcoding into the configurable
Clips folder; default name is original name with start/end appended; custom
name always available at save time.

# Movie Player

Custom Android movie player with advanced playback controls and gesture support.

A folder-based video player. You grant it folders through the system folder
picker (no broad storage permission), it builds its library from what is in
them, and it remembers where you left off. The library shows the full
catalog from your own server merged with the files on the device; videos
not on the device download into the folder at their catalog path. Optional
sync keeps playback progress consistent between devices through your own
document database.

## Functions

- **Folder library.** Browse videos by folder over SAF grants. Rename files
  and folders, multi-select with bulk delete, remove entries from Recents,
  and see which videos you have already finished. A cache makes folder
  listings instant; refreshes happen in the background.
- **Downloads.** The folder list merges local files with the server catalog:
  every video in the library shows even when it is not on this device,
  marked not downloaded, with size, duration, and thumbnail. One tap
  downloads it into the same relative path under the granted folder, so
  progress sync keeps working; the queue runs in the background (Wi-Fi only
  by default, one-off "Download now" override) and resumes after a restart.
  After each completed catalog refresh the device mirrors the server: local
  files the server no longer lists are deleted. Delete means everywhere:
  one confirmation removes the video from the server and every device.
- **Resume.** Each file keeps its playback position, speed, and volume gain.
  Reopening continues where you stopped; a finished video restarts from the
  top.
- **Playback speed.** A slider (1.0x to 2.0x, 0.05x steps) plus speed
  gestures, applied live to the audio without pitch artifacts.
- **Skip silence.** Media3's silence skipping with two user settings: how
  much silence to keep around each cut, and the shortest pause worth
  skipping.
- **Clip creation.** A filmstrip trim editor in the player exports a clip of
  the current video to any folder you grant once in Settings.
- **Picture-in-picture.** Auto-enters PiP when you leave the app during
  playback. Dismissing the PiP window hands off to background audio playback
  under the media notification instead of stopping.
- **Preamp.** A default loudness gain (−25 to +25 dB) applied to playback,
  with a per-file override.
- **Autoplay next.** Optionally plays the next video in the folder when one
  ends. Never spans folders and never wraps.
- **Ask agent.** A snowflake on the player toolbar captures the current
  frame, pauses playback, and opens a message composer pre-loaded with the
  file, your position, and the frame image. Sending delivers the message
  through the agent endpoint you enter in Settings (the same one the Notes
  app's Send to Agent uses); the frame arrives as a real image your agent can
  view. Off until configured; nothing is baked into the app.
- **Local-only logging.** A diagnostic log and a crash record, written only
  while the Logging switch (off by default) is on, kept in the app's private
  storage. Nothing is uploaded anywhere.

## Gestures

Every tap-style gesture on the video is remappable in Settings and persists
across restarts. The defaults:

| Gesture | Default action |
| --- | --- |
| Single tap | Show / hide controls |
| Double tap | Play / pause |
| Two-finger tap | Play / pause |
| Long press | Toggle zoom |
| Two-finger hold + swipe up / down | Brightness up / down |
| Double-tap, hold + swipe up / down | Brightness up / down |
| Tap, then swipe up / down | Volume up / down |
| Tap, then swipe right / left | Speed up / down |

Pinch to zoom the picture (up to 6x) and drag to pan it; the on-screen
controls can be locked with a hold and unlocked the same way.

## Sync

Playback position, speed, and seek history can sync across your devices so
you can start a video on one and continue on another. The app talks to a
document database over its HTTP API, but nothing is configured for you and
nothing is hardcoded:

- you supply your own server and a database credential;
- the server address, username, and password are entered once in Settings;
- the password is stored encrypted with the Android Keystore;
- the setup survives app updates;
- until it is configured, sync stays off and the player is fully local;
- while offline, positions are queued locally and pushed when connectivity
  returns, so playback never waits on the network.

## Settings import over ADB

The same settings bundle the in-app import takes (Settings > Import
settings) can be applied over adb, so a script or agent can bootstrap a
fresh install without touching the screen. Two surfaces, both explicit
component only (no intent filters):

```sh
# silent path (needs the one-time grant; result in logcat):
adb shell am broadcast -n com.connor.movieplayer/.AdbImportReceiver \
    --es content "$(cat movie-player-settings.json)"

# or the approval screen (field names only, one Import tap):
adb shell am start -n com.connor.movieplayer/.AdbImportActivity \
    --es content "$(cat movie-player-settings.json)"

adb logcat -d -s AdbSettingsImport
```

(The blob is passed as one device-side command with the JSON in single
quotes; `--es path /path/on/device` also works when the file is
somewhere the app can read — its own dirs only, on modern Android.)

How it stays safe:

- Only the adb shell (or root) can reach the silent path: a broadcast
  carries the sender's uid, and the receiver refuses every other
  caller outright, so no other app on the device can trigger an
  import, silently or with a tap.
- The silent path additionally needs the one-time grant: "Allow future
  ADB imports without asking" on the approval screen (or Allow/Revoke
  in Settings > Import settings), flipped in person once. Without it
  the receiver refuses with `reason=needs_grant`, and the screen
  always shows the field-names-only summary and the same one approval
  tap as the in-app import — an activity cannot verify who started
  it, so the tap is the gate there.
- Values never reach the screen or the log: summaries name fields,
  results name sections plus the raw probe outcome (OK (HTTP 200) or
  the same error the section's own Test connection button shows).
  A malformed file's error is shown raw on screen; the logcat line
  carries the reason only.
- After applying, the filled sections are probed exactly like the
  in-app import and the raw outcomes are shown on screen; logcat
  carries `RESULT APPLIED fields=…` (sorted), `TEST <section>
  ok|fail`, and `RESULT REJECTED reason=…` under the
  `AdbSettingsImport` tag for scripts to read.

Threat model, plainly: ADB access on an unlocked, authorized device is
already game over for anything on it, so the gate is not against adb
itself — it is against every other app on the device (which can never
reach this surface) and against a rogue adb host applying settings
silently (which needs the one-time grant, granted on the screen, in
person). Rotate a token, revoke the grant, and a stale host is back to
needing the tap.

## Building

Needs JDK 17 and an Android SDK (platform 35, build-tools 35.0.0). With
Nix, `nix-shell` in this repo provides both; otherwise point `ANDROID_HOME`
at your SDK and use your own JDK 17.

A machine-local config file is required before anything builds:

```
cp local.properties.example ~/.config/movie-player/local.properties
# then edit it: point movieplayer.debugKeystore at a real debug keystore
```

It names the signing keystore for debug builds. It lives outside the
repository (never committed) and the build refuses to run without it, so a
checkout can never silently build against placeholder values.

```
./gradlew :app:assembleDebug      # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:testDebugUnitTest
```

## Logging

The app keeps a local diagnostic log, and only while you allow it: the
**Logging** switch in Settings is off by default. While it is on, diagnostic
events are appended as JSON lines to a file in the app's private storage,
and a crash writes a crash record next to it. While it is off, the logging
code writes nothing at all, the crash record included. Nothing is ever sent
anywhere.

## Releases

Releases are built on the maintainer's machines (the version is assigned
from the highest version already published, and the APK is signed with the
same key as the deployed app; both facts are verified before upload) and
published as GitHub Releases here, with the APK attached.

# Movie Player (Android)

The Movie Player Android app (applicationId
`com.connor.movieplayer`): a folder-based video player that syncs
playback positions, speed, and seek history across devices through
a CouchDB database (`media-playback_history`).

## Estate context

This repo split out of the Forge monorepo on 2026-12-11 (dev
session sess-d455653bfd25), following the checklist in
`apps/android/SPLIT.md` in Forge. Its history reaches back to
2026-07-01: the pre-reset Forge history was extracted and spliced
under the post-import history with the home repo's
`publisher/history_import.py`, and the one real secret it held (a
CouchDB admin password committed in the build file in 2026) was
redacted during the splice. Before starting work here, check the
home repo for learnings, registry entries, and design notes
relevant to this repo and task (the registry entry for
`android-movie-player` there records the split in full).

The public phase is not authorized: there is no public edition of
this repo and no publisher wiring. Do not create one without
Connor's go-ahead.

## Rules that matter here

- No credential is baked into the app in any build variant. Playback
  sync uses a scoped CouchDB user (`movie-player`, read/write on
  `media-playback_history` only); the server address, username, and
  password are entered once in Settings on the device and the
  password is stored Keystore-encrypted. Until that setup is done,
  sync stays off. There is no secrets loader in this repo.
- Telemetry is local-only: the diagnostics log and the crash record
  stay in app-private storage, and the Settings Logging toggle
  (default off) gates every write, the crash record included.
  Nothing is uploaded. Do not add a network path to it.
- applicationId and the signing key are the app's install identity:
  never change either. Releases must be signed with the deployed
  app's key and carry a versionCode above the highest published
  one; `bin/android-release in the home repo` gates both (it builds on the ThinkPad,
  verifies the certificate against the APK store's deployed build,
  and publishes to this repo's GitHub Releases).

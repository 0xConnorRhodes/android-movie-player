# Movie Player (Android)

The Movie Player Android app (applicationId `com.connor.movieplayer`):
a folder-based video player that syncs playback positions, speed, and
seek history across devices through a document database.

## Estate context

This is a public-only single repo
(0xConnorRhodes/android-movie-player): the only repo Connor and agents
work in, gated client-side like android-audio-preamp (the model is
documented in `docs/public-single-stage.md` in the home repo,
~/code/home). Its history was scrubbed before publication: no private
hosts, no media names, no secrets in any tree or commit message; the
development learnings live in the home repo
(`apps/android/learnings/`, referenced here as `$home_repo` paths).

## Rules that matter here

- No credential, token, or server address is baked into the app in
  any build variant. Sync credentials are entered once on the device
  and stored Keystore-encrypted; machine-local build values go
  through the machine-local config (template:
  `local.properties.example`); the build fails without it and never
  falls back to placeholder values.
- Telemetry is local-only: the diagnostics log and the crash record
  stay in app-private storage, and the Settings Logging toggle
  (default off) gates every write, the crash record included.
  Nothing is uploaded. Do not add a network path to it.
- applicationId and the signing key are the app's install identity:
  never change either. Releases must be signed with the deployed
  app's key (wired through the machine-local config's
  `movieplayer.debugKeystore`) and carry a versionCode above the
  highest published one; the release tooling gates both.
- Commits carry Connor Rhodes <connor@rhodes.contact> as author and
  committer, whoever produces the change, agent or human. A commit
  message describes what changed, in functional terms: no naming a
  product or property the work was modeled on, no agent attribution,
  no co-author trailers, subject at most 72 characters.
- Pushes are gated: the pre-push hook runs this repo's
  `scripts/bin/run-checks`, which delegates to the central check
  suite at ~/code/home (fail closed when that checkout is missing or
  stale, offline included). Do not bypass it. Force pushes and any
  history rewrite are refused without an explicit lease
  (`HISTORY_REWRITE_LEASE=<old tip>`); a deliberate rewrite follows
  the documented recovery procedure (docs/public-single-stage.md in
  the central home repo).
- The README must not name the sync database product. Describe it as
  a document database (a README wording rule only; code, settings
  labels, and the database name are unchanged).

## Changelog style

CHANGELOG.org entries become the GitHub release notes verbatim (the
release script stamps the (vN) heading and strips org date lines).
Write them plainly: complete sentences that state what changed, what
to expect, and the mechanism or numbers that matter. No mannered
prose, no metaphors or fancy phrases standing in for plain
statements, no em dashes. Connor stated this 2026-12-21 after the
v172 entry shipped "gestures hold their nerve on the tablet";
bin/android-release in the home repo now lints the entry it is about
to publish and refuses the release when it fails, naming the
offending text.

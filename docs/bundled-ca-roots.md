# Bundled CA roots (assets/cacert.pem)

Android 7 (API 24, the tablet's floor) ships a system root store that
predates the certificate authorities today's certificates chain to (for
example ISRG Root X1 and the newer Google Trust Services roots), so TLS
validation fails on current certificates even with a working handshake.
The app therefore bundles its own root set and builds every HTTP
client's trust manager from it (`net/TlsStack.kt`). The bundled set is
the app's source of trust for HTTPS: certificate chains must verify
against it, hostname verification is OkHttp's strict default, and there
is no accept-all path anywhere.

## Where the bundle applies

The bundled stack is gated at API 29: below 29 the Conscrypt provider
is installed and the bundled roots are wired into every client; at 29
and above both steps return untouched, so the platform TLS stack and
root store stay exactly as they are and only APK size changes. The
gate is pinned by `TlsStackGateTest` (no-op at sdk 35) and
`TlsStackBundledTest` (wiring at sdk 24).

## What ships

`app/src/main/assets/cacert.pem`: the Mozilla Included CA list in PEM
form, as maintained by the curl project at https://curl.se/ca/cacert.pem
(the standard weekly export of Mozilla's root program, the same bundle
curl and many TLS libraries consume). It is parsed at startup with
`CertificateFactory` into a `KeyStore`, and a standard PKIX trust
manager is built over it.

## Current bundle

| Field | Value |
|-------|-------|
| Fetched | 2027-01-01 |
| Mozilla CA data as of | 2026-12-03 04:12:02 GMT (bundle header) |
| Certificates | 113 |
| SHA-256 | `e356a5219f234da64b8589947e3a6f1ed9fc0906358c8d354d804bf3c0ff2f12` |

## Refreshing (mechanical)

1. Download the current bundle: `curl -fsSL -o cacert.pem
   https://curl.se/ca/cacert.pem`
2. Check the header line "Certificate data from Mozilla as of" is
   recent (weeks, not months) and `grep -c 'BEGIN CERTIFICATE'
   cacert.pem` returns a plausible root count (roughly 100 to 150).
3. Replace `app/src/main/assets/cacert.pem` with the new file.
4. Update the "Current bundle" table above (fetched date, Mozilla
   as-of date, certificate count, `sha256sum cacert.pem`).
5. Run `./gradlew :app:testDebugUnitTest`: `TlsStackTest` pins that the
   asset parses into a trust manager carrying at least 100 roots and
   that the trust manager still rejects an empty chain (not trust-all).
6. Release as usual through the home repo's `bin/android-release`.

## The TLS engine

`net/TlsStack.kt` also installs org.conscrypt:conscrypt-android (the
version pinned in `app/build.gradle.kts`; bump it to the latest release
on Maven Central when refreshing) as the process's first security
provider: Android 7's platform TLS engine cannot complete handshakes
against current certificates regardless of which roots trust them.
Refresh steps: check Maven Central for a newer version, bump the
dependency, build and run the unit tests.

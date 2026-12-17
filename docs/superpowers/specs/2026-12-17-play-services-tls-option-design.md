# Play services TLS option: design

Date: 2026-12-17 · Branch: `poc/android-pqc` · Status: approved in conversation

## Goal

Test whether OkHttp over the Conscrypt that Google Play services ships (`GmsCore_OpenSSL`, installed with
`ProviderInstaller`) negotiates X25519MLKEM768 with Cloudflare. If it does, an app could get hybrid TLS
without bundling Conscrypt. Test it both as Google ships it and with the hybrid group requested.

Play Console is only the publishing site and supplies no runtime code; the runtime source is Google Play
services.

## Decisions

| Question | Decision |
|---|---|
| Replace the bundled Conscrypt option? | No. Add the Play services options next to it. |
| Request the hybrid group? | Yes, as a second option, besides the default one. |
| Keep it from changing other runs | Approach B: install app-wide (normal pattern) and pin the OkHttp and Retrofit platform runs to `AndroidOpenSSL` by name. |

## Options in the Library row

| Enum | Label | TLS |
|---|---|---|
| `OKHTTP` | OkHttp | Phone's own `AndroidOpenSSL`, now pinned by name |
| `RETROFIT` | Retrofit | Same, pinned |
| `CONSCRYPT` | OkHttp + Conscrypt | Bundled Conscrypt 2.10.0, unchanged |
| `PLAY_SERVICES` (new) | OkHttp + Play services TLS | `GmsCore_OpenSSL` |
| `PLAY_SERVICES_PQC` (new) | OkHttp + Play services TLS, PQC requested | `GmsCore_OpenSSL` with `jdk.tls.namedGroups=X25519MLKEM768,X25519` during the run |

## Components

### Dependency
`com.google.android.gms:play-services-basement:18.12.0`. It contains
`com.google.android.gms.security.ProviderInstaller` and the Play services exceptions (checked in the AAR), so the
larger `play-services-base` is not needed. minSdk 24, no minimum compileSdk. The manifest declares
`<queries><package android:name="com.google.android.gms"/></queries>` so the app can read Play services' version.

### `net/PlayServicesTls.kt` (new)
- `install(context): Provider`: calls `ProviderInstaller.installIfNeeded(context)` once (guarded, on the IO
  thread), then returns `Security.getProvider("GmsCore_OpenSSL")`. Throws `PlayServicesTlsUnavailable` with the
  reason when Play services is missing, needs an update (`GooglePlayServicesRepairableException`), is not
  available (`GooglePlayServicesNotAvailableException`), or the provider is not found after install.
- `playServicesVersion(context): String?`: `versionName` of `com.google.android.gms`, or null.
- The provider stays installed app-wide after the first call, as in a real app.

### `net/PlayServicesProbe.kt` (new)
Built on `OkHttpBasedProbe`, mirroring `ConscryptProbe`:
- Lazily installs and creates one `SSLContext.getInstance("TLS", gmsProvider)` initialised with
  `TlsProviders.platformDefaultTrustManager()`, and one cached `SSLSocketFactory` (one factory per probe, so
  WARM runs reuse connections; see commit ddfae46).
- `customize` sets that factory and trust manager. Certificate validation is unchanged: platform trust store
  and OkHttp's default hostname verifier.
- `tlsProviderLabel`: `"<provider name> <provider version> (Play services <versionName>)"`.
- `localGroup` returns null: Play services' Conscrypt classes are not a public API.
- Constructed with `requestPqc: Boolean`, the Play services version, and a `providerSource: () -> Provider`
  (the app passes `{ PlayServicesTls.provider(context) }`; JVM tests pass a stand-in provider). When `requestPqc`
  is true, `execute` wraps the call in `withNamedGroups(...)`.
- Install failures are thrown inside the run, so they become a failed run with the reason, never a crash.

### `net/NamedGroupsProperty.kt` (new)
`withNamedGroups(value: String, block)`: saves the current `jdk.tls.namedGroups` value (may be null), sets
`value`, runs `block`, and in `finally` restores the old value or clears the property if there was none.
Safe because runs never overlap: the Run buttons are disabled while a run is in progress.

### Pinning the platform runs
`OkHttpProbe` and `RetrofitProbe` get a `customize` that sets one cached socket factory from
`SSLContext.getInstance("TLS", "AndroidOpenSSL")` with the platform default trust manager. Their
`tlsProviderLabel` reports that pinned provider (name and info), not the first provider in the app-wide list.
Before this change the default provider was already `AndroidOpenSSL`, so results should match Phase 1;
a spot-check on one phone confirms it.
When `AndroidOpenSSL` is not registered (JVM unit tests), runs keep OkHttp's default TLS and the label falls back
to the default provider.

### Socket class on every run
`TimingEventListener.connectionAcquired` also records `connection.socket().javaClass.name`. New field
`socketClass` on `RawOutcome` and `ProbeResult`, shown in the result table and in Markdown/CSV exports.
Expected prefixes: `com.google.android.gms.org.conscrypt` (Play services), `com.android.org.conscrypt`
(phone's own), `org.conscrypt` (bundled).

### UI and files
- The two new options appear in the existing Library `ChoiceRow`.
- The device line shows the Play services version.
- Saved file names keep the existing label-based tag: `OkHttp-Play-services-TLS` and
  `OkHttp-Play-services-TLS-PQC-requested`.

## Status rule

Unchanged: status comes only from Cloudflare trace `kex`. For Play services runs there is no local group
cross-check; the socket class shows which stack ran.

## Error handling

| Case | Result |
|---|---|
| Play services missing, out of date or disabled | Failed run, error names the reason |
| `GmsCore_OpenSSL` not registered after install | Failed run, "provider not found" |
| Handshake or HTTP error | Same as the other options |
| Run cancelled or failing mid-request with PQC requested | Property restored in `finally` |

## Testing

Unit tests (JVM):
- `withNamedGroups` sets and restores, restores a previous value, clears when none, restores on exception.
- Library labels, `fileTag` values, table and export rows include `socketClass`.
- `PlayServicesTlsUnavailable` maps to a failed result with the reason.

Device tests (`androidTest`):
- `PlayServicesSmokeTest`: FRESH run returns HTTP 200, TLS 1.3, socket class starts with
  `com.google.android.gms.org.conscrypt`; WARM run reuses the connection; a following OkHttp platform run uses
  a `com.android.org.conscrypt` socket; after a PQC-requested run `jdk.tls.namedGroups` is back to its old value.
- `CertificateValidationTest`: expired and wrong-host certificates are rejected for both new options.

Evidence: FRESH and WARM batches for both new options on the Galaxy A17, Galaxy A14 and Pixel 4, saved under
`evidence/<phone>/playservices_okhttp4|okhttp5` and `playservices_pqc_okhttp4|okhttp5`, plus a platform
spot-check after pinning.

## Limits

- Works only on phones with Google Play services.
- Play services can update its Conscrypt at any time; results are tied to the recorded Play services version.
- Whether Play services' Conscrypt honours `jdk.tls.namedGroups` is unknown; the PQC-requested option tests it.

## Out of scope

- Requesting the hybrid group on the phone's own TLS (`AndroidOpenSSL`).
- Changing the bundled Conscrypt option.
- Updating the HTML report (after evidence is collected, on request).

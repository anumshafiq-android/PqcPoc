# Bundled Conscrypt option — design

Date: 2026-12-17 · Extends: `2026-12-17-android-pqc-handshake-poc-design.md`

## Why

On Android 13, 15 and 17 (Pixel 4, Galaxy A14, Galaxy A17), all 153 runs through OkHttp 4.12.0/5.1.0 and Retrofit 3.0.0 over the platform TLS provider (`AndroidOpenSSL`) negotiated classical `X25519` with Cloudflare. Conscrypt 2.7.0 and later use `X25519MLKEM768` by default, and 2.9.0 added `Conscrypt.getGroupName(SSLSocket)`. Bundling Conscrypt 2.10.0 (released 2026-11-23) inside the app tests whether an Android app can get hybrid post-quantum TLS by shipping its own TLS provider, without waiting for the OS.

## Scope

In: one new Library choice, per-result TLS provider, phone-side key-exchange group for bundled-Conscrypt runs, TC10 and a smoke test for the new choice.

Out: Cronet; installing Conscrypt app-wide; changing how status is decided; Retrofit over bundled Conscrypt.

## Design

### 1. New Library choice

- `Library.CONSCRYPT` with label `OkHttp + Conscrypt` joins `OKHTTP` and `RETROFIT`. The Library chips, result/history tables, stats grouping and export filenames pick it up automatically from `Library.entries` and `label`.
- Dependency: `org.conscrypt:conscrypt-android:2.10.0`, defined once in `app/build.gradle.kts` like the other versions, for both flavors (okhttp4, okhttp5).
- `libraryVersion` = `"${OkHttp.VERSION} + ${conscryptVersion}"`, so the Endpoint row reads `OkHttp + Conscrypt 4.12.0 + 2.10.0`. The Conscrypt version is read at runtime from `Conscrypt.version()` (`major.minor.patch`), falling back to the build's declared version.
- Export filenames use the library label with non-alphanumerics replaced by `-` (e.g. `pqc_result_OkHttp-Conscrypt_…`).

### 2. Isolation from the other probes

- Bundled Conscrypt is **not** installed with `Security.insertProviderAt`. A `Conscrypt.newProvider()` instance is used only to build this probe's `SSLContext`:
  ```kotlin
  val provider = Conscrypt.newProvider()
  val trust = platformDefaultTrustManager() // TrustManagerFactory.getInstance(getDefaultAlgorithm()).init(null as KeyStore?)
  val ctx = SSLContext.getInstance("TLS", provider).apply { init(null, arrayOf(trust), null) }
  baseClient.newBuilder().sslSocketFactory(ctx.socketFactory, trust)
  ```
- OkHttp and Retrofit runs keep the platform `AndroidOpenSSL` provider exactly as before.
- `ConscryptProbe` extends the existing `OkHttpBasedProbe`, so it inherits: one attempt per run, no redirects, 64 KiB body cap, 30 s call timeout, FRESH = evict pooled connections, WARM = reuse, honest timings, never throws except `CancellationException`.
- Because OkHttp's `Address` includes the `SSLSocketFactory`, a Conscrypt connection is never reused by an OkHttp/Retrofit run or the other way round. The shared pool's `evictAll()` (FRESH and on network change) covers Conscrypt connections too.

### 3. Certificate validation stays on

- The trust manager is the platform's default `X509TrustManager` — the same system CA store the OkHttp and Retrofit runs trust (Android 14+ keeps it in the Conscrypt APEX, which bundled Conscrypt's own `getDefaultX509TrustManager()` may not read). OkHttp's default hostname verifier is unchanged. No custom trust manager, hostname verifier or user-CA trust.
- TC10 gains two Conscrypt cases (expired certificate, wrong host): both must be rejected as `Certificate validation failed`. If bundled Conscrypt reports a certificate failure with an exception shape `ErrorDescriber` doesn't recognise, extend `ErrorDescriber` with that shape plus a unit test.

### 4. Honest attribution

- **Per-result TLS provider.** `ProbeResult` and `RawOutcome` gain `tlsProvider: String`. Platform probes set it from the platform default provider (as `DeviceInfo.tlsProvider` does today); `ConscryptProbe` sets `"Conscrypt ${version} (bundled)"`. The result table's "TLS provider" row uses the result's value. The history table adds no column: its Library column already says `OkHttp + Conscrypt`, and its header gains one line, `Bundled TLS (OkHttp + Conscrypt rows): Conscrypt <version>`, whenever the history contains a Conscrypt run.
- **Phone-side key-exchange group.** `RawOutcome` and `ProbeResult` gain `kexLocal: String?`. `TimingEventListener` (or a sibling listener) reads it in `connectionAcquired` from `connection.socket()` when `Conscrypt.isConscrypt(socket)` is true, via `Conscrypt.getGroupName(socket)`. It is `null` for platform runs (platform sockets are not `org.conscrypt` sockets).
- The "Key exchange group" row shows `kex` and, when present, ` (local: <kexLocal>)` — e.g. `X25519MLKEM768 (local: X25519MLKEM768)`. If both are present and differ, the row says so: `X25519 (local: X25519MLKEM768 — differs)`.
- **Status is still decided only from Cloudflare's `kex`.** `kexLocal` is corroboration and never changes the status.
- `DeviceInfo` gains `bundledConscryptVersion` and the device section shows it next to the platform provider.

### 5. Errors

Bundled Conscrypt throws the same JSSE exception types as the platform provider (`SSLHandshakeException` with a `CertPathValidatorException` / `CertificateException` cause, `SSLPeerUnverifiedException` for hostname). Existing `ErrorDescriber` rules and IP scrubbing apply unchanged.

### 6. Testing

- **Unit (JVM):** tables show the per-result provider; Key exchange row with and without `kexLocal`, and the "differs" wording; `ResultBuilder` copies `tlsProvider` and `kexLocal`; status ignores `kexLocal`.
- **Instrumented (device):** TC10 Conscrypt cases (expired, wrong host); smoke test: a FRESH Conscrypt run to Cloudflare succeeds and has non-null `kex` and non-null `kexLocal`, and `kexLocal == kex`. It does not assert hybrid — that is the measurement.
- Run on the three test phones with both builds and add the results to `evidence/COMPARISON.md`.

## Trade-offs

- APK size grows by the bundled BoringSSL native libraries (a few MB per CPU type).
- The bundled stack does not get OS security updates; a production app would have to keep Conscrypt up to date itself.
- Only OkHttp gets a Conscrypt variant; Retrofit uses the same OkHttp client internally, so a Retrofit variant would add no information.

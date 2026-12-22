# PQC library for Android: design

Date: 22 December 2026. Status: design approved in chat; written spec awaiting review.

## Goal

Turn the POC into one library that 15-20 Android apps can adopt in a few lines. It makes OkHttp and Retrofit
offer hybrid key exchange (X25519MLKEM768), and tells the app, per host, whether hybrid was negotiated.

Deliverables: the library on JitPack, a short README, a sample showing all three states (including one real
"not compatible" host), and the POC test runs repeated through the library.

**Assumption to confirm:** the apps make their own API calls through OkHttp or Retrofit.

Out of scope: any UI in the library, HttpsURLConnection, Cronet, WebView, and SDKs with their own networking.

## Approach

An OkHttp add-on that bundles Conscrypt 2.10.0. It was measured as hybrid on all three POC phones, reports the
negotiated group through `Conscrypt.getGroupName`, and changes only the clients that opt in.

Rejected:
- Installing Conscrypt for the whole app: changes TLS inside third-party SDKs.
- Setting `jdk.tls.namedGroups` on the phone's TLS: depends on the phone being up to date, and there is no
  reliable way to read the negotiated group.

## Modules

| Module | Purpose |
|---|---|
| `:pqc` (new) | The library and its README |
| `:sample` (new) | Small Compose app showing the three states |
| `:app` | The POC, unchanged, kept for comparison |

## Public API

```kotlin
fun OkHttpClient.Builder.enablePqc(keyManagers: List<KeyManager> = emptyList()): OkHttpClient.Builder

enum class PqcStatus { COMPATIBLE, NOT_COMPATIBLE, UNKNOWN }

data class PqcHost(val host: String, val port: Int = 443)

object Pqc {
    val statuses: StateFlow<Map<PqcHost, PqcStatus>>
    fun statusOf(host: String, port: Int = 443): PqcStatus   // UNKNOWN when absent or invalid
}
```

Nothing else is public. Host names are normalised the way OkHttp does it (lower case, punycode).

## Behaviour of `enablePqc()`

1. Reads the trust manager already on the builder (`build().x509TrustManager`) and keeps using it. A custom
   trust manager is therefore never silently replaced by the default one.
2. Creates one TLS context from a private Conscrypt provider and sets its socket factory on the builder. The
   provider is never installed app-wide. Hostname verification and `CertificatePinner` are left alone.
3. Adds one application interceptor and one network interceptor. Interceptors add to the app's own, whereas an
   event listener would replace the app's.
4. Calling it again on the same builder, or on `client.newBuilder()`, does not add the interceptors twice. It
   moves the application interceptor back to the end, where it sees the final URL and every attempt made by the
   app's own interceptors.

Call it after any other TLS setup and interceptors. A client certificate cannot be read back from an existing socket factory, so
those apps must pass `keyManagers`. A later `sslSocketFactory(...)` call undoes the upgrade.

If Conscrypt's native code cannot load, the builder keeps its existing TLS, a warning is logged, and requests
carry on. The library must never crash an app or relax certificate checks.

## Status rules

The network interceptor sees the actual socket for every request, new or reused, before the request is sent.

| Observation | Status |
|---|---|
| Group is exactly X25519MLKEM768 | COMPATIBLE |
| Group is a known classical one: X25519, X448, P-256, P-384, P-521 (and their secp names) | NOT_COMPATIBLE |
| TLS 1.2 or older, whatever the group | NOT_COMPATIBLE |
| TLS 1.3 with a missing or unrecognised group, or a socket not made by our Conscrypt | UNKNOWN |
| Plain HTTP | UNKNOWN |
| The call failed before reaching the host, or lost its connection and could not reconnect | UNKNOWN |
| No request yet, or the default network changed since | UNKNOWN |

- The latest observation wins. Status is per process and is not saved.
- Each redirect hop is recorded under its own host. If a hop fails to connect, only that hop's host becomes
  UNKNOWN. The per-call state needed for this travels as a request tag.
- A call that fails after reaching the host (read timeout, cancellation) keeps that host's status. If OkHttp
  fails after a response while preparing a follow-up, such as an authenticator that throws, the host is UNKNOWN.
  The same applies when one of the app's own network interceptors throws after a response.
- A response served only from cache does not change the status.
- Accepted limit: if a redirect comes from the cache and its target cannot be reached, the target keeps its
  earlier status and the first host becomes UNKNOWN. OkHttp gives interceptors no way to see that hop.
- Network changes are watched through an `androidx.startup` initializer, so apps write no setup code. This adds
  the normal permission `ACCESS_NETWORK_STATE`, which needs no user prompt. Android 7+ watches the default
  network; Android 5-6 watch any internet-capable network, so may reset to UNKNOWN more often.
- Where network changes are not watched, a TLS 1.3 status is always UNKNOWN, because it could be out of date.
  This applies to an app's secondary processes, to apps that remove the androidx.startup provider, and to a
  failed registration. Hybrid itself still works there.

## Compatibility

- minSdk 21, the floor for both OkHttp and Conscrypt. The rollout target is Android 9+. Only Android 13, 15 and
  17 have been measured, and the README says so.
- Built against OkHttp 4.12.0; tested with 4.12.0 and 5.1.0. The app's own newer version is used if it has one.
- Compiled with Kotlin language and library version 1.9, so apps on older Kotlin can still use it.
- Adds about 2.8 MB per device. Conscrypt's AAR already carries its R8 rules.

## Sample

Three rows, each with a host, its live status and a "Send request" button:

| State | Host |
|---|---|
| Compatible | `www.cloudflare.com` |
| Not compatible | `github.com` |
| Unknown | `expired.badssl.com` (certificate rejected, or connection reset by the server) |

`github.com` chose X25519 on 21 December 2026 when offered hybrid from a PC; this must be confirmed on a phone.
It could change at any time, so `tls-v1-2.badssl.com:1012` (TLS 1.2 only) is the backup. The sample shows its
own wording and colours, to demonstrate that apps decide these.

## README

Setup, the few lines of code, what each status means, minimum OS, and these limits:
- Pinning: `CertificatePinner` and network security config, stated according to the test results.
- WebView, SDKs with their own networking, HttpsURLConnection and Cronet are not covered.
- WebSockets use hybrid but their status is not reported, because OkHttp skips network interceptors for them.
- The cached-redirect limit described under "Status rules".
- Status describes the phone's own connection. An inspecting proxy or a CDN hides what is behind it.
- Some servers reset connections that offer hybrid. The library does not retry without it; apps use a second
  client without `enablePqc()` for such servers.
- Apps must update the library to receive Conscrypt security fixes.

## Tests

1. **Unit tests**, run with OkHttp 4 and 5: every status rule, redirects, failures, cache, double enabling, and
   that a custom trust manager is kept.
2. **Phone tests**, on Pixel 4, Galaxy A14 and Galaxy A17:
   - the three states against real hosts;
   - expired and wrong-host certificates rejected;
   - right and wrong pins, through both `CertificatePinner` and network security config;
   - a minified sample build.
3. **POC rerun**: 10 fresh and 10 warm requests per OkHttp version and phone, comparing the library's status
   with Cloudflare's `kex`. Any disagreement is a failure. Results go in a short results page and `evidence/`.

If network security config pins turn out not to work, that is documented as a limit and raised before release.

## Release

JitPack builds the library from a git tag of the public repo:
`com.github.anumshafiq-android.PqcPoc:pqc:1.0.0`. Before announcing it, a separate empty project must resolve
and build with that line. Pushing, merging and tagging each happen only on the owner's go-ahead.

The Kotlin package will be `io.github.anumshafiqandroid.pqc`. It is hard to change once apps import it, so it
needs confirming now.

Estimated date: 23 December 2026, provided all three phones are available by the end of 22 December.

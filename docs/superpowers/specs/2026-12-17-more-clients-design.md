# More HTTP clients and PQC-requested options: design

Date: 2026-12-17 · Branch: `poc/android-pqc` · Status: approved in conversation

## Goal

Cover the other ways an Android app makes HTTPS calls, so the POC shows which of them negotiate
X25519MLKEM768 with Cloudflare, as shipped and (where possible) when requested:

- the phone's own TLS with the hybrid group requested (plain OkHttp and Retrofit);
- Android's built-in `HttpsURLConnection`, default and requested;
- Cronet, from Google Play services and embedded in the app.

Out of scope: WebView, Bouncy Castle JSSE, Ktor (runs on OkHttp), Cronet underneath OkHttp (`cronet-okhttp`).

## Decisions

| Question | Decision |
|---|---|
| Options to add | Platform + PQC requested, HttpsURLConnection, Cronet |
| Cronet source | Both, selectable: Play services and embedded |
| How to drive Cronet | Cronet's own `UrlRequest` API (keeps handshake timing and reuse) |

## New options in the Library row

The five existing options are unchanged.

| Enum | Label | TLS stack |
|---|---|---|
| `OKHTTP_PQC` | OkHttp, PQC requested | `AndroidOpenSSL` (pinned) + `jdk.tls.namedGroups` |
| `RETROFIT_PQC` | Retrofit, PQC requested | same |
| `URLCONNECTION` | HttpsURLConnection | Platform default |
| `URLCONNECTION_PQC` | HttpsURLConnection, PQC requested | Platform default + `jdk.tls.namedGroups` |
| `CRONET_PLAY` | Cronet (Play services) | Chromium BoringSSL from Play services |
| `CRONET_EMBEDDED` | Cronet (embedded) | Chromium BoringSSL bundled in the app |

`jdk.tls.namedGroups` is set to `X25519MLKEM768,X25519` only while the request runs, using the existing
`withNamedGroups` helper (`net/NamedGroupsProperty.kt`). Runs never overlap, so this is safe.

## Components

### Platform PQC requested (`OkHttpProbe`, `RetrofitProbe`)
Both probes take `requestPqc: Boolean` (default false). When true:
- `library` is `OKHTTP_PQC` / `RETROFIT_PQC`;
- `execute` runs inside `withNamedGroups(PQC_NAMED_GROUPS) { ... }`;
- they use their own pinned socket factory (a second `PlatformTlsPin` instance), so OkHttp's connection pool
  never hands a PQC run a connection opened without the request, or the other way round.

### `net/UrlConnectionProbe.kt` (new)
A `TlsProbe` (not `OkHttpBasedProbe`; it has no OkHttp events). Constructor `(requestPqc: Boolean)`.
- Uses `URL(url).openConnection() as HttpsURLConnection`, GET, no redirects, 15 s connect/read timeouts,
  body read capped at `MAX_BODY_BYTES`. Default trust manager and hostname verifier are kept.
- Sets a `RecordingSocketFactory`: a pass-through `SSLSocketFactory` wrapping
  `HttpsURLConnection.getDefaultSSLSocketFactory()`. Every socket it creates is recorded: its class name,
  and a `HandshakeCompletedListener` that records handshake end time; handshake start is taken when the
  socket is created by the factory (`createSocket`), so handshake time includes the TCP-to-TLS step on that
  socket. It changes nothing about the sockets.
- FRESH: a new `RecordingSocketFactory` per run (the built-in client pools connections per factory, so a new
  factory means a new connection). WARM: one factory reused across WARM runs.
- Reuse: `Reuse.YES` if no socket was created during the run, `Reuse.NO` if one was.
- Reported fields: HTTP code, protocol (`http/1.1` unless the connection reports otherwise), body, TLS
  version and cipher suite from the connection's `SSLSession` where available, socket class, provider label
  `TlsProviders.platformLabel()`.
- Errors are captured into `RawOutcome.error`, never thrown; cancellation is rethrown as in `OkHttpBasedProbe`.

### `net/CronetProbe.kt` (new) and `net/CronetEngines.kt` (new)
- Dependencies: `com.google.android.gms:play-services-cronet:18.1.1` and
  `org.chromium.net:cronet-embedded:500.1.0` (which also brings `cronet-api`).
- `CronetEngines.create(context, source)`: `source` is `PLAY_SERVICES` or `EMBEDDED`.
  - `PLAY_SERVICES`: first `CronetProviderInstaller.installProvider(context)` (await the task), then use the
    enabled provider named `Google-Play-Services-Cronet-Provider`.
  - `EMBEDDED`: the enabled provider named `App-Packaged-Cronet-Provider`.
  - Never the fallback provider (`Fallback-Cronet-Provider`, which is plain HttpURLConnection).
  - Not found / not enabled → `CronetUnavailable` with the reason.
- `CronetProbe(context, source)`: a `TlsProbe`.
  - FRESH: shut down the previous engine, create a new one; WARM: reuse the current engine.
  - One GET via `UrlRequest` with a callback that reads the body (capped at `MAX_BODY_BYTES`), no redirects
    (`followRedirect` not called; a 3xx is reported as-is), 30 s overall timeout.
  - A `RequestFinishedInfo.Listener` provides metrics: handshake = `sslEnd - sslStart`, total is
    wall-clock from request start to completion, engine start-up excluded (not `requestEnd - requestStart`), reuse from `socketReused`; protocol from `UrlResponseInfo.negotiatedProtocol`.
  - `tlsProvider` = `"Cronet <engine version> (<provider name>)"`; `socketClass` = the provider name on success (null on a failed run)
    (Cronet has no Java socket); TLS version and cipher suite are not available locally (null).
  - Install, engine or request failures become a failed run with the reason, never a crash.
  - No PQC option: Cronet has no key-exchange group setting; Chromium's defaults decide.

### Model, UI, exports
- `Library` gains the six entries above.
- `ErrorDescriber`: "Cronet unavailable" summary for `CronetUnavailable`.
- History header: one line per Cronet option with its `tlsProvider`, like the Play services line.
- The view model registers the new probes. File names use the existing label-based tag.

## Status rule

Unchanged: status comes only from Cloudflare trace `kex`.

## Error handling

| Case | Result |
|---|---|
| Play services Cronet not installable / no Google Play | Failed run, "Cronet unavailable: …" |
| Embedded provider missing (e.g. unsupported CPU type) | Failed run, "Cronet unavailable: …" |
| Handshake, certificate or HTTP error | Failed run, existing descriptions |
| Run cancelled during a PQC-requested run | `jdk.tls.namedGroups` restored in `finally` |

## Testing

Unit tests (JVM):
- `UrlConnectionProbe` against an HTTPS `MockWebServer` (okhttp-tls held certificate, trust injected through
  a test-only constructor parameter): HTTP 200 and body; FRESH creates a socket (`Reuse.NO`); a WARM run after
  a WARM run reuses (`Reuse.YES`); PQC option sets the property during the request and restores it; a failed
  handshake is a failed run, not a crash, and does not wait for the handshake listener.
- `OkHttpProbe`/`RetrofitProbe` with `requestPqc = true`: library value, property set during the request and
  restored, and the PQC and default probes do not share a pooled connection.
- `ErrorDescriber` for `CronetUnavailable`; table header line for Cronet rows.

Device tests:
- `MoreClientsSmokeTest`: each new option returns HTTP 200 with a Cloudflare `kex` and TLS 1.3 from the trace;
  logs kex, provider and socket class. Cronet tests log and skip (JUnit `assume`) when the provider is
  unavailable, rather than fail.
- `CertificateValidationTest`: expired and wrong-host certificates are rejected for HttpsURLConnection,
  Cronet (Play services) and Cronet (embedded).

Evidence: FRESH and WARM batches of 10 for each new option on the Galaxy A17, Galaxy A14 and Pixel 4.

## Costs and limits

- APK size grows by the embedded Cronet native libraries (measured during implementation and recorded).
- HttpsURLConnection gives no DNS/connect breakdown; its handshake time is measured from socket creation.
- Cronet cannot request groups and has no Java socket; its TLS version and cipher come only from the trace.
- Play services Cronet needs Google Play and may change with Play services updates; results record the
  engine version.

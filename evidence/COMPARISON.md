# Android PQC handshake evidence — comparison

Endpoint: `https://www.cloudflare.com/cdn-cgi/trace` · collected 2026-12-17 · source files are in the folders next to this one, filed by device and OkHttp version.

## Result

**Bundled Conscrypt 2.10.0 negotiated hybrid post-quantum TLS; the phone's own TLS never did.**

- **Phone's own TLS:** all 153 runs, on 3 phones, with OkHttp 4.12.0 and 5.1.0, through both OkHttp and Retrofit 3.0.0, reported `kex=X25519` and are marked *Classical fallback*. Every run used TLS 1.3, returned HTTP 200, and ran on the phone's `AndroidOpenSSL` (Conscrypt) provider.
- **OkHttp + bundled Conscrypt 2.10.0:** all 165 runs reported `kex=X25519MLKEM768` and are marked *Hybrid PQC negotiated*. That covers all 3 phones (Android 13, 15 and 17), both OkHttp versions, and Wi-Fi and mobile data. The phone's TLS stack reported the same group on every saved result (`X25519MLKEM768 (local: X25519MLKEM768)`).

### Phone's own TLS (`AndroidOpenSSL`)

| Device | Android (API) | OkHttp | Runs | Key exchange | Status |
|---|---|---|---|---|---|
| Google Pixel 4 | 13 (33) | 4.12.0 | 22 | X25519 | Classical fallback |
| Google Pixel 4 | 13 (33) | 5.1.0 | 22 | X25519 | Classical fallback |
| Samsung Galaxy A14 (SM-A145F) | 15 (35) | 4.12.0 | 32 | X25519 | Classical fallback |
| Samsung Galaxy A14 (SM-A145F) | 15 (35) | 5.1.0 | 22 | X25519 | Classical fallback |
| Samsung Galaxy A17 (SM-A175F) | 17 (37) | 4.12.0 | 33 | X25519 | Classical fallback |
| Samsung Galaxy A17 (SM-A175F) | 17 (37) | 5.1.0 | 22 | X25519 | Classical fallback |

### OkHttp + bundled Conscrypt 2.10.0

| Device | Android (API) | OkHttp | Runs (fresh + warm) | Key exchange (Cloudflare / phone) | Status |
|---|---|---|---|---|---|
| Google Pixel 4 | 13 (33) | 4.12.0 | 22 (11 + 11) | X25519MLKEM768 / X25519MLKEM768 | Hybrid PQC negotiated |
| Google Pixel 4 | 13 (33) | 5.1.0 | 22 (11 + 11) | X25519MLKEM768 / X25519MLKEM768 | Hybrid PQC negotiated |
| Samsung Galaxy A14 (SM-A145F) | 15 (35) | 4.12.0 | 22 (11 + 11) | X25519MLKEM768 / X25519MLKEM768 | Hybrid PQC negotiated |
| Samsung Galaxy A14 (SM-A145F) | 15 (35) | 5.1.0 | 22 (11 + 11) | X25519MLKEM768 / X25519MLKEM768 | Hybrid PQC negotiated |
| Samsung Galaxy A17 (SM-A175F) | 17 (37) | 4.12.0 | 33 (11 + 22; 11 warm on mobile data) | X25519MLKEM768 / X25519MLKEM768 | Hybrid PQC negotiated |
| Samsung Galaxy A17 (SM-A175F) | 17 (37) | 5.1.0 | 44 (22 + 22; half on mobile data) | X25519MLKEM768 / X25519MLKEM768 | Hybrid PQC negotiated |

## Certificate validation (TC10)

Expired certificate (OkHttp) and wrong-host certificate (Retrofit) were rejected on every device with both OkHttp versions. On the Pixel 4 the OkHttp 4 run first timed out while connecting (never reached the certificate check); the rerun passed.

With bundled Conscrypt, the expired and wrong-host certificates were also rejected on all three phones with both OkHttp versions. No run ever accepted a bad certificate.

Some runs failed before the certificate check could happen, because the connection to `badssl.com` was reset or timed out. On the Pixel 4 we repeated each certificate test 8 times per build:

| Test (Pixel 4, 16 runs: 8 per build) | Rejected the certificate | Connection broke first |
|---|---|---|
| Phone's own TLS, expired certificate | 14 / 16 | 2 |
| Bundled Conscrypt, expired certificate | 10 / 16 | 6 |
| Bundled Conscrypt, wrong host | 9 / 16 | 7 |

The error text was recorded only for the last 3 of the 8 rounds. Those 7 failures, all on bundled Conscrypt, were 6 "Connection reset" and 1 time-out while connecting; none was a certificate being accepted.

The same reset happened once on the Galaxy A17 and never on the Galaxy A14; Cloudflare connections over bundled Conscrypt never failed. A likely cause, not yet confirmed with a packet capture: the hybrid ClientHello is about 1.2 KB larger (the ML-KEM-768 key share), and some server or network equipment on the path to `badssl.com` resets connections that send a ClientHello this large. That is a known risk when rolling out post-quantum TLS. The bundled stack uses the phone's default certificate store and OkHttp's default hostname check, so validation is not weakened.

## Request time (total ms, fresh connections)

| Device | Network | OkHttp 4 build: OkHttp / Retrofit median | OkHttp 5 build: OkHttp / Retrofit median |
|---|---|---|---|
| Pixel 4, Android 13 | Wi-Fi | 156 / 64 | 75 / 61 |
| Galaxy A17, Android 17 | Wi-Fi | 44 / 92 | 54 / 58 |
| Galaxy A17, Android 17 | Mobile data | — / 4,597 (Retrofit) | — |
| Galaxy A14, Android 15 | Wi-Fi | — / 320 (1 fresh run) | 95 / 101 |

| Device | Network | OkHttp + bundled Conscrypt, OkHttp 4 build: fresh / warm median | OkHttp 5 build: fresh / warm median |
|---|---|---|---|
| Pixel 4, Android 13 | Wi-Fi | 153 / 100 | 75 / 32 |
| Galaxy A14, Android 15 | Wi-Fi | 92 / 31 | 96 / 34 |
| Galaxy A17, Android 17 | Wi-Fi | 69 / 29 | 59 / 28 |
| Galaxy A17, Android 17 | Mobile data | — / 2,148 | 1,707 / 447 |

On the Galaxy A14, hybrid key exchange cost no visible time: fresh medians with bundled Conscrypt (92–96 ms) are in line with the phone's own TLS in the OkHttp 5 build (95–101 ms). Hybrid handshakes were 15–27 ms, apart from the first run in each app (149–176 ms, which includes loading the bundled library). On the Pixel 4, fresh medians with bundled Conscrypt (153 and 75 ms) match the phone's own TLS in the same builds (156 and 75 ms for OkHttp). On the Galaxy A17 the Wi-Fi picture is the same (fresh medians 59–69 ms with bundled Conscrypt against 44–92 ms with the phone's own TLS; hybrid handshakes mostly 11–49 ms).

Mobile data on the A17 was much slower, as with the phone's own TLS earlier: hybrid handshakes took 0.33–1.3 s and fresh requests had a median of 1.7 s. Carrier and radio conditions vary too much between the two sessions to compare them as a cost of hybrid key exchange. Hybrid was negotiated on every mobile-data run. In the OkHttp 4 build, the first warm run after switching to mobile data made a new connection (11.4 s, `Reused: No`), because the app clears pooled connections when the network changes.

Warm (reused) connections on the Galaxy A14 took a median of about 30–40 ms. Fresh-connection handshakes on Wi-Fi were mostly 7–60 ms; on mobile data 0.35–7 s.

The Pixel 4 OkHttp-4 OkHttp average (249 ms) is pulled up by one 1,248 ms run; its median is 156 ms.

## What this means

On these phones the app's default TLS stack (OkHttp/Retrofit over the platform Conscrypt provider) offers only classical X25519, and the OkHttp version makes no difference, because both use the platform TLS.

Shipping Conscrypt 2.10.0 inside the app changes that. The same OkHttp code over the bundled provider negotiated X25519MLKEM768 on every run on Android 13, 15 and 17, over Wi-Fi and mobile data, without waiting for an OS update. The costs: the app grows by the bundled native libraries, and the app must keep Conscrypt updated itself, because the bundled copy does not get the phone's security updates. The larger hybrid ClientHello may also be reset by some servers or networks (see Certificate validation above), so an app shipping this should be tested against its own back-end and on the networks its users actually use.

## Privacy

The exported files contain no Wi-Fi network names (shown as `Wi-Fi #N` or `Wi-Fi (name unavailable)`) and none of the devices' IP addresses; the trace's `ip`, `uag` and `loc` are redacted. The trace still includes `colo=ISB`, Cloudflare's Islamabad data centre, which reveals the approximate city. The Galaxy A17 mobile-data rows name the carrier.

## Play services TLS (Galaxy A17, Android 17, okhttp4 app, Wi-Fi, 2026-12-17 15:36–15:37 UTC)

Files: `SM-A175F_Android17_API37/playservices_okhttp4/`. Play services 26.48.32; provider `GmsCore_OpenSSL 1.0`.

| Option | Mode | Runs ok | kex | Median total | Avg total |
|---|---|---|---|---|---|
| OkHttp + Play services TLS | FRESH | 11/11 | X25519 | 88 ms | 118.8 ms |
| OkHttp + Play services TLS | WARM | 11/11 | X25519 | 32 ms | 55.5 ms |
| OkHttp + Play services TLS, PQC requested | FRESH | 11/11 | X25519MLKEM768 | 58 ms | 64.7 ms |
| OkHttp + Play services TLS, PQC requested | WARM | 10/10 | X25519MLKEM768 | 28 ms | 27.7 ms |

- Socket class for both options: `com.android.org.conscrypt.Java8EngineSocket` (the phone's built-in Conscrypt).
  Play services logged "Installed default security provider AndroidOpenSSL (via CompatProvider)" and found no
  separate provider module, so on this phone `GmsCore_OpenSSL` wraps the platform Conscrypt.
- Default: classical X25519, same as the phone's own TLS. Requesting `jdk.tls.namedGroups=X25519MLKEM768,X25519`
  for the run gives hybrid on every run, without a bundled library.
- okhttp5 app (OkHttp 5.1.0), same phone and session, 15:39–15:40 UTC, files `playservices_okhttp5/`:

| Option | Mode | Runs ok | kex | Median total | Avg total |
|---|---|---|---|---|---|
| OkHttp + Play services TLS | FRESH | 11/11 | X25519 | 46 ms | 82.5 ms |
| OkHttp + Play services TLS | WARM | 11/11 | X25519 | 26 ms | 46.5 ms |
| OkHttp + Play services TLS, PQC requested | FRESH | 11/11 | X25519MLKEM768 | 49 ms | 53.8 ms |
| OkHttp + Play services TLS, PQC requested | WARM | 11/11 | X25519MLKEM768 | 29 ms | 32.0 ms |

  Same socket class and provider as okhttp4. OkHttp version makes no difference.
- Not yet collected: plain OkHttp spot-check after the Play services runs (the device test confirmed it
  stays on AndroidOpenSSL with X25519), Galaxy A14 and Pixel 4.

## More clients (Galaxy A17, Android 17, Wi-Fi, 2026-12-17 18:50–18:54 UTC)

Files: `SM-A175F_Android17_API37/moreclients_okhttp4/` and `moreclients_okhttp5/`.
Cronet (Play services) = Chromium 159.0.8154.33; Cronet (embedded) = Chromium 155.0.8059.16.
"PQC requested" = `jdk.tls.namedGroups=X25519MLKEM768,X25519` set for the run, on the phone's own TLS
(`AndroidOpenSSL`, socket `com.android.org.conscrypt.Java8EngineSocket`). Cronet has no such setting.

Key exchange, every run (okhttp4 and okhttp5 apps, batches and spot checks):

| Option | Runs | kex |
|---|---|---|
| OkHttp / Retrofit (default, spot check) | 3/3 | X25519 |
| OkHttp, PQC requested | 15/15 | X25519MLKEM768 |
| Retrofit, PQC requested | 15/15 | X25519MLKEM768 |
| HttpsURLConnection | 6/6 | X25519 |
| HttpsURLConnection, PQC requested | 16/16 | X25519MLKEM768 |
| Cronet (Play services) | 15/15 | X25519MLKEM768 (default) |
| Cronet (embedded) | 26/26 | X25519MLKEM768 (default) |

Batches of 11 (okhttp4 app, file `..._20261217-185216.csv`):

| Option | Mode | Runs ok | kex | Median total | Avg total |
|---|---|---|---|---|---|
| OkHttp, PQC requested | FRESH | 11/11 | X25519MLKEM768 | 60 ms | 83.7 ms |
| Retrofit, PQC requested | FRESH | 11/11 | X25519MLKEM768 | 519 ms | 506.3 ms |
| HttpsURLConnection, PQC requested | FRESH | 11/11 | X25519MLKEM768 | 486 ms | 487.1 ms |
| Cronet (Play services) | FRESH | 11/11 | X25519MLKEM768 | 491 ms | 467.3 ms |
| Cronet (embedded) | FRESH | 11/11 | X25519MLKEM768 | 481 ms | 447.6 ms |
| Cronet (embedded) | WARM | 11/11 | X25519MLKEM768 | 43 ms | 115.1 ms |

- **Times are not comparable between options in this session.** At 18:51:07 UTC the Wi-Fi path slowed for every
  client: handshakes went from about 15 ms to about 230 ms. Only the OkHttp PQC batch ran before that. In the
  single runs just before (18:50), all six options took 88–213 ms in total, in line with the earlier sessions.
- Other batches (HttpsURLConnection default, WARM for the PQC-requested options and Cronet Play services) were
  collected as single spot checks only; okhttp5 has one FRESH and one WARM run per option, all matching okhttp4.
- WARM reuse works for every new option (`Reused = Yes` on the second WARM run).
- Not yet collected: batches on the Galaxy A14 and Pixel 4.

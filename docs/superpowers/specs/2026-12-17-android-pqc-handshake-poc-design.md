# Android PQC Handshake POC — Design Spec

- **Date:** 2026-12-17
- **Source assignment:** "PQC Handshake POC for Mobile Applications — Phase 1" (16 Dec 2026), Developer 1 / Native Android
- **Timebox:** 1 working day (8 hours)
- **Status:** Design approved section by section; awaiting spec review

---

## 1. Goal

Build a standalone Android diagnostic app that sends a GET request to
`https://www.cloudflare.com/cdn-cgi/trace` using **OkHttp** and **Retrofit** on the
**default platform TLS provider (Conscrypt)**, and reports, with evidence, whether the
connection negotiated **hybrid post-quantum key exchange (`X25519MLKEM768`)** or a
classical group.

The app must produce: per-run result tables, a session history table, saved table
images, CSV/text exports, and data for the assignment's results matrix (section 9) and
performance table (section 8).

### In scope
- OkHttp and Retrofit on the platform TLS provider
- Android 17 device and one older Android device
- Fresh vs warm (pooled) connections, single runs and ×10 batches
- Wi-Fi name / carrier recording so results can be compared across networks
- Table images, CSV and text exports with redaction

### Out of scope (Phase 1)
- Bundled Conscrypt, Cronet, HttpURLConnection (see §9 for when to add one)
- Data at rest, app signing, PQC certificates, backend/DevOps, production migration
- Controlled server-side TLS policies (Phase 2)

### Assumptions
- **minSdk 29 (Android 10).** MediaStore saves need no storage permission from API 29,
  and Conscrypt is a Mainline-updatable module from Android 10. If the "older" device
  is below Android 10, minSdk and the save path must be revisited.
- Kotlin, Jetpack Compose, single Gradle module.
- Library versions are pinned in Gradle and read back at runtime (see §3); the spec
  does not fix exact versions.

---

## 2. Background (why the app reports what it reports)

- The Android/Java `SSLSession` API does **not** expose the negotiated key exchange
  group. The **`kex` field in the Cloudflare trace response is the primary evidence**.
- Retrofit has no TLS of its own; it uses OkHttp, which uses the platform Conscrypt
  (BoringSSL). OkHttp and Retrofit results are expected to match and are recorded as
  sharing one TLS stack, not as independent implementations.
- PQC must never be inferred from HTTP 200, TLS 1.3, device model or library version.
- A classical result shows that connection was classical, not that the device is
  incapable of PQC.

---

## 3. Architecture and components

Single module, package `pqcpoc`.

| Component | Responsibility |
|---|---|
| `DeviceInfoCollector` | `Build.MANUFACTURER`, `Build.MODEL`, `Build.VERSION.RELEASE`, `SDK_INT`; `OkHttp.VERSION`; Retrofit version via `BuildConfig.RETROFIT_VERSION` (set from Gradle); active TLS provider = `SSLContext.getDefault().provider` name + version; full `Security.getProviders()` list |
| `NetworkInfoProvider` | Network type (Wi-Fi / mobile / other); Wi-Fi name (SSID) or carrier name; VPN detection (`NetworkCapabilities.TRANSPORT_VPN`); system proxy detection (`ConnectivityManager.getDefaultProxy()`); emits changes live |
| `TlsProbe` (interface) | `suspend fun run(url: String, mode: ConnMode): ProbeResult`; `ConnMode = FRESH \| WARM` |
| `OkHttpProbe` | Plain `OkHttpClient` GET |
| `RetrofitProbe` | `@Streaming @GET suspend fun trace(@Url url: String): Response<ResponseBody>`; the body is read capped at 64 KiB (`@Url` so the editable URL field works), built on the same OkHttp client configuration |
| `TimingEventListener` | OkHttp `EventListener` recording `callStart`, `dnsStart/End`, `connectStart`, `secureConnectStart/End`, `connectionAcquired`, `callEnd`, `callFailed` |
| `TraceParser` | Plain-text `key=value` lines → `Map<String, String>` |
| `KexClassifier` | Maps parsed trace / exception → `Status` (see §5) |
| `Redactor` | Removes `ip`, `loc`, `uag` from the raw trace; anonymises Wi-Fi names when the privacy setting is off |
| `ResultLog` | In-memory list of `ProbeResult` for the session; computes stats |
| `TableImageRenderer` | Draws a table (header, rows, footer, grid, coloured status cell) onto a `Bitmap` via `Canvas`, any number of rows |
| `EvidenceExporter` | Saves PNG to `Pictures/PQC-POC/` and matching `.txt`/`.csv` to `Download/PQC-POC/` via MediaStore; opens the share sheet; copies text to clipboard |
| `DiagnosticsViewModel` | UI state; runs probes on `Dispatchers.IO`; batch + cancel |
| `MainScreen` | Single scrolling Compose screen (§6) |

### Shared OkHttp client configuration
- Default platform `SSLSocketFactory` and `TrustManager` — **never replaced or relaxed**
- `retryOnConnectionFailure(false)` — one run = one attempt
- Connect timeout 15 s, read timeout 15 s
- `TimingEventListener` attached via `eventListenerFactory`
- No custom headers; nothing but the plain GET is sent

### `ProbeResult` fields
`runId`, `timestampUtc`, `library` (OkHttp | Retrofit), `libraryVersion`, `mode`
(FRESH | WARM), `network` (type, displayName, anonymisedLabel), `vpnOrProxyDetected`,
`httpCode`, `tlsVersionTrace`, `tlsVersionLocal` (`response.handshake?.tlsVersion`),
`cipherSuite` (`response.handshake?.cipherSuite`), `kex`, `httpProtocol`, `colo`,
`handshakeMs` (nullable), `totalMs`, `reused` (Yes | No | Unknown), `status`,
`errorClass`, `errorMessage`, `rawTraceRedacted`, `networkChangedDuringBatch`.

---

## 4. Data flow

```
Run Test tapped
 → ViewModel selects probe (OkHttp | Retrofit) and mode
 → FRESH: client.connectionPool.evictAll() before the call   |  WARM: keep the pool
 → NetworkInfoProvider snapshot taken
 → probe GET; TimingEventListener records timings;
   response.handshake gives tlsVersion + cipherSuite
 → TraceParser → KexClassifier → ProbeResult
 → Redactor → ResultLog → UI (result table + history row)
```

**Run ×10:** repeats the flow 10 times for the selected probe + mode. A failure does
not stop the batch. Cancel stops it after the in-flight request. If the network
changes mid-batch, affected rows are flagged and stats are split by network.

### Timing and reuse
- `handshakeMs` = `secureConnectEnd − secureConnectStart`; `Unavailable` when those
  events did not fire (e.g. reused connection).
- `totalMs` = `callEnd − callStart`. Never labelled as handshake time.
- `reused = Yes` when `connectionAcquired` fires without `connectStart`.
- FRESH forces a new connection but TLS 1.3 may still resume a prior session. Label is
  "fresh connection", not "full handshake". `kex` remains valid either way.

---

## 5. Status classification

| Condition | Status | Colour |
|---|---|---|
| `kex == "X25519MLKEM768"` | Hybrid PQC negotiated | Green |
| `kex` in known classical set (`X25519`, `X448`, `P-256`, `P-384`, `P-521`, `secp256r1`, `secp384r1`, `secp521r1`) | Classical fallback | Yellow |
| Request threw before a response | Handshake failed (with actual error) | Red |
| Response received but `kex` missing, empty or unrecognised | Unverified (raw value shown) | Grey |

The exact casing/format of Cloudflare's `kex` values is confirmed on the first real
run; the classifier compares case-insensitively.

---

## 6. Screen layout

One scrolling screen:

1. **Header + warning banner** — shown only when a VPN or system proxy is detected:
   "Results may reflect the proxy's TLS, not this app's connection."
2. **Device & environment** (expandable) — device, OS/API, OkHttp + Retrofit
   versions, active TLS provider, network (type + Wi-Fi name / carrier, live),
   full security provider list.
3. **Test setup** — URL (prefilled with the Cloudflare trace URL), Library
   (OkHttp | Retrofit), Mode (Fresh | Warm), **Run Test**, **Run ×10**, **Cancel**.
   **Network label** text field appears when the Wi-Fi name is unavailable.
4. **Latest result** — Result table (§7.1), buttons **Save table image**,
   **Share**, **Copy as text**.
5. **History & stats** — History table (§7.2), buttons **Save history image**,
   **Export CSV**, **Clear**.
6. **Settings** — "Include Wi-Fi name in exported images/CSV" (default on).

---

## 7. Output tables

Any value that cannot be measured is shown as **Unavailable**.

### 7.1 Result table (per run, Field | Value)

| Field | Source |
|---|---|
| Timestamp / Run | UTC time · run number |
| Device / OS | `Build` + `VERSION` |
| Networking / Endpoint | library + version / "Cloudflare trace" |
| TLS provider | `SSLContext.getDefault().provider` |
| Connection mode | FRESH / WARM |
| Network / Wi-Fi name | type / SSID, carrier, or user label |
| Connection status / HTTP | Successful or Failed / HTTP code |
| TLS version | trace `tls` (local `handshake.tlsVersion` shown alongside) |
| Key exchange group | trace `kex` |
| Cipher suite | `handshake.cipherSuite` |
| Certificate validation | "Passed (default, not modified)" or the failure |
| Handshake / total request | `handshakeMs` / `totalMs` |
| Session reused | Yes / No / Unknown |
| Verification source | "Cloudflare trace response: tls, kex" |
| Status | classification + colour |
| Error | exception class + message (failed runs only) |
| Raw trace (redacted) | full trace, `ip`/`loc`/`uag` → `[REDACTED]` |

### 7.2 History table (all runs)

Columns: `# | Time | Library | Mode | TLS | kex | Status | Handshake ms | Total ms | Reused | Network`

- **Header:** device, OS, TLS provider, library versions.
- **Footer:** per (library + mode + network) group: average total ms, median total
  ms, success rate (`ok/n`), negotiated group(s). Rows flagged "network changed" are
  marked with ⚠.

### 7.3 Image and file export
- Rendered by `TableImageRenderer` (Canvas, monospace, grid, coloured status cell),
  identical across devices and independent of screen size or row count.
- PNG images are saved to `Pictures/PQC-POC/`; the matching `.txt`/`.csv` files go to
  `Download/PQC-POC/` (Android's MediaStore only accepts image files in Pictures):
  - `pqc_result_<Library>_API<sdk>_<MODE>_<yyyyMMdd-HHmmss>.png` + `.txt`
  - `pqc_history_API<sdk>_<yyyyMMdd-HHmmss>.png` + `.csv`
- Images are generated from the app's output. Literal screenshots remain available via
  the phone's screenshot keys or `adb exec-out screencap -p > file.png`. The app does
  not set `FLAG_SECURE`.

---

## 8. Network name (Wi-Fi SSID)

- Requires runtime `ACCESS_FINE_LOCATION` (rationale: "Used only to show the Wi-Fi
  name in test results"), location services on, plus `ACCESS_NETWORK_STATE` and
  `ACCESS_WIFI_STATE`.
- API 31+: `ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO)` →
  `NetworkCapabilities.transportInfo as WifiInfo`. API 29–30:
  `WifiManager.connectionInfo.ssid`.
- Permission denied / location off / `<unknown ssid>` → "Wi-Fi (name unavailable)"
  and the Network label field is shown.
- Mobile data → "Mobile: <`TelephonyManager.networkOperatorName`>" (no permission).
- Privacy setting off → exports show `Wi-Fi #1`, `Wi-Fi #2`, … (stable per network
  within the session). BSSID and device IP are never collected.

---

## 9. Error handling

| Event | Detection | Result |
|---|---|---|
| No network / DNS | `UnknownHostException` | Failed: "DNS/network unavailable" |
| TLS handshake failure | `SSLHandshakeException` | Failed with full message |
| Certificate failure | `SSLPeerUnverifiedException`, `CertPathValidatorException` | Failed: "Certificate validation failed" — never bypassed |
| Timeout | `SocketTimeoutException` | Failed: "Timeout" |
| Non-200 HTTP | response code | Classified by `kex` if present; HTTP code shown |
| Empty body / no `kex` / unknown `kex` | parser + classifier | Unverified |
| VPN or proxy active | `NetworkInfoProvider` | Banner + flag on each result |
| Network changes mid-batch | `NetworkInfoProvider` | Rows flagged; stats split |
| Any other exception | catch-all in probe | Failed with class + message; app never crashes |

**When to add an alternative provider:** if a reviewer requires an app-side classical
or hybrid comparison the default stack cannot provide, add a `TlsProbe` implementation
for bundled Conscrypt or Cronet. No other component changes.

---

## 10. Testing and verification

### 10.1 Automated
- **Unit (JUnit):** `TraceParser` (normal, unknown keys, blank lines, `\r\n`, empty);
  `KexClassifier` (hybrid, classical, missing, unknown, exception); `Redactor` (fields
  removed/kept, Wi-Fi anonymisation); stats (average, median odd/even, success rate,
  grouping, split on network change).
- **Integration (OkHttp `MockWebServer`):** canned trace through both probes yields
  identical `ProbeResult`; dropped connection / no response → Failed and batch
  continues; WARM second call → `reused = Yes`, FRESH → `reused = No`.
- **Instrumented (device):** `https://expired.badssl.com/` must fail with a
  certificate error (TC10).

### 10.2 Assignment test cases

| ID | Coverage |
|---|---|
| TC01 | Run Test → HTTP 200 in result table |
| TC02 | Trace `tls` + local `handshake.tlsVersion` |
| TC03 | Green status when `kex = X25519MLKEM768` |
| TC04 | Older device run if it negotiates classical. Otherwise record "classical not reproducible with default stack"; supporting PC check: `curl --curves X25519 https://www.cloudflare.com/cdn-cgi/trace` → `kex=X25519` |
| TC05 | Unit test + grey Unverified status |
| TC06 | Run ×10 + history table |
| TC07 | Build flavors `okhttp4` (4.12.x) and `okhttp5` (5.x), installable side by side (distinct `applicationIdSuffix`) |
| TC08 | Same APKs on Android 17 and older device |
| TC09 | `handshakeMs` + `totalMs` per run |
| TC10 | badssl instrumented test + "Passed" row |

### 10.3 Device procedure (per device)
1. Install both flavors. Direct network: no VPN/proxy; banner must not show.
2. For each library × mode: Run ×10.
3. Optionally switch Wi-Fi network or to mobile data and repeat.
4. Save one result-table image per configuration, the history-table image, and CSV.
5. Transfer values to the assignment's results matrix (§9) and performance table (§8).

### 10.4 Optional Wireshark verification
1. Windows Mobile hotspot on; phone joins it.
2. Wireshark captures on the hotspot interface.
3. One FRESH run in the app.
4. Filter `tls.handshake.type == 2` (Server Hello).
5. Extensions → key_share → Group = `0x11ec` (4588; older Wireshark: "Unknown (4588)").
6. Screenshot and attach to that configuration's evidence.

---

## 11. Deliverables mapping

| Assignment deliverable | Produced by |
|---|---|
| Working app, source, installable build | Gradle project + `okhttp4`/`okhttp5` debug APKs |
| Actual TLS version and group, raw trace, screenshots | Result-table images + `.txt` (redacted raw trace) |
| Compatibility matrix, upgrades, limitations, recommendations | History CSV/images → filled in assignment §9; written notes |
| Certificate validation enabled | Default TLS config, TC10 test, result-table row |

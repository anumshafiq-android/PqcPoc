# PQC for Android (OkHttp and Retrofit)

Makes an app offer hybrid post-quantum key exchange (X25519MLKEM768), and tells the app per host whether it was
used. The library has no UI.

## Setup

`settings.gradle.kts`:

```kotlin
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io")
    }
}
```

App module:

```kotlin
implementation("com.github.anumshafiq-android.PqcPoc:pqc:1.0.0")
```

## Use

```kotlin
import io.github.anumshafiqandroid.pqc.enablePqc

val client = OkHttpClient.Builder()
    // your own timeouts, interceptors, certificate pins
    .enablePqc()          // last
    .build()

val retrofit = Retrofit.Builder().client(client) // the rest is unchanged
```

Read the status when you need it, or watch it:

```kotlin
import io.github.anumshafiqandroid.pqc.Pqc

Pqc.statusOf("api.example.com")   // PqcStatus
Pqc.statuses                      // StateFlow<Map<PqcHost, PqcStatus>>
```

| Status | Meaning |
|---|---|
| `COMPATIBLE` | X25519MLKEM768 was negotiated on the latest connection |
| `NOT_COMPATIBLE` | The latest connection used classical key exchange |
| `UNKNOWN` | No connection yet, the connection failed, the network changed, or the group could not be read |

Show `UNKNOWN` as unknown, never as compatible. Status is kept in memory and is updated by the app's own
requests; the library sends none.

Share one client across the app, as OkHttp recommends. The first `enablePqc()` loads native code, so create the
client off the main thread if start-up time matters.

Call `enablePqc()` again if you later add interceptors with `client.newBuilder()`. It is safe to repeat, and
keeps the status of failed calls on the right host.

**Client certificates:** pass them again, because they cannot be read back from the builder:
`enablePqc(keyManagers)`. Also keep your own `sslSocketFactory` with them, as the fallback.

**Java:** `PqcOkHttp.enablePqc(builder)`, `Pqc.statusOf("api.example.com")` and `Pqc.getStatuses()`, in the package
`io.github.anumshafiqandroid.pqc`.

**Sample:** the [`sample`](../sample) app shows all three states, with `github.com` as a real `NOT_COMPATIBLE` host.

## Requirements

- Android 5.0 (API 21) or later to install. Intended for Android 9 and later. Tested on Android 13 and 15,
  not yet on Android 17.
- OkHttp 4.12 or 5.x. Tested with 4.12.0 and 5.1.0.
- The app compiles against Android SDK 31 or later (`compileSdk`).
- Adds about 2.8 MB per device (bundled Conscrypt 2.10.0) and the `ACCESS_NETWORK_STATE` permission, which
  shows no prompt.
- The server must support X25519MLKEM768. If it does not, the connection still works and is `NOT_COMPATIBLE`.

## Known limits

- **Pinning:** OkHttp's `CertificatePinner` and pins in the network security config both keep working. A custom
  trust manager on the builder is kept, but a custom `SSLSocketFactory` is replaced. Calling
  `sslSocketFactory(...)` after `enablePqc()` turns PQC off.
- **WebView:** not covered. It uses its own network stack.
- **SDK traffic:** not covered, unless the SDK lets you pass in your `OkHttpClient`. HttpsURLConnection and
  Cronet are not covered either.
- **WebSockets:** they use hybrid, but their status is not reported. A failed one may reset the host to `UNKNOWN`.
- **Cached redirects:** if a redirect comes from OkHttp's cache and its target then cannot be reached, the
  target keeps its earlier status and the first host becomes `UNKNOWN`.
- **Secondary processes:** in a process other than the app's main one, hybrid is used but the status is
  `UNKNOWN` on TLS 1.3. The same happens if the app removes `androidx.startup.InitializationProvider` from its
  manifest; remove only the entries you do not want instead.
- **Android 5 and 6:** after a switch between two networks that both stay connected, each host keeps its old
  status until its own next request. On Android 5.0 (API 21) the status is `UNKNOWN` on TLS 1.3.
- **Proxies and CDNs:** the status describes the phone's own connection, not what lies behind the proxy or CDN.
- **Servers that drop hybrid connections:** hybrid adds about 1.2 KB to the first TLS message. Some servers and
  firewalls reset such connections, and the library does not retry without hybrid, so those requests fail. Test
  your own servers and networks before rollout. For a server that does this, use a second client made with a
  new `OkHttpClient.Builder()`. One made with `client.newBuilder()` keeps PQC on.
- **Licence notices:** your app ships Conscrypt (Apache 2.0), so list it in your open-source notices.
- **Security updates:** the bundled Conscrypt is updated only when the app updates this library.
- **If the bundled TLS cannot load:** the app keeps using the phone's TLS. Status is then never `COMPATIBLE`.

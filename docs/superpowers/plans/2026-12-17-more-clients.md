# More HTTP clients and PQC-requested options Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add six options to the POC app: OkHttp and Retrofit with X25519MLKEM768 requested on the phone's own TLS, HttpsURLConnection (default and requested), and Cronet from Play services and embedded.

**Architecture:** The OkHttp and Retrofit probes gain a `requestPqc` flag that wraps the request in the existing `withNamedGroups` helper and uses a second pinned socket factory so PQC and default connections never share a pool. `UrlConnectionProbe` drives `HttpsURLConnection` through a pass-through `RecordingSocketFactory` that records socket class, handshake time and reuse. `CronetProbe` drives Cronet's `UrlRequest` API on an engine chosen by provider name, with timing and reuse from Cronet's request metrics.

**Tech Stack:** Kotlin 2.2.0, AGP 8.10.1, compileSdk/targetSdk 35, minSdk 29, OkHttp 4.12.0/5.1.0 (flavors `okhttp4`/`okhttp5`), Retrofit 3.0.0, `org.chromium.net:cronet-embedded:500.1.0` (Chromium 155), `com.google.android.gms:play-services-cronet:18.1.1`, JUnit 4, MockWebServer + okhttp-tls, AndroidX Test.

**Spec:** `docs/superpowers/specs/2026-12-17-more-clients-design.md`

---

## Ground rules

- Work in `C:\Users\Anum\AndroidStudioProjects\PqcPoc` on branch `poc/android-pqc`. Run commands from the project root in Git Bash.
- Never touch `C:\Users\Anum\AndroidStudioProjects\HAppyBirthday`. Never `git add` the untracked `evidence/` folder; stage only the files a task names.
- Never relax certificate validation: no custom TrustManager or HostnameVerifier in main code (tests may inject a test trust store through the constructor parameters this plan adds).
- Status comes only from Cloudflare's `kex`. No test asserts that a real-network result is hybrid: that is the measurement.
- Every commit message ends with a blank line and `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
- Full unit-test command (all 4 variants): `./gradlew test`. At the start: 102 tests per variant, 0 failures.

## Facts checked for this plan

- Cronet 500.1.0 API (from the AAR): `CronetProvider.getAllProviders(Context)`, `getName()`, `isEnabled()`, `createBuilder()`, constants `PROVIDER_NAME_APP_PACKAGED = "App-Packaged-Cronet-Provider"`, `PROVIDER_NAME_FALLBACK = "Fallback-Cronet-Provider"`; `CronetEngine.Builder.enableHttp2/enableQuic/build`; `CronetEngine.getVersionString()`, `shutdown()`, `newUrlRequestBuilder(url, callback, executor)`; `UrlRequest.Builder.setHttpMethod/disableCache/setRequestFinishedListener/build`; `UrlRequest.Callback` methods `onRedirectReceived/onResponseStarted/onReadCompleted/onSucceeded/onFailed/onCanceled`; `RequestFinishedInfo.Listener(Executor)` with `onRequestFinished(RequestFinishedInfo)`; `RequestFinishedInfo.Metrics` getters `getSslStart/getSslEnd` (Date), `getSocketReused()`; `UrlResponseInfo.getHttpStatusCode/getNegotiatedProtocol`.
- `com.google.android.gms.net.CronetProviderInstaller.PROVIDER_NAME = "Google-Play-Services-Cronet-Provider"`, `installProvider(Context): Task<Void>`.
- `cronet-embedded` 500.1.0 pulls `cronet-bundled` with `libcronet.155.0.8059.16.so`: arm64-v8a 7.3 MB, armeabi-v7a 4.4 MB, x86 7.3 MB, x86_64 8.3 MB (uncompressed). minSdk 24.

## File map

| File | Change | Responsibility |
|---|---|---|
| `app/src/main/java/com/example/pqcpoc/net/PlatformTlsPin.kt` | Modify | Injectable trust; second shared pin for PQC runs |
| `app/src/main/java/com/example/pqcpoc/net/OkHttpProbe.kt`, `RetrofitProbe.kt` | Modify | `requestPqc` flag |
| `app/src/main/java/com/example/pqcpoc/net/RecordingSocketFactory.kt` | Create | Pass-through SSLSocketFactory that records sockets |
| `app/src/main/java/com/example/pqcpoc/net/UrlConnectionProbe.kt` | Create | HttpsURLConnection probe |
| `app/src/main/java/com/example/pqcpoc/net/CronetEngines.kt` | Create | `CronetSource`, `CronetUnavailable`, engine creation by provider name |
| `app/src/main/java/com/example/pqcpoc/net/CronetProbe.kt` | Create | Cronet probe, blocking `cronetGet`, `cronetTimings` |
| `app/src/main/java/com/example/pqcpoc/model/Models.kt` | Modify | Six `Library` entries |
| `app/src/main/java/com/example/pqcpoc/trace/ErrorDescriber.kt` | Modify | Cronet unavailable; Cronet certificate errors |
| `app/src/main/java/com/example/pqcpoc/export/Tables.kt` | Modify | Cronet header lines |
| `app/src/main/java/com/example/pqcpoc/ui/DiagnosticsViewModel.kt` | Modify | Register probes; shut Cronet down |
| `app/build.gradle.kts` | Modify | Cronet dependencies |
| `app/src/test/java/com/example/pqcpoc/net/HttpsTestServer.kt` | Create | Shared HTTPS MockWebServer for tests |
| `app/src/test/java/com/example/pqcpoc/net/PlatformPqcProbeTest.kt` | Create | Tests for Task 1 |
| `app/src/test/java/com/example/pqcpoc/net/UrlConnectionProbeTest.kt` | Create | Tests for Task 2 |
| `app/src/test/java/com/example/pqcpoc/net/CronetTimingsTest.kt` | Create | Tests for Task 3 |
| `app/src/androidTest/java/com/example/pqcpoc/MoreClientsSmokeTest.kt` | Create | Device smoke tests |
| `app/src/androidTest/java/com/example/pqcpoc/CertificateValidationTest.kt` | Modify | TC10 for the new clients |

---

### Task 1: OkHttp and Retrofit with PQC requested

**Files:**
- Create: `app/src/test/java/com/example/pqcpoc/net/HttpsTestServer.kt`
- Create: `app/src/test/java/com/example/pqcpoc/net/PlatformPqcProbeTest.kt`
- Modify: `app/src/main/java/com/example/pqcpoc/model/Models.kt` (enum `Library`)
- Modify: `app/src/main/java/com/example/pqcpoc/net/PlatformTlsPin.kt`
- Modify: `app/src/main/java/com/example/pqcpoc/net/OkHttpProbe.kt`
- Modify: `app/src/main/java/com/example/pqcpoc/net/RetrofitProbe.kt`

- [ ] **Step 1: Shared HTTPS test server**

Create `app/src/test/java/com/example/pqcpoc/net/HttpsTestServer.kt`:

```kotlin
package com.example.pqcpoc.net

import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager

/** HTTPS MockWebServer for "localhost" with its own CA; clients trust it through [trust] / [clientSocketFactory]. */
internal class HttpsTestServer(private val respond: (RecordedRequest) -> MockResponse) : AutoCloseable {
    private val root = HeldCertificate.Builder().certificateAuthority(0).build()
    private val leaf = HeldCertificate.Builder().commonName("localhost").addSubjectAlternativeName("localhost").signedBy(root).build()
    private val clientCerts = HandshakeCertificates.Builder().addTrustedCertificate(root.certificate).build()

    val server = MockWebServer().apply {
        useHttps(HandshakeCertificates.Builder().heldCertificate(leaf, root.certificate).build().sslSocketFactory(), false)
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = respond(request)
        }
        start()
    }

    val trust: X509TrustManager get() = clientCerts.trustManager
    val clientSocketFactory: SSLSocketFactory get() = clientCerts.sslSocketFactory()

    fun url(): String = server.url("/cdn-cgi/trace").newBuilder().host("localhost").build().toString()

    override fun close() = server.shutdown()
}
```

- [ ] **Step 2: Write the failing tests**

Create `app/src/test/java/com/example/pqcpoc/net/PlatformPqcProbeTest.kt`:

```kotlin
package com.example.pqcpoc.net

import com.example.pqcpoc.model.ConnMode
import com.example.pqcpoc.model.Library
import com.example.pqcpoc.model.Reuse
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.security.Security

class PlatformPqcProbeTest {
    private val trace = "fl=1\nh=example\ntls=TLSv1.3\nkex=X25519MLKEM768\n"
    private val sunJsse = Security.getProvider("SunJSSE")
    private lateinit var server: MockWebServer
    @Volatile private var propertyDuringRequest: String? = "not read"

    @Before fun setUp() {
        System.clearProperty(NAMED_GROUPS_PROPERTY)
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                propertyDuringRequest = System.getProperty(NAMED_GROUPS_PROPERTY) // same JVM as the client
                return MockResponse().setBody(trace)
            }
        }
        server.start()
    }

    @After fun tearDown() { server.shutdown(); System.clearProperty(NAMED_GROUPS_PROPERTY) }

    private fun url() = server.url("/cdn-cgi/trace").toString()

    @Test fun okHttpPqcSetsThePropertyDuringTheRequestAndRestoresIt() = runBlocking {
        System.setProperty(NAMED_GROUPS_PROPERTY, "P-256")
        val p = OkHttpProbe(HttpClientFactory.create(), requestPqc = true)
        assertEquals(Library.OKHTTP_PQC, p.library)
        assertNull(p.run(url(), ConnMode.FRESH).error)
        assertEquals(PQC_NAMED_GROUPS, propertyDuringRequest)
        assertEquals("P-256", System.getProperty(NAMED_GROUPS_PROPERTY))
    }

    @Test fun retrofitPqcSetsThePropertyDuringTheRequestAndRestoresIt() = runBlocking {
        val p = RetrofitProbe(HttpClientFactory.create(), requestPqc = true)
        assertEquals(Library.RETROFIT_PQC, p.library)
        assertNull(p.run(url(), ConnMode.FRESH).error)
        assertEquals(PQC_NAMED_GROUPS, propertyDuringRequest)
        assertNull(System.getProperty(NAMED_GROUPS_PROPERTY))
    }

    @Test fun defaultProbesDoNotTouchTheProperty() = runBlocking {
        val base = HttpClientFactory.create()
        assertNull(OkHttpProbe(base).run(url(), ConnMode.FRESH).error)
        assertNull(propertyDuringRequest)
        assertNull(RetrofitProbe(base).run(url(), ConnMode.FRESH).error)
        assertNull(propertyDuringRequest)
    }

    @Test fun pqcAndDefaultRunsDoNotShareConnections() = runBlocking {
        HttpsTestServer { MockResponse().setBody(trace) }.use { https ->
            val base = HttpClientFactory.create()
            val default = OkHttpProbe(base, requestPqc = false, pin = PlatformTlsPin(https.trust) { sunJsse })
            val pqc = OkHttpProbe(base, requestPqc = true, pin = PlatformTlsPin(https.trust) { sunJsse })
            assertNull(default.run(https.url(), ConnMode.FRESH).error)
            val first = pqc.run(https.url(), ConnMode.WARM)
            assertNull(first.error)
            assertEquals(Reuse.NO, first.timings.reused) // the default run's connection is not reused
            assertEquals(Reuse.YES, pqc.run(https.url(), ConnMode.WARM).timings.reused)
        }
    }
}
```

- [ ] **Step 3: Run tests to verify they fail**

Run: `./gradlew :app:testOkhttp4DebugUnitTest --tests "com.example.pqcpoc.net.PlatformPqcProbeTest"`
Expected: FAIL — compilation errors (`No parameter with name 'requestPqc'`, `Unresolved reference 'OKHTTP_PQC'`).

- [ ] **Step 4: Add the Library entries**

In `Models.kt`, in `enum class Library`, after `PLAY_SERVICES_PQC(...)` add:

```kotlin
    OKHTTP_PQC("OkHttp, PQC requested"),
    RETROFIT_PQC("Retrofit, PQC requested"),
```

- [ ] **Step 5: Make the pin's trust injectable and add a PQC pin**

Replace the class header and companion of `PlatformTlsPin.kt` so the file reads:

```kotlin
package com.example.pqcpoc.net

import okhttp3.OkHttpClient
import java.security.Provider
import java.security.Security
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager

/**
 * Pins the OkHttp and Retrofit runs to the phone's own TLS provider by name. Once Play services' provider is
 * installed app-wide it is first in the list, and without this pin those runs would silently move onto it.
 * When the provider is not registered (JVM unit tests) the builder is left unchanged.
 */
class PlatformTlsPin(
    private val trust: X509TrustManager = TlsProviders.platformDefaultTrustManager(),
    private val lookup: () -> Provider? = { Security.getProvider(ANDROID_OPENSSL) },
) {
    // One factory for every pinned run: OkHttp's Address equality compares it, so WARM runs can reuse connections.
    private val factory: SSLSocketFactory? by lazy {
        lookup()?.let { p -> SSLContext.getInstance("TLS", p).apply { init(null, arrayOf(trust), null) }.socketFactory }
    }

    fun applyTo(builder: OkHttpClient.Builder): OkHttpClient.Builder =
        factory?.let { builder.sslSocketFactory(it, trust) } ?: builder

    companion object {
        const val ANDROID_OPENSSL = "AndroidOpenSSL"

        /** Shared by the default OkHttp and Retrofit probes. */
        val shared: PlatformTlsPin by lazy { PlatformTlsPin() }

        /** A separate factory for PQC-requested runs, so the pool never mixes their connections with default ones. */
        val sharedPqc: PlatformTlsPin by lazy { PlatformTlsPin() }
    }
}
```

`PlatformTlsPinTest` builds `PlatformTlsPin { sunJsse }`; the trailing lambda still binds to `lookup` because it is the last parameter.

- [ ] **Step 6: Add `requestPqc` to the OkHttp probe**

In `OkHttpProbe.kt`, replace `class OkHttpProbe ... { ... }` with:

```kotlin
/** OkHttp on the phone's own TLS. With [requestPqc], the request runs with jdk.tls.namedGroups=X25519MLKEM768,X25519. */
class OkHttpProbe(
    baseClient: OkHttpClient,
    private val requestPqc: Boolean = false,
    private val pin: PlatformTlsPin = if (requestPqc) PlatformTlsPin.sharedPqc else PlatformTlsPin.shared,
) : OkHttpBasedProbe(baseClient) {
    override val library = if (requestPqc) Library.OKHTTP_PQC else Library.OKHTTP
    override val libraryVersion = OkHttp.VERSION

    override fun customize(builder: OkHttpClient.Builder): OkHttpClient.Builder = pin.applyTo(builder)

    override suspend fun execute(client: OkHttpClient, url: String): HttpReply =
        if (requestPqc) withNamedGroups(PQC_NAMED_GROUPS) { executeGet(client, url) } else executeGet(client, url)
}
```

- [ ] **Step 7: Add `requestPqc` to the Retrofit probe**

In `RetrofitProbe.kt`, replace the class header and its first three members:

```kotlin
/** Retrofit has no TLS of its own: it runs on the same OkHttp client, pinned to the phone's own provider. */
class RetrofitProbe(
    baseClient: OkHttpClient,
    private val requestPqc: Boolean = false,
    private val pin: PlatformTlsPin = if (requestPqc) PlatformTlsPin.sharedPqc else PlatformTlsPin.shared,
) : OkHttpBasedProbe(baseClient) {
    override val library = if (requestPqc) Library.RETROFIT_PQC else Library.RETROFIT
    override val libraryVersion = "${BuildConfig.RETROFIT_VERSION} (OkHttp ${OkHttp.VERSION})"

    override fun customize(builder: OkHttpClient.Builder): OkHttpClient.Builder = pin.applyTo(builder)

    override suspend fun execute(client: OkHttpClient, url: String): HttpReply =
        if (requestPqc) withNamedGroups(PQC_NAMED_GROUPS) { get(client, url) } else get(client, url)

    private suspend fun get(client: OkHttpClient, url: String): HttpReply {
```

and keep the existing body of the old `execute` (from `val baseUrl = ...` to its closing `}`) as the body of `get`.

- [ ] **Step 8: Run the tests**

Run: `./gradlew test`
Expected: `BUILD SUCCESSFUL`, 106 tests per variant, 0 failures.

- [ ] **Step 9: Commit**

```bash
git add app/src/test/java/com/example/pqcpoc/net/HttpsTestServer.kt app/src/test/java/com/example/pqcpoc/net/PlatformPqcProbeTest.kt app/src/main/java/com/example/pqcpoc/model/Models.kt app/src/main/java/com/example/pqcpoc/net/PlatformTlsPin.kt app/src/main/java/com/example/pqcpoc/net/OkHttpProbe.kt app/src/main/java/com/example/pqcpoc/net/RetrofitProbe.kt
git commit -m "feat: OkHttp and Retrofit with X25519MLKEM768 requested on the phone's own TLS

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 2: HttpsURLConnection probe

**Files:**
- Create: `app/src/main/java/com/example/pqcpoc/net/RecordingSocketFactory.kt`
- Create: `app/src/main/java/com/example/pqcpoc/net/UrlConnectionProbe.kt`
- Modify: `app/src/main/java/com/example/pqcpoc/model/Models.kt` (enum `Library`)
- Test: `app/src/test/java/com/example/pqcpoc/net/UrlConnectionProbeTest.kt`

- [ ] **Step 1: Write the failing tests**

Create `app/src/test/java/com/example/pqcpoc/net/UrlConnectionProbeTest.kt`:

```kotlin
package com.example.pqcpoc.net

import com.example.pqcpoc.model.ConnMode
import com.example.pqcpoc.model.Library
import com.example.pqcpoc.model.Reuse
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** HttpsURLConnection against an HTTPS mock server; the test trust store is injected through baseFactory. */
class UrlConnectionProbeTest {
    private val trace = "fl=1\nh=example\ntls=TLSv1.3\nkex=X25519MLKEM768\n"
    @Volatile private var propertyDuringRequest: String? = "not read"
    private lateinit var https: HttpsTestServer

    @Before fun setUp() {
        System.clearProperty(NAMED_GROUPS_PROPERTY)
        https = HttpsTestServer {
            propertyDuringRequest = System.getProperty(NAMED_GROUPS_PROPERTY)
            MockResponse().setBody(trace)
        }
    }

    @After fun tearDown() { https.close(); System.clearProperty(NAMED_GROUPS_PROPERTY) }

    private fun probe(requestPqc: Boolean = false) = UrlConnectionProbe(requestPqc) { https.clientSocketFactory }

    @Test fun getReturnsTheBodyAndRecordsTheSocket() = runBlocking {
        val p = probe()
        assertEquals(Library.URLCONNECTION, p.library)
        val raw = p.run(https.url(), ConnMode.FRESH)
        assertNull(raw.error)
        assertEquals(200, raw.httpCode)
        assertEquals(trace, raw.body)
        assertNotNull(raw.socketClass)
        assertTrue(raw.tlsVersionLocal, raw.tlsVersionLocal!!.startsWith("TLSv1"))
        assertNotNull(raw.cipherSuite)
        assertEquals(Reuse.NO, raw.timings.reused)
    }

    @Test fun freshRunsNeverReuse() = runBlocking {
        val p = probe()
        assertNull(p.run(https.url(), ConnMode.FRESH).error)
        assertEquals(Reuse.NO, p.run(https.url(), ConnMode.FRESH).timings.reused)
    }

    @Test fun warmRunsReuseTheConnection() = runBlocking {
        val p = probe()
        assertEquals(Reuse.NO, p.run(https.url(), ConnMode.WARM).timings.reused)
        val second = p.run(https.url(), ConnMode.WARM)
        assertNull(second.error)
        assertEquals(Reuse.YES, second.timings.reused)
        assertNotNull(second.socketClass)
    }

    @Test fun pqcOptionSetsThePropertyDuringTheRequestAndRestoresIt() = runBlocking {
        System.setProperty(NAMED_GROUPS_PROPERTY, "P-256")
        val p = probe(requestPqc = true)
        assertEquals(Library.URLCONNECTION_PQC, p.library)
        assertNull(p.run(https.url(), ConnMode.FRESH).error)
        assertEquals(PQC_NAMED_GROUPS, propertyDuringRequest)
        assertEquals("P-256", System.getProperty(NAMED_GROUPS_PROPERTY))
    }

    @Test fun defaultOptionDoesNotTouchTheProperty() = runBlocking {
        assertNull(probe().run(https.url(), ConnMode.FRESH).error)
        assertNull(propertyDuringRequest)
    }

    @Test fun invalidUrlIsAFailureNotACrash() = runBlocking {
        val raw = probe().run("not a url", ConnMode.FRESH)
        assertNotNull(raw.error)
        assertNull(raw.httpCode)
        assertEquals(Reuse.UNKNOWN, raw.timings.reused)
    }
}
```

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :app:testOkhttp4DebugUnitTest --tests "com.example.pqcpoc.net.UrlConnectionProbeTest"`
Expected: FAIL — compilation error, `Unresolved reference 'UrlConnectionProbe'`.

- [ ] **Step 3: Add the Library entries**

In `Models.kt`, in `enum class Library`, after `RETROFIT_PQC(...)` add:

```kotlin
    URLCONNECTION("HttpsURLConnection"),
    URLCONNECTION_PQC("HttpsURLConnection, PQC requested"),
```

- [ ] **Step 4: Write the recording socket factory**

Create `app/src/main/java/com/example/pqcpoc/net/RecordingSocketFactory.kt`:

```kotlin
package com.example.pqcpoc.net

import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Pass-through SSLSocketFactory: every socket comes from [delegate] unchanged. It only records each TLS socket it
 * creates (class name, creation time, handshake completion) so a probe can tell which stack ran, how long the
 * handshake took and whether a run opened a new connection.
 */
class RecordingSocketFactory(private val delegate: SSLSocketFactory) : SSLSocketFactory() {
    class Recorded(val socket: SSLSocket, private val createdAt: Long) {
        private val done = CountDownLatch(1)
        @Volatile private var endedAt = 0L

        internal fun handshakeDone() { endedAt = System.nanoTime(); done.countDown() }

        /** Handshake time from socket creation; the listener may fire on another thread, so wait up to [waitMs]. */
        fun handshakeMs(waitMs: Long): Long? =
            if (done.await(waitMs, TimeUnit.MILLISECONDS)) (endedAt - createdAt) / 1_000_000 else null
    }

    private val created = AtomicInteger()
    @Volatile var last: Recorded? = null
        private set

    fun createdCount(): Int = created.get()

    private fun record(s: Socket): Socket {
        if (s is SSLSocket) {
            val r = Recorded(s, System.nanoTime())
            s.addHandshakeCompletedListener { r.handshakeDone() }
            last = r
            created.incrementAndGet()
        }
        return s
    }

    override fun getDefaultCipherSuites(): Array<String> = delegate.defaultCipherSuites
    override fun getSupportedCipherSuites(): Array<String> = delegate.supportedCipherSuites
    override fun createSocket(): Socket = record(delegate.createSocket())
    override fun createSocket(s: Socket?, host: String?, port: Int, autoClose: Boolean): Socket =
        record(delegate.createSocket(s, host, port, autoClose))
    override fun createSocket(host: String?, port: Int): Socket = record(delegate.createSocket(host, port))
    override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket =
        record(delegate.createSocket(host, port, localHost, localPort))
    override fun createSocket(host: InetAddress?, port: Int): Socket = record(delegate.createSocket(host, port))
    override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket =
        record(delegate.createSocket(address, port, localAddress, localPort))
}
```

- [ ] **Step 5: Write the probe**

Create `app/src/main/java/com/example/pqcpoc/net/UrlConnectionProbe.kt`:

```kotlin
package com.example.pqcpoc.net

import com.example.pqcpoc.model.ConnMode
import com.example.pqcpoc.model.Library
import com.example.pqcpoc.model.RawOutcome
import com.example.pqcpoc.model.Reuse
import com.example.pqcpoc.model.Timings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocketFactory

/**
 * Android's built-in HttpsURLConnection with its default trust manager and hostname verifier. Sockets come from
 * the default SSLSocketFactory through a [RecordingSocketFactory]. FRESH uses a new factory and disconnects
 * afterwards, so every FRESH run opens a new connection; WARM keeps one factory and leaves the connection pooled.
 * With [requestPqc], the request runs with jdk.tls.namedGroups=X25519MLKEM768,X25519.
 */
class UrlConnectionProbe(
    private val requestPqc: Boolean,
    private val baseFactory: () -> SSLSocketFactory = { HttpsURLConnection.getDefaultSSLSocketFactory() },
) : TlsProbe {
    override val library = if (requestPqc) Library.URLCONNECTION_PQC else Library.URLCONNECTION
    override val libraryVersion = "built-in"

    private val warmFactory: RecordingSocketFactory by lazy { RecordingSocketFactory(baseFactory()) }

    override suspend fun run(url: String, mode: ConnMode): RawOutcome = withContext(Dispatchers.IO) {
        val start = System.nanoTime()
        var factory: RecordingSocketFactory? = null
        var createdBefore = 0
        try {
            val f = if (mode == ConnMode.FRESH) RecordingSocketFactory(baseFactory()) else warmFactory
            factory = f
            createdBefore = f.createdCount()
            val reply = if (requestPqc) withNamedGroups(PQC_NAMED_GROUPS) { get(url, f, mode) } else get(url, f, mode)
            outcome(reply, null, f, createdBefore, start)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            outcome(null, e, factory, createdBefore, start)
        }
    }

    private fun get(url: String, factory: RecordingSocketFactory, mode: ConnMode): HttpReply {
        val conn = URL(url).openConnection() as? HttpsURLConnection
            ?: throw IllegalArgumentException("HttpsURLConnection needs an https:// URL")
        conn.sslSocketFactory = factory
        conn.instanceFollowRedirects = false // one run = one request; a 3xx is reported as-is
        conn.connectTimeout = 15_000
        conn.readTimeout = 15_000
        try {
            val code = conn.responseCode
            val stream = if (code >= 400) conn.errorStream else conn.inputStream
            val body = stream?.use { readCapped(it) }
            return HttpReply(
                code = code,
                protocol = "http/1.1",
                body = body,
                tlsVersion = runCatching { factory.last?.socket?.session?.protocol }.getOrNull(),
                cipherSuite = runCatching { conn.cipherSuite }.getOrNull(),
            )
        } finally {
            if (mode == ConnMode.FRESH) conn.disconnect()
        }
    }

    private fun outcome(reply: HttpReply?, error: Throwable?, factory: RecordingSocketFactory?, createdBefore: Int, start: Long): RawOutcome {
        val opened = factory != null && factory.createdCount() > createdBefore
        val recorded = factory?.last
        val reused = when {
            opened -> Reuse.NO
            reply != null -> Reuse.YES
            else -> Reuse.UNKNOWN
        }
        val handshakeMs = if (opened) recorded?.handshakeMs(1_000) else null
        val totalMs = (System.nanoTime() - start) / 1_000_000
        return RawOutcome(
            reply?.code, reply?.protocol, reply?.body, reply?.tlsVersion, reply?.cipherSuite,
            Timings(handshakeMs, totalMs, reused), error,
            tlsProvider = TlsProviders.platformLabel(),
            socketClass = recorded?.socket?.javaClass?.name,
        )
    }

    private fun readCapped(input: InputStream): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8 * 1024)
        while (out.size() < MAX_BODY_BYTES) {
            val n = input.read(buf, 0, minOf(buf.size.toLong(), MAX_BODY_BYTES - out.size()).toInt())
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toString(Charsets.UTF_8.name())
    }
}
```

- [ ] **Step 6: Run the tests**

Run: `./gradlew :app:testOkhttp4DebugUnitTest --tests "com.example.pqcpoc.net.UrlConnectionProbeTest"`
Expected: PASS, 6 tests.

If `warmRunsReuseTheConnection` fails because the JVM's HttpsURLConnection does not pool the connection, report it (with the failing assertion) instead of changing the assertion.

- [ ] **Step 7: Run all unit tests**

Run: `./gradlew test`
Expected: `BUILD SUCCESSFUL`, 112 tests per variant, 0 failures.

- [ ] **Step 8: Commit**

```bash
git add app/src/main/java/com/example/pqcpoc/net/RecordingSocketFactory.kt app/src/main/java/com/example/pqcpoc/net/UrlConnectionProbe.kt app/src/main/java/com/example/pqcpoc/model/Models.kt app/src/test/java/com/example/pqcpoc/net/UrlConnectionProbeTest.kt
git commit -m "feat: HttpsURLConnection probe, default and PQC requested

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 3: Cronet (Play services and embedded)

**Files:**
- Modify: `app/build.gradle.kts`
- Create: `app/src/main/java/com/example/pqcpoc/net/CronetEngines.kt`
- Create: `app/src/main/java/com/example/pqcpoc/net/CronetProbe.kt`
- Modify: `app/src/main/java/com/example/pqcpoc/model/Models.kt` (enum `Library`)
- Modify: `app/src/main/java/com/example/pqcpoc/trace/ErrorDescriber.kt`
- Test: `app/src/test/java/com/example/pqcpoc/net/CronetTimingsTest.kt`, `app/src/test/java/com/example/pqcpoc/trace/ErrorDescriberTest.kt`

- [ ] **Step 1: Record the APK size before**

Run: `./gradlew -q :app:assembleOkhttp4Debug && ls -l app/build/outputs/apk/okhttp4/debug/*.apk`
Note the size in bytes for the report.

- [ ] **Step 2: Add the dependencies**

In `app/build.gradle.kts`, after `val playServicesBasementVersion = "18.12.0"` add:

```kotlin
val cronetEmbeddedVersion = "500.1.0"
val playServicesCronetVersion = "18.1.1"
```

After the `play-services-basement` dependency line add:

```kotlin
    implementation("org.chromium.net:cronet-embedded:$cronetEmbeddedVersion") // PQC: Cronet bundled in the app (Chromium 155)
    implementation("com.google.android.gms:play-services-cronet:$playServicesCronetVersion") // PQC: Cronet from Google Play services
```

Run: `./gradlew :app:assembleOkhttp4Debug :app:assembleOkhttp5Debug`
Expected: `BUILD SUCCESSFUL`. If it fails on AAR metadata (for example a required compileSdk above 35) or a duplicate class, stop and report the exact error.

- [ ] **Step 3: Write the failing tests**

Create `app/src/test/java/com/example/pqcpoc/net/CronetTimingsTest.kt`:

```kotlin
package com.example.pqcpoc.net

import com.example.pqcpoc.model.Reuse
import org.chromium.net.RequestFinishedInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Date

class CronetTimingsTest {
    private fun metrics(sslStart: Date?, sslEnd: Date?, reused: Boolean) = object : RequestFinishedInfo.Metrics() {
        override fun getSslStart() = sslStart
        override fun getSslEnd() = sslEnd
        override fun getSocketReused() = reused
        override fun getReceivedByteCount(): Long? = null
        override fun getSentByteCount(): Long? = null
        override fun getTotalTimeMs(): Long? = null
        override fun getTtfbMs(): Long? = null
        override fun getConnectEnd(): Date? = null
        override fun getConnectStart(): Date? = null
        override fun getDnsEnd(): Date? = null
        override fun getDnsStart(): Date? = null
        override fun getPushEnd(): Date? = null
        override fun getPushStart(): Date? = null
        override fun getRequestEnd(): Date? = null
        override fun getRequestStart(): Date? = null
        override fun getResponseStart(): Date? = null
        override fun getSendingEnd(): Date? = null
        override fun getSendingStart(): Date? = null
    }

    @Test fun newConnectionGivesHandshakeTimeAndNoReuse() {
        val t = cronetTimings(metrics(Date(1_000), Date(1_042), reused = false), totalMs = 90)
        assertEquals(42L, t.handshakeMs)
        assertEquals(90L, t.totalMs)
        assertEquals(Reuse.NO, t.reused)
    }

    @Test fun reusedConnectionHasNoHandshake() {
        val t = cronetTimings(metrics(null, null, reused = true), totalMs = 20)
        assertNull(t.handshakeMs)
        assertEquals(Reuse.YES, t.reused)
    }

    @Test fun missingMetricsAreUnknown() {
        val t = cronetTimings(null, totalMs = 20)
        assertNull(t.handshakeMs)
        assertEquals(Reuse.UNKNOWN, t.reused)
    }
}
```

Append to the class in `ErrorDescriberTest.kt` (before the final `}`), adding imports `import com.example.pqcpoc.net.CronetUnavailable` and `import org.chromium.net.CronetException` if missing:

```kotlin
    @Test fun cronetUnavailableNamesTheReason() {
        assertEquals(
            "Cronet unavailable: App-Packaged-Cronet-Provider not available",
            ErrorDescriber.describe(CronetUnavailable("App-Packaged-Cronet-Provider not available")),
        )
    }

    @Test fun cronetCertificateErrorsAreCertificateFailures() {
        val e = object : CronetException("Exception in CronetUrlRequest: net::ERR_CERT_DATE_INVALID", null) {}
        assertTrue(ErrorDescriber.describe(e).startsWith(ErrorDescriber.CERT_FAILED))
    }
```

- [ ] **Step 4: Run tests to verify they fail**

Run: `./gradlew :app:testOkhttp4DebugUnitTest --tests "com.example.pqcpoc.net.CronetTimingsTest" --tests "com.example.pqcpoc.trace.ErrorDescriberTest"`
Expected: FAIL — compilation errors, `Unresolved reference 'cronetTimings'` / `'CronetUnavailable'`.

- [ ] **Step 5: Add the Library entries**

In `Models.kt`, in `enum class Library`, after `URLCONNECTION_PQC(...)` add:

```kotlin
    CRONET_PLAY("Cronet (Play services)"),
    CRONET_EMBEDDED("Cronet (embedded)"),
```

- [ ] **Step 6: Write `CronetEngines`**

Create `app/src/main/java/com/example/pqcpoc/net/CronetEngines.kt`:

```kotlin
package com.example.pqcpoc.net

import android.content.Context
import com.google.android.gms.net.CronetProviderInstaller
import com.google.android.gms.tasks.Tasks
import org.chromium.net.CronetEngine
import org.chromium.net.CronetProvider
import java.util.concurrent.TimeUnit

/** Cronet could not be started; the message says why. */
class CronetUnavailable(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Where the Cronet engine comes from. Never the fallback provider, which is plain HttpURLConnection. */
enum class CronetSource(val providerName: String) {
    PLAY_SERVICES(CronetProviderInstaller.PROVIDER_NAME),
    EMBEDDED(CronetProvider.PROVIDER_NAME_APP_PACKAGED),
}

object CronetEngines {
    /** Builds an engine from the provider named by [source]. Call off the main thread: installing can block. */
    fun create(context: Context, source: CronetSource): CronetEngine {
        if (source == CronetSource.PLAY_SERVICES && !CronetProviderInstaller.isInstalled()) {
            try {
                Tasks.await(CronetProviderInstaller.installProvider(context), 30, TimeUnit.SECONDS)
            } catch (e: Exception) {
                throw CronetUnavailable("Play services Cronet could not be installed: ${(e.cause ?: e).message ?: e.javaClass.simpleName}", e)
            }
        }
        val all = CronetProvider.getAllProviders(context)
        val provider = all.firstOrNull { it.name == source.providerName && it.isEnabled }
            ?: throw CronetUnavailable(
                "${source.providerName} not available (found: ${all.joinToString { it.name + if (it.isEnabled) "" else " (disabled)" }})",
            )
        return provider.createBuilder()
            .enableHttp2(true)
            .enableQuic(false) // TLS over TCP, like the other options
            .build()
    }
}
```

- [ ] **Step 7: Write `CronetProbe`**

Create `app/src/main/java/com/example/pqcpoc/net/CronetProbe.kt`:

```kotlin
package com.example.pqcpoc.net

import android.content.Context
import com.example.pqcpoc.model.ConnMode
import com.example.pqcpoc.model.Library
import com.example.pqcpoc.model.RawOutcome
import com.example.pqcpoc.model.Reuse
import com.example.pqcpoc.model.Timings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.chromium.net.CronetEngine
import org.chromium.net.CronetException
import org.chromium.net.RequestFinishedInfo
import org.chromium.net.UrlRequest
import org.chromium.net.UrlResponseInfo
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Handshake time and reuse from Cronet's request metrics; total time is measured by the probe. */
internal fun cronetTimings(metrics: RequestFinishedInfo.Metrics?, totalMs: Long): Timings {
    val s = metrics?.sslStart
    val e = metrics?.sslEnd
    val reused = when (metrics?.socketReused) {
        true -> Reuse.YES
        false -> Reuse.NO
        null -> Reuse.UNKNOWN
    }
    return Timings(if (s != null && e != null) e.time - s.time else null, totalMs, reused)
}

internal class CronetReply(val code: Int, val protocol: String?, val body: String, val metrics: RequestFinishedInfo.Metrics?)

/** One GET on [engine], blocking until it finishes or [timeoutMs] passes. A 3xx is reported as-is, not followed. */
internal fun cronetGet(engine: CronetEngine, url: String, executor: Executor, timeoutMs: Long): CronetReply {
    val done = CountDownLatch(1)
    val finished = CountDownLatch(1)
    val body = ByteArrayOutputStream()
    val info = AtomicReference<UrlResponseInfo?>()
    val failure = AtomicReference<Throwable?>()
    val metrics = AtomicReference<RequestFinishedInfo.Metrics?>()
    val redirected = AtomicBoolean(false)

    val callback = object : UrlRequest.Callback() {
        override fun onRedirectReceived(request: UrlRequest, responseInfo: UrlResponseInfo, newLocationUrl: String) {
            info.set(responseInfo); redirected.set(true); request.cancel()
        }
        override fun onResponseStarted(request: UrlRequest, responseInfo: UrlResponseInfo) {
            info.set(responseInfo); request.read(ByteBuffer.allocateDirect(16 * 1024))
        }
        override fun onReadCompleted(request: UrlRequest, responseInfo: UrlResponseInfo, byteBuffer: ByteBuffer) {
            byteBuffer.flip()
            val n = minOf((MAX_BODY_BYTES - body.size()).toInt().coerceAtLeast(0), byteBuffer.remaining())
            if (n > 0) ByteArray(n).also { byteBuffer.get(it); body.write(it) }
            byteBuffer.clear()
            request.read(byteBuffer)
        }
        override fun onSucceeded(request: UrlRequest, responseInfo: UrlResponseInfo) { info.set(responseInfo); done.countDown() }
        override fun onFailed(request: UrlRequest, responseInfo: UrlResponseInfo?, error: CronetException) { failure.set(error); done.countDown() }
        override fun onCanceled(request: UrlRequest, responseInfo: UrlResponseInfo?) {
            if (!redirected.get()) failure.set(InterruptedIOException("timeout"))
            done.countDown()
        }
    }
    val listener = object : RequestFinishedInfo.Listener(executor) {
        override fun onRequestFinished(requestInfo: RequestFinishedInfo) { metrics.set(requestInfo.metrics); finished.countDown() }
    }
    val request = engine.newUrlRequestBuilder(url, callback, executor)
        .setHttpMethod("GET")
        .disableCache()
        .setRequestFinishedListener(listener)
        .build()
    request.start()
    if (!done.await(timeoutMs, TimeUnit.MILLISECONDS)) {
        request.cancel()
        done.await(5, TimeUnit.SECONDS)
        throw InterruptedIOException("timeout")
    }
    finished.await(2, TimeUnit.SECONDS) // metrics arrive just after the callback
    failure.get()?.let { throw it }
    val i = info.get() ?: throw IOException("Cronet returned no response")
    return CronetReply(i.httpStatusCode, i.negotiatedProtocol.ifEmpty { null }, body.toString(Charsets.UTF_8.name()), metrics.get())
}

/**
 * Cronet's own UrlRequest API on an engine from [source]. FRESH shuts the engine down and builds a new one, so the
 * run opens a new connection; WARM reuses the engine. Cronet has no setting for key-exchange groups, so there is no
 * PQC-requested variant. Cronet has no Java socket: socketClass records the provider name instead.
 */
class CronetProbe(private val context: Context, private val source: CronetSource) : TlsProbe {
    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private var engine: CronetEngine? = null // only touched inside run(); runs never overlap
    @Volatile private var engineLabel: String? = null

    override val library = when (source) {
        CronetSource.PLAY_SERVICES -> Library.CRONET_PLAY
        CronetSource.EMBEDDED -> Library.CRONET_EMBEDDED
    }
    override val libraryVersion: String get() = engineLabel ?: "Cronet (not started)"

    override suspend fun run(url: String, mode: ConnMode): RawOutcome = withContext(Dispatchers.IO) {
        var start = System.nanoTime()
        try {
            val e = engineFor(mode)
            start = System.nanoTime() // engine start-up is not part of the request time
            val reply = cronetGet(e, url, executor, TIMEOUT_MS)
            val totalMs = (System.nanoTime() - start) / 1_000_000
            RawOutcome(
                reply.code, reply.protocol, reply.body, null, null, cronetTimings(reply.metrics, totalMs), null,
                tlsProvider = engineLabel, socketClass = source.providerName,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            RawOutcome(
                null, null, null, null, null, Timings(null, (System.nanoTime() - start) / 1_000_000, Reuse.UNKNOWN), e,
                tlsProvider = engineLabel ?: "${source.providerName} (unavailable)", socketClass = source.providerName,
            )
        }
    }

    private fun engineFor(mode: ConnMode): CronetEngine {
        if (mode == ConnMode.FRESH) shutdownEngine()
        return engine ?: CronetEngines.create(context, source).also {
            engine = it
            engineLabel = "Cronet ${it.versionString} (${source.providerName})"
        }
    }

    private fun shutdownEngine() {
        runCatching { engine?.shutdown() }
        engine = null
    }

    /** Releases the engine and its thread; call when the app is done with the probe. */
    fun close() {
        shutdownEngine()
        executor.shutdown()
    }

    private companion object {
        const val TIMEOUT_MS = 30_000L
    }
}
```

- [ ] **Step 8: Describe Cronet errors**

In `ErrorDescriber.kt`:
- add imports `import com.example.pqcpoc.net.CronetUnavailable` and `import org.chromium.net.CronetException`;
- add this branch directly after the `PlayServicesTlsUnavailable` branch in `describe`:

```kotlin
            t is CronetUnavailable -> "Cronet unavailable"
```

- in `isCertificateFailure`, change the loop's `if` to also accept Cronet certificate errors:

```kotlin
            if (c is SSLPeerUnverifiedException || c is CertificateException || c is CertPathValidatorException) return true
            if (c is CronetException && c.message?.contains("ERR_CERT_") == true) return true
```

- [ ] **Step 9: Run tests to verify they pass**

Run: `./gradlew test`
Expected: `BUILD SUCCESSFUL`, 117 tests per variant, 0 failures.

- [ ] **Step 10: Record the APK size after**

Run: `./gradlew -q :app:assembleOkhttp4Debug && ls -l app/build/outputs/apk/okhttp4/debug/*.apk`
Report both sizes (before and after) in your report.

- [ ] **Step 11: Commit**

```bash
git add app/build.gradle.kts app/src/main/java/com/example/pqcpoc/net/CronetEngines.kt app/src/main/java/com/example/pqcpoc/net/CronetProbe.kt app/src/main/java/com/example/pqcpoc/model/Models.kt app/src/main/java/com/example/pqcpoc/trace/ErrorDescriber.kt app/src/test/java/com/example/pqcpoc/net/CronetTimingsTest.kt app/src/test/java/com/example/pqcpoc/trace/ErrorDescriberTest.kt
git commit -m "feat: Cronet probe for Play services and embedded Cronet

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 4: Wire the options into the app and exports

**Files:**
- Modify: `app/src/main/java/com/example/pqcpoc/export/Tables.kt`
- Modify: `app/src/main/java/com/example/pqcpoc/ui/DiagnosticsViewModel.kt`
- Test: `app/src/test/java/com/example/pqcpoc/export/TablesTest.kt`

- [ ] **Step 1: Write the failing test**

Append to the class in `TablesTest.kt` (before the final `}`):

```kotlin
    @Test fun historyHeaderNamesTheCronetEngines() {
        val rows = listOf(
            sampleResult(runId = 1, library = Library.CRONET_PLAY, tlsProvider = "Cronet 141.0 (Google-Play-Services-Cronet-Provider)"),
            sampleResult(runId = 2, library = Library.CRONET_EMBEDDED, tlsProvider = "Cronet 155.0 (App-Packaged-Cronet-Provider)"),
        )
        val h = Tables.history(rows, sampleDevice()) { "w" }.headerLines
        assertTrue(h.toString(), h.contains("Cronet (Play services): Cronet 141.0 (Google-Play-Services-Cronet-Provider)"))
        assertTrue(h.toString(), h.contains("Cronet (embedded): Cronet 155.0 (App-Packaged-Cronet-Provider)"))
    }
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :app:testOkhttp4DebugUnitTest --tests "com.example.pqcpoc.export.TablesTest"`
Expected: FAIL in `historyHeaderNamesTheCronetEngines`.

- [ ] **Step 3: Add the header lines**

In `Tables.history`, directly after the Play services header block (the line that adds `"Play services TLS (both Play services options): ..."`), add:

```kotlin
                listOf(Library.CRONET_PLAY, Library.CRONET_EMBEDDED).forEach { lib ->
                    results.filter { it.library == lib }.mapNotNull { it.tlsProvider }.distinct()
                        .takeIf { it.isNotEmpty() }
                        ?.let { add("${lib.label}: ${it.joinToString(", ")}") }
                }
```

- [ ] **Step 4: Register the probes**

In `DiagnosticsViewModel.kt`, add imports:

```kotlin
import com.example.pqcpoc.net.CronetProbe
import com.example.pqcpoc.net.CronetSource
import com.example.pqcpoc.net.UrlConnectionProbe
```

In the `probes` map, after the `Library.PLAY_SERVICES_PQC to ...` entry add:

```kotlin
        Library.OKHTTP_PQC to OkHttpProbe(baseClient, requestPqc = true),
        Library.RETROFIT_PQC to RetrofitProbe(baseClient, requestPqc = true),
        Library.URLCONNECTION to UrlConnectionProbe(requestPqc = false),
        Library.URLCONNECTION_PQC to UrlConnectionProbe(requestPqc = true),
        Library.CRONET_PLAY to CronetProbe(app, CronetSource.PLAY_SERVICES),
        Library.CRONET_EMBEDDED to CronetProbe(app, CronetSource.EMBEDDED),
```

In `init`, after the `PlatformTlsPin.shared` line add:

```kotlin
        PlatformTlsPin.sharedPqc // same reason, for the PQC-requested OkHttp and Retrofit runs
```

In `onCleared()`, after `networkInfo.stop()` add:

```kotlin
        probes.values.filterIsInstance<CronetProbe>().forEach { it.close() }
```

- [ ] **Step 5: Build, test and lint**

Run: `./gradlew test assembleDebug lintOkhttp4Debug lintOkhttp5Debug`
Expected: `BUILD SUCCESSFUL`, 118 tests per variant, 0 failures, no lint errors.

- [ ] **Step 6: Commit**

```bash
git add app/src/main/java/com/example/pqcpoc/export/Tables.kt app/src/main/java/com/example/pqcpoc/ui/DiagnosticsViewModel.kt app/src/test/java/com/example/pqcpoc/export/TablesTest.kt
git commit -m "feat: PQC-requested, HttpsURLConnection and Cronet options in the app

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 5: Device tests

**Files:**
- Create: `app/src/androidTest/java/com/example/pqcpoc/MoreClientsSmokeTest.kt`
- Modify: `app/src/androidTest/java/com/example/pqcpoc/CertificateValidationTest.kt`

- [ ] **Step 1: Write the smoke test**

Create `app/src/androidTest/java/com/example/pqcpoc/MoreClientsSmokeTest.kt`:

```kotlin
package com.example.pqcpoc

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.pqcpoc.model.*
import com.example.pqcpoc.net.CronetProbe
import com.example.pqcpoc.net.CronetSource
import com.example.pqcpoc.net.CronetUnavailable
import com.example.pqcpoc.net.HttpClientFactory
import com.example.pqcpoc.net.OkHttpProbe
import com.example.pqcpoc.net.RetrofitProbe
import com.example.pqcpoc.net.UrlConnectionProbe
import com.example.pqcpoc.trace.ResultBuilder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assume.assumeFalse
import org.junit.Test
import org.junit.runner.RunWith

/** Each new option reaches Cloudflare over TLS 1.3. Does not assert hybrid: that is the measurement. Needs internet. */
@RunWith(AndroidJUnit4::class)
class MoreClientsSmokeTest {
    private val url = "https://www.cloudflare.com/cdn-cgi/trace"
    private val net = NetworkSnapshot(NetworkType.OTHER, null, false)
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun check(library: Library, raw: RawOutcome, mode: ConnMode = ConnMode.FRESH): ProbeResult {
        assumeFalse("Cronet unavailable: ${raw.error?.message}", raw.error is CronetUnavailable)
        assertNull(raw.error?.toString(), raw.error)
        val r = ResultBuilder.build(1, 0, library, "test", mode, net, url, raw)
        Log.i("MoreClientsSmoke", "${library.label} $mode: kex=${r.kex} tls=${r.tlsVersionTrace} http=${r.httpProtocol} " +
            "handshake=${r.timings.handshakeMs} reused=${r.timings.reused} socket=${r.socketClass} provider=${r.tlsProvider}")
        assertEquals(200, r.httpCode)
        assertEquals("TLSv1.3", r.tlsVersionTrace)
        assertNotNull("Cloudflare kex", r.kex)
        return r
    }

    @Test fun okHttpPqcRequested() = runBlocking {
        check(Library.OKHTTP_PQC, OkHttpProbe(HttpClientFactory.create(), requestPqc = true).run(url, ConnMode.FRESH)); Unit
    }

    @Test fun retrofitPqcRequested() = runBlocking {
        check(Library.RETROFIT_PQC, RetrofitProbe(HttpClientFactory.create(), requestPqc = true).run(url, ConnMode.FRESH)); Unit
    }

    @Test fun urlConnectionDefault() = runBlocking {
        val r = check(Library.URLCONNECTION, UrlConnectionProbe(requestPqc = false).run(url, ConnMode.FRESH))
        assertNotNull("socket class", r.socketClass)
    }

    @Test fun urlConnectionPqcRequested() = runBlocking {
        check(Library.URLCONNECTION_PQC, UrlConnectionProbe(requestPqc = true).run(url, ConnMode.FRESH)); Unit
    }

    @Test fun urlConnectionWarmRunReusesTheConnection() = runBlocking {
        val p = UrlConnectionProbe(requestPqc = false)
        check(Library.URLCONNECTION, p.run(url, ConnMode.WARM), ConnMode.WARM)
        assertEquals(Reuse.YES, check(Library.URLCONNECTION, p.run(url, ConnMode.WARM), ConnMode.WARM).timings.reused)
    }

    @Test fun cronetPlayServices() = runBlocking {
        val p = CronetProbe(context, CronetSource.PLAY_SERVICES)
        try { check(Library.CRONET_PLAY, p.run(url, ConnMode.FRESH)) } finally { p.close() }
        Unit
    }

    @Test fun cronetEmbedded() = runBlocking {
        val p = CronetProbe(context, CronetSource.EMBEDDED)
        try { check(Library.CRONET_EMBEDDED, p.run(url, ConnMode.FRESH)) } finally { p.close() }
        Unit
    }

    @Test fun cronetWarmRunReusesTheConnection() = runBlocking {
        val p = CronetProbe(context, CronetSource.EMBEDDED)
        try {
            assertEquals(Reuse.NO, check(Library.CRONET_EMBEDDED, p.run(url, ConnMode.FRESH)).timings.reused)
            assertEquals(Reuse.YES, check(Library.CRONET_EMBEDDED, p.run(url, ConnMode.WARM), ConnMode.WARM).timings.reused)
        } finally { p.close() }
    }
}
```

- [ ] **Step 2: Add TC10 cases**

In `CertificateValidationTest.kt`, add imports:

```kotlin
import com.example.pqcpoc.net.CronetProbe
import com.example.pqcpoc.net.CronetSource
import com.example.pqcpoc.net.CronetUnavailable
import com.example.pqcpoc.net.UrlConnectionProbe
import org.junit.Assume.assumeFalse
```

Before the final `}` add:

```kotlin
    private suspend fun cronet(source: CronetSource, url: String): RawOutcome {
        val p = CronetProbe(context, source)
        try {
            val raw = p.run(url, ConnMode.FRESH)
            assumeFalse("Cronet unavailable: ${raw.error?.message}", raw.error is CronetUnavailable)
            return raw
        } finally { p.close() }
    }

    @Test fun urlConnectionRejectsExpiredCertificate() = runBlocking {
        assertRejected(UrlConnectionProbe(requestPqc = false).run("https://expired.badssl.com/", ConnMode.FRESH))
    }

    @Test fun urlConnectionRejectsWrongHostCertificate() = runBlocking {
        assertRejected(UrlConnectionProbe(requestPqc = false).run("https://wrong.host.badssl.com/", ConnMode.FRESH))
    }

    @Test fun cronetPlayServicesRejectsExpiredCertificate() = runBlocking {
        assertRejected(cronet(CronetSource.PLAY_SERVICES, "https://expired.badssl.com/"))
    }

    @Test fun cronetPlayServicesRejectsWrongHostCertificate() = runBlocking {
        assertRejected(cronet(CronetSource.PLAY_SERVICES, "https://wrong.host.badssl.com/"))
    }

    @Test fun cronetEmbeddedRejectsExpiredCertificate() = runBlocking {
        assertRejected(cronet(CronetSource.EMBEDDED, "https://expired.badssl.com/"))
    }

    @Test fun cronetEmbeddedRejectsWrongHostCertificate() = runBlocking {
        assertRejected(cronet(CronetSource.EMBEDDED, "https://wrong.host.badssl.com/"))
    }
```

`context` already exists in this class (added for the Play services tests).

- [ ] **Step 3: Compile the device tests**

Run: `./gradlew :app:assembleOkhttp4DebugAndroidTest :app:assembleOkhttp5DebugAndroidTest`
Expected: `BUILD SUCCESSFUL`

- [ ] **Step 4: Commit**

```bash
git add app/src/androidTest/java/com/example/pqcpoc/MoreClientsSmokeTest.kt app/src/androidTest/java/com/example/pqcpoc/CertificateValidationTest.kt
git commit -m "test: device smoke and certificate tests for the new clients

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

- [ ] **Step 5: Run on the attached phone (controller, with a phone connected)**

Run: `adb devices` (one `device`), then
`./gradlew :app:connectedOkhttp4DebugAndroidTest :app:connectedOkhttp5DebugAndroidTest --continue`
Expected: 28 tests per flavor (14 existing + 8 smoke + 6 certificate), 0 failures; skipped Cronet tests are acceptable only when the log says why. Read results with `adb logcat -d -s MoreClientsSmoke`. A single badssl.com "Connection reset" is a known flake: rerun that flavor once and report it.

Then reinstall: `./gradlew :app:installOkhttp4Debug :app:installOkhttp5Debug`.

---

### Task 6: Evidence on the phones (with the human)

No code changes, nothing committed.

- [ ] For each new option, in the okhttp4 and okhttp5 apps on the Galaxy A17, Galaxy A14 and Pixel 4: Run ×10 FRESH, then Run ×10 WARM; save the result image and the history.
- [ ] Pull into `evidence/<device folder>/<option>_<okhttp4|okhttp5>/` (`platformpqc`, `urlconnection`, `cronet`), and add a section per client to `evidence/COMPARISON.md`: runs, kex, socket class or Cronet engine version, fresh/warm median total time.

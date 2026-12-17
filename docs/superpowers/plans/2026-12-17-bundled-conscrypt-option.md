# Bundled Conscrypt Option Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add a third Library choice, "OkHttp + Conscrypt", that runs OkHttp over a bundled Conscrypt 2.10.0 (X25519MLKEM768 by default) so the app can show whether an Android app gets hybrid post-quantum TLS by shipping its own TLS provider.

**Architecture:** `ConscryptProbe` extends the existing `OkHttpBasedProbe` and only swaps the `SSLSocketFactory` for one built from a private `Conscrypt.newProvider()` instance (never installed app-wide), keeping the platform trust store and OkHttp's hostname check. Every result records the TLS provider it used, and Conscrypt runs also record the phone-side key-exchange group via `Conscrypt.getGroupName(SSLSocket)`. Status is still decided only from Cloudflare's `kex`.

**Tech Stack:** Kotlin 2.2, Android (minSdk 29, target 35), OkHttp 4.12.0 / 5.1.0 flavors, Retrofit 3.0.0, `org.conscrypt:conscrypt-android:2.10.0`, JUnit 4 + MockWebServer (JVM), AndroidJUnit4 (device).

**Spec:** `docs/superpowers/specs/2026-12-17-bundled-conscrypt-option-design.md`

**Working directory:** `C:\Users\Anum\AndroidStudioProjects\PqcPoc`, branch `poc/android-pqc`. Windows PowerShell: commit with two `-m` flags (the second is the `Co-Authored-By` trailer). Do not commit anything under `evidence/`.

---

## File structure

| File | Change | Responsibility |
|---|---|---|
| `app/build.gradle.kts` | Modify | Conscrypt dependency and `CONSCRYPT_VERSION` BuildConfig field, version defined once |
| `app/src/main/java/com/example/pqcpoc/net/TlsProviders.kt` | Create | Platform provider label, platform default trust manager, bundled Conscrypt version |
| `app/src/main/java/com/example/pqcpoc/device/DeviceInfoCollector.kt` | Modify | Use `TlsProviders`; report bundled Conscrypt version |
| `app/src/main/java/com/example/pqcpoc/model/Models.kt` | Modify | `Library.CONSCRYPT`; `tlsProvider`/`kexLocal` on `RawOutcome` and `ProbeResult`; `bundledConscryptVersion` on `DeviceInfo` |
| `app/src/main/java/com/example/pqcpoc/trace/ResultBuilder.kt` | Modify | Copy `tlsProvider` and `kexLocal` |
| `app/src/main/java/com/example/pqcpoc/export/Tables.kt` | Modify | Per-result provider row, key-exchange text with local group, history header line |
| `app/src/main/java/com/example/pqcpoc/net/TimingEventListener.kt` | Modify | Read local group from the acquired connection's socket |
| `app/src/main/java/com/example/pqcpoc/net/TlsProbe.kt` | Modify | `OkHttpBasedProbe` hooks: `tlsProviderLabel`, `customize`, `localGroup` |
| `app/src/main/java/com/example/pqcpoc/net/OkHttpProbe.kt` | Modify | Extract shared `executeGet` |
| `app/src/main/java/com/example/pqcpoc/net/ConscryptProbe.kt` | Create | OkHttp over bundled Conscrypt |
| `app/src/main/java/com/example/pqcpoc/ui/DiagnosticsViewModel.kt` | Modify | Register probe; filename-safe library tag |
| `app/src/main/java/com/example/pqcpoc/ui/MainScreen.kt` | Modify | Show bundled Conscrypt version; chips wrap |
| `app/src/test/java/com/example/pqcpoc/TestData.kt` | Modify | `tlsProvider`/`kexLocal` params |
| `app/src/test/java/com/example/pqcpoc/trace/ResultBuilderTest.kt` | Modify | New tests |
| `app/src/test/java/com/example/pqcpoc/export/TablesTest.kt` | Modify | New tests |
| `app/src/test/java/com/example/pqcpoc/net/ProbeIntegrationTest.kt` | Modify | New tests |
| `app/src/androidTest/java/com/example/pqcpoc/CertificateValidationTest.kt` | Modify | TC10 Conscrypt cases |
| `app/src/androidTest/java/com/example/pqcpoc/ConscryptSmokeTest.kt` | Create | Device smoke test against Cloudflare |

---

### Task 1: Dependency and TLS provider helpers

**Files:**
- Modify: `app/build.gradle.kts`
- Create: `app/src/main/java/com/example/pqcpoc/net/TlsProviders.kt`
- Modify: `app/src/main/java/com/example/pqcpoc/device/DeviceInfoCollector.kt`
- Modify: `app/src/main/java/com/example/pqcpoc/model/Models.kt` (`DeviceInfo` only)

- [ ] **Step 1: Add the version, BuildConfig field and dependency**

In `app/build.gradle.kts`, next to the existing version vals (`val retrofitVersion = "3.0.0"`), add:

```kotlin
val conscryptVersion = "2.10.0"
```

In `defaultConfig`, next to the existing `buildConfigField("String", "RETROFIT_VERSION", ...)` line, add:

```kotlin
        buildConfigField("String", "CONSCRYPT_VERSION", "\"$conscryptVersion\"") // PQC
```

In `dependencies`, after the Retrofit line, add:

```kotlin
    implementation("org.conscrypt:conscrypt-android:$conscryptVersion") // PQC: bundled TLS with X25519MLKEM768
```

- [ ] **Step 2: Add `bundledConscryptVersion` to `DeviceInfo`**

In `Models.kt`, change `DeviceInfo` to:

```kotlin
data class DeviceInfo(
    val manufacturer: String,
    val model: String,
    val osRelease: String,
    val sdkInt: Int,
    val okHttpVersion: String,
    val retrofitVersion: String,
    val tlsProvider: String,
    val allProviders: List<String>,
    val bundledConscryptVersion: String? = null,
) {
    val deviceLine: String get() = "$manufacturer $model / Android $osRelease (API $sdkInt)"
}
```

- [ ] **Step 3: Create `TlsProviders.kt`**

```kotlin
package com.example.pqcpoc.net

import com.example.pqcpoc.BuildConfig
import org.conscrypt.Conscrypt
import java.security.KeyStore
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/** One place that names TLS providers and builds the trust manager every probe shares. */
object TlsProviders {
    /** The platform's default TLS provider, e.g. "AndroidOpenSSL - Android's OpenSSL-backed security provider". */
    fun platformLabel(): String =
        runCatching { SSLContext.getInstance("TLS").provider.let { "${it.name} - ${it.info}" } }.getOrDefault("Unavailable")

    /** The platform's default trust manager: the same system CA store the OkHttp and Retrofit runs trust. */
    fun platformDefaultTrustManager(): X509TrustManager {
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        factory.init(null as KeyStore?)
        return factory.trustManagers.filterIsInstance<X509TrustManager>().single()
    }

    /** Bundled Conscrypt version read at runtime; falls back to the version the build declares. Loads Conscrypt's native code. */
    fun bundledConscryptVersion(): String =
        runCatching { Conscrypt.version()?.let { "${it.major()}.${it.minor()}.${it.patch()}" } }.getOrNull()
            ?: BuildConfig.CONSCRYPT_VERSION
}
```

- [ ] **Step 4: Use it in `DeviceInfoCollector`**

Replace the body of `DeviceInfoCollector.kt` with:

```kotlin
package com.example.pqcpoc.device

import android.os.Build
import com.example.pqcpoc.BuildConfig
import com.example.pqcpoc.model.DeviceInfo
import com.example.pqcpoc.net.TlsProviders
import okhttp3.OkHttp
import java.security.Security

object DeviceInfoCollector {
    fun collect(): DeviceInfo = DeviceInfo(
        manufacturer = Build.MANUFACTURER,
        model = Build.MODEL,
        osRelease = Build.VERSION.RELEASE,
        sdkInt = Build.VERSION.SDK_INT,
        okHttpVersion = OkHttp.VERSION,
        retrofitVersion = BuildConfig.RETROFIT_VERSION,
        tlsProvider = TlsProviders.platformLabel(),
        allProviders = Security.getProviders().map { "${it.name}: ${it.info}" },
        bundledConscryptVersion = runCatching { TlsProviders.bundledConscryptVersion() }.getOrNull(),
    )
}
```

- [ ] **Step 5: Verify it builds and existing tests still pass**

Run: `.\gradlew.bat compileOkhttp4DebugKotlin compileOkhttp5DebugKotlin testOkhttp4DebugUnitTest --console=plain`
Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 6: Commit**

```powershell
git add app/build.gradle.kts app/src/main/java/com/example/pqcpoc/net/TlsProviders.kt app/src/main/java/com/example/pqcpoc/device/DeviceInfoCollector.kt app/src/main/java/com/example/pqcpoc/model/Models.kt
git commit -m "build: bundle Conscrypt 2.10.0 and centralise TLS provider helpers" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 2: Model fields and ResultBuilder

**Files:**
- Modify: `app/src/main/java/com/example/pqcpoc/model/Models.kt`
- Modify: `app/src/main/java/com/example/pqcpoc/trace/ResultBuilder.kt`
- Test: `app/src/test/java/com/example/pqcpoc/trace/ResultBuilderTest.kt`

- [ ] **Step 1: Write the failing tests**

Add to `ResultBuilderTest`:

```kotlin
    @Test fun copiesTlsProviderAndLocalGroup() {
        val r = ResultBuilder.build(
            1, 0L, Library.CONSCRYPT, "4.12.0 + 2.10.0", ConnMode.FRESH, net, URL,
            raw("tls=TLSv1.3\nkex=X25519MLKEM768").copy(
                tlsProvider = "Conscrypt 2.10.0 (bundled)", kexLocal = "X25519MLKEM768",
            ),
        )
        assertEquals("Conscrypt 2.10.0 (bundled)", r.tlsProvider)
        assertEquals("X25519MLKEM768", r.kexLocal)
        assertEquals(Status.HYBRID, r.status)
    }

    @Test fun localGroupNeverDecidesStatus() {
        val classical = ResultBuilder.build(
            1, 0L, Library.CONSCRYPT, "v", ConnMode.FRESH, net, URL,
            raw("tls=TLSv1.3\nkex=X25519").copy(kexLocal = "X25519MLKEM768"),
        )
        assertEquals(Status.CLASSICAL, classical.status)
        val failed = ResultBuilder.build(
            2, 0L, Library.CONSCRYPT, "v", ConnMode.FRESH, net, URL,
            raw(null, SSLHandshakeException("boom")).copy(kexLocal = "X25519MLKEM768"),
        )
        assertEquals(Status.FAILED, failed.status)
    }

    @Test fun libraryConscryptHasReadableLabel() = assertEquals("OkHttp + Conscrypt", Library.CONSCRYPT.label)
```

- [ ] **Step 2: Run to verify they fail**

Run: `.\gradlew.bat testOkhttp4DebugUnitTest --tests "*ResultBuilderTest" --console=plain`
Expected: compilation fails (`Unresolved reference: CONSCRYPT`, `tlsProvider`, `kexLocal`).

- [ ] **Step 3: Add the model fields**

In `Models.kt`:

```kotlin
enum class Library(val label: String) {
    OKHTTP("OkHttp"),
    RETROFIT("Retrofit"),
    CONSCRYPT("OkHttp + Conscrypt"),
}
```

```kotlin
/** What a probe observed, before parsing/classification. body is NOT redacted. */
data class RawOutcome(
    val httpCode: Int?,
    val httpProtocol: String?,
    val body: String?,
    val tlsVersionLocal: String?,
    val cipherSuite: String?,
    val timings: Timings,
    val error: Throwable?,
    /** TLS provider this run used, e.g. "AndroidOpenSSL - …" or "Conscrypt 2.10.0 (bundled)". */
    val tlsProvider: String? = null,
    /** Key-exchange group reported by the phone's TLS stack; only bundled Conscrypt can report it. */
    val kexLocal: String? = null,
)
```

In `ProbeResult`, after `val networkChangedDuringBatch: Boolean = false,` add:

```kotlin
    val tlsProvider: String? = null,
    /** Corroboration only: status is decided from Cloudflare's kex, never from this. */
    val kexLocal: String? = null,
```

- [ ] **Step 4: Copy them in `ResultBuilder.build`**

In the `ProbeResult(...)` call, after `rawTraceRedacted = when { ... },` add:

```kotlin
            tlsProvider = raw.tlsProvider,
            kexLocal = raw.kexLocal,
```

- [ ] **Step 5: Run to verify they pass**

Run: `.\gradlew.bat testOkhttp4DebugUnitTest --console=plain`
Expected: `BUILD SUCCESSFUL`, all tests pass.

- [ ] **Step 6: Commit**

```powershell
git add app/src/main/java/com/example/pqcpoc/model/Models.kt app/src/main/java/com/example/pqcpoc/trace/ResultBuilder.kt app/src/test/java/com/example/pqcpoc/trace/ResultBuilderTest.kt
git commit -m "feat: record TLS provider and local key-exchange group per result" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 3: Tables show provider and local group

**Files:**
- Modify: `app/src/test/java/com/example/pqcpoc/TestData.kt`
- Modify: `app/src/main/java/com/example/pqcpoc/export/Tables.kt`
- Test: `app/src/test/java/com/example/pqcpoc/export/TablesTest.kt`

- [ ] **Step 1: Let test data carry the new fields**

In `TestData.kt`, add two parameters to `sampleResult` after `url`:

```kotlin
    tlsProvider: String? = null,
    kexLocal: String? = null,
```

and pass them at the end of the `ProbeResult(...)` call, after `networkChangedDuringBatch = changed,`:

```kotlin
    tlsProvider = tlsProvider,
    kexLocal = kexLocal,
```

- [ ] **Step 2: Write the failing tests**

Add to `TablesTest` (add `import com.example.pqcpoc.model.Library` at the top):

```kotlin
    @Test fun tlsProviderRowUsesTheResultsProvider() {
        val conscrypt = Tables.result(sampleResult(tlsProvider = "Conscrypt 2.10.0 (bundled)"), sampleDevice(), "x")
        assertEquals("Conscrypt 2.10.0 (bundled)", value(conscrypt, "TLS provider"))
        val legacy = Tables.result(sampleResult(), sampleDevice(), "x") // results saved before this field existed
        assertEquals(sampleDevice().tlsProvider, value(legacy, "TLS provider"))
    }

    @Test fun keyExchangeShowsLocalGroupAndFlagsADifference() {
        val same = Tables.result(sampleResult(kexLocal = "X25519MLKEM768"), sampleDevice(), "x")
        assertEquals("X25519MLKEM768 (local: X25519MLKEM768)", value(same, "Key exchange group"))
        val differs = Tables.result(
            sampleResult(status = Status.CLASSICAL, kex = "X25519", kexLocal = "X25519MLKEM768"), sampleDevice(), "x",
        )
        assertEquals("X25519 (local: X25519MLKEM768 — differs)", value(differs, "Key exchange group"))
        val noTrace = Tables.result(sampleResult(status = Status.UNVERIFIED, kex = null, kexLocal = "X25519MLKEM768"), sampleDevice(), "x")
        assertEquals("Unavailable (local: X25519MLKEM768)", value(noTrace, "Key exchange group"))
        val platform = Tables.result(sampleResult(), sampleDevice(), "x")
        assertEquals("X25519MLKEM768", value(platform, "Key exchange group"))
    }

    @Test fun historyNamesBundledTlsOnlyWhenAConscryptRunIsPresent() {
        val plain = Tables.history(listOf(sampleResult()), sampleDevice()) { "n" }
        assertFalse(plain.headerLines.any { it.startsWith("Bundled TLS") })
        val mixed = Tables.history(
            listOf(
                sampleResult(),
                sampleResult(runId = 2, library = Library.CONSCRYPT, tlsProvider = "Conscrypt 2.10.0 (bundled)"),
            ),
            sampleDevice(),
        ) { "n" }
        assertTrue(mixed.headerLines.contains("Bundled TLS (OkHttp + Conscrypt rows): Conscrypt 2.10.0 (bundled)"))
    }
```

- [ ] **Step 3: Run to verify they fail**

Run: `.\gradlew.bat testOkhttp4DebugUnitTest --tests "*TablesTest" --console=plain`
Expected: the 3 new tests FAIL (TLS provider shows the device value; key exchange has no "local"; no "Bundled TLS" line).

- [ ] **Step 4: Implement in `Tables.kt`**

Add `import com.example.pqcpoc.model.Library`.

In `result(...)`, replace the two rows:

```kotlin
            "TLS provider" to (r.tlsProvider ?: device.tlsProvider),
```

```kotlin
            "Key exchange group" to keyExchangeText(r),
```

In `history(...)`, inside `headerLines = buildList { ... }`, after the `add("OkHttp ${device.okHttpVersion} / Retrofit ${device.retrofitVersion}")` line, add:

```kotlin
                results.firstOrNull { it.library == Library.CONSCRYPT }?.let {
                    add("Bundled TLS (${Library.CONSCRYPT.label} rows): ${it.tlsProvider ?: NA}")
                }
```

Add this private function next to `certificateText`:

```kotlin
    /** Cloudflare's kex, plus the phone-side group when the TLS stack reports one. Status never depends on the local value. */
    private fun keyExchangeText(r: ProbeResult): String {
        val local = r.kexLocal ?: return r.kex ?: NA
        val differs = r.kex != null && r.kex != local
        return "${r.kex ?: NA} (local: $local${if (differs) " — differs" else ""})"
    }
```

- [ ] **Step 5: Run to verify they pass**

Run: `.\gradlew.bat testOkhttp4DebugUnitTest --console=plain`
Expected: `BUILD SUCCESSFUL`, all tests pass.

- [ ] **Step 6: Commit**

```powershell
git add app/src/main/java/com/example/pqcpoc/export/Tables.kt app/src/test/java/com/example/pqcpoc/TestData.kt app/src/test/java/com/example/pqcpoc/export/TablesTest.kt
git commit -m "feat: tables show per-result TLS provider and local key-exchange group" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 4: Probe hooks for provider, client customisation and local group

**Files:**
- Modify: `app/src/main/java/com/example/pqcpoc/net/TimingEventListener.kt`
- Modify: `app/src/main/java/com/example/pqcpoc/net/TlsProbe.kt`
- Modify: `app/src/main/java/com/example/pqcpoc/net/OkHttpProbe.kt`
- Test: `app/src/test/java/com/example/pqcpoc/net/ProbeIntegrationTest.kt`

- [ ] **Step 1: Write the failing tests**

Add to `ProbeIntegrationTest` (add imports `okhttp3.OkHttpClient` and `java.net.Socket`):

```kotlin
    @Test fun platformProbesRecordThePlatformProviderAndNoLocalGroup() = runBlocking {
        server.enqueue(MockResponse().setBody(trace))
        val raw = OkHttpProbe(HttpClientFactory.create()).run(url(), ConnMode.FRESH)
        assertNull(raw.error)
        assertEquals(TlsProviders.platformLabel(), raw.tlsProvider)
        assertNull(raw.kexLocal)
    }

    @Test fun subclassHooksSetProviderCustomiseClientAndReadLocalGroup() = runBlocking {
        server.enqueue(MockResponse().setBody(trace))
        val probe = object : OkHttpBasedProbe(HttpClientFactory.create()) {
            override val library = Library.CONSCRYPT
            override val libraryVersion = "test"
            override val tlsProviderLabel: String? = "Test provider"
            override fun customize(builder: OkHttpClient.Builder): OkHttpClient.Builder =
                builder.addInterceptor { chain -> chain.proceed(chain.request().newBuilder().header("X-Probe", "custom").build()) }
            override fun localGroup(socket: Socket): String? = "TEST-GROUP"
            override suspend fun execute(client: OkHttpClient, url: String) = executeGet(client, url)
        }
        val raw = probe.run(url(), ConnMode.FRESH)
        assertNull(raw.error)
        assertEquals("Test provider", raw.tlsProvider)
        assertEquals("TEST-GROUP", raw.kexLocal)
        assertEquals("custom", server.takeRequest().getHeader("X-Probe"))
    }

    @Test fun localGroupIsAlsoReadOnAWarmReusedConnection() = runBlocking {
        repeat(2) { server.enqueue(MockResponse().setBody(trace)) }
        val probe = object : OkHttpBasedProbe(HttpClientFactory.create()) {
            override val library = Library.CONSCRYPT
            override val libraryVersion = "test"
            override fun localGroup(socket: Socket): String? = "TEST-GROUP"
            override suspend fun execute(client: OkHttpClient, url: String) = executeGet(client, url)
        }
        probe.run(url(), ConnMode.FRESH)
        val warm = probe.run(url(), ConnMode.WARM)
        assertEquals(Reuse.YES, warm.timings.reused)
        assertEquals("TEST-GROUP", warm.kexLocal)
    }
```

- [ ] **Step 2: Run to verify they fail**

Run: `.\gradlew.bat testOkhttp4DebugUnitTest --tests "*ProbeIntegrationTest" --console=plain`
Expected: compilation fails (`tlsProviderLabel`, `customize`, `localGroup`, `executeGet` unresolved).

- [ ] **Step 3: Read the local group in `TimingEventListener`**

Change the class header and add the field, the `connectionAcquired` body and an accessor:

```kotlin
/** One instance per call. Measures TLS handshake separately from total request time. */
class TimingEventListener(
    /** Reads the negotiated key-exchange group from the connection's socket; null when the TLS stack can't say. */
    private val groupReader: (java.net.Socket) -> String? = { null },
) : EventListener() {
```

```kotlin
    @Volatile private var kexLocal: String? = null
```

```kotlin
    override fun connectionAcquired(call: Call, connection: Connection) {
        connectionAcquired = true
        kexLocal = runCatching { groupReader(connection.socket()) }.getOrNull()
    }
```

```kotlin
    fun kexLocal(): String? = kexLocal
```

- [ ] **Step 4: Add the hooks to `OkHttpBasedProbe`**

Replace the `OkHttpBasedProbe` class in `TlsProbe.kt` with:

```kotlin
/** Shared FRESH/WARM handling, timing and error capture for probes built on OkHttp. */
abstract class OkHttpBasedProbe(private val baseClient: OkHttpClient) : TlsProbe {
    protected abstract suspend fun execute(client: OkHttpClient, url: String): HttpReply

    /** TLS provider this probe uses; platform probes report the platform default. */
    protected open val tlsProviderLabel: String? get() = platformLabel

    /** Lets a probe change the per-run client (e.g. its SSLSocketFactory). Must keep certificate validation. */
    protected open fun customize(builder: OkHttpClient.Builder): OkHttpClient.Builder = builder

    /** Phone-side key-exchange group for this socket, if the TLS stack can report it. */
    protected open fun localGroup(socket: java.net.Socket): String? = null

    override suspend fun run(url: String, mode: ConnMode): RawOutcome = withContext(Dispatchers.IO) {
        if (mode == ConnMode.FRESH) baseClient.connectionPool.evictAll()
        val listener = TimingEventListener(::localGroup)
        // newBuilder() shares the connection pool, so WARM reuse works across runs.
        val client = customize(baseClient.newBuilder()).eventListener(listener).build()
        try {
            val reply = execute(client, url)
            RawOutcome(
                reply.code, reply.protocol, reply.body, reply.tlsVersion, reply.cipherSuite, listener.timings(), null,
                tlsProvider = tlsProviderLabel, kexLocal = listener.kexLocal(),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            RawOutcome(
                null, null, null, null, null, listener.timings(), e,
                tlsProvider = tlsProviderLabel, kexLocal = listener.kexLocal(),
            )
        }
    }

    private companion object {
        val platformLabel: String by lazy { TlsProviders.platformLabel() }
    }
}
```

- [ ] **Step 5: Extract the shared GET in `OkHttpProbe.kt`**

Replace the file with:

```kotlin
package com.example.pqcpoc.net

import com.example.pqcpoc.model.Library
import okhttp3.OkHttp
import okhttp3.OkHttpClient
import okhttp3.Request

/** One GET; the response body is read capped at MAX_BODY_BYTES. Shared by every OkHttp-based probe. */
internal fun executeGet(client: OkHttpClient, url: String): HttpReply {
    val request = Request.Builder().url(url).get().build()
    return client.newCall(request).execute().use { r ->
        HttpReply(
            code = r.code,
            protocol = r.protocol.toString(),
            body = r.body?.let { readCapped(it) }, // body is nullable in OkHttp 4, non-null in 5; ?. compiles for both
            tlsVersion = r.handshake?.tlsVersion?.javaName,
            cipherSuite = r.handshake?.cipherSuite?.javaName,
        )
    }
}

class OkHttpProbe(baseClient: OkHttpClient) : OkHttpBasedProbe(baseClient) {
    override val library = Library.OKHTTP
    override val libraryVersion = OkHttp.VERSION

    override suspend fun execute(client: OkHttpClient, url: String): HttpReply = executeGet(client, url)
}
```

- [ ] **Step 6: Run to verify they pass on both flavors**

Run: `.\gradlew.bat testOkhttp4DebugUnitTest testOkhttp5DebugUnitTest --console=plain`
Expected: `BUILD SUCCESSFUL`, all tests pass on both.

- [ ] **Step 7: Commit**

```powershell
git add app/src/main/java/com/example/pqcpoc/net/TimingEventListener.kt app/src/main/java/com/example/pqcpoc/net/TlsProbe.kt app/src/main/java/com/example/pqcpoc/net/OkHttpProbe.kt app/src/test/java/com/example/pqcpoc/net/ProbeIntegrationTest.kt
git commit -m "feat: probe hooks for TLS provider, client customisation and local key-exchange group" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 5: ConscryptProbe

**Files:**
- Create: `app/src/main/java/com/example/pqcpoc/net/ConscryptProbe.kt`

Conscrypt loads native code, so this class is not unit-testable on the JVM; it is tested on a device in Task 7.

- [ ] **Step 1: Create the probe**

```kotlin
package com.example.pqcpoc.net

import com.example.pqcpoc.model.Library
import okhttp3.OkHttp
import okhttp3.OkHttpClient
import org.conscrypt.Conscrypt
import java.net.Socket
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket

/**
 * OkHttp over a bundled Conscrypt provider. The provider is private to this probe — never installed with
 * Security.insertProviderAt — so OkHttp and Retrofit runs keep the platform TLS. Certificate validation is
 * unchanged: the platform default trust manager plus OkHttp's default hostname verifier (TC10).
 */
class ConscryptProbe(baseClient: OkHttpClient) : OkHttpBasedProbe(baseClient) {
    private val conscryptVersion = TlsProviders.bundledConscryptVersion()
    private val trust = TlsProviders.platformDefaultTrustManager()
    private val sslContext: SSLContext = SSLContext.getInstance("TLS", Conscrypt.newProvider()).apply {
        init(null, arrayOf(trust), null)
    }

    override val library = Library.CONSCRYPT
    override val libraryVersion = "${OkHttp.VERSION} + $conscryptVersion"
    override val tlsProviderLabel: String? = "Conscrypt $conscryptVersion (bundled)"

    override fun customize(builder: OkHttpClient.Builder): OkHttpClient.Builder =
        builder.sslSocketFactory(sslContext.socketFactory, trust)

    override fun localGroup(socket: Socket): String? =
        (socket as? SSLSocket)?.takeIf { Conscrypt.isConscrypt(it) }?.let { Conscrypt.getGroupName(it) }

    override suspend fun execute(client: OkHttpClient, url: String): HttpReply = executeGet(client, url)
}
```

- [ ] **Step 2: Verify it compiles on both flavors**

Run: `.\gradlew.bat compileOkhttp4DebugKotlin compileOkhttp5DebugKotlin --console=plain`
Expected: `BUILD SUCCESSFUL`. If `Conscrypt.getGroupName` or `Conscrypt.isConscrypt` don't resolve, stop and report the exact error (they are documented in Conscrypt 2.9.0+ release notes); do not substitute another API.

- [ ] **Step 3: Commit**

```powershell
git add app/src/main/java/com/example/pqcpoc/net/ConscryptProbe.kt
git commit -m "feat: OkHttp over bundled Conscrypt probe" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 6: Wire into the ViewModel and screen

**Files:**
- Modify: `app/src/main/java/com/example/pqcpoc/ui/DiagnosticsViewModel.kt`
- Modify: `app/src/main/java/com/example/pqcpoc/ui/MainScreen.kt`

- [ ] **Step 1: Register the probe**

In `DiagnosticsViewModel`, add `import com.example.pqcpoc.net.ConscryptProbe` and change the probes map to:

```kotlin
    private val probes: Map<Library, TlsProbe> = mapOf(
        Library.OKHTTP to OkHttpProbe(baseClient),
        Library.RETROFIT to RetrofitProbe(baseClient),
        Library.CONSCRYPT to ConscryptProbe(baseClient),
    )
```

The existing `baseClient.connectionPool.evictAll()` on a network change also clears Conscrypt connections (same pool); no change is needed there.

- [ ] **Step 2: Filename-safe library tag**

In `DiagnosticsViewModel`, add next to `stamp()`:

```kotlin
    /** "OkHttp + Conscrypt" -> "OkHttp-Conscrypt" so filenames carry no spaces or '+'. */
    private fun fileTag(library: Library) = library.label.replace(Regex("[^A-Za-z0-9]+"), "-")
```

and in `saveResultImage`, change the `base` line to:

```kotlin
        val base = "pqc_result_${fileTag(r.library)}_okhttp${OkHttp.VERSION}_API${s.device.sdkInt}_${r.mode.name}_${stamp()}"
```

Existing OkHttp and Retrofit filenames are unchanged (their labels have no special characters).

- [ ] **Step 3: Show the bundled version and let chips wrap**

In `MainScreen.kt`, in section "1. Device & environment", after the `MonoText("TLS provider: ${s.device.tlsProvider}")` line, add:

```kotlin
                MonoText("Bundled Conscrypt: ${s.device.bundledConscryptVersion ?: "Unavailable"}")
```

Three Library chips don't fit one row on small phones. The current `ChoiceRow` (near the end of the file) is a single `Row` with the label 64 dp wide:

```kotlin
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> ChoiceRow(
    label: String, options: List<T>, selected: T, name: (T) -> String, onSelect: (T) -> Unit, enabled: Boolean,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, Modifier.width(64.dp))
        options.forEach { o ->
            FilterChip(selected = o == selected, onClick = { onSelect(o) }, label = { Text(name(o)) }, enabled = enabled)
        }
    }
}
```

Replace it with (`FlowRow` is already used elsewhere in this file and covered by the `androidx.compose.foundation.layout.*` import):

```kotlin
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun <T> ChoiceRow(
    label: String, options: List<T>, selected: T, name: (T) -> String, onSelect: (T) -> Unit, enabled: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { o ->
                FilterChip(selected = o == selected, onClick = { onSelect(o) }, label = { Text(name(o)) }, enabled = enabled)
            }
        }
    }
}
```

- [ ] **Step 4: Build, unit-test and lint everything**

Run: `.\gradlew.bat test assembleOkhttp4Debug assembleOkhttp5Debug lintOkhttp4Debug --console=plain`
Expected: `BUILD SUCCESSFUL`; all unit tests pass in all four variants; lint reports no errors.

- [ ] **Step 5: Commit**

```powershell
git add app/src/main/java/com/example/pqcpoc/ui/DiagnosticsViewModel.kt app/src/main/java/com/example/pqcpoc/ui/MainScreen.kt
git commit -m "feat: OkHttp + Conscrypt choice in the app" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 7: Device tests — TC10 and smoke test

**Files:**
- Modify: `app/src/androidTest/java/com/example/pqcpoc/CertificateValidationTest.kt`
- Create: `app/src/androidTest/java/com/example/pqcpoc/ConscryptSmokeTest.kt`

Needs a connected phone with internet (`adb devices` shows `device`).

- [ ] **Step 1: Add the TC10 Conscrypt cases**

In `CertificateValidationTest`, add `import com.example.pqcpoc.net.ConscryptProbe` and:

```kotlin
    @Test fun conscryptRejectsExpiredCertificate() = runBlocking {
        assertRejected(ConscryptProbe(HttpClientFactory.create()).run("https://expired.badssl.com/", ConnMode.FRESH))
    }

    @Test fun conscryptRejectsWrongHostCertificate() = runBlocking {
        assertRejected(ConscryptProbe(HttpClientFactory.create()).run("https://wrong.host.badssl.com/", ConnMode.FRESH))
    }
```

- [ ] **Step 2: Create the smoke test**

```kotlin
package com.example.pqcpoc

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.pqcpoc.model.*
import com.example.pqcpoc.net.ConscryptProbe
import com.example.pqcpoc.net.HttpClientFactory
import com.example.pqcpoc.trace.ResultBuilder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Bundled Conscrypt reaches Cloudflare and both sides report the same group. Does not assert hybrid: that is the measurement. */
@RunWith(AndroidJUnit4::class)
class ConscryptSmokeTest {
    private val url = "https://www.cloudflare.com/cdn-cgi/trace"
    private val net = NetworkSnapshot(NetworkType.OTHER, null, false)

    @Test fun conscryptRunReportsTraceAndMatchingLocalGroup() = runBlocking {
        val raw = ConscryptProbe(HttpClientFactory.create()).run(url, ConnMode.FRESH)
        assertNull(raw.error?.toString(), raw.error)
        val r = ResultBuilder.build(1, 0, Library.CONSCRYPT, "test", ConnMode.FRESH, net, url, raw)
        assertNotNull("Cloudflare kex", r.kex)
        assertNotNull("local group", r.kexLocal)
        assertEquals(r.kex, r.kexLocal)
        assertTrue(r.tlsProvider, r.tlsProvider!!.startsWith("Conscrypt "))
    }
}
```

- [ ] **Step 3: Compile**

Run: `.\gradlew.bat compileOkhttp4DebugAndroidTestKotlin compileOkhttp5DebugAndroidTestKotlin --console=plain`
Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 4: Run on the phone (both flavors)**

Run: `.\gradlew.bat connectedOkhttp4DebugAndroidTest connectedOkhttp5DebugAndroidTest --console=plain --continue`
Expected: `BUILD SUCCESSFUL`, 5 tests passed per flavor.

If a Conscrypt TC10 case fails because `errorMessage` does not start with `Certificate validation failed`: open `app/build/reports/androidTests/connected/debug/flavors/okhttp4/index.html`, read the exception class and cause chain, then add that shape to `ErrorDescriber`'s certificate-failure check with a unit test in `ErrorDescriberTest` that builds the same exception chain. Never relax the assertion.

If a TC10 case fails with `Timeout`, rerun once; a timeout never reached the certificate check.

The connected run uninstalls the app; reinstall afterwards: `.\gradlew.bat installOkhttp4Debug installOkhttp5Debug`.

- [ ] **Step 5: Commit**

```powershell
git add app/src/androidTest/java/com/example/pqcpoc/CertificateValidationTest.kt app/src/androidTest/java/com/example/pqcpoc/ConscryptSmokeTest.kt
git commit -m "test: TC10 and smoke test for bundled Conscrypt" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 8: Collect evidence on the three phones

Manual, with the user. Not committed (`evidence/` stays local).

- [ ] **Step 1:** On each phone (Pixel 4 / Android 13, Galaxy A14 / Android 15, Galaxy A17 / Android 17), install both builds: `.\gradlew.bat installOkhttp4Debug installOkhttp5Debug`.
- [ ] **Step 2:** In each build, choose **OkHttp + Conscrypt**, run **Fresh ×10** and **Warm ×10**, then **Save table image** and **Save history image**.
- [ ] **Step 3:** Copy the files with `adb pull /sdcard/Pictures/PQC-POC/.` and `adb pull /sdcard/Download/PQC-POC/.` into `evidence/<device>_Android<N>_API<NN>/<okhttp4|okhttp5>/`, and check the `.txt`/`.csv` files contain neither the Wi-Fi name nor any device IP.
- [ ] **Step 4:** Add the Conscrypt rows (runs, `kex`, local group, status, median times) to `evidence/COMPARISON.md`, next to the platform-TLS results.

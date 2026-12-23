# PQC Library Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Ship the POC's bundled-Conscrypt route as a small Android library that apps add in a few lines, with a per-host PQC status, a sample and measured results.

**Architecture:** `enablePqc()` on `OkHttpClient.Builder` swaps in a private Conscrypt socket factory and adds two interceptors. The network interceptor reads the negotiated group from the real socket; the application interceptor marks hosts UNKNOWN when a call fails before reaching them. Results live in an in-memory store exposed as a `StateFlow`.

**Tech Stack:** Kotlin 2.2.0 (language level 1.9), AGP 8.10.1, OkHttp 4.12.0 / 5.1.0, conscrypt-android 2.10.0, androidx.startup 1.1.1, JUnit 4, MockWebServer, Compose (sample only), JitPack.

**Spec:** `docs/superpowers/specs/2026-12-22-pqc-library-design.md`

**Verified in advance:** the code below was built in a throwaway copy on 22 December 2026. Unit tests passed on OkHttp 4.12.0 and 5.1.0. All 13 device tests passed on an Android 16 emulator on 4.12.0, and the first 11 (without `EnablePqcTest`) on 5.1.0. The minified sample showed all three states. The JitPack build and the three real phones are still untested.

## Rules for every task

- Work on branch `feature/pqc-library`. Do not change `:app`.
- Leave `docs/report/Android_PQC_handshake_results.pdf` uncommitted. Stage files by name, never `git add .`.
- Push, open a PR, merge and tag only when the owner says so.
- Never write phone serial numbers, Wi-Fi names or IP addresses into the repo.
- Never relax certificate checks, including in tests.

## Files

| Path | Responsibility |
|---|---|
| `pqc/src/main/java/io/github/anumshafiqandroid/pqc/Pqc.kt` | Public API: `Pqc`, `PqcStatus`, `PqcHost` |
| `pqc/src/main/java/io/github/anumshafiqandroid/pqc/StatusStore.kt` | Latest status per host |
| `pqc/src/main/java/io/github/anumshafiqandroid/pqc/StatusRules.kt` | TLS version and group to status |
| `pqc/src/main/java/io/github/anumshafiqandroid/pqc/StatusInterceptors.kt` | Observes calls and connections |
| `pqc/src/main/java/io/github/anumshafiqandroid/pqc/ConscryptTls.kt` | The only file that touches Conscrypt |
| `pqc/src/main/java/io/github/anumshafiqandroid/pqc/EnablePqc.kt` | Public `enablePqc()` |
| `pqc/src/main/java/io/github/anumshafiqandroid/pqc/NetworkWatch.kt` | Clears statuses on network change |
| `sample/` | Three-state sample, plus all phone tests |
| `pqc/README.md`, `jitpack.yml` | Adoption guide and release build |

---

### Task 1: Module, public API and status rules

**Files:** create the `:pqc` module; modify `settings.gradle.kts`, `build.gradle.kts`, `gradle/libs.versions.toml`.

- [ ] **Step 1: Register the module**

Add to the end of `settings.gradle.kts`:

```kotlin
include(":pqc")
```

Add to the end of `[plugins]` in `gradle/libs.versions.toml`:

```toml
android-library = { id = "com.android.library", version.ref = "agp" }
```

`build.gradle.kts`:

```kotlin
// Top-level build file where you can add configuration options common to all sub-projects/modules.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
}
```

`pqc/build.gradle.kts`:

```kotlin
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    `maven-publish`
}

// OkHttp version the unit tests run on. The published library always declares 4.12.0.
val testOkHttpVersion = providers.gradleProperty("okhttpVersion").getOrElse("4.12.0")

kotlin {
    explicitApi()
    // Kotlin 1.9 metadata and stdlib, so apps on older Kotlin versions can use the library.
    coreLibrariesVersion = "1.9.25"
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_11)
        languageVersion.set(KotlinVersion.KOTLIN_1_9)
        apiVersion.set(KotlinVersion.KOTLIN_1_9)
    }
}

android {
    namespace = "io.github.anumshafiqandroid.pqc"
    compileSdk = 35
    defaultConfig { minSdk = 21 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    testOptions { unitTests.isReturnDefaultValues = true } // android.util.Log
    publishing { singleVariant("release") { withSourcesJar() } }
}

dependencies {
    api("com.squareup.okhttp3:okhttp:4.12.0")
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.8.1")
    implementation("org.conscrypt:conscrypt-android:2.10.0")
    implementation("androidx.startup:startup-runtime:1.1.1")

    testImplementation(libs.junit)
    testImplementation("com.squareup.okhttp3:okhttp:$testOkHttpVersion")
    testImplementation("com.squareup.okhttp3:mockwebserver:$testOkHttpVersion")
    testImplementation("com.squareup.okhttp3:okhttp-tls:$testOkHttpVersion")
}

publishing {
    publications {
        register<MavenPublication>("release") {
            groupId = providers.gradleProperty("pqcGroup").getOrElse("com.github.anumshafiq-android.PqcPoc")
            artifactId = "pqc"
            version = providers.gradleProperty("pqcVersion").getOrElse("1.0.0-SNAPSHOT")
            afterEvaluate { from(components["release"]) }
        }
    }
}
```

Gradle warns that language version 1.9 is deprecated. That is expected: it keeps the library usable from older Kotlin versions.

- [ ] **Step 2: Write the failing tests**

`pqc/src/test/java/io/github/anumshafiqandroid/pqc/StatusRulesTest.kt`:

```kotlin
package io.github.anumshafiqandroid.pqc

import okhttp3.TlsVersion
import org.junit.Assert.assertEquals
import org.junit.Test

class StatusRulesTest {
    @Test fun onlyTheExactHybridGroupIsCompatible() {
        assertEquals(PqcStatus.COMPATIBLE, statusFor(TlsVersion.TLS_1_3, "X25519MLKEM768"))
        for (g in listOf("X25519Kyber768Draft00", "MLKEM768", "X25519MLKEM768x", "", "unknown")) {
            assertEquals(g, PqcStatus.UNKNOWN, statusFor(TlsVersion.TLS_1_3, g))
        }
    }

    @Test fun knownClassicalGroupsAreNotCompatible() {
        for (g in listOf("X25519", "x25519", "X448", "P-256", "P-384", "P-521", "secp256r1", "secp384r1", "secp521r1")) {
            assertEquals(g, PqcStatus.NOT_COMPATIBLE, statusFor(TlsVersion.TLS_1_3, g))
        }
    }

    @Test fun olderTlsIsNeverCompatible() {
        assertEquals(PqcStatus.NOT_COMPATIBLE, statusFor(TlsVersion.TLS_1_2, null))
        assertEquals(PqcStatus.NOT_COMPATIBLE, statusFor(TlsVersion.TLS_1_2, "X25519MLKEM768"))
    }

    @Test fun missingInformationIsUnknown() {
        assertEquals(PqcStatus.UNKNOWN, statusFor(TlsVersion.TLS_1_3, null))
        assertEquals(PqcStatus.UNKNOWN, statusFor(null, null))
    }
}
```

`pqc/src/test/java/io/github/anumshafiqandroid/pqc/StatusStoreTest.kt`:

```kotlin
package io.github.anumshafiqandroid.pqc

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class StatusStoreTest {
    private val a = PqcHost("a.test")

    @After fun tearDown() = Pqc.store.clear()

    @Test fun latestObservationWins() {
        val store = StatusStore()
        store.record(a, PqcStatus.COMPATIBLE)
        store.record(a, PqcStatus.NOT_COMPATIBLE)
        assertEquals(mapOf(a to PqcStatus.NOT_COMPATIBLE), store.statuses.value)
    }

    @Test fun statusOfNormalisesTheHostAndDefaultsToUnknown() {
        Pqc.store.record(PqcHost("api.example.com"), PqcStatus.COMPATIBLE)
        assertEquals(PqcStatus.COMPATIBLE, Pqc.statusOf("API.Example.com"))
        assertEquals(PqcStatus.UNKNOWN, Pqc.statusOf("api.example.com", 8443))
        assertEquals(PqcStatus.UNKNOWN, Pqc.statusOf("other.example.com"))
        assertEquals(PqcStatus.UNKNOWN, Pqc.statusOf("not a host"))
        assertEquals(PqcStatus.UNKNOWN, Pqc.statusOf("api.example.com", -1))
    }
}
```

- [ ] **Step 3: Check that they fail**

Run: `./gradlew :pqc:testDebugUnitTest`
Expected: FAIL, compile errors such as `Unresolved reference 'statusFor'`.

- [ ] **Step 4: Implement**

`pqc/src/main/java/io/github/anumshafiqandroid/pqc/Pqc.kt`:

```kotlin
package io.github.anumshafiqandroid.pqc

import kotlinx.coroutines.flow.StateFlow
import okhttp3.HttpUrl

/** How the most recent connection to a host was protected. */
public enum class PqcStatus {
    /** Hybrid key exchange (X25519MLKEM768) was negotiated. */
    COMPATIBLE,

    /** The connection fell back to classical key exchange. */
    NOT_COMPATIBLE,

    /** Could not be determined. Never treat this as compatible. */
    UNKNOWN,
}

/** A server. In [Pqc.statuses], [host] is lower case and in punycode, as OkHttp writes it. */
public data class PqcHost(val host: String, val port: Int = 443)

/** Connection status per host, for every client set up with [enablePqc]. Kept in memory only. */
public object Pqc {
    internal val store = StatusStore()

    /** All observed hosts, updated live. A host that is absent is [PqcStatus.UNKNOWN]. */
    @JvmStatic
    public val statuses: StateFlow<Map<PqcHost, PqcStatus>> get() = store.statuses

    /** Status of one host. [PqcStatus.UNKNOWN] if it was not contacted yet or is not a valid host name. */
    @JvmStatic
    @JvmOverloads
    public fun statusOf(host: String, port: Int = 443): PqcStatus {
        val key = pqcHostOrNull(host, port) ?: return PqcStatus.UNKNOWN
        return statuses.value[key] ?: PqcStatus.UNKNOWN
    }
}

internal fun HttpUrl.toPqcHost() = PqcHost(host, port)

internal fun pqcHostOrNull(host: String, port: Int): PqcHost? = try {
    HttpUrl.Builder().scheme("https").host(host).port(port).build().toPqcHost()
} catch (_: IllegalArgumentException) {
    null
}
```

The `[enablePqc]` reference in the KDoc resolves once Task 3 is done.

`pqc/src/main/java/io/github/anumshafiqandroid/pqc/StatusStore.kt`:

```kotlin
package io.github.anumshafiqandroid.pqc

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Latest status per host. The most recent observation wins. */
internal class StatusStore {
    private val state = MutableStateFlow<Map<PqcHost, PqcStatus>>(emptyMap())
    val statuses: StateFlow<Map<PqcHost, PqcStatus>> = state.asStateFlow()

    fun record(host: PqcHost, status: PqcStatus) = state.update { it + (host to status) }

    fun clear() {
        state.value = emptyMap()
    }
}
```

`pqc/src/main/java/io/github/anumshafiqandroid/pqc/StatusRules.kt`:

```kotlin
package io.github.anumshafiqandroid.pqc

import okhttp3.TlsVersion

internal const val HYBRID_GROUP = "X25519MLKEM768"

private val CLASSICAL_GROUPS = setOf(
    "x25519", "x448", "p-256", "p-384", "p-521", "secp256r1", "secp384r1", "secp521r1",
)

/** [tls] is null for plain HTTP. [group] is null when the TLS stack cannot report it. */
internal fun statusFor(tls: TlsVersion?, group: String?): PqcStatus = when {
    tls == null -> PqcStatus.UNKNOWN
    tls != TlsVersion.TLS_1_3 -> PqcStatus.NOT_COMPATIBLE // hybrid groups exist only in TLS 1.3
    group == null -> PqcStatus.UNKNOWN
    group.equals(HYBRID_GROUP, ignoreCase = true) -> PqcStatus.COMPATIBLE
    group.lowercase() in CLASSICAL_GROUPS -> PqcStatus.NOT_COMPATIBLE
    else -> PqcStatus.UNKNOWN
}
```

- [ ] **Step 5: Check that they pass**

Run: `./gradlew :pqc:testDebugUnitTest`
Expected: BUILD SUCCESSFUL, 6 tests.

- [ ] **Step 6: Commit**

```bash
git add settings.gradle.kts build.gradle.kts gradle/libs.versions.toml pqc
git commit -m "feat: pqc module with status rules and per-host store

Co-Authored-By: Claude Opus 5.6 <noreply@anthropic.com>"
```

---

### Task 2: Observe connections and failures

**Files:** create `pqc/src/main/java/io/github/anumshafiqandroid/pqc/StatusInterceptors.kt`, `pqc/src/main/java/io/github/anumshafiqandroid/pqc/EnablePqc.kt` (first part) and `pqc/src/test/java/io/github/anumshafiqandroid/pqc/InterceptorsTest.kt`.

- [ ] **Step 1: Write the failing test**

`pqc/src/test/java/io/github/anumshafiqandroid/pqc/InterceptorsTest.kt`:

```kotlin
package io.github.anumshafiqandroid.pqc

import okhttp3.Cache
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.TlsVersion
import okhttp3.ConnectionSpec
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/** Real TLS connections to local servers. The JVM's TLS cannot report a group, so tests supply one. */
class InterceptorsTest {
    @get:Rule val tmp = TemporaryFolder()

    private val store = StatusStore()
    private val leaf = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
    private val server = MockWebServer()
    private val other = MockWebServer()
    private var group: (Socket) -> String? = { HYBRID_GROUP }

    private val clientCerts = HandshakeCertificates.Builder().addTrustedCertificate(leaf.certificate).build()
    private val client = OkHttpClient.Builder()
        .sslSocketFactory(clientCerts.sslSocketFactory(), clientCerts.trustManager)
        .addStatusInterceptors(store) { group(it) }
        .build()

    @Before fun setUp() {
        val certs = HandshakeCertificates.Builder().heldCertificate(leaf).build()
        for (s in listOf(server, other)) {
            s.useHttps(certs.sslSocketFactory(), false)
            s.start()
        }
    }

    @After fun tearDown() {
        client.connectionPool.evictAll()
        server.shutdown()
        other.shutdown()
    }

    private fun url(port: Int, path: String = "/") = "https://localhost:$port$path"
    private fun get(url: String, c: OkHttpClient = client) = c.newCall(Request.Builder().url(url).build()).execute().use { it.body!!.string() }
    private fun status(port: Int) = store.statuses.value[PqcHost("localhost", port)]
    private fun freePort() = ServerSocket(0).use { it.localPort }

    @Test fun reportsTheGroupOfTheConnection() {
        server.enqueue(MockResponse())
        get(url(server.port))
        assertEquals(PqcStatus.COMPATIBLE, status(server.port))
    }

    @Test fun reusedConnectionsAreReportedAgain() {
        repeat(2) { server.enqueue(MockResponse()) }
        get(url(server.port))
        store.clear()
        get(url(server.port))
        assertEquals(PqcStatus.COMPATIBLE, status(server.port))
        server.takeRequest()
        assertEquals("connection was reused", 1, server.takeRequest().sequenceNumber)
    }

    @Test fun unreadableGroupIsUnknown() {
        group = { null }
        server.enqueue(MockResponse())
        get(url(server.port))
        assertEquals(PqcStatus.UNKNOWN, status(server.port))
    }

    @Test fun tls12IsNotCompatible() {
        group = { null }
        server.enqueue(MockResponse())
        val spec = ConnectionSpec.Builder(ConnectionSpec.MODERN_TLS).tlsVersions(TlsVersion.TLS_1_2).build()
        get(url(server.port), client.newBuilder().connectionSpecs(listOf(spec)).build())
        assertEquals(PqcStatus.NOT_COMPATIBLE, status(server.port))
    }

    @Test fun plainHttpIsUnknown() {
        val plain = MockWebServer().apply { enqueue(MockResponse()); start() }
        get("http://localhost:${plain.port}/")
        assertEquals(PqcStatus.UNKNOWN, status(plain.port))
        plain.shutdown()
    }

    @Test fun failedConnectionReplacesAnEarlierStatusWithUnknown() {
        val port = freePort()
        store.record(PqcHost("localhost", port), PqcStatus.COMPATIBLE)
        assertThrows(IOException::class.java) { get(url(port)) }
        assertEquals(PqcStatus.UNKNOWN, status(port))
    }

    @Test fun rejectedCertificateIsUnknown() {
        val distrusting = OkHttpClient.Builder().addStatusInterceptors(store) { group(it) }.build()
        assertThrows(IOException::class.java) { get(url(server.port), distrusting) }
        assertEquals(PqcStatus.UNKNOWN, status(server.port))
    }

    @Test fun callThatFailsAfterReachingTheHostKeepsItsStatus() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        val noRetry = client.newBuilder().retryOnConnectionFailure(false).build()
        assertThrows(IOException::class.java) { get(url(server.port), noRetry) }
        assertEquals(PqcStatus.COMPATIBLE, status(server.port))
    }

    @Test fun deadPooledConnectionThenFailedReconnectIsUnknown() {
        val port = server.port
        server.protocols = listOf(Protocol.HTTP_1_1)
        server.enqueue(MockResponse())
        get(url(port))
        assertEquals(1, client.connectionPool.connectionCount())
        server.shutdown()
        assertThrows(IOException::class.java) { get(url(port)) }
        assertEquals(PqcStatus.UNKNOWN, status(port))
    }

    @Test fun cancelledCallKeepsTheStatusOfAReachedHost() {
        server.enqueue(MockResponse())
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        get(url(server.port))
        server.takeRequest()
        val call = client.newCall(Request.Builder().url(url(server.port)).build())
        val canceller = thread {
            server.takeRequest()
            call.cancel()
        }
        assertThrows(IOException::class.java) { call.execute() }
        canceller.join()
        assertEquals(PqcStatus.COMPATIBLE, status(server.port))
    }

    @Test fun followUpThatCannotReconnectIsUnknown() {
        val port = server.port
        server.enqueue(MockResponse().setResponseCode(401).setHeader("Connection", "close"))
        val authenticating = client.newBuilder().authenticator { _, response ->
            server.shutdown()
            response.request.newBuilder().header("Authorization", "token").build()
        }.build()
        assertThrows(IOException::class.java) { get(url(port), authenticating) }
        assertEquals(PqcStatus.UNKNOWN, status(port))
    }

    @Test fun errorsOtherThanIOExceptionAlsoGiveUnknown() {
        store.record(PqcHost("dns.test"), PqcStatus.COMPATIBLE)
        val badDns = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> = throw IllegalStateException("boom")
        }
        assertThrows(IllegalStateException::class.java) { get("https://dns.test/", client.newBuilder().dns(badDns).build()) }
        assertEquals(PqcStatus.UNKNOWN, store.statuses.value[PqcHost("dns.test")])
    }

    /** An app interceptor that tries a second server when the first one answers 503. */
    @Test fun failoverAddedLaterIsAttributedToTheRightHostOnceAddedAgain() {
        val port = freePort()
        store.record(PqcHost("localhost", port), PqcStatus.COMPATIBLE)
        server.enqueue(MockResponse().setResponseCode(503))
        val failover = client.newBuilder()
            .addInterceptor { chain ->
                val first = chain.proceed(chain.request())
                if (first.code != 503) return@addInterceptor first
                first.close()
                chain.proceed(chain.request().newBuilder().url(url(port)).build())
            }
            .addStatusInterceptors(store) { group(it) }
            .build()
        assertThrows(IOException::class.java) { get(url(server.port), failover) }
        assertEquals(PqcStatus.COMPATIBLE, status(server.port))
        assertEquals(PqcStatus.UNKNOWN, status(port))
    }

    @Test fun eachRedirectHopIsRecordedUnderItsOwnHost() {
        group = { if (it.port == other.port) "X25519" else HYBRID_GROUP }
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", url(other.port)))
        other.enqueue(MockResponse())
        get(url(server.port))
        assertEquals(PqcStatus.COMPATIBLE, status(server.port))
        assertEquals(PqcStatus.NOT_COMPATIBLE, status(other.port))
    }

    @Test fun failedRedirectTargetIsUnknownAndTheFirstHopKeepsItsStatus() {
        val port = freePort()
        store.record(PqcHost("localhost", port), PqcStatus.COMPATIBLE)
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", url(port)))
        assertThrows(IOException::class.java) { get(url(server.port)) }
        assertEquals(PqcStatus.COMPATIBLE, status(server.port))
        assertEquals(PqcStatus.UNKNOWN, status(port))
    }

    @Test fun cachedResponseDoesNotChangeTheStatus() {
        val caching = client.newBuilder().cache(Cache(tmp.root, 1_000_000)).build()
        server.enqueue(MockResponse().setBody("x").setHeader("Cache-Control", "max-age=600"))
        get(url(server.port), caching)
        store.clear()
        assertEquals("x", get(url(server.port), caching))
        assertEquals(null, status(server.port))
    }

    @Test fun addingTwiceKeepsOneOfEach() {
        val twice = client.newBuilder().addStatusInterceptors(store) { group(it) }.build()
        assertEquals(1, twice.interceptors.size)
        assertEquals(1, twice.networkInterceptors.size)
    }
}
```

- [ ] **Step 2: Check that it fails**

Run: `./gradlew :pqc:testDebugUnitTest`
Expected: FAIL, `Unresolved reference 'addStatusInterceptors'`.

- [ ] **Step 3: Implement**

`pqc/src/main/java/io/github/anumshafiqandroid/pqc/StatusInterceptors.kt`:

```kotlin
package io.github.anumshafiqandroid.pqc

import okhttp3.Interceptor
import okhttp3.Response
import java.net.Socket

/** The host a call is trying to reach now, and whether it got there. One per call, carried as a request tag. */
internal class CurrentHop(@Volatile var host: PqcHost) {
    @Volatile var reached = false

    /** Set when the latest request sent to [host] failed. OkHttp may then retry on a new connection. */
    @Volatile var failure: Throwable? = null
}

/**
 * Application interceptor: marks a host UNKNOWN when a call fails before reaching it. It must be the last one, so
 * that it sees the final URL and each attempt made by the app's own interceptors.
 */
internal class CallFailureInterceptor(private val store: StatusStore) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val hop = CurrentHop(chain.request().url.toPqcHost())
        try {
            return chain.proceed(chain.request().newBuilder().tag(CurrentHop::class.java, hop).build())
        } catch (e: Throwable) {
            // A different error than the one on the connection means that a retry could not connect.
            val failure = hop.failure
            if (!hop.reached || (failure != null && failure !== e)) store.record(hop.host, PqcStatus.UNKNOWN)
            throw e
        }
    }
}

/** Network interceptor: runs once per hop, on new and reused connections, and reads the real socket. */
internal class ConnectionStatusInterceptor(
    private val store: StatusStore,
    private val groupOf: (Socket) -> String?,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val hop = request.tag(CurrentHop::class.java)
        val host = request.url.toPqcHost()
        hop?.host = host
        hop?.reached = true
        hop?.failure = null

        val connection = chain.connection()
        val tls = connection?.handshake()?.tlsVersion
        store.record(host, statusFor(tls, if (tls == null) null else groupOf(connection.socket())))

        val response = try {
            chain.proceed(request)
        } catch (e: Throwable) {
            if (!chain.call().isCanceled()) hop?.failure = e // a cancelled call says nothing about the host
            throw e
        }
        val next = if (response.isRedirect) response.header("Location")?.let(request.url::resolve) else null
        // OkHttp may send a follow-up (redirect, authentication, retry) that has to connect again.
        hop?.host = next?.toPqcHost() ?: host
        hop?.reached = false
        return response
    }
}
```

`pqc/src/main/java/io/github/anumshafiqandroid/pqc/EnablePqc.kt` (Task 3 replaces this file with the full version):

```kotlin
package io.github.anumshafiqandroid.pqc

import okhttp3.OkHttpClient
import java.net.Socket

internal fun OkHttpClient.Builder.addStatusInterceptors(store: StatusStore, groupOf: (Socket) -> String?) = apply {
    interceptors().removeAll { it is CallFailureInterceptor } // keep it last when called again
    addInterceptor(CallFailureInterceptor(store))
    if (networkInterceptors().none { it is ConnectionStatusInterceptor }) {
        addNetworkInterceptor(ConnectionStatusInterceptor(store, groupOf))
    }
}
```

- [ ] **Step 4: Check that it passes on both OkHttp versions**

Run: `./gradlew :pqc:testDebugUnitTest` and then `./gradlew :pqc:testDebugUnitTest -PokhttpVersion=5.1.0`
Expected: BUILD SUCCESSFUL both times, 23 tests.

- [ ] **Step 5: Commit**

```bash
git add pqc
git commit -m "feat: record connection status from the real socket

Co-Authored-By: Claude Opus 5.6 <noreply@anthropic.com>"
```

---

### Task 3: `enablePqc()` and network changes

**Files:** create `ConscryptTls.kt`, `NetworkWatch.kt`, the manifest and two tests; replace `EnablePqc.kt`.

- [ ] **Step 1: Write the failing tests**

`pqc/src/test/java/io/github/anumshafiqandroid/pqc/EnablePqcFallbackTest.kt`:

```kotlin
package io.github.anumshafiqandroid.pqc

import okhttp3.ConnectionSpec
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/** conscrypt-android has no native code for a desktop JVM, so here enablePqc() always takes its fallback path. */
class EnablePqcFallbackTest {
    @Test fun keepsTheExistingTlsWhenConscryptCannotLoad() {
        val certs = HandshakeCertificates.Builder().build()
        val factory = certs.sslSocketFactory()
        val client = OkHttpClient.Builder().sslSocketFactory(factory, certs.trustManager).enablePqc().enablePqc().build()
        assertSame(factory, client.sslSocketFactory)
        assertSame(certs.trustManager, client.x509TrustManager)
        assertEquals(1, client.interceptors.size)
        assertEquals(1, client.networkInterceptors.size)
    }

    @Test fun acceptsACleartextOnlyClient() {
        OkHttpClient.Builder().connectionSpecs(listOf(ConnectionSpec.CLEARTEXT)).enablePqc().build()
    }
}
```

`pqc/src/test/java/io/github/anumshafiqandroid/pqc/NetworkChangeRuleTest.kt`:

```kotlin
package io.github.anumshafiqandroid.pqc

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.Socket

class NetworkChangeRuleTest {
    private val a = PqcHost("a.test")

    private val store = StatusStore()
    private val rule = NetworkChangeRule(store)
    private fun record() = store.record(a, PqcStatus.COMPATIBLE)
    private fun count() = store.statuses.value.size

    @After fun tearDown() {
        networkWatched = false
    }

    @Test fun changingNetworkClearsButTheFirstNetworkDoesNot() {
        record()
        rule.available("wifi")
        rule.available("wifi")
        assertEquals(1, count())
        rule.available("mobile")
        assertEquals(0, count())
    }

    @Test fun statusRecordedBetweenTwoNetworksIsCleared() {
        rule.available("wifi")
        rule.lost()
        record() // a request on a dead connection can still record here
        rule.available("mobile")
        assertEquals(0, count())
    }

    @Test fun losingAnyNetworkClears() {
        rule.available("wifi")
        rule.available("mobile") // Android 5-6: wifi is still the one in use
        record()
        rule.lost()
        assertEquals(0, count())
    }

    @Test fun groupIsReportedOnlyWhileTheNetworkIsWatched() {
        val groupOf = whileNetworkWatched { HYBRID_GROUP }
        Socket().use { socket ->
            assertNull(groupOf(socket))
            networkWatched = true
            assertEquals(HYBRID_GROUP, groupOf(socket))
        }
    }
}
```

- [ ] **Step 2: Check that they fail**

Run: `./gradlew :pqc:testDebugUnitTest`
Expected: FAIL, `Unresolved reference 'enablePqc'` and `'NetworkChangeRule'`.

- [ ] **Step 3: Implement**

`pqc/src/main/java/io/github/anumshafiqandroid/pqc/ConscryptTls.kt`:

```kotlin
package io.github.anumshafiqandroid.pqc

import org.conscrypt.Conscrypt
import java.net.Socket
import java.security.Provider
import javax.net.ssl.KeyManager
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager

/** The bundled Conscrypt. Its provider is private to this library and never installed app-wide. */
internal object ConscryptTls {
    private val provider: Provider by lazy { Conscrypt.newProvider() } // loads native code

    fun socketFactory(trust: X509TrustManager, keyManagers: List<KeyManager>): SSLSocketFactory =
        SSLContext.getInstance("TLS", provider)
            .apply { init(keyManagers.takeIf { it.isNotEmpty() }?.toTypedArray(), arrayOf(trust), null) }
            .socketFactory

    fun isOurs(factory: SSLSocketFactory): Boolean = orNull { Conscrypt.isConscrypt(factory) } ?: false

    /** Negotiated group, or null if this socket is not ours or cannot say. */
    fun groupOf(socket: Socket): String? = orNull {
        (socket as? SSLSocket)?.takeIf { Conscrypt.isConscrypt(it) }?.let { Conscrypt.getGroupName(it) }
    }

    private inline fun <T> orNull(block: () -> T): T? = try {
        block()
    } catch (_: Exception) {
        null
    } catch (_: LinkageError) {
        null
    }
}
```

`pqc/src/main/java/io/github/anumshafiqandroid/pqc/EnablePqc.kt`:

```kotlin
@file:JvmName("PqcOkHttp")

package io.github.anumshafiqandroid.pqc

import android.util.Log
import okhttp3.OkHttpClient
import java.net.Socket
import javax.net.ssl.KeyManager

/**
 * Offers hybrid post-quantum key exchange (X25519MLKEM768) on this client and reports the result in [Pqc].
 *
 * Call it last, after any other TLS setup and interceptors: it keeps the trust manager, certificate pins and
 * hostname verifier already on the builder. Call it again after adding interceptors to `client.newBuilder()`. If
 * the app uses a client certificate, pass its [keyManagers].
 *
 * If the bundled TLS library cannot load on a device, the client keeps the TLS it had and requests still work.
 * For that case, an app with a client certificate should also set its own `sslSocketFactory` first.
 */
@JvmOverloads
public fun OkHttpClient.Builder.enablePqc(keyManagers: List<KeyManager> = emptyList()): OkHttpClient.Builder {
    addStatusInterceptors(Pqc.store, whileNetworkWatched(ConscryptTls::groupOf))
    if (!networkWatched) Log.w(TAG, "Network changes are not watched in this process yet; status is UNKNOWN until they are")
    val current = build()
    val trust = current.x509TrustManager ?: return this // cleartext-only client
    // Already upgraded: keep the socket factory, because a new one would stop connection reuse.
    if (keyManagers.isEmpty() && ConscryptTls.isOurs(current.sslSocketFactory)) return this
    try {
        sslSocketFactory(ConscryptTls.socketFactory(trust, keyManagers), trust)
    } catch (e: Exception) {
        Log.w(TAG, "PQC is off: bundled TLS is unavailable", e)
    } catch (e: LinkageError) {
        Log.w(TAG, "PQC is off: bundled TLS is unavailable", e)
    }
    return this
}

internal fun OkHttpClient.Builder.addStatusInterceptors(store: StatusStore, groupOf: (Socket) -> String?) = apply {
    interceptors().removeAll { it is CallFailureInterceptor } // keep it last when called again
    addInterceptor(CallFailureInterceptor(store))
    if (networkInterceptors().none { it is ConnectionStatusInterceptor }) {
        addNetworkInterceptor(ConnectionStatusInterceptor(store, groupOf))
    }
}

internal const val TAG = "Pqc"
```

`pqc/src/main/java/io/github/anumshafiqandroid/pqc/NetworkWatch.kt`:

```kotlin
package io.github.anumshafiqandroid.pqc

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.util.Log
import androidx.startup.Initializer
import java.net.Socket

/**
 * True once network changes are watched in this process. Until then no group is reported, because a status could
 * outlive the network it was seen on. Stays false in processes where androidx.startup does not run.
 */
@Volatile internal var networkWatched = false

internal fun whileNetworkWatched(groupOf: (Socket) -> String?): (Socket) -> String? =
    { socket -> if (networkWatched) groupOf(socket) else null }

/** Clears all statuses when the phone changes or loses its network. The first network seen clears nothing. */
internal class NetworkChangeRule(private val store: StatusStore) {
    private var last: Any? = null

    @Synchronized fun available(network: Any) {
        if (last != null && last != network) store.clear()
        last = network
    }

    // Any loss counts: Android 5-6 report every network here, not only the one in use.
    fun lost() = store.clear()
}

/** Started by androidx.startup, so apps write no setup code. */
internal class NetworkWatchInitializer : Initializer<Unit> {
    override fun create(context: Context) {
        val rule = NetworkChangeRule(Pqc.store)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = rule.available(network)
            override fun onLost(network: Network) = rule.lost()
        }
        try {
            val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                manager.registerDefaultNetworkCallback(callback)
            } else {
                val internet = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
                manager.registerNetworkCallback(internet, callback)
            }
            networkWatched = true
        } catch (e: RuntimeException) {
            Log.w(TAG, "Network changes cannot be watched, so status stays UNKNOWN", e)
        }
    }

    override fun dependencies(): List<Class<out Initializer<*>>> = emptyList()
}
```

`pqc/src/main/AndroidManifest.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:tools="http://schemas.android.com/tools">

    <uses-permission android:name="android.permission.INTERNET" />
    <uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />

    <application>
        <provider
            android:name="androidx.startup.InitializationProvider"
            android:authorities="${applicationId}.androidx-startup"
            android:exported="false"
            tools:node="merge">
            <meta-data
                android:name="io.github.anumshafiqandroid.pqc.NetworkWatchInitializer"
                android:value="androidx.startup" />
        </provider>
    </application>
</manifest>
```

- [ ] **Step 4: Check that everything passes on both OkHttp versions**

Run: `./gradlew :pqc:testDebugUnitTest :pqc:lintDebug :pqc:assembleRelease` and then `./gradlew :pqc:testDebugUnitTest -PokhttpVersion=5.1.0`
Expected: BUILD SUCCESSFUL both times, 29 tests, no lint errors.

- [ ] **Step 5: Commit**

```bash
git add pqc
git commit -m "feat: enablePqc() with bundled Conscrypt and network change reset

Co-Authored-By: Claude Opus 5.6 <noreply@anthropic.com>"
```

---

### Task 4: Sample app and phone tests

**Files:** create the `:sample` module; modify `settings.gradle.kts`.

- [ ] **Step 1: Create the module**

Add to the end of `settings.gradle.kts`:

```kotlin
include(":sample")
```

`sample/build.gradle.kts`:

```kotlin
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// -PokhttpVersion=5.1.0 runs the sample and its phone tests on OkHttp 5.
val okhttpVersion = providers.gradleProperty("okhttpVersion").getOrElse("4.12.0")

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_11) } }

android {
    namespace = "io.github.anumshafiqandroid.pqc.sample"
    compileSdk = 35
    defaultConfig {
        applicationId = "io.github.anumshafiqandroid.pqc.sample"
        minSdk = 21
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildTypes {
        release { // minified, to prove the library survives R8; debug-signed so it can be installed
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures { compose = true }
    packaging { resources.excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF" }
}

dependencies {
    implementation(project(":pqc"))
    implementation("com.squareup.okhttp3:okhttp:$okhttpVersion")
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.lifecycle.runtime.compose)

    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("com.squareup.okhttp3:mockwebserver:$okhttpVersion")
    androidTestImplementation("com.squareup.okhttp3:okhttp-tls:$okhttpVersion")
}
```

`sample/src/main/AndroidManifest.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">

    <application
        android:allowBackup="false"
        android:label="PQC sample"
        android:theme="@android:style/Theme.Material.Light.NoActionBar">
        <activity
            android:name=".SampleActivity"
            android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>
    </application>
</manifest>
```

`sample/src/main/java/io/github/anumshafiqandroid/pqc/sample/SampleActivity.kt`:

```kotlin
package io.github.anumshafiqandroid.pqc.sample

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.anumshafiqandroid.pqc.Pqc
import io.github.anumshafiqandroid.pqc.PqcHost
import io.github.anumshafiqandroid.pqc.PqcStatus
import io.github.anumshafiqandroid.pqc.enablePqc
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException

private val client by lazy { OkHttpClient.Builder().enablePqc().build() }

private class Example(val title: String, val host: String)

private val examples = listOf(
    Example("Supports hybrid", "www.cloudflare.com"),
    Example("Classical only", "github.com"),
    Example("Connection fails: expired certificate, or dropped by the server", "expired.badssl.com"),
)

class SampleActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Column(
                    Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    Text("PQC sample", style = MaterialTheme.typography.headlineSmall)
                    examples.forEach { ExampleRow(it) }
                }
            }
        }
    }

    @Composable
    private fun ExampleRow(example: Example) {
        val statuses by Pqc.statuses.collectAsStateWithLifecycle()
        var last by remember { mutableStateOf("") }
        val status = statuses[PqcHost(example.host)] ?: PqcStatus.UNKNOWN
        // The wording and colours belong to this app, not to the library.
        val (label, color) = when (status) {
            PqcStatus.COMPATIBLE -> "PQC compatible" to Color(0xFF1B7F3B)
            PqcStatus.NOT_COMPATIBLE -> "Not compatible" to Color(0xFFB3261E)
            PqcStatus.UNKNOWN -> "Unknown" to Color(0xFF5F6368)
        }
        Column {
            Text(example.host, style = MaterialTheme.typography.titleMedium)
            Text(example.title)
            Text(label, color = color, style = MaterialTheme.typography.titleLarge)
            Text(last, style = MaterialTheme.typography.bodySmall)
            Button(onClick = { last = "Sending"; send(example.host) { last = it } }) { Text("Send request") }
        }
    }

    private fun send(host: String, done: (String) -> Unit) {
        client.newCall(Request.Builder().url("https://$host/").head().build()).enqueue(object : Callback {
            override fun onResponse(call: Call, response: Response) {
                val text = response.use { "HTTP ${it.code}" }
                runOnUiThread { done(text) }
            }

            override fun onFailure(call: Call, e: IOException) = runOnUiThread { done("Failed: ${e.javaClass.simpleName}") }
        })
    }
}
```

- [ ] **Step 2: Add the debug-only pinning setup**

`sample/src/debug/AndroidManifest.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <!-- Test pins for PinningTest. Debug builds only. -->
    <application android:networkSecurityConfig="@xml/test_network_security_config" />
</manifest>
```

`sample/src/debug/res/xml/test_network_security_config.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<network-security-config>
    <domain-config>
        <domain includeSubdomains="false">right.pin.test</domain>
        <trust-anchors><certificates src="@raw/test_ca" /></trust-anchors>
        <pin-set><pin digest="SHA-256">RIGHT_PIN</pin></pin-set>
    </domain-config>
    <domain-config>
        <domain includeSubdomains="false">wrong.pin.test</domain>
        <trust-anchors><certificates src="@raw/test_ca" /></trust-anchors>
        <pin-set><pin digest="SHA-256">AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=</pin></pin-set>
    </domain-config>
    <domain-config>
        <domain includeSubdomains="false">nopin.pin.test</domain>
        <trust-anchors><certificates src="@raw/test_ca" /></trust-anchors>
    </domain-config>
</network-security-config>
```

Generate the test certificates and fill in `RIGHT_PIN`. Run in Git Bash from the repo root. The key is a throwaway test key and is meant to be committed; the CA key is not kept.

```bash
export MSYS_NO_PATHCONV=1
ROOT=$(pwd -W 2>/dev/null || pwd); mkdir -p sample/src/debug/res/raw sample/src/androidTest/resources build/certs
cd build/certs
openssl ecparam -name prime256v1 -genkey -noout -out ca.key
openssl req -x509 -new -key ca.key -sha256 -days 36500 -subj "/CN=PQC sample test CA" -addext "keyUsage=critical,keyCertSign" -out ca.pem
openssl ecparam -name prime256v1 -genkey -noout | openssl pkcs8 -topk8 -nocrypt -out leaf.key
openssl req -new -key leaf.key -subj "/CN=pin.test" -out leaf.csr
printf 'subjectAltName=DNS:right.pin.test,DNS:wrong.pin.test\nbasicConstraints=critical,CA:FALSE\nkeyUsage=critical,digitalSignature\nextendedKeyUsage=serverAuth\n' > ext.txt
openssl x509 -req -in leaf.csr -CA ca.pem -CAkey ca.key -CAcreateserial -days 36500 -sha256 -extfile ext.txt -out leaf.pem
openssl verify -CAfile ca.pem leaf.pem
PIN=$(openssl x509 -in leaf.pem -pubkey -noout | openssl pkey -pubin -outform der | openssl dgst -sha256 -binary | base64)
cp ca.pem "$ROOT/sample/src/debug/res/raw/test_ca.pem"
cat leaf.pem leaf.key > "$ROOT/sample/src/androidTest/resources/test_server.pem"
sed -i "s|RIGHT_PIN|$PIN|" "$ROOT/sample/src/debug/res/xml/test_network_security_config.xml"
rm ca.key; cd "$ROOT"
```

Expected: `leaf.pem: OK`, and the config no longer contains `RIGHT_PIN`. If the pin is `47DEQpj8HBSa+/TImW+5JCeuQeRkm5NMpJWZG3hSuFU=`, the certificate was not read: that is the hash of nothing.

- [ ] **Step 3: Write the phone tests**

`sample/src/androidTest/java/io/github/anumshafiqandroid/pqc/sample/EnablePqcTest.kt`:

```kotlin
package io.github.anumshafiqandroid.pqc.sample

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.anumshafiqandroid.pqc.enablePqc
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith

/** What enablePqc() keeps from the app's own TLS setup, with the real bundled TLS library. */
@RunWith(AndroidJUnit4::class)
class EnablePqcTest {
    private val serverCert = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
    private val clientCert = HeldCertificate.Builder().commonName("client").build()
    private val clientTls = HandshakeCertificates.Builder()
        .addTrustedCertificate(serverCert.certificate).heldCertificate(clientCert).build()

    @Test fun keepsTheAppsTrustManagerAndItsOwnFactoryWhenCalledAgain() {
        val factory = clientTls.sslSocketFactory()
        val first = OkHttpClient.Builder().sslSocketFactory(factory, clientTls.trustManager).enablePqc().build()
        assertSame(clientTls.trustManager, first.x509TrustManager)
        assertNotSame("bundled TLS is in use", factory, first.sslSocketFactory)

        val second = first.newBuilder().enablePqc().build()
        assertSame("same factory, so connections are still reused", first.sslSocketFactory, second.sslSocketFactory)
    }

    @Test fun sendsTheClientCertificateFromKeyManagers() {
        val serverTls = HandshakeCertificates.Builder()
            .heldCertificate(serverCert).addTrustedCertificate(clientCert.certificate).build()
        val server = MockWebServer()
        server.useHttps(serverTls.sslSocketFactory(), false)
        server.requireClientAuth()
        server.enqueue(MockResponse())
        server.start()
        val original = clientTls.sslSocketFactory()
        val client = OkHttpClient.Builder()
            .sslSocketFactory(original, clientTls.trustManager)
            .enablePqc(listOf(clientTls.keyManager))
            .build()
        assertNotSame("bundled TLS is in use", original, client.sslSocketFactory)
        val request = Request.Builder().url("https://localhost:${server.port}/").build()
        client.newCall(request).execute().use { assertEquals(200, it.code) }
        assertEquals(clientCert.certificate, server.takeRequest().handshake!!.peerCertificates.first())
        server.shutdown()
    }
}
```

`sample/src/androidTest/java/io/github/anumshafiqandroid/pqc/sample/PinningTest.kt`:

```kotlin
package io.github.anumshafiqandroid.pqc.sample

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.anumshafiqandroid.pqc.Pqc
import io.github.anumshafiqandroid.pqc.PqcStatus
import io.github.anumshafiqandroid.pqc.enablePqc
import okhttp3.CertificatePinner
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

/**
 * Certificate checks with enablePqc(), against a server on the phone itself. The debug network security config
 * trusts the test CA for *.pin.test and holds the right pin, a wrong pin and no pin for three host names.
 */
@RunWith(AndroidJUnit4::class)
class PinningTest {
    private val held = HeldCertificate.decode(
        javaClass.classLoader!!.getResource("test_server.pem")!!.readText(),
    )
    private val server = MockWebServer()
    private val loopback = object : Dns {
        override fun lookup(hostname: String) = listOf(InetAddress.getByName("127.0.0.1"))
    }

    @Before fun setUp() {
        server.useHttps(HandshakeCertificates.Builder().heldCertificate(held).build().sslSocketFactory(), false)
        server.enqueue(MockResponse())
        server.start(InetAddress.getByName("127.0.0.1"), 0)
    }

    @After fun tearDown() = server.shutdown()

    private fun get(host: String, pinner: CertificatePinner = CertificatePinner.DEFAULT): Int {
        val client = OkHttpClient.Builder().dns(loopback).certificatePinner(pinner).enablePqc().build()
        return client.newCall(Request.Builder().url("https://$host:${server.port}/").build()).execute().use { it.code }
    }

    private fun assertRejected(type: Class<out Throwable>, host: String, pinner: CertificatePinner = CertificatePinner.DEFAULT) {
        assertThrows(type) { get(host, pinner) }
        assertEquals(PqcStatus.UNKNOWN, Pqc.statusOf(host, server.port))
    }

    @Test fun configPinThatMatchesIsAccepted() = assertEquals(200, get("right.pin.test"))

    @Test fun configPinThatDiffersIsRejected() = assertRejected(SSLHandshakeException::class.java, "wrong.pin.test")

    @Test fun okHttpPinThatMatchesIsAccepted() {
        val pin = CertificatePinner.pin(held.certificate)
        assertEquals(200, get("right.pin.test", CertificatePinner.Builder().add("right.pin.test", pin).build()))
    }

    @Test fun okHttpPinThatDiffersIsRejected() {
        val pin = "sha256/AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
        assertRejected(
            SSLPeerUnverifiedException::class.java, "right.pin.test",
            CertificatePinner.Builder().add("right.pin.test", pin).build(),
        )
    }

    @Test fun certificateForAnotherHostIsRejected() =
        assertRejected(SSLPeerUnverifiedException::class.java, "nopin.pin.test")

    @Test fun untrustedIssuerIsRejected() = assertRejected(SSLHandshakeException::class.java, "untrusted.example")
}
```

`sample/src/androidTest/java/io/github/anumshafiqandroid/pqc/sample/RealHostsTest.kt`:

```kotlin
package io.github.anumshafiqandroid.pqc.sample

import android.os.Build
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.anumshafiqandroid.pqc.Pqc
import io.github.anumshafiqandroid.pqc.PqcStatus
import io.github.anumshafiqandroid.pqc.enablePqc
import okhttp3.OkHttp
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException
import java.security.cert.CertificateException

/** Needs internet. Real servers can change their TLS setup, so a failure here may be news about the server. */
@RunWith(AndroidJUnit4::class)
class RealHostsTest {
    private val client = OkHttpClient.Builder().enablePqc().build()

    private fun get(url: String) =
        client.newCall(Request.Builder().url(url).build()).execute().use { it.code to it.body!!.string() }

    @Test fun cloudflareIsCompatible() {
        get("https://www.cloudflare.com/cdn-cgi/trace")
        assertEquals(PqcStatus.COMPATIBLE, Pqc.statusOf("www.cloudflare.com"))
    }

    @Test fun githubIsNotCompatible() {
        get("https://github.com/robots.txt")
        assertEquals(PqcStatus.NOT_COMPATIBLE, Pqc.statusOf("github.com"))
    }

    @Test fun tls12ServerIsNotCompatible() {
        get("https://tls-v1-2.badssl.com:1012/")
        assertEquals(PqcStatus.NOT_COMPATIBLE, Pqc.statusOf("tls-v1-2.badssl.com", 1012))
    }

    @Test fun expiredCertificateIsUnknown() {
        // This server often resets hybrid connections before sending its certificate, so try a few times.
        val sawCertificate = (1..5).any {
            val e = assertThrows(IOException::class.java) { get("https://expired.badssl.com/") }
            assertEquals(PqcStatus.UNKNOWN, Pqc.statusOf("expired.badssl.com"))
            generateSequence<Throwable>(e) { it.cause }.any { it is CertificateException }
        }
        assumeTrue("the server never sent its certificate", sawCertificate) // skipped, not passed
    }

    /** The POC measurement, through the library: 10 fresh and 10 warm runs, each checked against Cloudflare's kex. */
    @Test fun statusAgreesWithCloudflareOnTwentyRuns() {
        get(TRACE) // so that the first warm run has a connection to reuse
        for (mode in listOf("WARM", "FRESH")) repeat(10) { i ->
            if (mode == "FRESH") client.connectionPool.evictAll()
            val start = System.nanoTime()
            val (code, body) = get(TRACE)
            val ms = (System.nanoTime() - start) / 1_000_000
            val kex = body.lineSequence().first { it.startsWith("kex=") }.removePrefix("kex=")
            val status = Pqc.statusOf("www.cloudflare.com")
            Log.i("PQCRUN", "${Build.MODEL},${Build.VERSION.RELEASE},${OkHttp.VERSION},$mode,${i + 1},$code,$kex,$status,$ms")
            assertEquals("kex=$kex", if (kex == "X25519MLKEM768") PqcStatus.COMPATIBLE else PqcStatus.NOT_COMPATIBLE, status)
        }
    }

    private companion object {
        const val TRACE = "https://www.cloudflare.com/cdn-cgi/trace"
    }
}
```

- [ ] **Step 4: Run them on a phone or emulator**

```bash
./gradlew --parallel :sample:assembleDebug :sample:assembleDebugAndroidTest
adb install -r -t sample/build/outputs/apk/debug/sample-debug.apk
adb install -r -t sample/build/outputs/apk/androidTest/debug/sample-debug-androidTest.apk
adb shell am instrument -w io.github.anumshafiqandroid.pqc.sample.test/androidx.test.runner.AndroidJUnitRunner
```

Expected: `OK (13 tests)`. Check that both installs say `Success`; otherwise an older build is tested. If `githubIsNotCompatible` fails with COMPATIBLE, GitHub has enabled hybrid: choose another host here, in the sample and in the README, and tell the owner.

- [ ] **Step 5: Check the minified sample**

```bash
./gradlew :sample:assembleRelease
adb install -r sample/build/outputs/apk/release/sample-release.apk
adb shell am start -n io.github.anumshafiqandroid.pqc.sample/.SampleActivity
```

Tap the three "Send request" buttons. Expected: "PQC compatible", "Not compatible" and "Unknown", in that order.

- [ ] **Step 6: Commit**

```bash
git add settings.gradle.kts sample
git commit -m "feat: sample app and phone tests for the pqc library

Co-Authored-By: Claude Opus 5.6 <noreply@anthropic.com>"
```

---

### Task 5: README and release build

**Files:** create `pqc/README.md`, `jitpack.yml`; make `gradlew` executable.

- [ ] **Step 1: Write the README**

`pqc/README.md`:

````markdown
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

- Android 5.0 (API 21) or later to install. Intended for Android 9 and later. Measured on Android 13, 15 and 17.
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
````

- [ ] **Step 2: Add the JitPack build**

`jitpack.yml`:

```yaml
jdk:
  - openjdk17
install:
  - ./gradlew :pqc:publishToMavenLocal -PpqcVersion=$VERSION
```

`gradlew` is stored without its executable bit, which would stop JitPack's Linux build:

```bash
git update-index --chmod=+x gradlew
```

- [ ] **Step 3: Check the published files locally**

Run: `./gradlew :pqc:publishToMavenLocal -PpqcVersion=0.0.0-check -Dmaven.repo.local=build/m2`
Expected: BUILD SUCCESSFUL. In `build/m2/com/github/anumshafiq-android/PqcPoc/pqc/0.0.0-check/`, the `.pom` lists okhttp 4.12.0, kotlinx-coroutines-core 1.8.1, kotlin-stdlib 1.9.25, conscrypt-android 2.10.0 and startup-runtime 1.1.1.

- [ ] **Step 4: Commit**

```bash
git add pqc/README.md jitpack.yml
git commit -m "docs: pqc library README and JitPack build

Co-Authored-By: Claude Opus 5.6 <noreply@anthropic.com>"
```

Then run `git ls-files -s gradlew`. Expected: mode `100755`.

---

### Task 6: Repeat the POC measurements through the library

**Files:** create `docs/pqc-library-results.md` and `evidence/library/<model>_Android<version>.csv`.

Needs the Pixel 4, Galaxy A14 and Galaxy A17 connected with USB debugging on. Ask the owner if one is missing. Results from an emulator do not replace a phone.

- [ ] **Step 1: Build both variants once**

```bash
mkdir -p build/apks
for v in 4.12.0 5.1.0; do
  ./gradlew --parallel :sample:assembleDebug :sample:assembleDebugAndroidTest -PokhttpVersion=$v
  cp sample/build/outputs/apk/debug/sample-debug.apk build/apks/app-$v.apk
  cp sample/build/outputs/apk/androidTest/debug/sample-debug-androidTest.apk build/apks/test-$v.apk
done
```

- [ ] **Step 2: Run all tests on every connected phone, in parallel**

```bash
mkdir -p evidence/library
P=io.github.anumshafiqandroid.pqc.sample
run() {
  A="adb -s $1"
  NAME="$($A shell getprop ro.product.model | tr -d '\r' | tr ' ' '_')_Android$($A shell getprop ro.build.version.release | tr -d '\r')"
  # Never overwrite an earlier run: keep it in build/earlier for comparison.
  mkdir -p build/earlier; for f in evidence/library/$NAME.csv build/it-$NAME-*.txt; do [ -e "$f" ] && mv "$f" "build/earlier/$(date +%H%M%S)-$(basename "$f")"; done
  echo "model,android,okhttp,mode,run,http,cloudflare_kex,library_status,total_ms" > evidence/library/$NAME.csv
  for v in 4.12.0 5.1.0; do
    $A install -r -t build/apks/app-$v.apk >/dev/null && $A install -r -t build/apks/test-$v.apk >/dev/null || { echo "$NAME $v: install failed"; return 1; }
    $A logcat -c
    $A shell am instrument -w -r $P.test/androidx.test.runner.AndroidJUnitRunner | tr -d '\r' > build/it-$NAME-$v.txt
    # The runner's own "OK (13 tests)" also counts skipped tests, so count the result codes.
    echo "$NAME $v: passed=$(grep -c 'STATUS_CODE: 0' build/it-$NAME-$v.txt) skipped=$(grep -c 'STATUS_CODE: -[34]' build/it-$NAME-$v.txt) failed=$(grep -c 'STATUS_CODE: -[12]' build/it-$NAME-$v.txt)"
    $A logcat -d -s PQCRUN:I | grep -o 'PQCRUN *: .*' | sed 's/PQCRUN *: //' | tr -d '\r' >> evidence/library/$NAME.csv
  done
}
for s in $(adb devices | awk '$2=="device" && $1 !~ /^emulator-/{print $1}'); do run $s & done; wait
```

Expected: `passed=13 skipped=0 failed=0` twice per phone, and 40 data rows in each CSV. `expiredCertificateIsUnknown` is skipped if the server resets all five connections before sending its certificate; report it as skipped. A test that fails is a result: record it and find the cause before rerunning.

- [ ] **Step 3: Summarise**

```bash
python -I - evidence/library/*.csv <<'PY'
import csv, statistics, sys
for path in sys.argv[1:]:
    rows = list(csv.DictReader(open(path)))
    for key in sorted({(r["okhttp"], r["mode"]) for r in rows}):
        g = [r for r in rows if (r["okhttp"], r["mode"]) == key]
        ms = [int(r["total_ms"]) for r in g]
        agree = sum(r["library_status"] == ("COMPATIBLE" if r["cloudflare_kex"] == "X25519MLKEM768" else "NOT_COMPATIBLE") for r in g)
        hybrid = sum(r["library_status"] == "COMPATIBLE" for r in g)
        print(g[0]["model"], "Android", g[0]["android"], *key, f"runs={len(g)} hybrid={hybrid} agree={agree} median={statistics.median(ms):.0f}ms average={statistics.mean(ms):.1f}ms")
PY
```

- [ ] **Step 4: Check the minified sample on each phone**

Repeat Task 4 Step 5 on each phone, adding `-s <serial>` to every adb command, and save one screenshot showing all three states as `evidence/library/<model>_sample.png`. Check that no notification or Wi-Fi name is visible before keeping it.

- [ ] **Step 5: Write `docs/pqc-library-results.md`**

Include: the date and library commit; one table with the Step 3 output (phone, Android, OkHttp, mode, runs, hybrid, agreement with Cloudflare, median and average total time); one table of the 13 phone tests per phone and OkHttp version; the three sample screenshots; and any failure with its cause. Use measured values only. If a phone was not available, say so.

- [ ] **Step 6: Commit**

```bash
git add docs/pqc-library-results.md evidence/library
git commit -m "docs: POC runs repeated through the pqc library

Co-Authored-By: Claude Opus 5.6 <noreply@anthropic.com>"
```

---

### Task 7: Release (owner approval needed at each marked point)

- [ ] **Step 1: ASK, then push and open the PR.** Merge only when the owner says so.

- [ ] **Step 2: Try JitPack before tagging or merging**

Create an empty Android app outside the repo that uses the README's `settings.gradle.kts` block and:

```kotlin
implementation("com.github.anumshafiq-android.PqcPoc:pqc:feature~pqc-library-SNAPSHOT")
```

Give it one activity that calls `OkHttpClient.Builder().enablePqc().build()`, then run `./gradlew assembleDebug`.
Expected: BUILD SUCCESSFUL. If JitPack fails, read its build log on `https://jitpack.io/#anumshafiq-android/PqcPoc`. If JitPack gives a different dependency line, correct the README and spec.

- [ ] **Step 3: ASK, then tag the merged commit on `main`**

```bash
git fetch origin && git tag -a 1.0.0 origin/main -m "PQC library 1.0.0" && git push origin 1.0.0
```

A released version must never be changed. Fixes go into 1.0.1.

- [ ] **Step 4: Build the empty app again with version `1.0.0`**

Expected: BUILD SUCCESSFUL. Only then is the library link ready to share.

- [ ] **Step 5: Draft the reply for the owner to send**

It needs the library link and dependency line, the README, the sample (naming the real "not compatible" host), the results page, and any remaining limits.

# Play services TLS option Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add two app options that run OkHttp over Google Play services' Conscrypt (`GmsCore_OpenSSL`), one as shipped and one with X25519MLKEM768 requested, while pinning the existing OkHttp and Retrofit runs to the phone's own `AndroidOpenSSL`.

**Architecture:** `PlayServicesTls` installs the Play services provider once with `ProviderInstaller` (it stays app-wide). `PlayServicesProbe` (an `OkHttpBasedProbe`) uses it through one cached socket factory; its PQC variant wraps the request in `withNamedGroups`, which sets `jdk.tls.namedGroups` for that run only. `PlatformTlsPin` gives OkHttp and Retrofit runs a cached `AndroidOpenSSL` socket factory so the app-wide provider can't take them over. Every run records its socket class as proof of which TLS stack ran.

**Tech Stack:** Kotlin 2.2.0, AGP 8.10.1, compileSdk/targetSdk 35, minSdk 29, OkHttp 4.12.0/5.1.0 (flavors `okhttp4`/`okhttp5`), Retrofit 3.0.0, `com.google.android.gms:play-services-basement:18.12.0`, JUnit 4, MockWebServer, AndroidX Test.

**Spec:** `docs/superpowers/specs/2026-12-17-play-services-tls-option-design.md`

---

## Ground rules

- Work in `C:\Users\Anum\AndroidStudioProjects\PqcPoc` on branch `poc/android-pqc`. Run commands from the project root in Git Bash.
- Never touch `C:\Users\Anum\AndroidStudioProjects\HAppyBirthday`. Never commit `evidence/`.
- Never relax certificate validation: every socket factory uses `TlsProviders.platformDefaultTrustManager()` and OkHttp's default hostname verifier.
- Status comes only from Cloudflare's `kex`. Do not make any assertion that the Play services result is hybrid: that is the measurement.
- Every commit message ends with a blank line and `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
- Full unit-test command (all 4 variants): `./gradlew test`. Expected at the start: 82 tests per variant, 0 failures.

## File map

| File | Change | Responsibility |
|---|---|---|
| `app/build.gradle.kts` | Modify | Add `play-services-basement` |
| `app/src/main/AndroidManifest.xml` | Modify | `<queries>` for `com.google.android.gms` (read its version) |
| `app/src/main/java/com/example/pqcpoc/net/NamedGroupsProperty.kt` | Create | `withNamedGroups`: set `jdk.tls.namedGroups` for one block, then restore |
| `app/src/main/java/com/example/pqcpoc/net/PlatformTlsPin.kt` | Create | Cached `AndroidOpenSSL` socket factory for platform runs |
| `app/src/main/java/com/example/pqcpoc/net/PlayServicesTls.kt` | Create | Install `GmsCore_OpenSSL` once; Play services version; `PlayServicesTlsUnavailable` |
| `app/src/main/java/com/example/pqcpoc/net/PlayServicesProbe.kt` | Create | OkHttp over `GmsCore_OpenSSL`, optional PQC request |
| `app/src/main/java/com/example/pqcpoc/net/TlsProviders.kt` | Modify | `platformLabel()` prefers `AndroidOpenSSL` by name |
| `app/src/main/java/com/example/pqcpoc/net/OkHttpProbe.kt`, `RetrofitProbe.kt` | Modify | Apply `PlatformTlsPin` |
| `app/src/main/java/com/example/pqcpoc/net/TimingEventListener.kt` | Modify | Record socket class |
| `app/src/main/java/com/example/pqcpoc/net/TlsProbe.kt` | Modify | Pass socket class into `RawOutcome` |
| `app/src/main/java/com/example/pqcpoc/model/Models.kt` | Modify | New `Library` entries; `socketClass`; `DeviceInfo.playServicesVersion` |
| `app/src/main/java/com/example/pqcpoc/trace/ResultBuilder.kt` | Modify | Copy `socketClass` |
| `app/src/main/java/com/example/pqcpoc/trace/ErrorDescriber.kt` | Modify | "Play services TLS unavailable" summary |
| `app/src/main/java/com/example/pqcpoc/export/Tables.kt` | Modify | "TLS socket" row; Play services and socket header lines |
| `app/src/main/java/com/example/pqcpoc/device/DeviceInfoCollector.kt` | Modify | Take Play services version |
| `app/src/main/java/com/example/pqcpoc/ui/DiagnosticsViewModel.kt` | Modify | Register the two probes |
| `app/src/main/java/com/example/pqcpoc/ui/MainScreen.kt` | Modify | Show Play services version |
| `app/src/test/java/com/example/pqcpoc/...` | Modify/Create | Unit tests |
| `app/src/androidTest/java/com/example/pqcpoc/PlayServicesSmokeTest.kt` | Create | Device smoke tests |
| `app/src/androidTest/java/com/example/pqcpoc/CertificateValidationTest.kt` | Modify | TC10 for the new options |

---

### Task 1: Dependency, manifest and spec corrections

**Files:**
- Modify: `app/build.gradle.kts:10,76`
- Modify: `app/src/main/AndroidManifest.xml`
- Modify: `docs/superpowers/specs/2026-12-17-play-services-tls-option-design.md`

- [ ] **Step 1: Add the dependency**

In `app/build.gradle.kts`, after line 10 (`val conscryptVersion = "2.10.0"`) add:

```kotlin
val playServicesBasementVersion = "18.12.0"
```

After the Conscrypt dependency line (`implementation("org.conscrypt:conscrypt-android:$conscryptVersion") ...`) add:

```kotlin
    implementation("com.google.android.gms:play-services-basement:$playServicesBasementVersion") // PQC: ProviderInstaller (Play services TLS)
```

`ProviderInstaller`, `GooglePlayServicesRepairableException` and `GooglePlayServicesNotAvailableException` are all in `play-services-basement` (checked in the 18.12.0 AAR); its minSdk is 24 and it sets no minimum compileSdk.

- [ ] **Step 2: Let the app read Play services' version**

In `app/src/main/AndroidManifest.xml`, add directly after the last `<uses-permission .../>` line:

```xml

    <!-- Read Google Play services' version for the Play services TLS option (package visibility, API 30+) -->
    <queries>
        <package android:name="com.google.android.gms" />
    </queries>
```

- [ ] **Step 3: Correct the spec**

In the spec, replace the whole `### Dependency` section body with:

```markdown
`com.google.android.gms:play-services-basement:18.12.0`. It contains
`com.google.android.gms.security.ProviderInstaller` and the Play services exceptions (checked in the AAR), so the
larger `play-services-base` is not needed. minSdk 24, no minimum compileSdk. The manifest declares
`<queries><package android:name="com.google.android.gms"/></queries>` so the app can read Play services' version.
```

In the `### Pinning the platform runs` section, append this sentence to the paragraph:

```markdown
When `AndroidOpenSSL` is not registered (JVM unit tests), runs keep OkHttp's default TLS and the label falls back
to the default provider.
```

In `### UI and files`, replace the `fileTag` bullet with:

```markdown
- Saved file names keep the existing label-based tag: `OkHttp-Play-services-TLS` and
  `OkHttp-Play-services-TLS-PQC-requested`.
```

In `### PlayServicesProbe.kt (new)`, replace the bullet that starts `Constructed with` with:

```markdown
- Constructed with `requestPqc: Boolean`, the Play services version, and a `providerSource: () -> Provider`
  (the app passes `{ PlayServicesTls.provider(context) }`; JVM tests pass a stand-in provider). When `requestPqc`
  is true, `execute` wraps the call in `withNamedGroups(...)`.
```

- [ ] **Step 4: Build to confirm the dependency resolves**

Run: `./gradlew :app:assembleOkhttp4Debug :app:assembleOkhttp5Debug`
Expected: `BUILD SUCCESSFUL`

- [ ] **Step 5: Commit**

```bash
git add app/build.gradle.kts app/src/main/AndroidManifest.xml docs/superpowers/specs/2026-12-17-play-services-tls-option-design.md
git commit -m "build: add play-services-basement for Play services TLS

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 2: `withNamedGroups`

**Files:**
- Create: `app/src/main/java/com/example/pqcpoc/net/NamedGroupsProperty.kt`
- Test: `app/src/test/java/com/example/pqcpoc/net/NamedGroupsPropertyTest.kt`

- [ ] **Step 1: Write the failing test**

Create `app/src/test/java/com/example/pqcpoc/net/NamedGroupsPropertyTest.kt`:

```kotlin
package com.example.pqcpoc.net

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class NamedGroupsPropertyTest {
    private var saved: String? = null

    @Before fun save() { saved = System.getProperty(NAMED_GROUPS_PROPERTY); System.clearProperty(NAMED_GROUPS_PROPERTY) }
    @After fun restore() { saved?.let { System.setProperty(NAMED_GROUPS_PROPERTY, it) } ?: System.clearProperty(NAMED_GROUPS_PROPERTY) }

    @Test fun setsTheValueOnlyInsideTheBlockAndClearsWhenThereWasNone() {
        val seen = withNamedGroups(PQC_NAMED_GROUPS) { System.getProperty(NAMED_GROUPS_PROPERTY) }
        assertEquals("X25519MLKEM768,X25519", seen)
        assertNull(System.getProperty(NAMED_GROUPS_PROPERTY))
    }

    @Test fun restoresAPreviousValue() {
        System.setProperty(NAMED_GROUPS_PROPERTY, "P-256")
        withNamedGroups(PQC_NAMED_GROUPS) { }
        assertEquals("P-256", System.getProperty(NAMED_GROUPS_PROPERTY))
    }

    @Test fun restoresWhenTheBlockThrows() {
        System.setProperty(NAMED_GROUPS_PROPERTY, "P-256")
        try {
            withNamedGroups(PQC_NAMED_GROUPS) { throw IllegalStateException("boom") }
            fail("expected the exception to propagate")
        } catch (e: IllegalStateException) {
            assertEquals("boom", e.message)
        }
        assertEquals("P-256", System.getProperty(NAMED_GROUPS_PROPERTY))
    }

    @Test fun returnsTheBlockResult() {
        assertEquals(42, withNamedGroups(PQC_NAMED_GROUPS) { 42 })
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :app:testOkhttp4DebugUnitTest --tests "com.example.pqcpoc.net.NamedGroupsPropertyTest"`
Expected: FAIL — compilation error, `Unresolved reference 'withNamedGroups'`.

- [ ] **Step 3: Write the implementation**

Create `app/src/main/java/com/example/pqcpoc/net/NamedGroupsProperty.kt`:

```kotlin
package com.example.pqcpoc.net

/** Standard JSSE property Conscrypt reads for the key-exchange groups it offers. */
internal const val NAMED_GROUPS_PROPERTY = "jdk.tls.namedGroups"

/** Hybrid first, classical X25519 as fallback. */
internal const val PQC_NAMED_GROUPS = "X25519MLKEM768,X25519"

/**
 * Sets [NAMED_GROUPS_PROPERTY] to [value] while [block] runs, then restores the previous value (or clears it).
 * The property is app-wide: this is safe only because the app never runs two probes at once.
 */
internal inline fun <T> withNamedGroups(value: String, block: () -> T): T {
    val previous = System.getProperty(NAMED_GROUPS_PROPERTY)
    System.setProperty(NAMED_GROUPS_PROPERTY, value)
    try {
        return block()
    } finally {
        if (previous == null) System.clearProperty(NAMED_GROUPS_PROPERTY) else System.setProperty(NAMED_GROUPS_PROPERTY, previous)
    }
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `./gradlew :app:testOkhttp4DebugUnitTest --tests "com.example.pqcpoc.net.NamedGroupsPropertyTest"`
Expected: PASS, 4 tests.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/example/pqcpoc/net/NamedGroupsProperty.kt app/src/test/java/com/example/pqcpoc/net/NamedGroupsPropertyTest.kt
git commit -m "feat: set jdk.tls.namedGroups for one run and restore it

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 3: Record the socket class on every run

**Files:**
- Modify: `app/src/main/java/com/example/pqcpoc/net/TimingEventListener.kt:24,30-33,37`
- Modify: `app/src/main/java/com/example/pqcpoc/model/Models.kt:44-48,71-74`
- Modify: `app/src/main/java/com/example/pqcpoc/net/TlsProbe.kt:54-64`
- Modify: `app/src/main/java/com/example/pqcpoc/trace/ResultBuilder.kt:45-46`
- Modify: `app/src/test/java/com/example/pqcpoc/TestData.kt`
- Test: `app/src/test/java/com/example/pqcpoc/net/ProbeIntegrationTest.kt`, `app/src/test/java/com/example/pqcpoc/trace/ResultBuilderTest.kt`

- [ ] **Step 1: Write the failing tests**

Append to the class in `ProbeIntegrationTest.kt` (before the final `}`):

```kotlin
    @Test fun everyRunRecordsTheSocketClass() = runBlocking {
        repeat(2) { server.enqueue(MockResponse().setBody(trace)) }
        val probe = OkHttpProbe(HttpClientFactory.create())
        val fresh = probe.run(url(), ConnMode.FRESH)
        val warm = probe.run(url(), ConnMode.WARM)
        assertEquals("java.net.Socket", fresh.socketClass) // plain HTTP mock: no TLS socket
        assertEquals(Reuse.YES, warm.timings.reused)
        assertEquals("java.net.Socket", warm.socketClass) // also read on a reused connection
    }
```

Append to the class in `app/src/test/java/com/example/pqcpoc/trace/ResultBuilderTest.kt` (before the final `}`):

```kotlin
    @Test fun socketClassIsCopiedToTheResult() {
        val raw = RawOutcome(200, "http/2", "kex=X25519\n", "TLSv1.3", null, Timings(1, 2, Reuse.NO), null,
            socketClass = "com.android.org.conscrypt.Java8EngineSocket")
        val r = ResultBuilder.build(1, 0, Library.OKHTTP, "x", ConnMode.FRESH, NetworkSnapshot(NetworkType.WIFI, "w", false), "https://h/", raw)
        assertEquals("com.android.org.conscrypt.Java8EngineSocket", r.socketClass)
    }
```

`ResultBuilderTest.kt` already imports `com.example.pqcpoc.model.*` and `org.junit.Assert.*`.

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :app:testOkhttp4DebugUnitTest --tests "com.example.pqcpoc.net.ProbeIntegrationTest" --tests "com.example.pqcpoc.trace.ResultBuilderTest"`
Expected: FAIL — compilation error, `Unresolved reference 'socketClass'` / no parameter `socketClass`.

- [ ] **Step 3: Add the field to the models**

In `Models.kt`, in `RawOutcome` after the `kexLocal` parameter (line 47) add:

```kotlin
    /** Class of the socket the request ran on, e.g. "com.android.org.conscrypt.Java8EngineSocket"; shows which TLS stack ran. */
    val socketClass: String? = null,
```

In `ProbeResult` after the `kexLocal` parameter (line 73) add:

```kotlin
    val socketClass: String? = null,
```

- [ ] **Step 4: Record it in the listener**

In `TimingEventListener.kt`, after `@Volatile private var kexLocal: String? = null` add:

```kotlin
    @Volatile private var socketClass: String? = null
```

Replace `connectionAcquired` with:

```kotlin
    override fun connectionAcquired(call: Call, connection: Connection) {
        connectionAcquired = true
        val socket = connection.socket()
        socketClass = socket.javaClass.name
        kexLocal = runCatching { groupReader(socket) }.getOrNull()
    }
```

After `fun kexLocal(): String? = kexLocal` add:

```kotlin
    fun socketClass(): String? = socketClass
```

- [ ] **Step 5: Pass it through the probe and result builder**

In `TlsProbe.kt`, in both `RawOutcome(...)` constructions inside `run`, change
`tlsProvider = tlsProviderLabel, kexLocal = listener.kexLocal(),` to:

```kotlin
                tlsProvider = tlsProviderLabel, kexLocal = listener.kexLocal(), socketClass = listener.socketClass(),
```

In `ResultBuilder.kt`, after `kexLocal = raw.kexLocal,` add:

```kotlin
            socketClass = raw.socketClass,
```

In `TestData.kt`, add a parameter to `sampleResult` after `kexLocal: String? = null,`:

```kotlin
    socketClass: String? = null,
```

and in its `ProbeResult(...)` body after `kexLocal = kexLocal,`:

```kotlin
    socketClass = socketClass,
```

- [ ] **Step 6: Run tests to verify they pass**

Run: `./gradlew :app:testOkhttp4DebugUnitTest --tests "com.example.pqcpoc.net.ProbeIntegrationTest" --tests "com.example.pqcpoc.trace.ResultBuilderTest"`
Expected: PASS.

- [ ] **Step 7: Commit**

```bash
git add app/src/main/java/com/example/pqcpoc/net/TimingEventListener.kt app/src/main/java/com/example/pqcpoc/model/Models.kt app/src/main/java/com/example/pqcpoc/net/TlsProbe.kt app/src/main/java/com/example/pqcpoc/trace/ResultBuilder.kt app/src/test/java/com/example/pqcpoc/TestData.kt app/src/test/java/com/example/pqcpoc/net/ProbeIntegrationTest.kt app/src/test/java/com/example/pqcpoc/trace/ResultBuilderTest.kt
git commit -m "feat: record the TLS socket class on every run

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 4: Pin OkHttp and Retrofit runs to `AndroidOpenSSL`

**Files:**
- Create: `app/src/main/java/com/example/pqcpoc/net/PlatformTlsPin.kt`
- Modify: `app/src/main/java/com/example/pqcpoc/net/TlsProviders.kt:12-14`
- Modify: `app/src/main/java/com/example/pqcpoc/net/OkHttpProbe.kt:22-27`
- Modify: `app/src/main/java/com/example/pqcpoc/net/RetrofitProbe.kt:20-24`
- Test: `app/src/test/java/com/example/pqcpoc/net/PlatformTlsPinTest.kt`

- [ ] **Step 1: Write the failing test**

Create `app/src/test/java/com/example/pqcpoc/net/PlatformTlsPinTest.kt`:

```kotlin
package com.example.pqcpoc.net

import okhttp3.OkHttpClient
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Test
import java.security.Security

class PlatformTlsPinTest {
    // The JVM has no AndroidOpenSSL; SunJSSE stands in for "a provider found by name".
    private val sunJsse = Security.getProvider("SunJSSE")

    @Test fun pinnedClientsShareOneSocketFactorySoWarmRunsCanReuse() {
        assertNotNull(sunJsse)
        val pin = PlatformTlsPin { sunJsse }
        val a = pin.apply(OkHttpClient.Builder()).build()
        val b = pin.apply(OkHttpClient.Builder()).build()
        assertSame(a.sslSocketFactory, b.sslSocketFactory)
    }

    @Test fun withoutTheProviderTheBuilderIsLeftUnchanged() {
        val builder = OkHttpClient.Builder()
        assertSame(builder, PlatformTlsPin { null }.apply(builder))
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :app:testOkhttp4DebugUnitTest --tests "com.example.pqcpoc.net.PlatformTlsPinTest"`
Expected: FAIL — compilation error, `Unresolved reference 'PlatformTlsPin'`.

- [ ] **Step 3: Write `PlatformTlsPin`**

Create `app/src/main/java/com/example/pqcpoc/net/PlatformTlsPin.kt`:

```kotlin
package com.example.pqcpoc.net

import okhttp3.OkHttpClient
import java.security.Provider
import java.security.Security
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory

/**
 * Pins the OkHttp and Retrofit runs to the phone's own TLS provider by name. Once Play services' provider is
 * installed app-wide it is first in the list, and without this pin those runs would silently move onto it.
 * When the provider is not registered (JVM unit tests) the builder is left unchanged.
 */
class PlatformTlsPin(private val lookup: () -> Provider? = { Security.getProvider(ANDROID_OPENSSL) }) {
    private val trust by lazy { TlsProviders.platformDefaultTrustManager() }

    // One factory for every pinned run: OkHttp's Address equality compares it, so WARM runs can reuse connections.
    private val factory: SSLSocketFactory? by lazy {
        lookup()?.let { p -> SSLContext.getInstance("TLS", p).apply { init(null, arrayOf(trust), null) }.socketFactory }
    }

    fun apply(builder: OkHttpClient.Builder): OkHttpClient.Builder =
        factory?.let { builder.sslSocketFactory(it, trust) } ?: builder

    companion object {
        const val ANDROID_OPENSSL = "AndroidOpenSSL"

        /** Shared by the OkHttp and Retrofit probes. */
        val shared: PlatformTlsPin by lazy { PlatformTlsPin() }
    }
}
```

- [ ] **Step 4: Make the platform label name the pinned provider**

In `TlsProviders.kt`, add `import java.security.Security` and replace `platformLabel()` (lines 12-14) with:

```kotlin
    /**
     * The phone's own TLS provider, e.g. "AndroidOpenSSL - Android's OpenSSL-backed security provider". Looked up by
     * name so it stays correct after Play services installs its provider app-wide; falls back to the default
     * provider where AndroidOpenSSL does not exist (JVM tests).
     */
    fun platformLabel(): String =
        (Security.getProvider(PlatformTlsPin.ANDROID_OPENSSL)?.let { "${it.name} - ${it.info}" })
            ?: runCatching { SSLContext.getInstance("TLS").provider.let { "${it.name} - ${it.info}" } }.getOrDefault("Unavailable")
```

- [ ] **Step 5: Apply the pin in the platform probes**

In `OkHttpProbe.kt`, inside `class OkHttpProbe`, after `override val libraryVersion = OkHttp.VERSION` add:

```kotlin

    override fun customize(builder: OkHttpClient.Builder): OkHttpClient.Builder = PlatformTlsPin.shared.apply(builder)
```

In `RetrofitProbe.kt`, change the KDoc above the class to
`/** Retrofit has no TLS of its own: it runs on the same OkHttp client, pinned to the phone's own provider. */`
and after `override val libraryVersion = ...` add:

```kotlin

    override fun customize(builder: OkHttpClient.Builder): OkHttpClient.Builder = PlatformTlsPin.shared.apply(builder)
```

- [ ] **Step 6: Run the whole unit-test suite**

Run: `./gradlew test`
Expected: `BUILD SUCCESSFUL`, 0 failures in all 4 variants (existing `ProbeIntegrationTest` still passes because the JVM has no `AndroidOpenSSL`).

- [ ] **Step 7: Commit**

```bash
git add app/src/main/java/com/example/pqcpoc/net/PlatformTlsPin.kt app/src/main/java/com/example/pqcpoc/net/TlsProviders.kt app/src/main/java/com/example/pqcpoc/net/OkHttpProbe.kt app/src/main/java/com/example/pqcpoc/net/RetrofitProbe.kt app/src/test/java/com/example/pqcpoc/net/PlatformTlsPinTest.kt
git commit -m "feat: pin OkHttp and Retrofit runs to AndroidOpenSSL by name

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 5: Install Play services' provider, and describe its failures

**Files:**
- Create: `app/src/main/java/com/example/pqcpoc/net/PlayServicesTls.kt`
- Modify: `app/src/main/java/com/example/pqcpoc/trace/ErrorDescriber.kt:15-22`
- Test: `app/src/test/java/com/example/pqcpoc/trace/ErrorDescriberTest.kt`

- [ ] **Step 1: Write the failing test**

Append to the class in `ErrorDescriberTest.kt` (before the final `}`), adding the import `import com.example.pqcpoc.net.PlayServicesTlsUnavailable` if missing:

```kotlin
    @Test fun playServicesUnavailableNamesTheReason() {
        assertEquals(
            "Play services TLS unavailable: Google Play services is not available (code 1)",
            ErrorDescriber.describe(PlayServicesTlsUnavailable("Google Play services is not available (code 1)")),
        )
    }
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :app:testOkhttp4DebugUnitTest --tests "com.example.pqcpoc.trace.ErrorDescriberTest"`
Expected: FAIL — compilation error, `Unresolved reference 'PlayServicesTlsUnavailable'`.

- [ ] **Step 3: Write `PlayServicesTls`**

Create `app/src/main/java/com/example/pqcpoc/net/PlayServicesTls.kt`:

```kotlin
package com.example.pqcpoc.net

import android.content.Context
import com.google.android.gms.common.GooglePlayServicesNotAvailableException
import com.google.android.gms.common.GooglePlayServicesRepairableException
import com.google.android.gms.security.ProviderInstaller
import java.security.Provider
import java.security.Security

/** Play services' TLS could not be installed; the message says why. */
class PlayServicesTlsUnavailable(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Google Play services' Conscrypt ("GmsCore_OpenSSL"). Installed once with ProviderInstaller and left installed
 * app-wide, as a real app would. Call [provider] off the main thread: installing can take a moment.
 */
object PlayServicesTls {
    const val PROVIDER_NAME = "GmsCore_OpenSSL"
    private const val GMS_PACKAGE = "com.google.android.gms"

    @Volatile private var installed: Provider? = null

    fun provider(context: Context): Provider = installed ?: synchronized(this) {
        installed ?: install(context.applicationContext).also { installed = it }
    }

    private fun install(context: Context): Provider {
        try {
            ProviderInstaller.installIfNeeded(context)
        } catch (e: GooglePlayServicesRepairableException) {
            throw PlayServicesTlsUnavailable("Google Play services needs an update or is disabled (code ${e.connectionStatusCode})", e)
        } catch (e: GooglePlayServicesNotAvailableException) {
            throw PlayServicesTlsUnavailable("Google Play services is not available (code ${e.errorCode})", e)
        }
        return Security.getProvider(PROVIDER_NAME)
            ?: throw PlayServicesTlsUnavailable("$PROVIDER_NAME provider not found after install")
    }

    /** Play services' versionName, e.g. "25.48.33 (190400-...)"; null when it is not installed. */
    @Suppress("DEPRECATION")
    fun playServicesVersion(context: Context): String? =
        runCatching { context.packageManager.getPackageInfo(GMS_PACKAGE, 0).versionName }.getOrNull()
}
```

- [ ] **Step 4: Describe the failure**

In `ErrorDescriber.kt`, add `import com.example.pqcpoc.net.PlayServicesTlsUnavailable` and, in `describe`, add this branch as the first line inside `when {`:

```kotlin
            t is PlayServicesTlsUnavailable -> "Play services TLS unavailable"
```

- [ ] **Step 5: Run test to verify it passes**

Run: `./gradlew :app:testOkhttp4DebugUnitTest --tests "com.example.pqcpoc.trace.ErrorDescriberTest"`
Expected: PASS.

- [ ] **Step 6: Commit**

```bash
git add app/src/main/java/com/example/pqcpoc/net/PlayServicesTls.kt app/src/main/java/com/example/pqcpoc/trace/ErrorDescriber.kt app/src/test/java/com/example/pqcpoc/trace/ErrorDescriberTest.kt
git commit -m "feat: install Play services TLS provider once and report why it is unavailable

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 6: `PlayServicesProbe` and the two Library options

**Files:**
- Create: `app/src/main/java/com/example/pqcpoc/net/PlayServicesProbe.kt`
- Modify: `app/src/main/java/com/example/pqcpoc/model/Models.kt:5-9`
- Test: `app/src/test/java/com/example/pqcpoc/net/PlayServicesProbeTest.kt`

- [ ] **Step 1: Write the failing test**

Create `app/src/test/java/com/example/pqcpoc/net/PlayServicesProbeTest.kt`:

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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.security.Security

/** The JVM has no Play services: SunJSSE stands in for GmsCore_OpenSSL, and the mock server is plain HTTP. */
class PlayServicesProbeTest {
    private lateinit var server: MockWebServer
    private val trace = "fl=1\nh=example\ntls=TLSv1.3\nkex=X25519MLKEM768\n"
    private val sunJsse = Security.getProvider("SunJSSE")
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

    private fun probe(requestPqc: Boolean, source: () -> java.security.Provider = { sunJsse }) =
        PlayServicesProbe(HttpClientFactory.create(), requestPqc, "25.0.0", source)

    @Test fun libraryAndLabelsNameThePlayServicesProvider() = runBlocking {
        val p = probe(requestPqc = false)
        assertEquals(Library.PLAY_SERVICES, p.library)
        assertTrue(p.libraryVersion, p.libraryVersion.endsWith("+ Play services 25.0.0"))
        val raw = p.run(url(), ConnMode.FRESH)
        assertNull(raw.error)
        assertTrue(raw.tlsProvider, raw.tlsProvider!!.startsWith("SunJSSE "))
        assertTrue(raw.tlsProvider, raw.tlsProvider!!.endsWith("(Play services 25.0.0)"))
        assertNull(raw.kexLocal)
    }

    @Test fun defaultOptionDoesNotTouchTheNamedGroupsProperty() = runBlocking {
        probe(requestPqc = false).run(url(), ConnMode.FRESH)
        assertNull(propertyDuringRequest)
    }

    @Test fun pqcOptionSetsThePropertyDuringTheRequestAndRestoresIt() = runBlocking {
        System.setProperty(NAMED_GROUPS_PROPERTY, "P-256")
        val p = probe(requestPqc = true)
        assertEquals(Library.PLAY_SERVICES_PQC, p.library)
        val raw = p.run(url(), ConnMode.FRESH)
        assertNull(raw.error)
        assertEquals(PQC_NAMED_GROUPS, propertyDuringRequest)
        assertEquals("P-256", System.getProperty(NAMED_GROUPS_PROPERTY))
    }

    @Test fun warmRunsReuseTheConnection() = runBlocking {
        val p = probe(requestPqc = false)
        p.run(url(), ConnMode.FRESH)
        assertEquals(Reuse.YES, p.run(url(), ConnMode.WARM).timings.reused)
    }

    @Test fun installFailureIsAFailedRunWithTheReason() = runBlocking {
        val raw = probe(requestPqc = false) { throw PlayServicesTlsUnavailable("Google Play services is not available (code 1)") }
            .run(url(), ConnMode.FRESH)
        assertTrue(raw.error is PlayServicesTlsUnavailable)
        assertEquals("GmsCore_OpenSSL (unavailable)", raw.tlsProvider)
        assertNull(raw.httpCode)
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :app:testOkhttp4DebugUnitTest --tests "com.example.pqcpoc.net.PlayServicesProbeTest"`
Expected: FAIL — compilation error, `Unresolved reference 'PlayServicesProbe'`.

- [ ] **Step 3: Add the Library entries**

In `Models.kt`, replace the `Library` enum with:

```kotlin
enum class Library(val label: String) {
    OKHTTP("OkHttp"),
    RETROFIT("Retrofit"),
    CONSCRYPT("OkHttp + Conscrypt"),
    PLAY_SERVICES("OkHttp + Play services TLS"),
    PLAY_SERVICES_PQC("OkHttp + Play services TLS, PQC requested"),
}
```

- [ ] **Step 4: Write the probe**

Create `app/src/main/java/com/example/pqcpoc/net/PlayServicesProbe.kt`:

```kotlin
package com.example.pqcpoc.net

import com.example.pqcpoc.model.Library
import okhttp3.OkHttp
import okhttp3.OkHttpClient
import java.security.Provider
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory

/**
 * OkHttp over Google Play services' Conscrypt. The provider comes from [providerSource] (the app passes
 * `{ PlayServicesTls.provider(context) }`), resolved inside the first run so install failures become a failed
 * run, not a crash. Certificate validation is unchanged: platform default trust manager plus OkHttp's default
 * hostname verifier (TC10). With [requestPqc], the request runs with jdk.tls.namedGroups=X25519MLKEM768,X25519.
 * There is no local group read-back: Play services' Conscrypt classes are not a public API.
 */
class PlayServicesProbe(
    baseClient: OkHttpClient,
    private val requestPqc: Boolean,
    private val playServicesVersion: String?,
    providerSource: () -> Provider,
) : OkHttpBasedProbe(baseClient) {
    private val trust = TlsProviders.platformDefaultTrustManager()
    private val provider = lazy(providerSource) // a failed install is retried on the next run

    // One factory per probe so WARM runs reuse connections (OkHttp's Address equality compares it).
    private val socketFactory: SSLSocketFactory by lazy {
        SSLContext.getInstance("TLS", provider.value).apply { init(null, arrayOf(trust), null) }.socketFactory
    }

    override val library = if (requestPqc) Library.PLAY_SERVICES_PQC else Library.PLAY_SERVICES
    override val libraryVersion = "${OkHttp.VERSION} + Play services ${playServicesVersion ?: "unknown"}"

    @Suppress("DEPRECATION") // Provider.getVersion(); getVersionStr() needs API 33
    override val tlsProviderLabel: String?
        get() = if (provider.isInitialized()) {
            provider.value.let { "${it.name} ${it.version} (Play services ${playServicesVersion ?: "unknown"})" }
        } else "${PlayServicesTls.PROVIDER_NAME} (unavailable)"

    override fun customize(builder: OkHttpClient.Builder): OkHttpClient.Builder =
        builder.sslSocketFactory(socketFactory, trust)

    override suspend fun execute(client: OkHttpClient, url: String): HttpReply =
        if (requestPqc) withNamedGroups(PQC_NAMED_GROUPS) { executeGet(client, url) } else executeGet(client, url)
}
```

- [ ] **Step 5: Run test to verify it passes**

Run: `./gradlew :app:testOkhttp4DebugUnitTest --tests "com.example.pqcpoc.net.PlayServicesProbeTest"`
Expected: PASS, 5 tests.

The build of the main source set may now fail in `DiagnosticsViewModel` only if some `when (library)` is exhaustive; `probes.getValue` is not, so it compiles. Task 8 registers the probes.

- [ ] **Step 6: Commit**

```bash
git add app/src/main/java/com/example/pqcpoc/net/PlayServicesProbe.kt app/src/main/java/com/example/pqcpoc/model/Models.kt app/src/test/java/com/example/pqcpoc/net/PlayServicesProbeTest.kt
git commit -m "feat: OkHttp over Play services TLS probe, with optional PQC request

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 7: Show the socket and Play services provider in tables and exports

**Files:**
- Modify: `app/src/main/java/com/example/pqcpoc/export/Tables.kt:36,95-106`
- Test: `app/src/test/java/com/example/pqcpoc/export/TablesTest.kt`

- [ ] **Step 1: Write the failing tests**

In `TablesTest.kt`, in `resultTableHasAllFieldsInOrder`, change the expected field list so `"TLS socket"` follows `"TLS provider"`:

```kotlin
                "Timestamp / Run", "Device / OS", "Networking / Endpoint", "TLS provider", "TLS socket", "Connection mode",
```

Append to the class (before the final `}`):

```kotlin
    @Test fun resultShowsTheSocketClassOrUnavailable() {
        val with = sampleResult(socketClass = "com.google.android.gms.org.conscrypt.Java8EngineSocket")
        assertEquals("com.google.android.gms.org.conscrypt.Java8EngineSocket", value(Tables.result(with, sampleDevice(), "x"), "TLS socket"))
        assertEquals(Tables.NA, value(Tables.result(sampleResult(), sampleDevice(), "x"), "TLS socket"))
    }

    @Test fun historyHeaderNamesPlayServicesProviderAndSocketsPerLibrary() {
        val rows = listOf(
            sampleResult(runId = 1, library = Library.OKHTTP, socketClass = "com.android.org.conscrypt.Java8EngineSocket"),
            sampleResult(runId = 2, library = Library.PLAY_SERVICES, tlsProvider = "GmsCore_OpenSSL 1.0 (Play services 25.0.0)",
                socketClass = "com.google.android.gms.org.conscrypt.Java8EngineSocket"),
            sampleResult(runId = 3, library = Library.PLAY_SERVICES_PQC, tlsProvider = "GmsCore_OpenSSL 1.0 (Play services 25.0.0)",
                socketClass = "com.google.android.gms.org.conscrypt.Java8EngineSocket"),
        )
        val h = Tables.history(rows, sampleDevice()) { "w" }.headerLines
        assertTrue(h.toString(), h.contains("Play services TLS (OkHttp + Play services TLS rows): GmsCore_OpenSSL 1.0 (Play services 25.0.0)"))
        assertTrue(h.toString(), h.contains(
            "TLS sockets: OkHttp = com.android.org.conscrypt.Java8EngineSocket; " +
                "OkHttp + Play services TLS = com.google.android.gms.org.conscrypt.Java8EngineSocket; " +
                "OkHttp + Play services TLS, PQC requested = com.google.android.gms.org.conscrypt.Java8EngineSocket",
        ))
    }

    @Test fun historyHeaderHasNoSocketLineWhenNoneRecorded() {
        val h = Tables.history(listOf(sampleResult()), sampleDevice()) { "w" }.headerLines
        assertTrue(h.none { it.startsWith("TLS sockets:") || it.startsWith("Play services TLS") })
    }
```

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :app:testOkhttp4DebugUnitTest --tests "com.example.pqcpoc.export.TablesTest"`
Expected: FAIL — field order mismatch and missing header lines.

- [ ] **Step 3: Add the result row**

In `Tables.kt`, after `"TLS provider" to (r.tlsProvider ?: device.tlsProvider),` add:

```kotlin
            "TLS socket" to (r.socketClass ?: NA),
```

- [ ] **Step 4: Add the history header lines**

In `Tables.history`, directly after the existing bundled-Conscrypt block (the `?.let { add("Bundled TLS (...") }` line), add:

```kotlin
                results.filter { it.library == Library.PLAY_SERVICES || it.library == Library.PLAY_SERVICES_PQC }
                    .mapNotNull { it.tlsProvider }.distinct()
                    .takeIf { it.isNotEmpty() }
                    ?.let { add("Play services TLS (${Library.PLAY_SERVICES.label} rows): ${it.joinToString(", ")}") }
                results.mapNotNull { r -> r.socketClass?.let { r.library.label to it } }.distinct()
                    .takeIf { it.isNotEmpty() }
                    ?.let { pairs -> add("TLS sockets: " + pairs.joinToString("; ") { "${it.first} = ${it.second}" }) }
```

- [ ] **Step 5: Run tests to verify they pass**

Run: `./gradlew :app:testOkhttp4DebugUnitTest --tests "com.example.pqcpoc.export.TablesTest"`
Expected: PASS.

- [ ] **Step 6: Commit**

```bash
git add app/src/main/java/com/example/pqcpoc/export/Tables.kt app/src/test/java/com/example/pqcpoc/export/TablesTest.kt
git commit -m "feat: show TLS socket and Play services provider in tables and exports

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 8: Wire the options into the app

**Files:**
- Modify: `app/src/main/java/com/example/pqcpoc/model/Models.kt:76-88`
- Modify: `app/src/main/java/com/example/pqcpoc/device/DeviceInfoCollector.kt`
- Modify: `app/src/main/java/com/example/pqcpoc/ui/DiagnosticsViewModel.kt:12-16,64-70`
- Modify: `app/src/main/java/com/example/pqcpoc/ui/MainScreen.kt:86`

- [ ] **Step 1: Carry the Play services version in DeviceInfo**

In `Models.kt`, in `DeviceInfo` after `val bundledConscryptVersion: String? = null,` add:

```kotlin
    /** Google Play services versionName; null when Play services is not installed. */
    val playServicesVersion: String? = null,
```

- [ ] **Step 2: Let the collector take it**

First check for callers: run `grep -rn "DeviceInfoCollector.collect" app/src`. Expected: only `DiagnosticsViewModel.kt`.

In `DeviceInfoCollector.kt`, change the signature to `fun collect(playServicesVersion: String? = null): DeviceInfo = DeviceInfo(` and after `bundledConscryptVersion = TlsProviders.bundledConscryptVersion(),` add:

```kotlin
        playServicesVersion = playServicesVersion,
```

- [ ] **Step 3: Register the probes**

In `DiagnosticsViewModel.kt`, add imports:

```kotlin
import com.example.pqcpoc.net.PlayServicesProbe
import com.example.pqcpoc.net.PlayServicesTls
```

Replace the `probes` map and the `_state` line (lines 65-70) with:

```kotlin
    private val playServicesVersion = PlayServicesTls.playServicesVersion(app)
    private val probes: Map<Library, TlsProbe> = mapOf(
        Library.OKHTTP to OkHttpProbe(baseClient),
        Library.RETROFIT to RetrofitProbe(baseClient),
        Library.CONSCRYPT to ConscryptProbe(baseClient),
        Library.PLAY_SERVICES to PlayServicesProbe(baseClient, requestPqc = false, playServicesVersion) { PlayServicesTls.provider(app) },
        Library.PLAY_SERVICES_PQC to PlayServicesProbe(baseClient, requestPqc = true, playServicesVersion) { PlayServicesTls.provider(app) },
    )
    private val _state = MutableStateFlow(UiState(device = DeviceInfoCollector.collect(playServicesVersion)))
```

Saved file names need no change: `fileTag` derives `OkHttp-Play-services-TLS` and `OkHttp-Play-services-TLS-PQC-requested` from the labels.

- [ ] **Step 4: Show the version on screen**

In `MainScreen.kt`, after the line `MonoText("Bundled Conscrypt: ${s.device.bundledConscryptVersion ?: "Unavailable"}")` add:

```kotlin
                MonoText("Play services: ${s.device.playServicesVersion ?: "Unavailable"}")
```

- [ ] **Step 5: Build, test and lint**

Run: `./gradlew test assembleDebug lintOkhttp4Debug lintOkhttp5Debug`
Expected: `BUILD SUCCESSFUL`, 0 test failures in all 4 variants, no new lint errors.

- [ ] **Step 6: Commit**

```bash
git add app/src/main/java/com/example/pqcpoc/model/Models.kt app/src/main/java/com/example/pqcpoc/device/DeviceInfoCollector.kt app/src/main/java/com/example/pqcpoc/ui/DiagnosticsViewModel.kt app/src/main/java/com/example/pqcpoc/ui/MainScreen.kt
git commit -m "feat: Play services TLS options in the app

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 9: Device tests

**Files:**
- Create: `app/src/androidTest/java/com/example/pqcpoc/PlayServicesSmokeTest.kt`
- Modify: `app/src/androidTest/java/com/example/pqcpoc/CertificateValidationTest.kt`

- [ ] **Step 1: Write the smoke test**

Create `app/src/androidTest/java/com/example/pqcpoc/PlayServicesSmokeTest.kt`:

```kotlin
package com.example.pqcpoc

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.pqcpoc.model.*
import com.example.pqcpoc.net.HttpClientFactory
import com.example.pqcpoc.net.OkHttpProbe
import com.example.pqcpoc.net.PlayServicesProbe
import com.example.pqcpoc.net.PlayServicesTls
import com.example.pqcpoc.trace.ResultBuilder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.security.Security

/** Play services TLS reaches Cloudflare on its own sockets. Does not assert hybrid: that is the measurement. Needs Google Play and internet. */
@RunWith(AndroidJUnit4::class)
class PlayServicesSmokeTest {
    private val url = "https://www.cloudflare.com/cdn-cgi/trace"
    private val net = NetworkSnapshot(NetworkType.OTHER, null, false)
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val version = PlayServicesTls.playServicesVersion(context)

    private fun probe(requestPqc: Boolean) =
        PlayServicesProbe(HttpClientFactory.create(), requestPqc, version) { PlayServicesTls.provider(context) }

    private fun build(raw: RawOutcome, mode: ConnMode = ConnMode.FRESH) =
        ResultBuilder.build(1, 0, Library.PLAY_SERVICES, "test", mode, net, url, raw)

    @Test fun playServicesRunUsesAPlayServicesSocket() = runBlocking {
        val raw = probe(requestPqc = false).run(url, ConnMode.FRESH)
        assertNull(raw.error?.toString(), raw.error)
        val r = build(raw)
        Log.i("PlayServicesSmoke", "kex=${r.kex} tls=${r.tlsVersionTrace} socket=${r.socketClass} provider=${r.tlsProvider}")
        assertEquals(200, r.httpCode)
        assertEquals("TLSv1.3", r.tlsVersionTrace)
        assertNotNull("Cloudflare kex", r.kex)
        assertTrue(r.socketClass, r.socketClass!!.startsWith("com.google.android.gms.org.conscrypt"))
        assertTrue(r.tlsProvider, r.tlsProvider!!.startsWith(PlayServicesTls.PROVIDER_NAME))
    }

    @Test fun playServicesWarmRunReusesTheConnection() = runBlocking {
        val p = probe(requestPqc = false)
        val fresh = p.run(url, ConnMode.FRESH)
        val warm = p.run(url, ConnMode.WARM)
        assertNull(fresh.error?.toString(), fresh.error)
        assertNull(warm.error?.toString(), warm.error)
        assertEquals(Reuse.NO, fresh.timings.reused)
        assertEquals(Reuse.YES, warm.timings.reused)
    }

    @Test fun platformRunAfterInstallStillUsesThePhonesOwnTls() = runBlocking {
        assertNull(probe(requestPqc = false).run(url, ConnMode.FRESH).error)
        assertNotNull("installed app-wide", Security.getProvider(PlayServicesTls.PROVIDER_NAME))
        val raw = OkHttpProbe(HttpClientFactory.create()).run(url, ConnMode.FRESH)
        assertNull(raw.error?.toString(), raw.error)
        Log.i("PlayServicesSmoke", "platform after install: socket=${raw.socketClass} provider=${raw.tlsProvider}")
        assertTrue(raw.socketClass, raw.socketClass!!.startsWith("com.android.org.conscrypt"))
        assertTrue(raw.tlsProvider, raw.tlsProvider!!.startsWith("AndroidOpenSSL"))
    }

    @Test fun pqcRequestedRunRestoresTheNamedGroupsProperty() = runBlocking {
        val before = System.getProperty("jdk.tls.namedGroups")
        val raw = probe(requestPqc = true).run(url, ConnMode.FRESH)
        assertNull(raw.error?.toString(), raw.error)
        Log.i("PlayServicesSmoke", "PQC requested: kex=${build(raw).kex} socket=${raw.socketClass}")
        assertEquals(before, System.getProperty("jdk.tls.namedGroups"))
    }
}
```

If `playServicesRunUsesAPlayServicesSocket` fails only on the `socketClass` prefix, read the logged class name and report it to the human before changing the assertion; do not loosen it silently.

- [ ] **Step 2: Add TC10 cases for the new options**

In `CertificateValidationTest.kt`, add imports:

```kotlin
import androidx.test.platform.app.InstrumentationRegistry
import com.example.pqcpoc.net.PlayServicesProbe
import com.example.pqcpoc.net.PlayServicesTls
```

Inside the class, after `private val net = ...` add:

```kotlin
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun playServices(requestPqc: Boolean) =
        PlayServicesProbe(HttpClientFactory.create(), requestPqc, null) { PlayServicesTls.provider(context) }
```

Before the final `}` add:

```kotlin
    @Test fun playServicesRejectsExpiredCertificate() = runBlocking {
        assertRejected(playServices(requestPqc = false).run("https://expired.badssl.com/", ConnMode.FRESH))
    }

    @Test fun playServicesRejectsWrongHostCertificate() = runBlocking {
        assertRejected(playServices(requestPqc = false).run("https://wrong.host.badssl.com/", ConnMode.FRESH))
    }

    @Test fun playServicesPqcRejectsExpiredCertificate() = runBlocking {
        assertRejected(playServices(requestPqc = true).run("https://expired.badssl.com/", ConnMode.FRESH))
    }

    @Test fun playServicesPqcRejectsWrongHostCertificate() = runBlocking {
        assertRejected(playServices(requestPqc = true).run("https://wrong.host.badssl.com/", ConnMode.FRESH))
    }
```

- [ ] **Step 3: Compile the device tests**

Run: `./gradlew :app:assembleOkhttp4DebugAndroidTest :app:assembleOkhttp5DebugAndroidTest`
Expected: `BUILD SUCCESSFUL`

- [ ] **Step 4: Run on the attached phone**

Check a phone is attached: `adb devices` shows one `device`. Then run:

`./gradlew :app:connectedOkhttp4DebugAndroidTest :app:connectedOkhttp5DebugAndroidTest`
Expected: `BUILD SUCCESSFUL`, 14 tests per flavor (6 existing + 4 smoke + 4 certificate). Then read the logged results:

`adb logcat -d -s PlayServicesSmoke`

A single "Connection reset" or timeout against badssl.com is a known network flake on these phones: rerun that flavor once and report it. Do not weaken the tests.

- [ ] **Step 5: Reinstall the apps (connected tests uninstall them)**

Run: `./gradlew :app:installOkhttp4Debug :app:installOkhttp5Debug`
Expected: `BUILD SUCCESSFUL`

- [ ] **Step 6: Commit**

```bash
git add app/src/androidTest/java/com/example/pqcpoc/PlayServicesSmokeTest.kt app/src/androidTest/java/com/example/pqcpoc/CertificateValidationTest.kt
git commit -m "test: Play services TLS smoke and certificate tests

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 10: Evidence on the phones (with the human)

No code changes. The human runs the app; the controller pulls the files. Nothing is committed.

- [ ] **Step 1: On each phone (Galaxy A17, Galaxy A14, Pixel 4), in both the okhttp4 and okhttp5 apps:**
  - `OkHttp + Play services TLS`: Run ×10 FRESH, then Run ×10 WARM; save the result image and the history (Markdown and CSV).
  - `OkHttp + Play services TLS, PQC requested`: the same.
  - Platform spot-check: `OkHttp` Run ×10 FRESH after the Play services runs; confirm `kex=X25519`, socket `com.android.org.conscrypt…`, provider `AndroidOpenSSL`.

- [ ] **Step 2: Pull the saved files**

Ask the human for the phone, then pull `Pictures/PQC-POC` and `Download/PQC-POC` into
`evidence/<device folder>/playservices_okhttp4`, `playservices_okhttp5`, `playservices_pqc_okhttp4`,
`playservices_pqc_okhttp5` using the same `adb pull` pattern used for the Conscrypt evidence. The device folder
names already exist: `SM-A175F_Android17_API37`, `SM-A145F_Android15_API35`, `Pixel4_Android13_API33`.

- [ ] **Step 3: Record the results**

Add a "Play services TLS" section to `evidence/COMPARISON.md`: per phone and option, runs, kex values, socket
class, Play services version, and fresh/warm median total time. Status comes only from Cloudflare `kex`.
```

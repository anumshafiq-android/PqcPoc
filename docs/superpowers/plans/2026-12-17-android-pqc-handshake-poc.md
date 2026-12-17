# Android PQC Handshake POC Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build a standalone Android diagnostic app that calls the Cloudflare trace endpoint with OkHttp and Retrofit, classifies the negotiated TLS key exchange (hybrid PQC / classical / failed / unverified), and exports the evidence as table images, text and CSV.

**Architecture:** Single-module Kotlin + Jetpack Compose app. Pure-Kotlin core (trace parsing, classification, redaction, stats, table building) is unit-tested on the JVM; the network layer (`TlsProbe` implementations on a shared OkHttp client with a timing `EventListener`) is tested against OkHttp `MockWebServer`; Android-only pieces (device/network info, Canvas table renderer, MediaStore exporter, UI) are verified on device. Two build flavors (`okhttp4`, `okhttp5`) cover the library-version test case.

**Tech Stack:** Kotlin, Jetpack Compose (Material 3), OkHttp 4.12.0 / 5.1.0, Retrofit 3.0.0 + converter-scalars, kotlinx-coroutines, JUnit 4, OkHttp MockWebServer 4.12.0, AndroidX Test.

**Spec:** `docs/superpowers/specs/2026-12-17-android-pqc-handshake-poc-design.md`

---

## Conventions used in this plan

- `<root>` = the Android project folder you create in Task 1 (e.g. `pqc-android-poc`). All paths below are relative to it.
- Kotlin source root: `app/src/main/java/com/example/pqcpoc/` (abbreviated `main/` below only in prose; file paths are always written in full).
- Commands are for **Windows PowerShell** from `<root>`. On macOS/Linux use `./gradlew` instead of `.\gradlew.bat`.
- Fast unit-test command (used throughout): `.\gradlew.bat testOkhttp4DebugUnitTest`
- Only the `okhttp4` flavor has `MockWebServer` tests (Task 9). Shared tests in `app/src/test/` run for both flavors.

## File map

| File | Responsibility |
|---|---|
| `app/build.gradle.kts` | Flavors, BuildConfig version fields, dependencies |
| `app/src/main/AndroidManifest.xml` | Permissions |
| `app/src/main/java/com/example/pqcpoc/model/Models.kt` | All data types and enums |
| `app/src/main/java/com/example/pqcpoc/trace/TraceParser.kt` | `key=value` → map |
| `app/src/main/java/com/example/pqcpoc/trace/KexClassifier.kt` | kex/error → `Status` |
| `app/src/main/java/com/example/pqcpoc/trace/Redactor.kt` | Redacts trace; `NetworkLabeler` (Wi-Fi anonymisation) |
| `app/src/main/java/com/example/pqcpoc/trace/ErrorDescriber.kt` | Exception → human-readable error |
| `app/src/main/java/com/example/pqcpoc/trace/ResultBuilder.kt` | `RawOutcome` → `ProbeResult` |
| `app/src/main/java/com/example/pqcpoc/results/Stats.kt` | Average, median, grouped summary |
| `app/src/main/java/com/example/pqcpoc/results/ResultLog.kt` | Session result list + run ids |
| `app/src/main/java/com/example/pqcpoc/net/HttpClientFactory.kt` | Shared OkHttp client config |
| `app/src/main/java/com/example/pqcpoc/net/TimingEventListener.kt` | Handshake/total timings, reuse |
| `app/src/main/java/com/example/pqcpoc/net/TlsProbe.kt` | `TlsProbe` interface + `OkHttpBasedProbe` base |
| `app/src/main/java/com/example/pqcpoc/net/OkHttpProbe.kt` | OkHttp GET |
| `app/src/main/java/com/example/pqcpoc/net/RetrofitProbe.kt` | Retrofit GET |
| `app/src/main/java/com/example/pqcpoc/export/Table.kt` | `Table` model, text/CSV output, cell wrapping |
| `app/src/main/java/com/example/pqcpoc/export/Tables.kt` | Builds result + history tables |
| `app/src/main/java/com/example/pqcpoc/export/StatusColors.kt` | Status → colour |
| `app/src/main/java/com/example/pqcpoc/export/TableImageRenderer.kt` | `Table` → `Bitmap` |
| `app/src/main/java/com/example/pqcpoc/export/EvidenceExporter.kt` | MediaStore save, share, clipboard |
| `app/src/main/java/com/example/pqcpoc/device/DeviceInfoCollector.kt` | Device, versions, TLS provider |
| `app/src/main/java/com/example/pqcpoc/device/NetworkInfoProvider.kt` | Network type, SSID/carrier, VPN/proxy |
| `app/src/main/java/com/example/pqcpoc/ui/DiagnosticsViewModel.kt` | UI state, runs, exports |
| `app/src/main/java/com/example/pqcpoc/ui/TableView.kt` | Compose table |
| `app/src/main/java/com/example/pqcpoc/ui/MainScreen.kt` | The screen |
| `app/src/main/java/com/example/pqcpoc/MainActivity.kt` | Entry point |
| `app/src/test/java/com/example/pqcpoc/...` | JVM unit tests |
| `app/src/testOkhttp4/java/com/example/pqcpoc/net/ProbeIntegrationTest.kt` | MockWebServer tests |
| `app/src/androidTest/java/com/example/pqcpoc/CertificateValidationTest.kt` | TC10 on device |

---

### Task 1: Create the project and Gradle setup

**Files:**
- Create: `<root>` (Android Studio wizard)
- Modify: `app/build.gradle.kts`
- Modify: `app/src/main/AndroidManifest.xml`

- [ ] **Step 1: Create the project in Android Studio**

File → New → New Project → **Empty Activity** (Compose). Settings:
- Name: `PQC POC`
- Package name: `com.example.pqcpoc`
- Save location: your choice (this is `<root>`)
- Language: Kotlin
- Minimum SDK: **API 29 (Android 10)**
- Build configuration language: Kotlin DSL

Wait for the first Gradle sync to finish.

- [ ] **Step 2: Initialise git**

```powershell
git init
git add .
git commit -m "chore: Android Studio empty Compose project"
```

- [ ] **Step 3: Replace `app/build.gradle.kts`**

Keep the `compileSdk`/`targetSdk` numbers the wizard generated if they are higher than 36. If your wizard's version-catalog names differ from the `libs.*` names below, keep the wizard's `plugins {}` block and Compose/AndroidX dependency lines and add only the lines marked `// PQC`.

```kotlin
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.example.pqcpoc"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.example.pqcpoc"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "RETROFIT_VERSION", "\"3.0.0\"") // PQC
    }

    // PQC: one APK per OkHttp major version (TC07), installable side by side
    flavorDimensions += "okhttp"
    productFlavors {
        create("okhttp4") {
            dimension = "okhttp"
            applicationIdSuffix = ".okhttp4"
            versionNameSuffix = "-okhttp4"
            buildConfigField("String", "OKHTTP_VERSION", "\"4.12.0\"")
        }
        create("okhttp5") {
            dimension = "okhttp"
            applicationIdSuffix = ".okhttp5"
            versionNameSuffix = "-okhttp5"
            buildConfigField("String", "OKHTTP_VERSION", "\"5.1.0\"")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    kotlinOptions { jvmTarget = "11" }
    buildFeatures {
        compose = true
        buildConfig = true // PQC
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)

    // PQC
    "okhttp4Implementation"("com.squareup.okhttp3:okhttp:4.12.0")
    "okhttp5Implementation"("com.squareup.okhttp3:okhttp:5.1.0")
    implementation("com.squareup.retrofit2:retrofit:3.0.0")
    implementation("com.squareup.retrofit2:converter-scalars:3.0.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")

    testImplementation(libs.junit)
    "testOkhttp4Implementation"("com.squareup.okhttp3:mockwebserver:4.12.0") // PQC

    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.ui.test.junit4)
    debugImplementation(libs.androidx.ui.tooling)
    debugImplementation(libs.androidx.ui.test.manifest)
}
```

If Gradle cannot resolve `retrofit:3.0.0`, use `2.11.0` for both Retrofit artifacts and change `RETROFIT_VERSION` to match.

- [ ] **Step 4: Add permissions to `app/src/main/AndroidManifest.xml`**

Add inside `<manifest>`, above `<application>`:

```xml
    <uses-permission android:name="android.permission.INTERNET" />
    <uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />
    <uses-permission android:name="android.permission.ACCESS_WIFI_STATE" />
    <!-- Wi-Fi name (SSID) is location data on Android; FINE requires COARSE to be declared too -->
    <uses-permission android:name="android.permission.ACCESS_COARSE_LOCATION" />
    <uses-permission android:name="android.permission.ACCESS_FINE_LOCATION" />
```

- [ ] **Step 5: Verify both flavors build**

Run: `.\gradlew.bat assembleOkhttp4Debug assembleOkhttp5Debug`
Expected: `BUILD SUCCESSFUL`

- [ ] **Step 6: Commit**

```powershell
git add .
git commit -m "build: okhttp4/okhttp5 flavors, Retrofit, permissions"
```

---

### Task 2: Data models

**Files:**
- Create: `app/src/main/java/com/example/pqcpoc/model/Models.kt`

- [ ] **Step 1: Write the models**

```kotlin
package com.example.pqcpoc.model

enum class ConnMode { FRESH, WARM }

enum class Library(val label: String) { OKHTTP("OkHttp"), RETROFIT("Retrofit") }

enum class Status(val label: String) {
    HYBRID("Hybrid PQC negotiated"),
    CLASSICAL("Classical fallback"),
    FAILED("Handshake failed"),
    UNVERIFIED("Unverified"),
}

enum class Reuse(val label: String) { YES("Yes"), NO("No"), UNKNOWN("Unknown") }

enum class NetworkType { WIFI, MOBILE, OTHER, NONE }

/** name = Wi-Fi SSID, carrier name, or user-typed label; null when unknown. */
data class NetworkSnapshot(val type: NetworkType, val name: String?, val vpnOrProxy: Boolean) {
    val key: String get() = "$type:${name ?: "?"}"
}

data class Timings(val handshakeMs: Long?, val totalMs: Long, val reused: Reuse)

/** What a probe observed, before parsing/classification. body is NOT redacted. */
data class RawOutcome(
    val httpCode: Int?,
    val httpProtocol: String?,
    val body: String?,
    val tlsVersionLocal: String?,
    val cipherSuite: String?,
    val timings: Timings,
    val error: Throwable?,
)

data class ProbeResult(
    val runId: Int,
    val timestampUtcMillis: Long,
    val library: Library,
    val libraryVersion: String,
    val mode: ConnMode,
    val network: NetworkSnapshot,
    val httpCode: Int?,
    val httpProtocol: String?,
    val tlsVersionTrace: String?,
    val tlsVersionLocal: String?,
    val cipherSuite: String?,
    val kex: String?,
    val colo: String?,
    val timings: Timings,
    val status: Status,
    val errorClass: String?,
    val errorMessage: String?,
    val rawTraceRedacted: String?,
    val networkChangedDuringBatch: Boolean = false,
)

data class DeviceInfo(
    val manufacturer: String,
    val model: String,
    val osRelease: String,
    val sdkInt: Int,
    val okHttpVersion: String,
    val retrofitVersion: String,
    val tlsProvider: String,
    val allProviders: List<String>,
) {
    val deviceLine: String get() = "$manufacturer $model / Android $osRelease (API $sdkInt)"
}
```

- [ ] **Step 2: Verify it compiles**

Run: `.\gradlew.bat compileOkhttp4DebugKotlin`
Expected: `BUILD SUCCESSFUL`

- [ ] **Step 3: Commit**

```powershell
git add app/src/main/java/com/example/pqcpoc/model
git commit -m "feat: data models"
```

---

### Task 3: TraceParser

**Files:**
- Create: `app/src/main/java/com/example/pqcpoc/trace/TraceParser.kt`
- Test: `app/src/test/java/com/example/pqcpoc/trace/TraceParserTest.kt`

- [ ] **Step 1: Write the failing test**

```kotlin
package com.example.pqcpoc.trace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TraceParserTest {
    @Test fun parsesNormalTrace() {
        val map = TraceParser.parse("fl=1\nh=www.cloudflare.com\ntls=TLSv1.3\nkex=X25519MLKEM768\n")
        assertEquals("TLSv1.3", map["tls"])
        assertEquals("X25519MLKEM768", map["kex"])
        assertEquals("www.cloudflare.com", map["h"])
    }

    @Test fun handlesWindowsLineEndingsAndBlankLines() {
        val map = TraceParser.parse("tls=TLSv1.3\r\n\r\nkex=X25519\r\n")
        assertEquals(mapOf("tls" to "TLSv1.3", "kex" to "X25519"), map)
    }

    @Test fun keepsUnknownKeysAndValuesContainingEquals() {
        val map = TraceParser.parse("newfield=yes\na=b=c")
        assertEquals("yes", map["newfield"])
        assertEquals("b=c", map["a"])
    }

    @Test fun ignoresLinesWithoutEquals() {
        assertEquals(mapOf("tls" to "TLSv1.3"), TraceParser.parse("garbage\ntls=TLSv1.3"))
    }

    @Test fun emptyOrNullBodyGivesEmptyMap() {
        assertTrue(TraceParser.parse(null).isEmpty())
        assertTrue(TraceParser.parse("").isEmpty())
        assertTrue(TraceParser.parse("   \n ").isEmpty())
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `.\gradlew.bat testOkhttp4DebugUnitTest --tests "com.example.pqcpoc.trace.TraceParserTest"`
Expected: FAIL — compilation error `Unresolved reference: TraceParser`

- [ ] **Step 3: Write minimal implementation**

```kotlin
package com.example.pqcpoc.trace

/** Parses Cloudflare's plain-text `key=value` trace response. */
object TraceParser {
    fun parse(body: String?): Map<String, String> {
        if (body.isNullOrBlank()) return emptyMap()
        return body.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && '=' in it }
            .associate { line ->
                val i = line.indexOf('=')
                line.substring(0, i).trim() to line.substring(i + 1).trim()
            }
    }
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `.\gradlew.bat testOkhttp4DebugUnitTest --tests "com.example.pqcpoc.trace.TraceParserTest"`
Expected: PASS (5 tests)

- [ ] **Step 5: Commit**

```powershell
git add app/src/main/java/com/example/pqcpoc/trace/TraceParser.kt app/src/test/java/com/example/pqcpoc/trace/TraceParserTest.kt
git commit -m "feat: trace parser"
```

---

### Task 4: KexClassifier

**Files:**
- Create: `app/src/main/java/com/example/pqcpoc/trace/KexClassifier.kt`
- Test: `app/src/test/java/com/example/pqcpoc/trace/KexClassifierTest.kt`

- [ ] **Step 1: Write the failing test**

```kotlin
package com.example.pqcpoc.trace

import com.example.pqcpoc.model.Status
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException

class KexClassifierTest {
    @Test fun hybridGroupIsHybrid() {
        assertEquals(Status.HYBRID, KexClassifier.classify("X25519MLKEM768", null))
        assertEquals(Status.HYBRID, KexClassifier.classify(" x25519mlkem768 ", null))
    }

    @Test fun classicalGroupsAreClassical() {
        listOf("X25519", "P-256", "P-384", "secp256r1", "X448").forEach {
            assertEquals(it, Status.CLASSICAL, KexClassifier.classify(it, null))
        }
    }

    @Test fun missingOrBlankKexIsUnverified() { // TC05
        assertEquals(Status.UNVERIFIED, KexClassifier.classify(null, null))
        assertEquals(Status.UNVERIFIED, KexClassifier.classify("  ", null))
    }

    @Test fun unknownKexIsUnverified() { // TC05: not PQC, not classical
        assertEquals(Status.UNVERIFIED, KexClassifier.classify("X25519Kyber768Draft00", null))
        assertEquals(Status.UNVERIFIED, KexClassifier.classify("foo", null))
    }

    @Test fun errorIsFailedEvenIfKexPresent() {
        assertEquals(Status.FAILED, KexClassifier.classify("X25519MLKEM768", IOException("x")))
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `.\gradlew.bat testOkhttp4DebugUnitTest --tests "com.example.pqcpoc.trace.KexClassifierTest"`
Expected: FAIL — `Unresolved reference: KexClassifier`

- [ ] **Step 3: Write minimal implementation**

```kotlin
package com.example.pqcpoc.trace

import com.example.pqcpoc.model.Status

object KexClassifier {
    const val HYBRID_GROUP = "X25519MLKEM768"

    private val CLASSICAL = setOf(
        "x25519", "x448", "p-256", "p-384", "p-521", "secp256r1", "secp384r1", "secp521r1",
    )

    fun classify(kex: String?, error: Throwable?): Status {
        if (error != null) return Status.FAILED
        val k = kex?.trim().orEmpty()
        return when {
            k.isEmpty() -> Status.UNVERIFIED
            k.equals(HYBRID_GROUP, ignoreCase = true) -> Status.HYBRID
            k.lowercase() in CLASSICAL -> Status.CLASSICAL
            else -> Status.UNVERIFIED
        }
    }
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `.\gradlew.bat testOkhttp4DebugUnitTest --tests "com.example.pqcpoc.trace.KexClassifierTest"`
Expected: PASS (5 tests)

- [ ] **Step 5: Commit**

```powershell
git add app/src/main/java/com/example/pqcpoc/trace/KexClassifier.kt app/src/test/java/com/example/pqcpoc/trace/KexClassifierTest.kt
git commit -m "feat: kex classifier"
```

---

### Task 5: Redactor and NetworkLabeler

**Files:**
- Create: `app/src/main/java/com/example/pqcpoc/trace/Redactor.kt`
- Test: `app/src/test/java/com/example/pqcpoc/trace/RedactorTest.kt`

- [ ] **Step 1: Write the failing test**

```kotlin
package com.example.pqcpoc.trace

import com.example.pqcpoc.model.NetworkSnapshot
import com.example.pqcpoc.model.NetworkType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RedactorTest {
    @Test fun redactsIpLocAndUserAgentKeepsTheRest() {
        val raw = "fl=1\r\nip=203.0.113.9\r\nloc=GB\r\nuag=okhttp/4.12.0\r\ntls=TLSv1.3\r\nkex=X25519MLKEM768\r\ncolo=LHR\r\n"
        val expected = "fl=1\nip=[REDACTED]\nloc=[REDACTED]\nuag=[REDACTED]\ntls=TLSv1.3\nkex=X25519MLKEM768\ncolo=LHR"
        assertEquals(expected, Redactor.redactTrace(raw))
    }

    @Test fun nullStaysNull() {
        assertNull(Redactor.redactTrace(null))
    }

    @Test fun wifiNameShownWhenIncluded() {
        val l = NetworkLabeler()
        assertEquals("Wi-Fi \"Office\"", l.label(NetworkSnapshot(NetworkType.WIFI, "Office", false), includeName = true))
    }

    @Test fun wifiNameAnonymisedWithStableNumbers() {
        val l = NetworkLabeler()
        val office = NetworkSnapshot(NetworkType.WIFI, "Office", false)
        val home = NetworkSnapshot(NetworkType.WIFI, "Home", false)
        assertEquals("Wi-Fi #1", l.label(office, includeName = false))
        assertEquals("Wi-Fi #2", l.label(home, includeName = false))
        assertEquals("Wi-Fi #1", l.label(office, includeName = false))
    }

    @Test fun otherNetworkLabels() {
        val l = NetworkLabeler()
        assertEquals("Wi-Fi (name unavailable)", l.label(NetworkSnapshot(NetworkType.WIFI, null, false), true))
        assertEquals("Mobile: Vodafone", l.label(NetworkSnapshot(NetworkType.MOBILE, "Vodafone", false), false))
        assertEquals("Mobile: unknown carrier", l.label(NetworkSnapshot(NetworkType.MOBILE, null, false), true))
        assertEquals("No network", l.label(NetworkSnapshot(NetworkType.NONE, null, false), true))
        assertEquals("Wi-Fi \"Office\" [VPN/proxy]", l.label(NetworkSnapshot(NetworkType.WIFI, "Office", true), true))
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `.\gradlew.bat testOkhttp4DebugUnitTest --tests "com.example.pqcpoc.trace.RedactorTest"`
Expected: FAIL — `Unresolved reference: Redactor`

- [ ] **Step 3: Write minimal implementation**

```kotlin
package com.example.pqcpoc.trace

import com.example.pqcpoc.model.NetworkSnapshot
import com.example.pqcpoc.model.NetworkType

object Redactor {
    private val REDACTED_KEYS = setOf("ip", "loc", "uag")

    fun redactTrace(body: String?): String? = body
        ?.lineSequence()
        ?.map { it.trimEnd('\r') }
        ?.filter { it.isNotEmpty() }
        ?.joinToString("\n") { line ->
            val key = line.substringBefore('=', missingDelimiterValue = "").trim()
            if (key in REDACTED_KEYS) "$key=[REDACTED]" else line
        }
}

/** Labels networks for display/export. Anonymous numbers are stable for this instance's lifetime. */
class NetworkLabeler {
    private val wifiIds = mutableMapOf<String, Int>()

    fun label(n: NetworkSnapshot, includeName: Boolean): String {
        val base = when (n.type) {
            NetworkType.WIFI -> when {
                n.name == null -> "Wi-Fi (name unavailable)"
                includeName -> "Wi-Fi \"${n.name}\""
                else -> "Wi-Fi #${wifiIds.getOrPut(n.name) { wifiIds.size + 1 }}"
            }
            NetworkType.MOBILE -> "Mobile: ${n.name ?: "unknown carrier"}"
            NetworkType.OTHER -> "Other network"
            NetworkType.NONE -> "No network"
        }
        return if (n.vpnOrProxy) "$base [VPN/proxy]" else base
    }
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `.\gradlew.bat testOkhttp4DebugUnitTest --tests "com.example.pqcpoc.trace.RedactorTest"`
Expected: PASS (5 tests)

- [ ] **Step 5: Commit**

```powershell
git add app/src/main/java/com/example/pqcpoc/trace/Redactor.kt app/src/test/java/com/example/pqcpoc/trace/RedactorTest.kt
git commit -m "feat: trace redaction and network labels"
```

---

### Task 6: ErrorDescriber

**Files:**
- Create: `app/src/main/java/com/example/pqcpoc/trace/ErrorDescriber.kt`
- Test: `app/src/test/java/com/example/pqcpoc/trace/ErrorDescriberTest.kt`

- [ ] **Step 1: Write the failing test**

```kotlin
package com.example.pqcpoc.trace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

class ErrorDescriberTest {
    @Test fun dns() = assertEquals("DNS/network unavailable: x", ErrorDescriber.describe(UnknownHostException("x")))

    @Test fun timeout() = assertEquals("Timeout: t", ErrorDescriber.describe(SocketTimeoutException("t")))

    @Test fun certificateFailureWrappedInHandshake() {
        val e = SSLHandshakeException("chain invalid").apply { initCause(CertificateException("expired")) }
        assertTrue(ErrorDescriber.describe(e).startsWith(ErrorDescriber.CERT_FAILED))
    }

    @Test fun peerUnverifiedIsCertificateFailure() {
        assertTrue(ErrorDescriber.describe(SSLPeerUnverifiedException("host")).startsWith(ErrorDescriber.CERT_FAILED))
    }

    @Test fun plainHandshakeFailure() =
        assertEquals("TLS handshake failed: hs", ErrorDescriber.describe(SSLHandshakeException("hs")))

    @Test fun anythingElse() = assertEquals("Request failed: io", ErrorDescriber.describe(IOException("io")))
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `.\gradlew.bat testOkhttp4DebugUnitTest --tests "com.example.pqcpoc.trace.ErrorDescriberTest"`
Expected: FAIL — `Unresolved reference: ErrorDescriber`

- [ ] **Step 3: Write minimal implementation**

```kotlin
package com.example.pqcpoc.trace

import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

object ErrorDescriber {
    const val CERT_FAILED = "Certificate validation failed"

    fun describe(t: Throwable): String {
        val summary = when {
            t is UnknownHostException -> "DNS/network unavailable"
            t is SocketTimeoutException -> "Timeout"
            isCertificateFailure(t) -> CERT_FAILED // checked before SSLHandshakeException: cert errors are wrapped in it
            t is SSLHandshakeException -> "TLS handshake failed"
            else -> "Request failed"
        }
        return "$summary: ${t.message ?: t.javaClass.simpleName}"
    }

    private fun isCertificateFailure(t: Throwable): Boolean {
        var c: Throwable? = t
        while (c != null) {
            if (c is SSLPeerUnverifiedException || c is CertificateException || c is CertPathValidatorException) return true
            c = c.cause
        }
        return false
    }
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `.\gradlew.bat testOkhttp4DebugUnitTest --tests "com.example.pqcpoc.trace.ErrorDescriberTest"`
Expected: PASS (6 tests)

- [ ] **Step 5: Commit**

```powershell
git add app/src/main/java/com/example/pqcpoc/trace/ErrorDescriber.kt app/src/test/java/com/example/pqcpoc/trace/ErrorDescriberTest.kt
git commit -m "feat: error descriptions"
```

---

### Task 7: ResultBuilder

**Files:**
- Create: `app/src/main/java/com/example/pqcpoc/trace/ResultBuilder.kt`
- Test: `app/src/test/java/com/example/pqcpoc/trace/ResultBuilderTest.kt`

- [ ] **Step 1: Write the failing test**

```kotlin
package com.example.pqcpoc.trace

import com.example.pqcpoc.model.*
import org.junit.Assert.*
import org.junit.Test
import javax.net.ssl.SSLHandshakeException

class ResultBuilderTest {
    private val net = NetworkSnapshot(NetworkType.WIFI, "Office", false)

    private fun raw(body: String?, error: Throwable? = null) = RawOutcome(
        httpCode = if (error == null) 200 else null,
        httpProtocol = if (error == null) "h2" else null,
        body = body,
        tlsVersionLocal = "TLSv1.3",
        cipherSuite = "TLS_AES_128_GCM_SHA256",
        timings = Timings(80, 200, Reuse.NO),
        error = error,
    )

    @Test fun hybridTraceBuildsFullResult() {
        val r = ResultBuilder.build(
            3, 1000L, Library.OKHTTP, "4.12.0", ConnMode.FRESH, net,
            raw("ip=203.0.113.9\ntls=TLSv1.3\nkex=X25519MLKEM768\nhttp=http/2\ncolo=LHR"),
        )
        assertEquals(3, r.runId)
        assertEquals(Status.HYBRID, r.status)
        assertEquals("TLSv1.3", r.tlsVersionTrace)
        assertEquals("X25519MLKEM768", r.kex)
        assertEquals("http/2", r.httpProtocol)
        assertEquals("LHR", r.colo)
        assertEquals("TLS_AES_128_GCM_SHA256", r.cipherSuite)
        assertTrue(r.rawTraceRedacted!!.contains("ip=[REDACTED]"))
        assertFalse(r.rawTraceRedacted!!.contains("203.0.113.9"))
        assertNull(r.errorMessage)
    }

    @Test fun failureKeepsErrorDetails() {
        val r = ResultBuilder.build(
            1, 0L, Library.RETROFIT, "3.0.0", ConnMode.WARM, net, raw(null, SSLHandshakeException("boom")),
        )
        assertEquals(Status.FAILED, r.status)
        assertEquals("SSLHandshakeException", r.errorClass)
        assertEquals("TLS handshake failed: boom", r.errorMessage)
        assertNull(r.rawTraceRedacted)
    }

    @Test fun missingKexIsUnverified() {
        val r = ResultBuilder.build(1, 0L, Library.OKHTTP, "4.12.0", ConnMode.FRESH, net, raw("tls=TLSv1.3"))
        assertEquals(Status.UNVERIFIED, r.status)
        assertNull(r.kex)
        assertEquals("h2", r.httpProtocol) // falls back to OkHttp's protocol when trace has no http=
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `.\gradlew.bat testOkhttp4DebugUnitTest --tests "com.example.pqcpoc.trace.ResultBuilderTest"`
Expected: FAIL — `Unresolved reference: ResultBuilder`

- [ ] **Step 3: Write minimal implementation**

```kotlin
package com.example.pqcpoc.trace

import com.example.pqcpoc.model.*

object ResultBuilder {
    fun build(
        runId: Int,
        timestampUtcMillis: Long,
        library: Library,
        libraryVersion: String,
        mode: ConnMode,
        network: NetworkSnapshot,
        raw: RawOutcome,
    ): ProbeResult {
        val trace = TraceParser.parse(raw.body)
        val kex = trace["kex"]
        return ProbeResult(
            runId = runId,
            timestampUtcMillis = timestampUtcMillis,
            library = library,
            libraryVersion = libraryVersion,
            mode = mode,
            network = network,
            httpCode = raw.httpCode,
            httpProtocol = trace["http"] ?: raw.httpProtocol,
            tlsVersionTrace = trace["tls"],
            tlsVersionLocal = raw.tlsVersionLocal,
            cipherSuite = raw.cipherSuite,
            kex = kex,
            colo = trace["colo"],
            timings = raw.timings,
            status = KexClassifier.classify(kex, raw.error),
            errorClass = raw.error?.javaClass?.simpleName,
            errorMessage = raw.error?.let { ErrorDescriber.describe(it) },
            rawTraceRedacted = Redactor.redactTrace(raw.body),
        )
    }
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `.\gradlew.bat testOkhttp4DebugUnitTest --tests "com.example.pqcpoc.trace.ResultBuilderTest"`
Expected: PASS (3 tests)

- [ ] **Step 5: Commit**

```powershell
git add app/src/main/java/com/example/pqcpoc/trace/ResultBuilder.kt app/src/test/java/com/example/pqcpoc/trace/ResultBuilderTest.kt
git commit -m "feat: build probe results from raw outcomes"
```

---

### Task 8: Stats, ResultLog and shared test data

**Files:**
- Create: `app/src/test/java/com/example/pqcpoc/TestData.kt`
- Create: `app/src/main/java/com/example/pqcpoc/results/Stats.kt`
- Create: `app/src/main/java/com/example/pqcpoc/results/ResultLog.kt`
- Test: `app/src/test/java/com/example/pqcpoc/results/StatsTest.kt`

- [ ] **Step 1: Write shared test data**

```kotlin
package com.example.pqcpoc

import com.example.pqcpoc.model.*

fun wifi(name: String?, vpn: Boolean = false) = NetworkSnapshot(NetworkType.WIFI, name, vpn)

fun sampleDevice() = DeviceInfo(
    manufacturer = "Google", model = "Pixel 8", osRelease = "17", sdkInt = 37,
    okHttpVersion = "4.12.0", retrofitVersion = "3.0.0",
    tlsProvider = "AndroidOpenSSL - Android's OpenSSL-backed security provider",
    allProviders = listOf("AndroidOpenSSL: Android's OpenSSL-backed security provider"),
)

fun sampleResult(
    runId: Int = 1,
    library: Library = Library.OKHTTP,
    mode: ConnMode = ConnMode.FRESH,
    network: NetworkSnapshot = wifi("Office"),
    status: Status = Status.HYBRID,
    kex: String? = "X25519MLKEM768",
    totalMs: Long = 200,
    handshakeMs: Long? = 80,
    changed: Boolean = false,
    errorMessage: String? = null,
) = ProbeResult(
    runId = runId,
    timestampUtcMillis = 0L,
    library = library,
    libraryVersion = "4.12.0",
    mode = mode,
    network = network,
    httpCode = if (status == Status.FAILED) null else 200,
    httpProtocol = if (status == Status.FAILED) null else "http/2",
    tlsVersionTrace = if (status == Status.FAILED) null else "TLSv1.3",
    tlsVersionLocal = if (status == Status.FAILED) null else "TLSv1.3",
    cipherSuite = if (status == Status.FAILED) null else "TLS_AES_128_GCM_SHA256",
    kex = kex,
    colo = "LHR",
    timings = Timings(handshakeMs, totalMs, Reuse.NO),
    status = status,
    errorClass = errorMessage?.let { "SSLHandshakeException" },
    errorMessage = errorMessage,
    rawTraceRedacted = if (status == Status.FAILED) null else "ip=[REDACTED]\ntls=TLSv1.3\nkex=$kex",
    networkChangedDuringBatch = changed,
)
```

- [ ] **Step 2: Write the failing test**

```kotlin
package com.example.pqcpoc.results

import com.example.pqcpoc.model.ConnMode
import com.example.pqcpoc.model.Library
import com.example.pqcpoc.model.Status
import com.example.pqcpoc.sampleResult
import com.example.pqcpoc.wifi
import org.junit.Assert.*
import org.junit.Test

class StatsTest {
    @Test fun medianOddEvenEmpty() {
        assertEquals(3.0, Stats.median(listOf(5L, 1L, 3L))!!, 0.0)
        assertEquals(2.5, Stats.median(listOf(4L, 1L, 3L, 2L))!!, 0.0)
        assertNull(Stats.median(emptyList()))
    }

    @Test fun average() {
        assertEquals(2.5, Stats.average(listOf(1L, 2L, 3L, 4L))!!, 0.0)
        assertNull(Stats.average(emptyList()))
    }

    @Test fun groupsByLibraryModeAndNetwork() {
        val results = listOf(
            sampleResult(runId = 1, network = wifi("A"), totalMs = 100),
            sampleResult(runId = 2, network = wifi("A"), totalMs = 300),
            sampleResult(runId = 3, network = wifi("B"), totalMs = 50, kex = "X25519", status = Status.CLASSICAL),
            sampleResult(runId = 4, library = Library.RETROFIT, network = wifi("A"), totalMs = 70),
            sampleResult(runId = 5, mode = ConnMode.WARM, network = wifi("A"), totalMs = 20),
        )
        val groups = Stats.summarize(results)
        assertEquals(4, groups.size)
        val a = groups.first { it.library == Library.OKHTTP && it.mode == ConnMode.FRESH && it.network.name == "A" }
        assertEquals(2, a.count)
        assertEquals(200.0, a.avgMs!!, 0.0)
        assertEquals(listOf("X25519MLKEM768"), a.kexValues)
        val b = groups.first { it.network.name == "B" }
        assertEquals(listOf("X25519"), b.kexValues)
    }

    @Test fun failuresCountAgainstSuccessAndAreExcludedFromTiming() {
        val results = listOf(
            sampleResult(runId = 1, totalMs = 100),
            sampleResult(runId = 2, totalMs = 15000, status = Status.FAILED, kex = null, errorMessage = "Timeout: t"),
        )
        val g = Stats.summarize(results).single()
        assertEquals(2, g.count)
        assertEquals(1, g.ok)
        assertEquals(100.0, g.avgMs!!, 0.0)
    }

    @Test fun resultLogNumbersRunsAndClears() {
        val log = ResultLog()
        assertEquals(1, log.nextRunId())
        assertEquals(2, log.nextRunId())
        log.add(sampleResult())
        assertEquals(1, log.all().size)
        log.clear()
        assertTrue(log.all().isEmpty())
        assertEquals(1, log.nextRunId())
    }
}
```

- [ ] **Step 3: Run test to verify it fails**

Run: `.\gradlew.bat testOkhttp4DebugUnitTest --tests "com.example.pqcpoc.results.StatsTest"`
Expected: FAIL — `Unresolved reference: Stats`

- [ ] **Step 4: Write `Stats.kt`**

```kotlin
package com.example.pqcpoc.results

import com.example.pqcpoc.model.ConnMode
import com.example.pqcpoc.model.Library
import com.example.pqcpoc.model.NetworkSnapshot
import com.example.pqcpoc.model.ProbeResult
import com.example.pqcpoc.model.Status

data class GroupStats(
    val library: Library,
    val mode: ConnMode,
    val network: NetworkSnapshot,
    val count: Int,
    val ok: Int,
    val avgMs: Double?,
    val medianMs: Double?,
    val kexValues: List<String>,
)

object Stats {
    fun average(values: List<Long>): Double? = if (values.isEmpty()) null else values.average()

    fun median(values: List<Long>): Double? {
        if (values.isEmpty()) return null
        val s = values.sorted()
        val m = s.size / 2
        return if (s.size % 2 == 1) s[m].toDouble() else (s[m - 1] + s[m]) / 2.0
    }

    /** One group per library + mode + network. "ok" = not FAILED; timings use ok runs only. */
    fun summarize(results: List<ProbeResult>): List<GroupStats> =
        results.groupBy { Triple(it.library, it.mode, it.network.key) }.values.map { group ->
            val ok = group.filter { it.status != Status.FAILED }
            val times = ok.map { it.timings.totalMs }
            GroupStats(
                library = group[0].library,
                mode = group[0].mode,
                network = group[0].network,
                count = group.size,
                ok = ok.size,
                avgMs = average(times),
                medianMs = median(times),
                kexValues = group.mapNotNull { it.kex }.distinct().sorted(),
            )
        }
}
```

- [ ] **Step 5: Write `ResultLog.kt`**

```kotlin
package com.example.pqcpoc.results

import com.example.pqcpoc.model.ProbeResult

class ResultLog {
    private val results = mutableListOf<ProbeResult>()
    private var lastId = 0

    @Synchronized fun nextRunId(): Int = ++lastId
    @Synchronized fun add(r: ProbeResult) { results += r }
    @Synchronized fun all(): List<ProbeResult> = results.toList()
    @Synchronized fun clear() { results.clear(); lastId = 0 }
}
```

- [ ] **Step 6: Run test to verify it passes**

Run: `.\gradlew.bat testOkhttp4DebugUnitTest --tests "com.example.pqcpoc.results.StatsTest"`
Expected: PASS (5 tests)

- [ ] **Step 7: Commit**

```powershell
git add app/src/main/java/com/example/pqcpoc/results app/src/test/java/com/example/pqcpoc/TestData.kt app/src/test/java/com/example/pqcpoc/results
git commit -m "feat: stats and result log"
```

---

### Task 9: Network layer (client, timings, probes)

**Files:**
- Create: `app/src/main/java/com/example/pqcpoc/net/HttpClientFactory.kt`
- Create: `app/src/main/java/com/example/pqcpoc/net/TimingEventListener.kt`
- Create: `app/src/main/java/com/example/pqcpoc/net/TlsProbe.kt`
- Create: `app/src/main/java/com/example/pqcpoc/net/OkHttpProbe.kt`
- Create: `app/src/main/java/com/example/pqcpoc/net/RetrofitProbe.kt`
- Test: `app/src/testOkhttp4/java/com/example/pqcpoc/net/ProbeIntegrationTest.kt`

- [ ] **Step 1: Write the failing integration test**

```kotlin
package com.example.pqcpoc.net

import com.example.pqcpoc.model.*
import com.example.pqcpoc.trace.ResultBuilder
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class ProbeIntegrationTest {
    private lateinit var server: MockWebServer
    private val trace = "fl=1\nh=example\nip=203.0.113.9\ntls=TLSv1.3\nkex=X25519MLKEM768\nhttp=http/1.1\ncolo=LHR\n"

    @Before fun setUp() { server = MockWebServer(); server.start() }
    @After fun tearDown() { server.shutdown() }

    private fun url() = server.url("/cdn-cgi/trace").toString()

    @Test fun okHttpAndRetrofitReturnTheSameTrace() = runBlocking {
        repeat(2) { server.enqueue(MockResponse().setBody(trace)) }
        val client = HttpClientFactory.create()
        val a = OkHttpProbe(client).run(url(), ConnMode.FRESH)
        val b = RetrofitProbe(client).run(url(), ConnMode.FRESH)
        assertNull(a.error); assertNull(b.error)
        assertEquals(200, a.httpCode); assertEquals(200, b.httpCode)
        assertEquals(a.body, b.body)
        val net = NetworkSnapshot(NetworkType.WIFI, "Test", false)
        assertEquals(Status.HYBRID, ResultBuilder.build(1, 0, Library.OKHTTP, "x", ConnMode.FRESH, net, a).status)
        assertEquals(Status.HYBRID, ResultBuilder.build(2, 0, Library.RETROFIT, "x", ConnMode.FRESH, net, b).status)
    }

    @Test fun droppedConnectionIsAFailureNotACrashAndNotRetried() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        server.enqueue(MockResponse().setBody(trace)) // a silent retry would hit this and succeed
        val raw = OkHttpProbe(HttpClientFactory.create()).run(url(), ConnMode.FRESH)
        assertNotNull(raw.error) // retryOnConnectionFailure(false): exactly one attempt
        assertNull(raw.httpCode)
    }

    @Test fun invalidUrlIsAFailureNotACrash() = runBlocking {
        val raw = RetrofitProbe(HttpClientFactory.create()).run("not a url", ConnMode.FRESH)
        assertNotNull(raw.error)
    }

    @Test fun warmSecondCallReusesTheConnection() = runBlocking {
        repeat(2) { server.enqueue(MockResponse().setBody(trace)) }
        val probe = OkHttpProbe(HttpClientFactory.create())
        val first = probe.run(url(), ConnMode.WARM)
        val second = probe.run(url(), ConnMode.WARM)
        assertEquals(Reuse.NO, first.timings.reused)
        assertEquals(Reuse.YES, second.timings.reused)
    }

    @Test fun freshCallsNeverReuse() = runBlocking {
        repeat(2) { server.enqueue(MockResponse().setBody(trace)) }
        val probe = OkHttpProbe(HttpClientFactory.create())
        probe.run(url(), ConnMode.FRESH)
        val second = probe.run(url(), ConnMode.FRESH)
        assertEquals(Reuse.NO, second.timings.reused)
    }

    @Test fun totalTimeIsRecordedAndHandshakeUnavailableWithoutTls() = runBlocking {
        server.enqueue(MockResponse().setBody(trace))
        val raw = OkHttpProbe(HttpClientFactory.create()).run(url(), ConnMode.FRESH)
        assertTrue(raw.timings.totalMs >= 0)
        assertNull(raw.timings.handshakeMs) // plain HTTP mock: no TLS handshake events
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `.\gradlew.bat testOkhttp4DebugUnitTest --tests "com.example.pqcpoc.net.ProbeIntegrationTest"`
Expected: FAIL — `Unresolved reference: HttpClientFactory`

- [ ] **Step 3: Write `HttpClientFactory.kt`**

```kotlin
package com.example.pqcpoc.net

import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

object HttpClientFactory {
    /**
     * Default platform TLS: no custom SSLSocketFactory, TrustManager or HostnameVerifier.
     * Never relax certificate validation here (TC10).
     */
    fun create(): OkHttpClient = OkHttpClient.Builder()
        .retryOnConnectionFailure(false) // one run = one attempt
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()
}
```

- [ ] **Step 4: Write `TimingEventListener.kt`**

```kotlin
package com.example.pqcpoc.net

import com.example.pqcpoc.model.Reuse
import com.example.pqcpoc.model.Timings
import okhttp3.Call
import okhttp3.Connection
import okhttp3.EventListener
import okhttp3.Handshake
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy

/** One instance per call. Measures TLS handshake separately from total request time. */
class TimingEventListener : EventListener() {
    @Volatile private var callStart = 0L
    @Volatile private var callEnd: Long? = null
    @Volatile private var secureStart: Long? = null
    @Volatile private var secureEnd: Long? = null
    @Volatile private var connectStarted = false
    @Volatile private var connectionAcquired = false

    override fun callStart(call: Call) { callStart = System.nanoTime() }
    override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) { connectStarted = true }
    override fun secureConnectStart(call: Call) { secureStart = System.nanoTime() }
    override fun secureConnectEnd(call: Call, handshake: Handshake?) { secureEnd = System.nanoTime() }
    override fun connectionAcquired(call: Call, connection: Connection) { connectionAcquired = true }
    override fun callEnd(call: Call) { callEnd = System.nanoTime() }
    override fun callFailed(call: Call, ioe: IOException) { callEnd = System.nanoTime() }

    fun timings(): Timings {
        val end = callEnd ?: System.nanoTime()
        val s = secureStart
        val e = secureEnd
        val handshakeMs = if (s != null && e != null) (e - s) / 1_000_000 else null
        val reused = when {
            !connectionAcquired -> Reuse.UNKNOWN
            connectStarted -> Reuse.NO
            else -> Reuse.YES
        }
        return Timings(handshakeMs, (end - callStart) / 1_000_000, reused)
    }
}
```

- [ ] **Step 5: Write `TlsProbe.kt`**

```kotlin
package com.example.pqcpoc.net

import com.example.pqcpoc.model.ConnMode
import com.example.pqcpoc.model.Library
import com.example.pqcpoc.model.RawOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

interface TlsProbe {
    val library: Library
    val libraryVersion: String
    suspend fun run(url: String, mode: ConnMode): RawOutcome
}

data class HttpReply(
    val code: Int,
    val protocol: String,
    val body: String?,
    val tlsVersion: String?,
    val cipherSuite: String?,
)

/** Shared FRESH/WARM handling, timing and error capture for probes built on OkHttp. */
abstract class OkHttpBasedProbe(private val baseClient: OkHttpClient) : TlsProbe {
    protected abstract suspend fun execute(client: OkHttpClient, url: String): HttpReply

    override suspend fun run(url: String, mode: ConnMode): RawOutcome = withContext(Dispatchers.IO) {
        if (mode == ConnMode.FRESH) baseClient.connectionPool.evictAll()
        val listener = TimingEventListener()
        // newBuilder() shares the connection pool, so WARM reuse works across runs.
        val client = baseClient.newBuilder().eventListener(listener).build()
        try {
            val reply = execute(client, url)
            RawOutcome(reply.code, reply.protocol, reply.body, reply.tlsVersion, reply.cipherSuite, listener.timings(), null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            RawOutcome(null, null, null, null, null, listener.timings(), e)
        }
    }
}
```

- [ ] **Step 6: Write `OkHttpProbe.kt`**

```kotlin
package com.example.pqcpoc.net

import com.example.pqcpoc.BuildConfig
import com.example.pqcpoc.model.Library
import okhttp3.OkHttpClient
import okhttp3.Request

class OkHttpProbe(baseClient: OkHttpClient) : OkHttpBasedProbe(baseClient) {
    override val library = Library.OKHTTP
    override val libraryVersion = BuildConfig.OKHTTP_VERSION

    override suspend fun execute(client: OkHttpClient, url: String): HttpReply {
        val request = Request.Builder().url(url).get().build()
        return client.newCall(request).execute().use { r ->
            HttpReply(
                code = r.code,
                protocol = r.protocol.toString(),
                body = r.body?.string(), // body is nullable in OkHttp 4, non-null in 5; ?. compiles for both
                tlsVersion = r.handshake?.tlsVersion?.javaName,
                cipherSuite = r.handshake?.cipherSuite?.javaName,
            )
        }
    }
}
```

- [ ] **Step 7: Write `RetrofitProbe.kt`**

```kotlin
package com.example.pqcpoc.net

import com.example.pqcpoc.BuildConfig
import com.example.pqcpoc.model.Library
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.scalars.ScalarsConverterFactory
import retrofit2.http.GET
import retrofit2.http.Url

interface TraceApi {
    @GET suspend fun trace(@Url url: String): Response<String>
}

/** Retrofit has no TLS of its own: it runs on the same OkHttp client and platform provider. */
class RetrofitProbe(baseClient: OkHttpClient) : OkHttpBasedProbe(baseClient) {
    override val library = Library.RETROFIT
    override val libraryVersion = "${BuildConfig.RETROFIT_VERSION} (OkHttp ${BuildConfig.OKHTTP_VERSION})"

    override suspend fun execute(client: OkHttpClient, url: String): HttpReply {
        val baseUrl = url.toHttpUrl().resolve("/")!!
        val api = Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(client)
            .addConverterFactory(ScalarsConverterFactory.create())
            .build()
            .create(TraceApi::class.java)
        val resp = api.trace(url)
        val raw = resp.raw()
        return HttpReply(
            code = resp.code(),
            protocol = raw.protocol.toString(),
            body = resp.body() ?: resp.errorBody()?.string(),
            tlsVersion = raw.handshake?.tlsVersion?.javaName,
            cipherSuite = raw.handshake?.cipherSuite?.javaName,
        )
    }
}
```

- [ ] **Step 8: Run test to verify it passes**

Run: `.\gradlew.bat testOkhttp4DebugUnitTest --tests "com.example.pqcpoc.net.ProbeIntegrationTest"`
Expected: PASS (6 tests)

- [ ] **Step 9: Verify the okhttp5 flavor still compiles**

Run: `.\gradlew.bat compileOkhttp5DebugKotlin`
Expected: `BUILD SUCCESSFUL` (warnings about `?.` on a non-null `body` are fine)

- [ ] **Step 10: Commit**

```powershell
git add app/src/main/java/com/example/pqcpoc/net app/src/testOkhttp4
git commit -m "feat: OkHttp and Retrofit probes with timing listener"
```

---

### Task 10: Table model and table builders

**Files:**
- Create: `app/src/main/java/com/example/pqcpoc/export/Table.kt`
- Create: `app/src/main/java/com/example/pqcpoc/export/Tables.kt`
- Test: `app/src/test/java/com/example/pqcpoc/export/TablesTest.kt`

- [ ] **Step 1: Write the failing test**

```kotlin
package com.example.pqcpoc.export

import com.example.pqcpoc.model.Status
import com.example.pqcpoc.sampleDevice
import com.example.pqcpoc.sampleResult
import com.example.pqcpoc.trace.ErrorDescriber
import org.junit.Assert.*
import org.junit.Test

class TablesTest {
    private fun value(t: Table, field: String) = t.rows.first { it.cells[0] == field }.cells[1]

    @Test fun resultTableHasAllFieldsInOrder() {
        val t = Tables.result(sampleResult(), sampleDevice(), "Wi-Fi \"Office\"")
        assertEquals(listOf("Field", "Value"), t.columns)
        assertEquals(
            listOf(
                "Timestamp / Run", "Device / OS", "Networking / Endpoint", "TLS provider", "Connection mode",
                "Network / Wi-Fi name", "Connection status / HTTP", "TLS version", "Key exchange group",
                "Cipher suite", "Certificate validation", "Handshake / total request", "Session reused",
                "Verification source", "Status", "Raw trace (redacted)",
            ),
            t.rows.map { it.cells[0] },
        )
        assertEquals("1970-01-01 00:00:00 UTC / Run #1", value(t, "Timestamp / Run"))
        assertEquals("X25519MLKEM768", value(t, "Key exchange group"))
        assertEquals("Passed (default, not modified)", value(t, "Certificate validation"))
        assertEquals("80 ms / 200 ms", value(t, "Handshake / total request"))
        assertEquals(1, t.statusColumn)
        assertEquals(Status.HYBRID, t.rows.first { it.cells[0] == "Status" }.status)
    }

    @Test fun unmeasuredValuesShowUnavailable() {
        val t = Tables.result(sampleResult(handshakeMs = null), sampleDevice(), "x")
        assertEquals("Unavailable / 200 ms", value(t, "Handshake / total request"))
    }

    @Test fun failedRunShowsErrorRowAndCertificateFailure() {
        val r = sampleResult(status = Status.FAILED, kex = null, errorMessage = "${ErrorDescriber.CERT_FAILED}: expired")
        val t = Tables.result(r, sampleDevice(), "x")
        assertEquals("Failed / Unavailable", value(t, "Connection status / HTTP"))
        assertTrue(value(t, "Certificate validation").startsWith("Failed"))
        assertEquals("SSLHandshakeException: ${ErrorDescriber.CERT_FAILED}: expired", value(t, "Error"))
        assertEquals("Unavailable", value(t, "Key exchange group"))
    }

    @Test fun networkChangeIsMarked() {
        val t = Tables.result(sampleResult(changed = true), sampleDevice(), "Wi-Fi #1")
        assertEquals("Wi-Fi #1 (network changed during batch)", value(t, "Network / Wi-Fi name"))
    }

    @Test fun historyTableHasOneRowPerRunAndSummary() {
        val t = Tables.history(listOf(sampleResult(runId = 1), sampleResult(runId = 2, changed = true)), sampleDevice()) { "Wi-Fi #1" }
        assertEquals(11, t.columns.size)
        assertEquals(2, t.rows.size)
        assertEquals(6, t.statusColumn)
        assertEquals("Wi-Fi #1 *", t.rows[1].cells[10])
        assertTrue(t.footerLines.any { it.contains("n=2") && it.contains("ok=2/2") })
        assertTrue(t.footerLines.any { it.startsWith("*") })
        assertTrue(t.headerLines[0].contains("Pixel 8"))
    }

    @Test fun csvEscapesCommasQuotesAndNewlines() {
        val t = Table("t", emptyList(), listOf("a", "b"), listOf(TableRow(listOf("x,y", "say \"hi\"\nok"))), null, emptyList())
        assertEquals("a,b\n\"x,y\",\"say \"\"hi\"\"\nok\"\n", t.toCsv())
    }

    @Test fun textOutputAlignsColumnsAndKeepsMultilineCells() {
        val t = Table("Title", listOf("h"), listOf("K", "V"), listOf(TableRow(listOf("key", "a\nbb"))), null, listOf("f"))
        assertEquals("Title\nh\n\nK   | V\n----+---\nkey | a\n    | bb\n\nf\n", t.toText())
    }

    @Test fun wrapSplitsNewlinesAndLongLines() {
        assertEquals(listOf("ab", "cd", "e", ""), wrapCell("abcde\n", 2))
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `.\gradlew.bat testOkhttp4DebugUnitTest --tests "com.example.pqcpoc.export.TablesTest"`
Expected: FAIL — `Unresolved reference: Tables`

- [ ] **Step 3: Write `Table.kt`**

```kotlin
package com.example.pqcpoc.export

import com.example.pqcpoc.model.Status

data class TableRow(val cells: List<String>, val status: Status? = null)

/** A renderable table. If statusColumn and a row's status are set, that cell is coloured. */
data class Table(
    val title: String,
    val headerLines: List<String>,
    val columns: List<String>,
    val rows: List<TableRow>,
    val statusColumn: Int?,
    val footerLines: List<String>,
) {
    fun toText(): String = buildString {
        appendLine(title)
        headerLines.forEach { appendLine(it) }
        appendLine()
        val all = listOf(columns) + rows.map { it.cells }
        val widths = columns.indices.map { c -> all.flatMap { it[c].lines() }.maxOf { it.length } }
        fun appendRow(cells: List<String>) {
            val split = cells.map { it.lines() }
            for (i in 0 until split.maxOf { it.size }) {
                appendLine(split.mapIndexed { c, ls -> ls.getOrElse(i) { "" }.padEnd(widths[c]) }.joinToString(" | ").trimEnd())
            }
        }
        appendRow(columns)
        appendLine(widths.joinToString("-+-") { "-".repeat(it) })
        rows.forEach { appendRow(it.cells) }
        if (footerLines.isNotEmpty()) {
            appendLine()
            footerLines.forEach { appendLine(it) }
        }
    }

    fun toCsv(): String =
        (listOf(columns) + rows.map { it.cells }).joinToString("\n") { r -> r.joinToString(",") { csvEscape(it) } } + "\n"

    private fun csvEscape(s: String) =
        if (s.any { it == ',' || it == '"' || it == '\n' }) "\"" + s.replace("\"", "\"\"") + "\"" else s
}

/** Splits a cell on newlines, then hard-wraps each line at maxChars. Always returns at least one line. */
fun wrapCell(cell: String, maxChars: Int): List<String> =
    cell.split('\n').flatMap { line -> if (line.isEmpty()) listOf("") else line.chunked(maxChars) }
```

- [ ] **Step 4: Write `Tables.kt`**

```kotlin
package com.example.pqcpoc.export

import com.example.pqcpoc.model.DeviceInfo
import com.example.pqcpoc.model.NetworkSnapshot
import com.example.pqcpoc.model.ProbeResult
import com.example.pqcpoc.model.Status
import com.example.pqcpoc.results.Stats
import com.example.pqcpoc.trace.ErrorDescriber
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

object Tables {
    const val NA = "Unavailable"
    private val dateTime = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'UTC'").withZone(ZoneOffset.UTC)
    private val timeOnly = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneOffset.UTC)
    private val HISTORY_COLUMNS = listOf(
        "#", "Time", "Library", "Mode", "TLS", "kex", "Status", "Handshake ms", "Total ms", "Reused", "Network",
    )

    fun result(r: ProbeResult, device: DeviceInfo, networkLabel: String): Table {
        val net = if (r.networkChangedDuringBatch) "$networkLabel (network changed during batch)" else networkLabel
        val connection = if (r.status == Status.FAILED) "Failed / $NA"
        else "Successful / ${r.httpCode ?: NA} ${r.httpProtocol.orEmpty()}".trim()
        val fields = mutableListOf(
            "Timestamp / Run" to "${dateTime.format(Instant.ofEpochMilli(r.timestampUtcMillis))} / Run #${r.runId}",
            "Device / OS" to device.deviceLine,
            "Networking / Endpoint" to "${r.library.label} ${r.libraryVersion} / Cloudflare trace",
            "TLS provider" to device.tlsProvider,
            "Connection mode" to r.mode.name,
            "Network / Wi-Fi name" to net,
            "Connection status / HTTP" to connection,
            "TLS version" to if (r.tlsVersionTrace == null && r.tlsVersionLocal == null) NA
                else "${r.tlsVersionTrace ?: NA} (local: ${r.tlsVersionLocal ?: NA})",
            "Key exchange group" to (r.kex ?: NA),
            "Cipher suite" to (r.cipherSuite ?: NA),
            "Certificate validation" to certificateText(r),
            "Handshake / total request" to "${r.timings.handshakeMs?.let { "$it ms" } ?: NA} / ${r.timings.totalMs} ms",
            "Session reused" to r.timings.reused.label,
            "Verification source" to "Cloudflare trace response: tls, kex",
            "Status" to r.status.label,
        )
        r.errorMessage?.let { fields += "Error" to "${r.errorClass}: $it" }
        fields += "Raw trace (redacted)" to (r.rawTraceRedacted ?: NA)
        return Table(
            title = "PQC Handshake Evidence - ${r.library.label} ${r.mode.name}",
            headerLines = emptyList(),
            columns = listOf("Field", "Value"),
            rows = fields.map { (k, v) -> TableRow(listOf(k, v), if (k == "Status") r.status else null) },
            statusColumn = 1,
            footerLines = emptyList(),
        )
    }

    fun history(results: List<ProbeResult>, device: DeviceInfo, networkLabel: (NetworkSnapshot) -> String): Table {
        val rows = results.map { r ->
            TableRow(
                listOf(
                    r.runId.toString(),
                    timeOnly.format(Instant.ofEpochMilli(r.timestampUtcMillis)),
                    r.library.label,
                    r.mode.name,
                    r.tlsVersionTrace ?: NA,
                    r.kex ?: NA,
                    r.status.label,
                    r.timings.handshakeMs?.toString() ?: NA,
                    r.timings.totalMs.toString(),
                    r.timings.reused.label,
                    networkLabel(r.network) + if (r.networkChangedDuringBatch) " *" else "",
                ),
                r.status,
            )
        }
        val summary = Stats.summarize(results).map { g ->
            "${g.library.label} ${g.mode.name} | ${networkLabel(g.network)} | n=${g.count} ok=${g.ok}/${g.count}" +
                " | avg=${fmt(g.avgMs)} ms | median=${fmt(g.medianMs)} ms | kex=${g.kexValues.joinToString("/").ifEmpty { NA }}"
        }
        val footer = buildList {
            if (summary.isNotEmpty()) {
                add("Summary per library / mode / network (timings over successful runs):")
                addAll(summary)
            }
            if (results.any { it.networkChangedDuringBatch }) add("* network changed during batch")
        }
        return Table(
            title = "PQC Handshake History",
            headerLines = listOf(
                "Device: ${device.deviceLine}",
                "TLS provider: ${device.tlsProvider}",
                "OkHttp ${device.okHttpVersion} / Retrofit ${device.retrofitVersion}",
            ),
            columns = HISTORY_COLUMNS,
            rows = rows,
            statusColumn = 6,
            footerLines = footer,
        )
    }

    private fun certificateText(r: ProbeResult) = when {
        r.status != Status.FAILED -> "Passed (default, not modified)"
        r.errorMessage?.startsWith(ErrorDescriber.CERT_FAILED) == true -> "Failed (default validation rejected the certificate)"
        else -> "$NA (connection failed)"
    }

    private fun fmt(v: Double?) = v?.let { String.format(Locale.US, "%.1f", it) } ?: NA
}
```

- [ ] **Step 5: Run test to verify it passes**

Run: `.\gradlew.bat testOkhttp4DebugUnitTest --tests "com.example.pqcpoc.export.TablesTest"`
Expected: PASS (8 tests)

- [ ] **Step 6: Commit**

```powershell
git add app/src/main/java/com/example/pqcpoc/export app/src/test/java/com/example/pqcpoc/export
git commit -m "feat: result and history tables with text/CSV output"
```

---

### Task 11: Device and network info (Android)

**Files:**
- Create: `app/src/main/java/com/example/pqcpoc/device/DeviceInfoCollector.kt`
- Create: `app/src/main/java/com/example/pqcpoc/device/NetworkInfoProvider.kt`

These use Android framework APIs and are verified on device in Task 14.

- [ ] **Step 1: Write `DeviceInfoCollector.kt`**

```kotlin
package com.example.pqcpoc.device

import android.os.Build
import com.example.pqcpoc.BuildConfig
import com.example.pqcpoc.model.DeviceInfo
import java.security.Security
import javax.net.ssl.SSLContext

object DeviceInfoCollector {
    fun collect(): DeviceInfo {
        val active = runCatching { SSLContext.getDefault().provider }.getOrNull()
        return DeviceInfo(
            manufacturer = Build.MANUFACTURER,
            model = Build.MODEL,
            osRelease = Build.VERSION.RELEASE,
            sdkInt = Build.VERSION.SDK_INT,
            okHttpVersion = BuildConfig.OKHTTP_VERSION,
            retrofitVersion = BuildConfig.RETROFIT_VERSION,
            tlsProvider = active?.let { "${it.name} - ${it.info}" } ?: "Unavailable",
            allProviders = Security.getProviders().map { "${it.name}: ${it.info}" },
        )
    }
}
```

- [ ] **Step 2: Write `NetworkInfoProvider.kt`**

```kotlin
package com.example.pqcpoc.device

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.telephony.TelephonyManager
import com.example.pqcpoc.model.NetworkSnapshot
import com.example.pqcpoc.model.NetworkType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Tracks the default network. Wi-Fi SSID needs ACCESS_FINE_LOCATION + location services on;
 * without them the name is null and the UI offers a manual label.
 */
class NetworkInfoProvider(private val context: Context) {
    private val cm = context.getSystemService(ConnectivityManager::class.java)
    private val _snapshot = MutableStateFlow(NetworkSnapshot(NetworkType.NONE, null, false))
    val snapshot: StateFlow<NetworkSnapshot> = _snapshot.asStateFlow()
    private var callback: ConnectivityManager.NetworkCallback? = null

    fun start() {
        if (callback != null) return
        val cb = makeCallback()
        cm.registerDefaultNetworkCallback(cb)
        callback = cb
    }

    fun stop() {
        callback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        callback = null
    }

    /** Call after the location permission changes or location services are switched on. */
    fun restart() { stop(); start() }

    private fun makeCallback(): ConnectivityManager.NetworkCallback =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            object : ConnectivityManager.NetworkCallback(ConnectivityManager.NetworkCallback.FLAG_INCLUDE_LOCATION_INFO) {
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = update(caps)
                override fun onLost(network: Network) = lost()
            }
        } else {
            object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = update(caps)
                override fun onLost(network: Network) = lost()
            }
        }

    private fun lost() { _snapshot.value = NetworkSnapshot(NetworkType.NONE, null, false) }

    private fun update(caps: NetworkCapabilities) {
        val vpnOrProxy = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) || cm.defaultProxy != null
        val type = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetworkType.WIFI
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetworkType.MOBILE
            else -> NetworkType.OTHER
        }
        val name = when (type) {
            NetworkType.WIFI -> wifiSsid(caps)
            NetworkType.MOBILE -> context.getSystemService(TelephonyManager::class.java)
                ?.networkOperatorName?.takeIf { it.isNotBlank() }
            else -> null
        }
        _snapshot.value = NetworkSnapshot(type, name, vpnOrProxy)
    }

    private fun wifiSsid(caps: NetworkCapabilities): String? {
        val raw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (caps.transportInfo as? WifiInfo)?.ssid
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(WifiManager::class.java)?.connectionInfo?.ssid
        }
        return raw?.removeSurrounding("\"")?.takeUnless { it.isBlank() || it == WifiManager.UNKNOWN_SSID }
    }
}
```

- [ ] **Step 3: Verify it compiles**

Run: `.\gradlew.bat compileOkhttp4DebugKotlin`
Expected: `BUILD SUCCESSFUL`

- [ ] **Step 4: Commit**

```powershell
git add app/src/main/java/com/example/pqcpoc/device
git commit -m "feat: device info and network/Wi-Fi tracking"
```

---

### Task 12: Table image renderer and evidence exporter (Android)

**Files:**
- Create: `app/src/main/java/com/example/pqcpoc/export/StatusColors.kt`
- Create: `app/src/main/java/com/example/pqcpoc/export/TableImageRenderer.kt`
- Create: `app/src/main/java/com/example/pqcpoc/export/EvidenceExporter.kt`

- [ ] **Step 1: Write `StatusColors.kt`**

```kotlin
package com.example.pqcpoc.export

import com.example.pqcpoc.model.Status

object StatusColors {
    const val HEADER = 0xFFEEEEEE.toInt()

    fun argb(s: Status): Int = when (s) {
        Status.HYBRID -> 0xFFC8E6C9.toInt()     // green
        Status.CLASSICAL -> 0xFFFFF59D.toInt()  // yellow
        Status.FAILED -> 0xFFFFCDD2.toInt()     // red
        Status.UNVERIFIED -> 0xFFE0E0E0.toInt() // grey
    }
}
```

- [ ] **Step 2: Write `TableImageRenderer.kt`**

```kotlin
package com.example.pqcpoc.export

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface

/** Draws a Table onto a Bitmap. Size depends only on content, not on the phone's screen. */
object TableImageRenderer {
    private const val MAX_CELL_CHARS = 64

    fun render(table: Table): Bitmap {
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.MONOSPACE; textSize = 26f; color = Color.BLACK
        }
        val bold = Paint(text).apply { typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) }
        val grid = Paint().apply { color = Color.DKGRAY; strokeWidth = 2f; style = Paint.Style.STROKE }
        val fill = Paint().apply { style = Paint.Style.FILL }
        val charW = text.measureText("M")
        val lineH = text.fontSpacing
        val margin = 32f
        val padX = 12f
        val padY = 8f

        val header = table.columns.map { wrapCell(it, MAX_CELL_CHARS) }
        val body = table.rows.map { row -> row.cells.map { wrapCell(it, MAX_CELL_CHARS) } }
        val colWidths = table.columns.indices.map { c ->
            val maxChars = (listOf(header[c]) + body.map { it[c] }).flatten().maxOf { it.length }
            maxChars * charW + 2 * padX
        }
        fun rowHeight(cells: List<List<String>>) = cells.maxOf { it.size } * lineH + 2 * padY
        val headerH = rowHeight(header)
        val bodyHs = body.map { rowHeight(it) }
        val topLines = listOf(table.title) + table.headerLines
        val bottomLines = table.footerLines
        val textW = (topLines + bottomLines).maxOfOrNull { it.length * charW } ?: 0f
        val width = (maxOf(colWidths.sum(), textW) + 2 * margin).toInt()
        val height = (2 * margin + (topLines.size + bottomLines.size) * lineH + 2 * padY + headerH + bodyHs.sum()).toInt()

        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)
        var y = margin

        topLines.forEachIndexed { i, line ->
            y += lineH
            canvas.drawText(line, margin, y - text.descent(), if (i == 0) bold else text)
        }
        y += padY

        fun drawRow(cells: List<List<String>>, h: Float, paint: Paint, background: Int, highlight: Pair<Int, Int>?) {
            var x = margin
            cells.forEachIndexed { c, lines ->
                val w = colWidths[c]
                fill.color = if (highlight != null && highlight.first == c) highlight.second else background
                canvas.drawRect(x, y, x + w, y + h, fill)
                canvas.drawRect(x, y, x + w, y + h, grid)
                lines.forEachIndexed { i, line ->
                    canvas.drawText(line, x + padX, y + padY + (i + 1) * lineH - text.descent(), paint)
                }
                x += w
            }
            y += h
        }

        drawRow(header, headerH, bold, StatusColors.HEADER, null)
        table.rows.forEachIndexed { i, row ->
            val status = row.status
            val col = table.statusColumn
            val highlight = if (col != null && status != null) col to StatusColors.argb(status) else null
            drawRow(body[i], bodyHs[i], text, Color.WHITE, highlight)
        }

        y += padY
        bottomLines.forEach { line ->
            y += lineH
            canvas.drawText(line, margin, y - text.descent(), text)
        }
        return bmp
    }
}
```

- [ ] **Step 3: Write `EvidenceExporter.kt`**

```kotlin
package com.example.pqcpoc.export

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore

/** Saves evidence through MediaStore (no storage permission on Android 10+). */
class EvidenceExporter(private val context: Context) {
    private val resolver get() = context.contentResolver

    fun savePng(bitmap: Bitmap, fileName: String): Uri =
        insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, fileName, "image/png", Environment.DIRECTORY_PICTURES) { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }

    fun saveText(text: String, fileName: String, mime: String): Uri =
        insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, fileName, mime, Environment.DIRECTORY_DOWNLOADS) { out ->
            out.write(text.toByteArray(Charsets.UTF_8))
        }

    fun share(uri: Uri, mime: String) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, "Share PQC evidence").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun copy(label: String, text: String) {
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, text))
    }

    private fun insert(
        collection: Uri, fileName: String, mime: String, baseDir: String, write: (java.io.OutputStream) -> Unit,
    ): Uri {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$baseDir/PQC-POC")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: error("MediaStore insert failed for $fileName")
        resolver.openOutputStream(uri)?.use(write) ?: error("Cannot open $fileName for writing")
        values.clear()
        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        return uri
    }
}
```

- [ ] **Step 4: Verify it compiles**

Run: `.\gradlew.bat compileOkhttp4DebugKotlin`
Expected: `BUILD SUCCESSFUL`

- [ ] **Step 5: Commit**

```powershell
git add app/src/main/java/com/example/pqcpoc/export
git commit -m "feat: table image renderer and MediaStore exporter"
```

---

### Task 13: ViewModel

**Files:**
- Create: `app/src/main/java/com/example/pqcpoc/ui/DiagnosticsViewModel.kt`

- [ ] **Step 1: Write the ViewModel**

```kotlin
package com.example.pqcpoc.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.pqcpoc.device.DeviceInfoCollector
import com.example.pqcpoc.device.NetworkInfoProvider
import com.example.pqcpoc.export.EvidenceExporter
import com.example.pqcpoc.export.TableImageRenderer
import com.example.pqcpoc.export.Tables
import com.example.pqcpoc.model.*
import com.example.pqcpoc.net.HttpClientFactory
import com.example.pqcpoc.net.OkHttpProbe
import com.example.pqcpoc.net.RetrofitProbe
import com.example.pqcpoc.net.TlsProbe
import com.example.pqcpoc.results.ResultLog
import com.example.pqcpoc.trace.NetworkLabeler
import com.example.pqcpoc.trace.ResultBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

data class UiState(
    val device: DeviceInfo,
    val network: NetworkSnapshot = NetworkSnapshot(NetworkType.NONE, null, false),
    val url: String = DiagnosticsViewModel.DEFAULT_URL,
    val library: Library = Library.OKHTTP,
    val mode: ConnMode = ConnMode.FRESH,
    val running: Boolean = false,
    val progress: String? = null,
    val latest: ProbeResult? = null,
    val history: List<ProbeResult> = emptyList(),
    val userNetworkLabel: String = "",
    val includeWifiNameInExports: Boolean = true,
    val message: String? = null,
)

class DiagnosticsViewModel(app: Application) : AndroidViewModel(app) {
    companion object {
        const val DEFAULT_URL = "https://www.cloudflare.com/cdn-cgi/trace"
        const val BATCH_SIZE = 10
        private val STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC)
    }

    private val networkInfo = NetworkInfoProvider(app)
    private val exporter = EvidenceExporter(app)
    private val displayLabeler = NetworkLabeler()
    private val exportLabeler = NetworkLabeler() // keeps Wi-Fi #N numbering stable for the session
    private val log = ResultLog()
    private val baseClient = HttpClientFactory.create()
    private val probes: Map<Library, TlsProbe> = mapOf(
        Library.OKHTTP to OkHttpProbe(baseClient),
        Library.RETROFIT to RetrofitProbe(baseClient),
    )
    private val _state = MutableStateFlow(UiState(device = DeviceInfoCollector.collect()))
    val state: StateFlow<UiState> = _state.asStateFlow()
    private var job: Job? = null

    init {
        networkInfo.start()
        viewModelScope.launch { networkInfo.snapshot.collect { snap -> _state.update { it.copy(network = snap) } } }
    }

    override fun onCleared() = networkInfo.stop()

    fun displayLabel(n: NetworkSnapshot): String = displayLabeler.label(n, includeName = true)

    fun setUrl(v: String) = _state.update { it.copy(url = v) }
    fun setLibrary(v: Library) = _state.update { it.copy(library = v) }
    fun setMode(v: ConnMode) = _state.update { it.copy(mode = v) }
    fun setUserNetworkLabel(v: String) = _state.update { it.copy(userNetworkLabel = v) }
    fun setIncludeWifiName(v: Boolean) = _state.update { it.copy(includeWifiNameInExports = v) }
    fun dismissMessage() = _state.update { it.copy(message = null) }
    fun refreshNetwork() = networkInfo.restart()

    fun runOnce() = run(1)
    fun runBatch() = run(BATCH_SIZE)
    fun cancel() { job?.cancel() }

    fun clearHistory() {
        log.clear()
        _state.update { it.copy(latest = null, history = emptyList()) }
    }

    private fun currentNetwork(): NetworkSnapshot {
        val s = _state.value
        val n = s.network
        return if (n.type == NetworkType.WIFI && n.name == null && s.userNetworkLabel.isNotBlank()) {
            n.copy(name = s.userNetworkLabel.trim())
        } else n
    }

    private fun run(times: Int) {
        if (job?.isActive == true) return
        val s = _state.value
        val probe = probes.getValue(s.library)
        job = viewModelScope.launch {
            _state.update { it.copy(running = true) }
            var batchNetworkKey: String? = null
            try {
                for (i in 1..times) {
                    _state.update { it.copy(progress = "Run $i of $times") }
                    val net = currentNetwork()
                    val changed = batchNetworkKey != null && batchNetworkKey != net.key
                    if (batchNetworkKey == null) batchNetworkKey = net.key
                    val raw = probe.run(s.url.trim(), s.mode)
                    val result = ResultBuilder.build(
                        log.nextRunId(), System.currentTimeMillis(), probe.library, probe.libraryVersion, s.mode, net, raw,
                    ).copy(networkChangedDuringBatch = changed)
                    log.add(result)
                    _state.update { it.copy(latest = result, history = log.all()) }
                }
            } finally {
                _state.update { it.copy(running = false, progress = null) }
            }
        }
    }

    // ---- Exports ----

    private fun exportLabel(n: NetworkSnapshot) = exportLabeler.label(n, _state.value.includeWifiNameInExports)
    private fun stamp(): String = STAMP.format(Instant.now())

    fun saveResultImage(share: Boolean = false) = export {
        val s = _state.value
        val r = s.latest ?: return@export "Run a test first"
        val table = Tables.result(r, s.device, exportLabel(r.network))
        val base = "pqc_result_${r.library.label}_API${s.device.sdkInt}_${r.mode.name}_${stamp()}"
        val png = exporter.savePng(TableImageRenderer.render(table), "$base.png")
        exporter.saveText(table.toText(), "$base.txt", "text/plain")
        if (share) exporter.share(png, "image/png")
        "Saved $base.png to Pictures/PQC-POC"
    }

    fun copyResultText() {
        val s = _state.value
        val r = s.latest ?: return
        exporter.copy("PQC result", Tables.result(r, s.device, exportLabel(r.network)).toText())
        _state.update { it.copy(message = "Result copied to clipboard") }
    }

    fun saveHistoryImage() = export {
        val s = _state.value
        if (s.history.isEmpty()) return@export "No runs yet"
        val table = Tables.history(s.history, s.device) { exportLabel(it) }
        val base = "pqc_history_API${s.device.sdkInt}_${stamp()}"
        exporter.savePng(TableImageRenderer.render(table), "$base.png")
        exporter.saveText(table.toCsv(), "$base.csv", "text/csv")
        "Saved $base.png to Pictures/PQC-POC and $base.csv to Download/PQC-POC"
    }

    fun exportCsv() = export {
        val s = _state.value
        if (s.history.isEmpty()) return@export "No runs yet"
        val table = Tables.history(s.history, s.device) { exportLabel(it) }
        val base = "pqc_history_API${s.device.sdkInt}_${stamp()}"
        val uri = exporter.saveText(table.toCsv(), "$base.csv", "text/csv")
        exporter.share(uri, "text/csv")
        "Saved $base.csv to Download/PQC-POC"
    }

    private fun export(block: () -> String) {
        viewModelScope.launch(Dispatchers.IO) {
            val msg = try { block() } catch (e: Exception) { "Export failed: ${e.message}" }
            _state.update { it.copy(message = msg) }
        }
    }
}
```

- [ ] **Step 2: Verify it compiles**

Run: `.\gradlew.bat compileOkhttp4DebugKotlin`
Expected: `BUILD SUCCESSFUL`

- [ ] **Step 3: Commit**

```powershell
git add app/src/main/java/com/example/pqcpoc/ui/DiagnosticsViewModel.kt
git commit -m "feat: diagnostics view model with runs, batches and exports"
```

---

### Task 14: Compose UI and first device run

**Files:**
- Create: `app/src/main/java/com/example/pqcpoc/ui/TableView.kt`
- Create: `app/src/main/java/com/example/pqcpoc/ui/MainScreen.kt`
- Modify (replace): `app/src/main/java/com/example/pqcpoc/MainActivity.kt`

- [ ] **Step 1: Write `TableView.kt`**

```kotlin
package com.example.pqcpoc.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.pqcpoc.export.StatusColors
import com.example.pqcpoc.export.Table

@Composable
fun TableView(table: Table) {
    val widths = table.columns.indices.map { c ->
        val chars = (listOf(table.columns[c]) + table.rows.map { it.cells[c] }).flatMap { it.lines() }.maxOf { it.length }
        (chars.coerceIn(4, 48) * 7.5f + 12f).dp
    }
    Column(Modifier.horizontalScroll(rememberScrollState())) {
        table.headerLines.forEach { MonoText(it) }
        CellsRow(table.columns, widths, bold = true, background = Color(StatusColors.HEADER), highlight = null)
        table.rows.forEach { row ->
            val col = table.statusColumn
            val status = row.status
            val highlight = if (col != null && status != null) col to Color(StatusColors.argb(status)) else null
            CellsRow(row.cells, widths, bold = false, background = Color.White, highlight = highlight)
        }
        table.footerLines.forEach { MonoText(it) }
    }
}

@Composable
fun MonoText(text: String) = Text(text, fontFamily = FontFamily.Monospace, fontSize = 12.sp)

@Composable
private fun CellsRow(cells: List<String>, widths: List<Dp>, bold: Boolean, background: Color, highlight: Pair<Int, Color>?) {
    Row(Modifier.height(IntrinsicSize.Min)) {
        cells.forEachIndexed { c, text ->
            Text(
                text,
                modifier = Modifier
                    .width(widths[c])
                    .fillMaxHeight()
                    .background(if (highlight?.first == c) highlight.second else background)
                    .border(0.5.dp, Color.Gray)
                    .padding(6.dp),
                color = Color.Black,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
            )
        }
    }
}
```

- [ ] **Step 2: Write `MainScreen.kt`**

```kotlin
package com.example.pqcpoc.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.pqcpoc.export.Table
import com.example.pqcpoc.export.Tables
import com.example.pqcpoc.model.ConnMode
import com.example.pqcpoc.model.Library
import com.example.pqcpoc.model.NetworkType

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MainScreen(vm: DiagnosticsViewModel = viewModel()) {
    val s by vm.state.collectAsState()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        vm.refreshNetwork()
    }
    val hasLocation = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED

    LaunchedEffect(s.message) {
        s.message?.let { snackbar.showSnackbar(it); vm.dismissMessage() }
    }

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("PQC Handshake POC", style = MaterialTheme.typography.headlineSmall)

            if (s.network.vpnOrProxy) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Text(
                        "VPN or proxy detected. Results may reflect the proxy's TLS, not this app's direct " +
                            "connection. Turn it off for valid evidence.",
                        Modifier.padding(12.dp),
                    )
                }
            }

            // 1. Device & environment
            var expanded by rememberSaveable { mutableStateOf(false) }
            SectionCard("1. Device & environment") {
                MonoText(s.device.deviceLine)
                MonoText("OkHttp ${s.device.okHttpVersion} · Retrofit ${s.device.retrofitVersion}")
                MonoText("TLS provider: ${s.device.tlsProvider}")
                MonoText("Network: ${vm.displayLabel(s.network)}")
                TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) "Hide security providers" else "Show all security providers")
                }
                if (expanded) s.device.allProviders.forEach { MonoText(it) }
            }

            // Wi-Fi name help
            if (s.network.type == NetworkType.WIFI && s.network.name == null) {
                SectionCard("Wi-Fi name unavailable") {
                    if (!hasLocation) {
                        Text("Android only shares the Wi-Fi name with apps that have location permission. It is used only to label test results.")
                        Button(onClick = { permissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION) }) {
                            Text("Allow Wi-Fi name")
                        }
                    } else {
                        Text("Turn on Location in system settings, then tap Refresh. Or type a label below.")
                        OutlinedButton(onClick = vm::refreshNetwork) { Text("Refresh") }
                    }
                    OutlinedTextField(
                        value = s.userNetworkLabel,
                        onValueChange = vm::setUserNetworkLabel,
                        label = { Text("Network label (e.g. Office Wi-Fi)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            // 2. Test setup
            SectionCard("2. Test setup") {
                OutlinedTextField(
                    value = s.url, onValueChange = vm::setUrl, label = { Text("URL") },
                    singleLine = true, enabled = !s.running, modifier = Modifier.fillMaxWidth(),
                )
                ChoiceRow("Library", Library.entries, s.library, { it.label }, vm::setLibrary, !s.running)
                ChoiceRow("Mode", ConnMode.entries, s.mode, { if (it == ConnMode.FRESH) "Fresh" else "Warm" }, vm::setMode, !s.running)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = vm::runOnce, enabled = !s.running) { Text("Run Test") }
                    Button(onClick = vm::runBatch, enabled = !s.running) { Text("Run ×${DiagnosticsViewModel.BATCH_SIZE}") }
                    OutlinedButton(onClick = vm::cancel, enabled = s.running) { Text("Cancel") }
                }
                s.progress?.let { Text(it) }
            }

            // 3. Latest result
            s.latest?.let { r ->
                SectionCard("3. Latest result") {
                    TableView(Tables.result(r, s.device, vm.displayLabel(r.network)))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { vm.saveResultImage() }) { Text("Save table image") }
                        OutlinedButton(onClick = { vm.saveResultImage(share = true) }) { Text("Share") }
                        OutlinedButton(onClick = vm::copyResultText) { Text("Copy as text") }
                    }
                }
            }

            // 4. History & stats
            if (s.history.isNotEmpty()) {
                val history: Table = Tables.history(s.history, s.device) { vm.displayLabel(it) }
                SectionCard("4. History & stats") {
                    TableView(history)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = vm::saveHistoryImage) { Text("Save history image") }
                        OutlinedButton(onClick = vm::exportCsv) { Text("Export CSV") }
                        OutlinedButton(onClick = vm::clearHistory, enabled = !s.running) { Text("Clear") }
                    }
                }
            }

            // Settings
            SectionCard("Settings") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = s.includeWifiNameInExports, onCheckedChange = vm::setIncludeWifiName)
                    Spacer(Modifier.width(8.dp))
                    Text("Include Wi-Fi name in exported images/CSV (off = Wi-Fi #1, #2 …)")
                }
            }
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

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

- [ ] **Step 3: Replace `MainActivity.kt`**

```kotlin
package com.example.pqcpoc

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import com.example.pqcpoc.ui.MainScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { MainScreen() } }
    }
}
```

- [ ] **Step 4: Build and run all unit tests**

Run: `.\gradlew.bat test assembleOkhttp4Debug assembleOkhttp5Debug`
Expected: `BUILD SUCCESSFUL`, all unit tests pass for both flavors

- [ ] **Step 5: First run on the Android 17 device**

Connect the phone with USB debugging on, then:

Run: `.\gradlew.bat installOkhttp4Debug`
Expected: `Installed on 1 device.`

On the phone, open **PQC POC** and check:
1. Device section shows manufacturer/model, Android version, OkHttp 4.12.0, Retrofit 3.0.0, and a TLS provider (expected `AndroidOpenSSL`, i.e. Conscrypt).
2. Network shows `Wi-Fi "<your network>"` after tapping **Allow Wi-Fi name**, or the label field if denied.
3. **Run Test** → result table appears with HTTP 200, `TLS version` = TLSv1.3, a `Key exchange group` value, and a coloured Status cell.
4. **Run ×10** → 10 history rows, footer shows n=10.
5. **Save table image** → snackbar "Saved … to Pictures/PQC-POC"; open the Photos/Files app and confirm the PNG shows the full table.
6. **Export CSV** → share sheet opens with the CSV.
7. Switch Wi-Fi network, run again → the Network column changes.

Record the exact `kex` string Cloudflare returns. If it is not `X25519MLKEM768` or one of the classical names in `KexClassifier`, add it to the right set in `KexClassifier.kt` plus a test case in `KexClassifierTest.kt` before continuing.

- [ ] **Step 6: Commit**

```powershell
git add app/src/main/java/com/example/pqcpoc
git commit -m "feat: diagnostics screen"
```

---

### Task 15: Certificate validation test on device (TC10)

**Files:**
- Create: `app/src/androidTest/java/com/example/pqcpoc/CertificateValidationTest.kt`

- [ ] **Step 1: Write the instrumented test**

```kotlin
package com.example.pqcpoc

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.pqcpoc.model.*
import com.example.pqcpoc.net.HttpClientFactory
import com.example.pqcpoc.net.OkHttpProbe
import com.example.pqcpoc.net.RetrofitProbe
import com.example.pqcpoc.trace.ErrorDescriber
import com.example.pqcpoc.trace.ResultBuilder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** TC10: default certificate validation must stay enabled. Needs internet on the device. */
@RunWith(AndroidJUnit4::class)
class CertificateValidationTest {
    private val net = NetworkSnapshot(NetworkType.OTHER, null, false)

    private fun assertRejected(raw: RawOutcome) {
        val r = ResultBuilder.build(1, 0, Library.OKHTTP, "test", ConnMode.FRESH, net, raw)
        assertEquals(Status.FAILED, r.status)
        assertTrue(r.errorMessage, r.errorMessage!!.startsWith(ErrorDescriber.CERT_FAILED))
    }

    @Test fun okHttpRejectsExpiredCertificate() = runBlocking {
        assertRejected(OkHttpProbe(HttpClientFactory.create()).run("https://expired.badssl.com/", ConnMode.FRESH))
    }

    @Test fun retrofitRejectsWrongHostCertificate() = runBlocking {
        assertRejected(RetrofitProbe(HttpClientFactory.create()).run("https://wrong.host.badssl.com/", ConnMode.FRESH))
    }
}
```

- [ ] **Step 2: Run it on the connected device**

Run: `.\gradlew.bat connectedOkhttp4DebugAndroidTest`
Expected: `BUILD SUCCESSFUL`, 2 tests passed

If a test fails because the error is a plain `SSLHandshakeException` with no certificate cause, read the actual message in the test report (`app/build/reports/androidTests/connected/`) and extend `ErrorDescriber.isCertificateFailure` with the exception type found there, plus a unit test in `ErrorDescriberTest`.

- [ ] **Step 3: Commit**

```powershell
git add app/src/androidTest
git commit -m "test: certificate validation stays enabled (TC10)"
```

---

### Task 16: Collect evidence on both devices

No code. This produces the assignment deliverables.

- [ ] **Step 1: Build both APKs**

Run: `.\gradlew.bat assembleOkhttp4Debug assembleOkhttp5Debug`
APKs: `app/build/outputs/apk/okhttp4/debug/` and `app/build/outputs/apk/okhttp5/debug/`

- [ ] **Step 2: On each device (Android 17, then the older device)**

1. Install both APKs (`.\gradlew.bat installOkhttp4Debug installOkhttp5Debug`). They appear as two apps.
2. Turn off VPN/proxy; the warning banner must not show.
3. In each app, for **OkHttp** and **Retrofit**, in **Fresh** and **Warm** mode: tap **Run ×10**.
4. Optional: switch to another Wi-Fi network or mobile data and repeat one configuration.
5. For each configuration, tap **Save table image** on a representative run.
6. Tap **Save history image** and **Export CSV**.
7. Copy the files off the phone (`Pictures/PQC-POC`, `Download/PQC-POC`).

- [ ] **Step 3: TC04 classical evidence**

If the older device shows `Classical fallback`, that is TC04. If both devices show hybrid, record "classical not reproducible with the default stack" and run on your PC:

```powershell
curl.exe --curves X25519 https://www.cloudflare.com/cdn-cgi/trace
```

Expected: output contains `kex=X25519` (the server accepts classical clients). If your curl build rejects `--curves`, note that and skip.

- [ ] **Step 4: Optional Wireshark check**

1. Windows **Settings → Network → Mobile hotspot** on; connect the phone to it.
2. Wireshark: capture on the hotspot adapter.
3. App: one **Fresh** run.
4. Filter: `tls.handshake.type == 2`
5. Server Hello → Extensions → key_share → Group = `0x11ec` (4588). Screenshot it.

- [ ] **Step 5: Fill in the assignment**

Using the CSVs and images, complete the assignment's results matrix (section 9) and performance table (section 8): device/OS, library/version, TLS version and group, success/failure, and the proposed production change (e.g. "none — platform Conscrypt negotiates hybrid on Android 17"; "older Android negotiates X25519 — evaluate bundled Conscrypt or Cronet in Phase 2").

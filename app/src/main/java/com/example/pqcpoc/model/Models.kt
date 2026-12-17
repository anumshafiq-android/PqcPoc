package com.example.pqcpoc.model

enum class ConnMode { FRESH, WARM }

enum class Library(val label: String) {
    OKHTTP("OkHttp"),
    OKHTTP_PQC("OkHttp, PQC requested"),
    RETROFIT("Retrofit"),
    RETROFIT_PQC("Retrofit, PQC requested"),
    URLCONNECTION("HttpsURLConnection"),
    URLCONNECTION_PQC("HttpsURLConnection, PQC requested"),
    CONSCRYPT("OkHttp + Conscrypt"),
    PLAY_SERVICES("OkHttp + Play services TLS"),
    PLAY_SERVICES_PQC("OkHttp + Play services TLS, PQC requested"),
    CRONET_PLAY("Cronet (Play services)"),
    CRONET_EMBEDDED("Cronet (embedded)"),
}

enum class Status(val label: String) {
    HYBRID("Hybrid PQC negotiated"),
    CLASSICAL("Classical fallback"),
    FAILED("Connection failed"),
    UNVERIFIED("Unverified"),
}

enum class Reuse(val label: String) { YES("Yes"), NO("No"), UNKNOWN("Unknown") }

enum class NetworkType { WIFI, MOBILE, OTHER, NONE }

/** name = Wi-Fi SSID, carrier name, or user-typed label; null when unknown. */
data class NetworkSnapshot(
    val type: NetworkType,
    val name: String?,
    val vpnOrProxy: Boolean,
    /** True when [name] is the user's typed label, not a system-reported SSID. Not part of [key]. */
    val userLabel: Boolean = false,
) {
    val key: String get() = "$type:${name ?: "?"}${if (vpnOrProxy) "+VPN" else ""}"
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
    /** TLS provider this run used, e.g. "AndroidOpenSSL - …" or "Conscrypt 2.10.0 (bundled)". */
    val tlsProvider: String? = null,
    /** Key-exchange group reported by the phone's TLS stack; only bundled Conscrypt can report it. */
    val kexLocal: String? = null,
    /** Class of the socket the request ran on, e.g. "com.android.org.conscrypt.Java8EngineSocket"; shows which TLS stack ran. */
    val socketClass: String? = null,
)

data class ProbeResult(
    val runId: Int,
    val timestampUtcMillis: Long,
    val library: Library,
    val libraryVersion: String,
    val mode: ConnMode,
    val url: String,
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
    val tlsProvider: String? = null,
    /** Corroboration only: status is decided from Cloudflare's kex, never from this. */
    val kexLocal: String? = null,
    val socketClass: String? = null,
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
    val bundledConscryptVersion: String? = null,
    /** Google Play services versionName; null when Play services is not installed. */
    val playServicesVersion: String? = null,
) {
    val deviceLine: String get() = "$manufacturer $model / Android $osRelease (API $sdkInt)"
}

package com.example.pqcpoc.model

enum class ConnMode { FRESH, WARM }

enum class Library(val label: String) { OKHTTP("OkHttp"), RETROFIT("Retrofit") }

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
) {
    val deviceLine: String get() = "$manufacturer $model / Android $osRelease (API $sdkInt)"
}

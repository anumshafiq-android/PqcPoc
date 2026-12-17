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
    url: String = "https://www.cloudflare.com/cdn-cgi/trace",
    tlsProvider: String? = null,
    kexLocal: String? = null,
    socketClass: String? = null,
) = ProbeResult(
    runId = runId,
    timestampUtcMillis = 0L,
    library = library,
    libraryVersion = "4.12.0",
    mode = mode,
    url = url,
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
    tlsProvider = tlsProvider,
    kexLocal = kexLocal,
    socketClass = socketClass,
)

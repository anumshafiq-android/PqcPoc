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

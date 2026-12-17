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

    /** Bundled Conscrypt version read at runtime from the jar's properties (no native load); if that fails, the build-declared version, marked as declared. */
    fun bundledConscryptVersion(): String =
        runCatching { Conscrypt.version()?.let { "${it.major()}.${it.minor()}.${it.patch()}" } }.getOrNull()
            ?: "${BuildConfig.CONSCRYPT_VERSION} (declared)"
}

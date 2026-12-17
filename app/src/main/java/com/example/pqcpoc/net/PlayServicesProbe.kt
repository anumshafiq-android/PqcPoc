package com.example.pqcpoc.net

import com.example.pqcpoc.model.Library
import okhttp3.OkHttp
import okhttp3.OkHttpClient
import java.security.Provider
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager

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
    private val trust: X509TrustManager = TlsProviders.platformDefaultTrustManager(),
    providerSource: () -> Provider,
) : OkHttpBasedProbe(baseClient) {
    private val provider = lazy(providerSource) // a failed install is retried on the next run

    // One factory per probe so WARM runs reuse connections (OkHttp's Address equality compares it).
    private val socketFactory: SSLSocketFactory by lazy {
        SSLContext.getInstance("TLS", provider.value).apply { init(null, arrayOf(trust), null) }.socketFactory
    }

    override val library = if (requestPqc) Library.PLAY_SERVICES_PQC else Library.PLAY_SERVICES
    override val libraryVersion = "${OkHttp.VERSION} + Play services ${playServicesVersion ?: "unavailable"}"

    @Suppress("DEPRECATION") // Provider.getVersion(); getVersionStr() needs API 33
    override val tlsProviderLabel: String?
        get() = if (provider.isInitialized()) {
            provider.value.let { "${it.name} ${it.version} (Play services ${playServicesVersion ?: "unavailable"})" }
        } else "${PlayServicesTls.PROVIDER_NAME} (unavailable)"

    override fun customize(builder: OkHttpClient.Builder): OkHttpClient.Builder =
        builder.sslSocketFactory(socketFactory, trust)

    override suspend fun execute(client: OkHttpClient, url: String): HttpReply =
        if (requestPqc) withNamedGroups(PQC_NAMED_GROUPS) { executeGet(client, url) } else executeGet(client, url)
}

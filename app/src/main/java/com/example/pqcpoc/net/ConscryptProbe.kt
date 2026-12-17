package com.example.pqcpoc.net

import com.example.pqcpoc.model.Library
import okhttp3.OkHttp
import okhttp3.OkHttpClient
import org.conscrypt.Conscrypt
import java.net.Socket
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * OkHttp over a bundled Conscrypt provider. The provider is private to this probe - never installed with
 * Security.insertProviderAt - so OkHttp and Retrofit runs keep the platform TLS. Certificate validation is
 * unchanged: the platform default trust manager plus OkHttp's default hostname verifier (TC10).
 */
class ConscryptProbe(baseClient: OkHttpClient) : OkHttpBasedProbe(baseClient) {
    private val conscryptVersion = TlsProviders.bundledConscryptVersion()
    private val trust = TlsProviders.platformDefaultTrustManager()

    // Lazy: Conscrypt.newProvider() loads native code, so the first use happens inside a run on the IO thread.
    private val sslContext: SSLContext by lazy {
        SSLContext.getInstance("TLS", Conscrypt.newProvider()).apply { init(null, arrayOf(trust), null) }
    }

    // One factory per probe: Conscrypt returns a new, non-equal factory on every call, and OkHttp's Address
    // equality compares it, so a fresh one per run would defeat WARM connection reuse.
    private val socketFactory: SSLSocketFactory by lazy { sslContext.socketFactory }

    override val library = Library.CONSCRYPT
    override val libraryVersion = "${OkHttp.VERSION} + $conscryptVersion"
    override val tlsProviderLabel: String? = "Conscrypt $conscryptVersion (bundled)"

    override fun customize(builder: OkHttpClient.Builder): OkHttpClient.Builder =
        builder.sslSocketFactory(socketFactory, trust)

    override fun localGroup(socket: Socket): String? =
        (socket as? SSLSocket)?.takeIf { Conscrypt.isConscrypt(it) }?.let { Conscrypt.getGroupName(it) }

    override suspend fun execute(client: OkHttpClient, url: String): HttpReply = executeGet(client, url)
}

package com.example.pqcpoc.net

import com.example.pqcpoc.model.Library
import okhttp3.OkHttp
import okhttp3.OkHttpClient
import org.conscrypt.Conscrypt
import java.net.Socket
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket

/**
 * OkHttp over a bundled Conscrypt provider. The provider is private to this probe - never installed with
 * Security.insertProviderAt - so OkHttp and Retrofit runs keep the platform TLS. Certificate validation is
 * unchanged: the platform default trust manager plus OkHttp's default hostname verifier (TC10).
 */
class ConscryptProbe(baseClient: OkHttpClient) : OkHttpBasedProbe(baseClient) {
    private val conscryptVersion = TlsProviders.bundledConscryptVersion()
    private val trust = TlsProviders.platformDefaultTrustManager()
    private val sslContext: SSLContext = SSLContext.getInstance("TLS", Conscrypt.newProvider()).apply {
        init(null, arrayOf(trust), null)
    }

    override val library = Library.CONSCRYPT
    override val libraryVersion = "${OkHttp.VERSION} + $conscryptVersion"
    override val tlsProviderLabel: String? = "Conscrypt $conscryptVersion (bundled)"

    override fun customize(builder: OkHttpClient.Builder): OkHttpClient.Builder =
        builder.sslSocketFactory(sslContext.socketFactory, trust)

    override fun localGroup(socket: Socket): String? =
        (socket as? SSLSocket)?.takeIf { Conscrypt.isConscrypt(it) }?.let { Conscrypt.getGroupName(it) }

    override suspend fun execute(client: OkHttpClient, url: String): HttpReply = executeGet(client, url)
}

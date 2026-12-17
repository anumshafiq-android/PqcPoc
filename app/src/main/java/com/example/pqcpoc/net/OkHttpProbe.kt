package com.example.pqcpoc.net

import com.example.pqcpoc.model.Library
import okhttp3.OkHttp
import okhttp3.OkHttpClient
import okhttp3.Request

/** One GET; the response body is read capped at MAX_BODY_BYTES. Shared by every OkHttp-based probe. */
internal fun executeGet(client: OkHttpClient, url: String): HttpReply {
    val request = Request.Builder().url(url).get().build()
    return client.newCall(request).execute().use { r ->
        HttpReply(
            code = r.code,
            protocol = r.protocol.toString(),
            body = r.body?.let { readCapped(it) }, // body is nullable in OkHttp 4, non-null in 5; ?. compiles for both
            tlsVersion = r.handshake?.tlsVersion?.javaName,
            cipherSuite = r.handshake?.cipherSuite?.javaName,
        )
    }
}

/** OkHttp on the phone's own TLS. With [requestPqc], the request runs with jdk.tls.namedGroups=X25519MLKEM768,X25519. */
class OkHttpProbe(
    baseClient: OkHttpClient,
    private val requestPqc: Boolean = false,
    private val pin: PlatformTlsPin = if (requestPqc) PlatformTlsPin.sharedPqc else PlatformTlsPin.shared,
) : OkHttpBasedProbe(baseClient) {
    override val library = if (requestPqc) Library.OKHTTP_PQC else Library.OKHTTP
    override val libraryVersion = OkHttp.VERSION

    override fun customize(builder: OkHttpClient.Builder): OkHttpClient.Builder = pin.applyTo(builder)

    override suspend fun execute(client: OkHttpClient, url: String): HttpReply =
        if (requestPqc) withNamedGroups(PQC_NAMED_GROUPS) { executeGet(client, url) } else executeGet(client, url)
}

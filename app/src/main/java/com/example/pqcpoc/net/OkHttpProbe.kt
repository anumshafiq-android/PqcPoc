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

class OkHttpProbe(baseClient: OkHttpClient) : OkHttpBasedProbe(baseClient) {
    override val library = Library.OKHTTP
    override val libraryVersion = OkHttp.VERSION

    override fun customize(builder: OkHttpClient.Builder): OkHttpClient.Builder = PlatformTlsPin.shared.applyTo(builder)

    override suspend fun execute(client: OkHttpClient, url: String): HttpReply = executeGet(client, url)
}

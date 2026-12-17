package com.example.pqcpoc.net

import com.example.pqcpoc.BuildConfig
import com.example.pqcpoc.model.Library
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttp
import okhttp3.OkHttpClient
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.http.GET
import retrofit2.http.Streaming
import retrofit2.http.Url

interface TraceApi {
    /** @Streaming avoids full buffering of 2xx bodies; Retrofit still fully buffers non-2xx error bodies (accepted limitation). */
    @Streaming @GET suspend fun trace(@Url url: String): Response<ResponseBody>
}

/** Retrofit has no TLS of its own: it runs on the same OkHttp client, pinned to the phone's own provider. */
class RetrofitProbe(
    baseClient: OkHttpClient,
    private val requestPqc: Boolean = false,
    private val pin: PlatformTlsPin = if (requestPqc) PlatformTlsPin.sharedPqc else PlatformTlsPin.shared,
) : OkHttpBasedProbe(baseClient) {
    override val library = if (requestPqc) Library.RETROFIT_PQC else Library.RETROFIT
    override val libraryVersion = "${BuildConfig.RETROFIT_VERSION} (OkHttp ${OkHttp.VERSION})"

    override fun customize(builder: OkHttpClient.Builder): OkHttpClient.Builder = pin.applyTo(builder)

    override suspend fun execute(client: OkHttpClient, url: String): HttpReply =
        if (requestPqc) withNamedGroups(PQC_NAMED_GROUPS) { get(client, url) } else get(client, url)

    private suspend fun get(client: OkHttpClient, url: String): HttpReply {
        val baseUrl = url.toHttpUrl().resolve("/")!!
        val api = Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(client)
            .build()
            .create(TraceApi::class.java)
        val resp = api.trace(url)
        val raw = resp.raw()
        return HttpReply(
            code = resp.code(),
            protocol = raw.protocol.toString(),
            body = (resp.body() ?: resp.errorBody())?.use { readCapped(it) },
            tlsVersion = raw.handshake?.tlsVersion?.javaName,
            cipherSuite = raw.handshake?.cipherSuite?.javaName,
        )
    }
}

package com.example.pqcpoc.net

import com.example.pqcpoc.BuildConfig
import com.example.pqcpoc.model.Library
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.scalars.ScalarsConverterFactory
import retrofit2.http.GET
import retrofit2.http.Url

interface TraceApi {
    @GET suspend fun trace(@Url url: String): Response<String>
}

/** Retrofit has no TLS of its own: it runs on the same OkHttp client and platform provider. */
class RetrofitProbe(baseClient: OkHttpClient) : OkHttpBasedProbe(baseClient) {
    override val library = Library.RETROFIT
    override val libraryVersion = "${BuildConfig.RETROFIT_VERSION} (OkHttp ${BuildConfig.OKHTTP_VERSION})"

    override suspend fun execute(client: OkHttpClient, url: String): HttpReply {
        val baseUrl = url.toHttpUrl().resolve("/")!!
        val api = Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(client)
            .addConverterFactory(ScalarsConverterFactory.create())
            .build()
            .create(TraceApi::class.java)
        val resp = api.trace(url)
        val raw = resp.raw()
        return HttpReply(
            code = resp.code(),
            protocol = raw.protocol.toString(),
            body = resp.body() ?: resp.errorBody()?.string(),
            tlsVersion = raw.handshake?.tlsVersion?.javaName,
            cipherSuite = raw.handshake?.cipherSuite?.javaName,
        )
    }
}

package com.example.pqcpoc.net

import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

object HttpClientFactory {
    /**
     * Default platform TLS: no custom SSLSocketFactory, TrustManager or HostnameVerifier.
     * Never relax certificate validation here (TC10).
     */
    fun create(): OkHttpClient = OkHttpClient.Builder()
        .retryOnConnectionFailure(false) // one run = one attempt
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()
}

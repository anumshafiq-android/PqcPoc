package com.example.pqcpoc.net

import okhttp3.OkHttpClient

/** OkHttp 4 tries one route when retryOnConnectionFailure=false, so nothing to tune. */
internal fun OkHttpClient.Builder.applyFlavorTuning(): OkHttpClient.Builder = this

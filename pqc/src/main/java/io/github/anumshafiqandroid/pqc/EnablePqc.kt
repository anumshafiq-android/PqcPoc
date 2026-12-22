package io.github.anumshafiqandroid.pqc

import okhttp3.OkHttpClient
import java.net.Socket

internal fun OkHttpClient.Builder.addStatusInterceptors(store: StatusStore, groupOf: (Socket) -> String?) = apply {
    if (interceptors().none { it is CallFailureInterceptor }) addInterceptor(CallFailureInterceptor(store))
    if (networkInterceptors().none { it is ConnectionStatusInterceptor }) {
        addNetworkInterceptor(ConnectionStatusInterceptor(store, groupOf))
    }
}

package io.github.anumshafiqandroid.pqc

import okhttp3.OkHttpClient
import java.net.Socket

internal fun OkHttpClient.Builder.addStatusInterceptors(store: StatusStore, groupOf: (Socket) -> String?) = apply {
    interceptors().removeAll { it is CallFailureInterceptor } // keep it last when called again
    addInterceptor(CallFailureInterceptor(store))
    if (networkInterceptors().none { it is ConnectionStatusInterceptor }) {
        addNetworkInterceptor(ConnectionStatusInterceptor(store, groupOf))
    }
}

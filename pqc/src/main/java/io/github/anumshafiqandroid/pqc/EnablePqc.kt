@file:JvmName("PqcOkHttp")

package io.github.anumshafiqandroid.pqc

import android.util.Log
import okhttp3.OkHttpClient
import java.net.Socket
import javax.net.ssl.KeyManager

/**
 * Offers hybrid post-quantum key exchange (X25519MLKEM768) on this client and reports the result in [Pqc].
 *
 * Call it last, after any other TLS setup and interceptors: it keeps the trust manager, certificate pins and
 * hostname verifier already on the builder. Call it again after adding interceptors to `client.newBuilder()`. If
 * the app uses a client certificate, pass its [keyManagers].
 *
 * If the bundled TLS library cannot load on a device, the client keeps the TLS it had and requests still work.
 * For that case, an app with a client certificate should also set its own `sslSocketFactory` first.
 */
@JvmOverloads
public fun OkHttpClient.Builder.enablePqc(keyManagers: List<KeyManager> = emptyList()): OkHttpClient.Builder {
    addStatusInterceptors(Pqc.store, whileNetworkWatched(ConscryptTls::groupOf))
    if (!networkWatched) Log.w(TAG, "Network changes are not watched in this process yet; status is UNKNOWN until they are")
    val current = build()
    val trust = current.x509TrustManager ?: return this // cleartext-only client
    // Already upgraded: keep the socket factory, because a new one would stop connection reuse.
    if (keyManagers.isEmpty() && ConscryptTls.isOurs(current.sslSocketFactory)) return this
    try {
        sslSocketFactory(ConscryptTls.socketFactory(trust, keyManagers), trust)
    } catch (e: Exception) {
        Log.w(TAG, "PQC is off: bundled TLS is unavailable", e)
    } catch (e: LinkageError) {
        Log.w(TAG, "PQC is off: bundled TLS is unavailable", e)
    }
    return this
}

internal fun OkHttpClient.Builder.addStatusInterceptors(store: StatusStore, groupOf: (Socket) -> String?) = apply {
    interceptors().removeAll { it is CallFailureInterceptor } // keep it last when called again
    addInterceptor(CallFailureInterceptor(store))
    if (networkInterceptors().none { it is ConnectionStatusInterceptor }) {
        addNetworkInterceptor(ConnectionStatusInterceptor(store, groupOf))
    }
}

internal const val TAG = "Pqc"

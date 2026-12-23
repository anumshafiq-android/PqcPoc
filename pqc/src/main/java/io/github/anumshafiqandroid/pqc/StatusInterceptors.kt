package io.github.anumshafiqandroid.pqc

import okhttp3.Interceptor
import okhttp3.Response
import java.net.Socket

/** The host a call is trying to reach now, and whether it got there. One per call, carried as a request tag. */
internal class CurrentHop(@Volatile var host: PqcHost) {
    @Volatile var reached = false

    /** Set when the latest request sent to [host] failed. OkHttp may then retry on a new connection. */
    @Volatile var failure: Throwable? = null
}

/**
 * Application interceptor: marks a host UNKNOWN when a call fails before reaching it. It must be the last one, so
 * that it sees the final URL and each attempt made by the app's own interceptors.
 */
internal class CallFailureInterceptor(private val store: StatusStore) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val hop = CurrentHop(chain.request().url.toPqcHost())
        try {
            return chain.proceed(chain.request().newBuilder().tag(CurrentHop::class.java, hop).build())
        } catch (e: Throwable) {
            // A different error than the one on the connection means that a retry could not connect.
            val failure = hop.failure
            if (!hop.reached || (failure != null && failure !== e)) store.record(hop.host, PqcStatus.UNKNOWN)
            throw e
        }
    }
}

/** Network interceptor: runs once per hop, on new and reused connections, and reads the real socket. */
internal class ConnectionStatusInterceptor(
    private val store: StatusStore,
    private val groupOf: (Socket) -> String?,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val hop = request.tag(CurrentHop::class.java)
        val host = request.url.toPqcHost()
        hop?.host = host
        hop?.reached = true
        hop?.failure = null

        val connection = chain.connection()
        val tls = connection?.handshake()?.tlsVersion
        store.record(host, statusFor(tls, if (tls == null) null else groupOf(connection.socket())))

        val response = try {
            chain.proceed(request)
        } catch (e: Throwable) {
            if (!chain.call().isCanceled()) hop?.failure = e // a cancelled call says nothing about the host
            throw e
        }
        val next = if (response.isRedirect) response.header("Location")?.let(request.url::resolve) else null
        // OkHttp may send a follow-up (redirect, authentication, retry) that has to connect again.
        hop?.host = next?.toPqcHost() ?: host
        hop?.reached = false
        return response
    }
}

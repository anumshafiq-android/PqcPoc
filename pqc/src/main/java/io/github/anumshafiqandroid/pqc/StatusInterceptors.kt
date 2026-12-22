package io.github.anumshafiqandroid.pqc

import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException
import java.net.Socket

/** The host a call is trying to reach now, and whether it got there. One per call, carried as a request tag. */
internal class CurrentHop(@Volatile var host: PqcHost) {
    @Volatile var reached = false
}

/** Application interceptor: marks a host UNKNOWN when a call fails before reaching it. */
internal class CallFailureInterceptor(private val store: StatusStore) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val hop = CurrentHop(chain.request().url.toPqcHost())
        try {
            return chain.proceed(chain.request().newBuilder().tag(CurrentHop::class.java, hop).build())
        } catch (e: IOException) {
            if (!hop.reached) store.record(hop.host, PqcStatus.UNKNOWN)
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

        val connection = chain.connection()
        val tls = connection?.handshake()?.tlsVersion
        store.record(host, statusFor(tls, if (tls == null) null else groupOf(connection.socket())))

        val response = chain.proceed(request)
        val next = if (response.isRedirect) response.header("Location")?.let(request.url::resolve) else null
        if (next != null && hop != null) {
            hop.host = next.toPqcHost()
            hop.reached = false
        }
        return response
    }
}

package com.example.pqcpoc.net

import com.example.pqcpoc.model.ConnMode
import com.example.pqcpoc.model.Library
import com.example.pqcpoc.model.RawOutcome
import com.example.pqcpoc.model.Reuse
import com.example.pqcpoc.model.Timings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URL
import java.security.Security
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SSLContext
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager

/**
 * Android's built-in HttpsURLConnection with the platform's default trust manager and the default hostname verifier.
 * The probe is pinned to the phone's own TLS provider (AndroidOpenSSL) by name, like [PlatformTlsPin]: once Play
 * services' provider is installed app-wide the default SSLSocketFactory can come from it, and the result would be
 * labelled as the platform's TLS while it ran on another stack. Without that provider (JVM unit tests) it falls back
 * to the default factory. Sockets go through a [RecordingSocketFactory]. FRESH uses a new recording factory and
 * disconnects afterwards, so every FRESH run opens a new connection; WARM keeps one factory per host:port and leaves
 * the connection pooled.
 * With [requestPqc], the request runs with jdk.tls.namedGroups=X25519MLKEM768,X25519.
 */
class UrlConnectionProbe(
    private val requestPqc: Boolean,
    // resolved at construction, before Play services' provider can be installed ahead of the platform's
    private val trust: X509TrustManager = TlsProviders.platformDefaultTrustManager(),
    baseFactory: () -> SSLSocketFactory = { pinnedPlatformFactory(trust) },
) : TlsProbe {
    override val library = if (requestPqc) Library.URLCONNECTION_PQC else Library.URLCONNECTION
    override val libraryVersion = "built-in"

    private val base: SSLSocketFactory by lazy(baseFactory)
    private val warmFactories = ConcurrentHashMap<String, RecordingSocketFactory>()

    override fun onNetworkChanged() = warmFactories.clear()

    override suspend fun run(url: String, mode: ConnMode): RawOutcome = withContext(Dispatchers.IO) {
        val start = System.nanoTime()
        var factory: RecordingSocketFactory? = null
        var createdBefore = 0
        try {
            val u = URL(url)
            val f = if (mode == ConnMode.FRESH) RecordingSocketFactory(base)
            else warmFactories.getOrPut("${u.host}:${u.port.takeIf { it >= 0 } ?: u.defaultPort}") { RecordingSocketFactory(base) }
            factory = f
            createdBefore = f.createdCount()
            val reply = if (requestPqc) withNamedGroups(PQC_NAMED_GROUPS) { get(url, f, mode) } else get(url, f, mode)
            outcome(reply, null, f, createdBefore, start)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            outcome(null, e, factory, createdBefore, start)
        }
    }

    private fun get(url: String, factory: RecordingSocketFactory, mode: ConnMode): HttpReply {
        val conn = URL(url).openConnection() as? HttpsURLConnection
            ?: throw IllegalArgumentException("HttpsURLConnection needs an https:// URL")
        conn.sslSocketFactory = factory
        conn.instanceFollowRedirects = false // one run = one request; a 3xx is reported as-is
        conn.connectTimeout = 15_000
        conn.readTimeout = 15_000
        try {
            val code = conn.responseCode
            // read before the body stream is closed: afterwards the connection no longer exposes it
            val cipherSuite = runCatching { conn.cipherSuite }.getOrNull()
            val stream = if (code >= 400) conn.errorStream else conn.inputStream
            val body = stream?.use { readCapped(it) }
            return HttpReply(
                code = code,
                protocol = "http/1.1",
                body = body,
                tlsVersion = runCatching { factory.last?.socket?.session?.protocol }.getOrNull(),
                cipherSuite = cipherSuite,
            )
        } finally {
            if (mode == ConnMode.FRESH) conn.disconnect()
        }
    }

    private fun outcome(reply: HttpReply?, error: Throwable?, factory: RecordingSocketFactory?, createdBefore: Int, start: Long): RawOutcome {
        val opened = factory != null && factory.createdCount() > createdBefore
        val recorded = if (opened || reply != null) factory?.last else null
        val reused = when {
            opened -> Reuse.NO
            reply != null -> Reuse.YES
            else -> Reuse.UNKNOWN
        }
        val totalMs = (System.nanoTime() - start) / 1_000_000
        // Only a successful run waits for the handshake listener; a failed one must not add a second.
        val handshakeMs = if (opened) recorded?.handshakeMs(if (error == null) 1_000 else 0) else null
        return RawOutcome(
            reply?.code, reply?.protocol, reply?.body, reply?.tlsVersion, reply?.cipherSuite,
            Timings(handshakeMs, totalMs, reused), error,
            tlsProvider = TlsProviders.platformLabel(),
            socketClass = recorded?.socket?.javaClass?.name,
        )
    }

    private companion object {
        fun pinnedPlatformFactory(trust: X509TrustManager): SSLSocketFactory =
            Security.getProvider(PlatformTlsPin.ANDROID_OPENSSL)?.let { p ->
                SSLContext.getInstance("TLS", p)
                    .apply { init(null, arrayOf(trust), null) }.socketFactory
            } ?: HttpsURLConnection.getDefaultSSLSocketFactory()
    }

    private fun readCapped(input: InputStream): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8 * 1024)
        while (out.size() < MAX_BODY_BYTES) {
            val n = input.read(buf, 0, minOf(buf.size.toLong(), MAX_BODY_BYTES - out.size()).toInt())
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toString(Charsets.UTF_8.name())
    }
}

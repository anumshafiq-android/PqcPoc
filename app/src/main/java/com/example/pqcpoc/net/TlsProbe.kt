package com.example.pqcpoc.net

import com.example.pqcpoc.model.ConnMode
import com.example.pqcpoc.model.Library
import com.example.pqcpoc.model.RawOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

internal const val MAX_BODY_BYTES = 65_536L

/** Reads at most MAX_BODY_BYTES as UTF-8. The caller closes the response. */
internal fun readCapped(body: okhttp3.ResponseBody): String {
    val src = body.source()
    src.request(MAX_BODY_BYTES)
    return src.buffer.readUtf8(minOf(src.buffer.size, MAX_BODY_BYTES))
}

interface TlsProbe {
    val library: Library
    val libraryVersion: String
    suspend fun run(url: String, mode: ConnMode): RawOutcome

    /** The network changed: drop any connection kept for WARM runs. */
    fun onNetworkChanged() {}
}

data class HttpReply(
    val code: Int,
    val protocol: String,
    val body: String?,
    val tlsVersion: String?,
    val cipherSuite: String?,
)

/** Shared FRESH/WARM handling, timing and error capture for probes built on OkHttp. */
abstract class OkHttpBasedProbe(private val baseClient: OkHttpClient) : TlsProbe {
    protected abstract suspend fun execute(client: OkHttpClient, url: String): HttpReply

    /** TLS provider this probe uses; platform probes report the platform default. */
    protected open val tlsProviderLabel: String? get() = platformLabel

    /** Lets a probe change the per-run client (e.g. its SSLSocketFactory). Must keep certificate validation. */
    protected open fun customize(builder: OkHttpClient.Builder): OkHttpClient.Builder = builder

    /** Phone-side key-exchange group for this socket, if the TLS stack can report it. */
    protected open fun localGroup(socket: java.net.Socket): String? = null

    override suspend fun run(url: String, mode: ConnMode): RawOutcome = withContext(Dispatchers.IO) {
        if (mode == ConnMode.FRESH) baseClient.connectionPool.evictAll()
        val listener = TimingEventListener(::localGroup)
        try {
            // newBuilder() shares the connection pool, so WARM reuse works across runs.
            val client = customize(baseClient.newBuilder()).eventListener(listener).build()
            val reply = execute(client, url)
            RawOutcome(
                reply.code, reply.protocol, reply.body, reply.tlsVersion, reply.cipherSuite, listener.timings(), null,
                tlsProvider = tlsProviderLabel, kexLocal = listener.kexLocal(), socketClass = listener.socketClass(),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            RawOutcome(
                null, null, null, null, null, listener.timings(), e,
                tlsProvider = tlsProviderLabel, kexLocal = listener.kexLocal(), socketClass = listener.socketClass(),
            )
        }
    }

    private companion object {
        val platformLabel: String by lazy { TlsProviders.platformLabel() }
    }
}

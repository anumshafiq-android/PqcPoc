package com.example.pqcpoc.net

import com.example.pqcpoc.model.ConnMode
import com.example.pqcpoc.model.Library
import com.example.pqcpoc.model.RawOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

interface TlsProbe {
    val library: Library
    val libraryVersion: String
    suspend fun run(url: String, mode: ConnMode): RawOutcome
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

    override suspend fun run(url: String, mode: ConnMode): RawOutcome = withContext(Dispatchers.IO) {
        if (mode == ConnMode.FRESH) baseClient.connectionPool.evictAll()
        val listener = TimingEventListener()
        // newBuilder() shares the connection pool, so WARM reuse works across runs.
        val client = baseClient.newBuilder().eventListener(listener).build()
        try {
            val reply = execute(client, url)
            RawOutcome(reply.code, reply.protocol, reply.body, reply.tlsVersion, reply.cipherSuite, listener.timings(), null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            RawOutcome(null, null, null, null, null, listener.timings(), e)
        }
    }
}

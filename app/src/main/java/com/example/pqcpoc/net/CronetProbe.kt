package com.example.pqcpoc.net

import android.content.Context
import com.example.pqcpoc.model.ConnMode
import com.example.pqcpoc.model.Library
import com.example.pqcpoc.model.RawOutcome
import com.example.pqcpoc.model.Reuse
import com.example.pqcpoc.model.Timings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.chromium.net.CronetEngine
import org.chromium.net.CronetException
import org.chromium.net.RequestFinishedInfo
import org.chromium.net.UrlRequest
import org.chromium.net.UrlResponseInfo
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Handshake time and reuse from Cronet's request metrics; total time is measured by the probe. */
internal fun cronetTimings(metrics: RequestFinishedInfo.Metrics?, totalMs: Long): Timings {
    val s = metrics?.sslStart
    val e = metrics?.sslEnd
    val reused = when (metrics?.socketReused) {
        true -> Reuse.YES
        false -> Reuse.NO
        null -> Reuse.UNKNOWN
    }
    return Timings(if (s != null && e != null) e.time - s.time else null, totalMs, reused)
}

internal class CronetReply(val code: Int, val protocol: String?, val body: String, val metrics: RequestFinishedInfo.Metrics?, val doneAtNanos: Long)

/** One GET on [engine], blocking until it finishes or [timeoutMs] passes. A 3xx is reported as-is, not followed. */
internal fun cronetGet(engine: CronetEngine, url: String, executor: Executor, timeoutMs: Long): CronetReply {
    val done = CountDownLatch(1)
    val finished = CountDownLatch(1)
    val body = ByteArrayOutputStream()
    val info = AtomicReference<UrlResponseInfo?>()
    val failure = AtomicReference<Throwable?>()
    val metrics = AtomicReference<RequestFinishedInfo.Metrics?>()
    val redirected = AtomicBoolean(false)

    val callback = object : UrlRequest.Callback() {
        override fun onRedirectReceived(request: UrlRequest, responseInfo: UrlResponseInfo, newLocationUrl: String) {
            info.set(responseInfo); redirected.set(true); request.cancel()
        }
        override fun onResponseStarted(request: UrlRequest, responseInfo: UrlResponseInfo) {
            info.set(responseInfo); request.read(ByteBuffer.allocateDirect(16 * 1024))
        }
        override fun onReadCompleted(request: UrlRequest, responseInfo: UrlResponseInfo, byteBuffer: ByteBuffer) {
            byteBuffer.flip()
            val n = minOf((MAX_BODY_BYTES - body.size()).toInt().coerceAtLeast(0), byteBuffer.remaining())
            if (n > 0) ByteArray(n).also { byteBuffer.get(it); body.write(it) }
            byteBuffer.clear()
            request.read(byteBuffer)
        }
        override fun onSucceeded(request: UrlRequest, responseInfo: UrlResponseInfo) { info.set(responseInfo); done.countDown() }
        override fun onFailed(request: UrlRequest, responseInfo: UrlResponseInfo?, error: CronetException) { failure.set(error); done.countDown() }
        override fun onCanceled(request: UrlRequest, responseInfo: UrlResponseInfo?) {
            if (!redirected.get()) failure.set(InterruptedIOException("timeout"))
            done.countDown()
        }
    }
    val listener = object : RequestFinishedInfo.Listener(executor) {
        override fun onRequestFinished(requestInfo: RequestFinishedInfo) { metrics.set(requestInfo.metrics); finished.countDown() }
    }
    val request = engine.newUrlRequestBuilder(url, callback, executor)
        .setHttpMethod("GET")
        .disableCache()
        .setRequestFinishedListener(listener)
        .build()
    request.start()
    if (!done.await(timeoutMs, TimeUnit.MILLISECONDS)) {
        request.cancel()
        done.await(5, TimeUnit.SECONDS)
        throw InterruptedIOException("timeout")
    }
    val doneAt = System.nanoTime() // the metrics wait below is not part of the request time
    finished.await(2, TimeUnit.SECONDS) // metrics arrive just after the callback
    failure.get()?.let { throw it }
    val i = info.get() ?: throw IOException("Cronet returned no response")
    return CronetReply(i.httpStatusCode, i.negotiatedProtocol?.takeIf { it.isNotEmpty() }, body.toString(Charsets.UTF_8.name()), metrics.get(), doneAt)
}

/**
 * Cronet's own UrlRequest API on an engine from [source]. FRESH shuts the engine down and builds a new one, so the
 * run opens a new connection; WARM reuses the engine. Cronet has no setting for key-exchange groups, so there is no
 * PQC-requested variant. Cronet has no Java socket: socketClass records the provider name instead.
 */
class CronetProbe(private val context: Context, private val source: CronetSource) : TlsProbe {
    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private val lock = Any() // guards engine: close() can come from another thread while a run is going
    @Volatile private var engine: CronetEngine? = null
    @Volatile private var engineLabel: String? = null

    override val library = when (source) {
        CronetSource.PLAY_SERVICES -> Library.CRONET_PLAY
        CronetSource.EMBEDDED -> Library.CRONET_EMBEDDED
    }
    override val libraryVersion: String get() = engineLabel ?: "Cronet (not started)"

    override suspend fun run(url: String, mode: ConnMode): RawOutcome = withContext(Dispatchers.IO) {
        var start = System.nanoTime()
        try {
            val e = engineFor(mode)
            start = System.nanoTime() // engine start-up is not part of the request time
            val reply = cronetGet(e, url, executor, TIMEOUT_MS)
            val totalMs = (reply.doneAtNanos - start) / 1_000_000
            RawOutcome(
                reply.code, reply.protocol, reply.body, null, null, cronetTimings(reply.metrics, totalMs), null,
                tlsProvider = engineLabel, socketClass = source.providerName,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            RawOutcome(
                null, null, null, null, null, Timings(null, (System.nanoTime() - start) / 1_000_000, Reuse.UNKNOWN), e,
                tlsProvider = engineLabel ?: "${source.providerName} (unavailable)", socketClass = null,
            )
        }
    }

    private fun engineFor(mode: ConnMode): CronetEngine = synchronized(lock) {
        if (mode == ConnMode.FRESH) shutdownEngine()
        engine ?: CronetEngines.create(context, source).also {
            engine = it
            engineLabel = "Cronet ${it.versionString} (${source.providerName})"
        }
    }

    override fun onNetworkChanged() = shutdownEngine()

    private fun shutdownEngine() = synchronized(lock) {
        runCatching { engine?.shutdown() }
        engine = null
        engineLabel = null
    }

    /** Releases the engine and its thread; call when the app is done with the probe. Safe to call more than once. */
    fun close() = synchronized(lock) {
        shutdownEngine()
        executor.shutdown()
    }

    private companion object {
        const val TIMEOUT_MS = 30_000L
    }
}

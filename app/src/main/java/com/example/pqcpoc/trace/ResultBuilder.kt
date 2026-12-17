package com.example.pqcpoc.trace

import com.example.pqcpoc.model.*

object ResultBuilder {
    const val NON_TRACE_PREFIX = "[non-trace"

    fun build(
        runId: Int,
        timestampUtcMillis: Long,
        library: Library,
        libraryVersion: String,
        mode: ConnMode,
        network: NetworkSnapshot,
        url: String,
        raw: RawOutcome,
    ): ProbeResult {
        val traceLike = isTraceLike(raw.body)
        val trace = if (traceLike) TraceParser.parse(raw.body) else emptyMap() // never read kex from HTML/free text
        val kex = trace["kex"]
        return ProbeResult(
            runId = runId,
            timestampUtcMillis = timestampUtcMillis,
            library = library,
            libraryVersion = libraryVersion,
            mode = mode,
            url = url,
            network = network,
            httpCode = raw.httpCode,
            httpProtocol = trace["http"] ?: raw.httpProtocol,
            tlsVersionTrace = trace["tls"],
            tlsVersionLocal = raw.tlsVersionLocal,
            cipherSuite = raw.cipherSuite,
            kex = kex,
            colo = trace["colo"],
            timings = raw.timings,
            status = KexClassifier.classify(kex, raw.error),
            errorClass = raw.error?.javaClass?.simpleName,
            errorMessage = raw.error?.let { ErrorDescriber.describe(it) },
            rawTraceRedacted = when {
                raw.body == null -> null
                traceLike -> Redactor.redactTrace(raw.body)
                else -> "$NON_TRACE_PREFIX response hidden, ${raw.body.length} chars]"
            },
            tlsProvider = raw.tlsProvider,
            kexLocal = raw.kexLocal,
            socketClass = raw.socketClass,
        )
    }

    private val TRACE_LINE = Regex("^[A-Za-z0-9_-]+\\s*=.*$")

    /** True only when every non-blank line is a key=value trace line; HTML/free text is never stored. */
    private fun isTraceLike(body: String?): Boolean {
        if (body.isNullOrBlank()) return false
        return body.lines().map { it.trim() }.filter { it.isNotEmpty() }.all { TRACE_LINE.matches(it) }
    }
}

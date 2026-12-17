package com.example.pqcpoc.trace

import com.example.pqcpoc.model.*

object ResultBuilder {
    fun build(
        runId: Int,
        timestampUtcMillis: Long,
        library: Library,
        libraryVersion: String,
        mode: ConnMode,
        network: NetworkSnapshot,
        raw: RawOutcome,
    ): ProbeResult {
        val trace = TraceParser.parse(raw.body)
        val kex = trace["kex"]
        return ProbeResult(
            runId = runId,
            timestampUtcMillis = timestampUtcMillis,
            library = library,
            libraryVersion = libraryVersion,
            mode = mode,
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
                isTraceLike(raw.body) -> Redactor.redactTrace(raw.body)
                else -> "[non-trace response hidden, ${raw.body.length} chars]"
            },
        )
    }

    private val TRACE_LINE = Regex("^[A-Za-z0-9_-]+\\s*=.*$")

    /** True only when every non-blank line is a key=value trace line; HTML/free text is never stored. */
    private fun isTraceLike(body: String?): Boolean {
        if (body.isNullOrBlank()) return false
        return body.lines().map { it.trim() }.filter { it.isNotEmpty() }.all { TRACE_LINE.matches(it) }
    }
}

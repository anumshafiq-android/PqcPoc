package com.example.pqcpoc.trace

/** Parses Cloudflare's plain-text `key=value` trace response. */
object TraceParser {
    fun parse(body: String?): Map<String, String> {
        if (body.isNullOrBlank()) return emptyMap()
        return body.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && '=' in it }
            .associate { line ->
                val i = line.indexOf('=')
                line.substring(0, i).trim() to line.substring(i + 1).trim()
            }
    }
}

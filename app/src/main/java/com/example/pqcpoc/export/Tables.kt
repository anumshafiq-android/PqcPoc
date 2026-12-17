package com.example.pqcpoc.export

import com.example.pqcpoc.model.DeviceInfo
import com.example.pqcpoc.model.Library
import com.example.pqcpoc.model.NetworkSnapshot
import com.example.pqcpoc.model.ProbeResult
import com.example.pqcpoc.model.Status
import com.example.pqcpoc.results.Stats
import com.example.pqcpoc.trace.ErrorDescriber
import com.example.pqcpoc.trace.ResultBuilder
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

internal fun displayUrl(url: String): String =
    url.toHttpUrlOrNull()?.let { "${it.scheme}://${it.host}${it.encodedPath}" } ?: url

object Tables {
    const val NA = "Unavailable"
    private val dateTime = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'UTC'").withZone(ZoneOffset.UTC)
    private val timeOnly = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneOffset.UTC)
    private val HISTORY_COLUMNS = listOf(
        "#", "Time (UTC)", "Library", "Mode", "TLS", "kex", "Status", "Handshake ms", "Total ms", "Reused", "Network",
    )

    fun result(r: ProbeResult, device: DeviceInfo, networkLabel: String): Table {
        val net = if (r.networkChangedDuringBatch) "$networkLabel (network changed during batch)" else networkLabel
        val connection = if (r.status == Status.FAILED) "Failed / ${r.httpCode ?: NA}"
        else "Connected / HTTP ${r.httpCode ?: NA} ${r.httpProtocol.orEmpty()}".trim()
        val fields = mutableListOf(
            "Timestamp / Run" to "${dateTime.format(Instant.ofEpochMilli(r.timestampUtcMillis))} / Run #${r.runId}",
            "Device / OS" to device.deviceLine,
            "Networking / Endpoint" to "${r.library.label} ${r.libraryVersion} / ${displayUrl(r.url)}",
            "TLS provider" to (r.tlsProvider ?: device.tlsProvider),
            "TLS socket" to (r.socketClass ?: NA),
            "Connection mode" to r.mode.name,
            "Network / Wi-Fi name" to net,
            "Connection status / HTTP" to connection,
            "TLS version" to if (r.tlsVersionTrace == null && r.tlsVersionLocal == null) NA
                else "${r.tlsVersionTrace ?: NA} (local: ${r.tlsVersionLocal ?: NA})",
            "Key exchange group" to keyExchangeText(r),
            "Cipher suite" to (r.cipherSuite ?: NA),
            "Certificate validation" to certificateText(r),
            "Handshake / total request" to "${r.timings.handshakeMs?.let { "$it ms" } ?: NA} / ${r.timings.totalMs} ms",
            "Session reused" to r.timings.reused.label,
            "Verification source" to if (r.rawTraceRedacted != null && !r.rawTraceRedacted.startsWith(ResultBuilder.NON_TRACE_PREFIX) && r.kex != null)
                (r.url.toHttpUrlOrNull()?.let { "Trace response from ${it.host}: tls, kex" } ?: "Trace response: tls, kex") else NA,
            "Status" to r.status.label,
        )
        r.errorMessage?.let { fields += "Error" to listOfNotNull(r.errorClass, it).joinToString(": ") }
        fields += "Raw trace (redacted)" to (r.rawTraceRedacted ?: NA)
        return Table(
            title = "PQC Handshake Evidence - ${r.library.label} ${r.mode.name}",
            headerLines = emptyList(),
            columns = listOf("Field", "Value"),
            rows = fields.map { (k, v) -> TableRow(listOf(k, v), if (k == "Status") r.status else null) },
            statusColumn = 1,
            footerLines = emptyList(),
        )
    }

    fun history(results: List<ProbeResult>, device: DeviceInfo, networkLabel: (NetworkSnapshot) -> String): Table {
        val rows = results.map { r ->
            TableRow(
                listOf(
                    r.runId.toString(),
                    timeOnly.format(Instant.ofEpochMilli(r.timestampUtcMillis)),
                    r.library.label,
                    r.mode.name,
                    r.tlsVersionTrace ?: r.tlsVersionLocal ?: NA,
                    r.kex ?: NA,
                    r.status.label,
                    r.timings.handshakeMs?.toString() ?: NA,
                    r.timings.totalMs.toString(),
                    r.timings.reused.label,
                    networkLabel(r.network) + if (r.networkChangedDuringBatch) " *" else "",
                ),
                r.status,
            )
        }
        val summary = Stats.summarize(results).map { g ->
            "${g.library.label} ${g.mode.name} | ${networkLabel(g.network)} | n=${g.count} ok=${g.ok}/${g.count}" +
                " | avg=${fmt(g.avgMs)} | median=${fmt(g.medianMs)} | kex=${g.kexValues.joinToString("/").ifEmpty { NA }}"
        }
        val footer = buildList {
            if (summary.isNotEmpty()) {
                add("Summary per library / mode / network (ok = connection succeeded, not necessarily PQC; avg/median = total request time over ok runs):")
                addAll(summary)
            }
            if (results.any { it.networkChangedDuringBatch }) add("* network changed during batch")
        }
        return Table(
            title = "PQC Handshake History",
            headerLines = buildList {
                add("Device: ${device.deviceLine}")
                add("TLS provider: ${device.tlsProvider}")
                add("OkHttp ${device.okHttpVersion} / Retrofit ${device.retrofitVersion}")
                results.filter { it.library == Library.CONSCRYPT }.mapNotNull { it.tlsProvider }.distinct()
                    .takeIf { it.isNotEmpty() }
                    ?.let { add("Bundled TLS (${Library.CONSCRYPT.label} rows): ${it.joinToString(", ")}") }
                results.filter { it.library == Library.PLAY_SERVICES || it.library == Library.PLAY_SERVICES_PQC }
                    .mapNotNull { it.tlsProvider }.distinct()
                    .takeIf { it.isNotEmpty() }
                    ?.let { add("Play services TLS (both Play services options): ${it.joinToString(", ")}") }
                listOf(Library.CRONET_PLAY, Library.CRONET_EMBEDDED).forEach { lib ->
                    results.filter { it.library == lib }.mapNotNull { it.tlsProvider }.distinct()
                        .takeIf { it.isNotEmpty() }
                        ?.let { add("${lib.label}: ${it.joinToString(", ")}") }
                }
                results.mapNotNull { r -> r.socketClass?.let { r.library.label to it } }.distinct()
                    .takeIf { it.isNotEmpty() }
                    ?.let { pairs -> add("TLS sockets: " + pairs.joinToString("; ") { "${it.first} = ${it.second}" }) }
                if (results.isNotEmpty()) {
                    val hosts = results.map { it.url.toHttpUrlOrNull()?.host ?: it.url }.toSet()
                    add(if (hosts.size == 1) "Endpoint: ${displayUrl(results.first().url)}" else "Endpoint: multiple — see per-run result files")
                }
            },
            columns = HISTORY_COLUMNS,
            rows = rows,
            statusColumn = 6,
            footerLines = footer,
        )
    }

    /** Cloudflare's kex, plus the phone-side group when the TLS stack reports one. Status never depends on the local value. */
    private fun keyExchangeText(r: ProbeResult): String {
        val local = r.kexLocal ?: return r.kex ?: NA
        val differs = r.kex != null && r.kex != local
        return "${r.kex ?: NA} (local: $local${if (differs) " — differs" else ""})"
    }

    private fun certificateText(r: ProbeResult) = when {
        r.status != Status.FAILED -> "Passed (default, not modified)"
        r.errorMessage?.startsWith(ErrorDescriber.CERT_FAILED) == true -> "Failed (default validation rejected the certificate)"
        else -> "$NA (connection failed)"
    }

    private fun fmt(v: Double?) = v?.let { String.format(Locale.US, "%.1f ms", it) } ?: NA
}

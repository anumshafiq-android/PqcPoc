package com.example.pqcpoc.export

import com.example.pqcpoc.model.DeviceInfo
import com.example.pqcpoc.model.NetworkSnapshot
import com.example.pqcpoc.model.ProbeResult
import com.example.pqcpoc.model.Status
import com.example.pqcpoc.results.Stats
import com.example.pqcpoc.trace.ErrorDescriber
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

object Tables {
    const val NA = "Unavailable"
    private val dateTime = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'UTC'").withZone(ZoneOffset.UTC)
    private val timeOnly = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneOffset.UTC)
    private val HISTORY_COLUMNS = listOf(
        "#", "Time", "Library", "Mode", "TLS", "kex", "Status", "Handshake ms", "Total ms", "Reused", "Network",
    )

    fun result(r: ProbeResult, device: DeviceInfo, networkLabel: String): Table {
        val net = if (r.networkChangedDuringBatch) "$networkLabel (network changed during batch)" else networkLabel
        val connection = if (r.status == Status.FAILED) "Failed / $NA"
        else "Successful / ${r.httpCode ?: NA} ${r.httpProtocol.orEmpty()}".trim()
        val fields = mutableListOf(
            "Timestamp / Run" to "${dateTime.format(Instant.ofEpochMilli(r.timestampUtcMillis))} / Run #${r.runId}",
            "Device / OS" to device.deviceLine,
            "Networking / Endpoint" to "${r.library.label} ${r.libraryVersion} / Cloudflare trace",
            "TLS provider" to device.tlsProvider,
            "Connection mode" to r.mode.name,
            "Network / Wi-Fi name" to net,
            "Connection status / HTTP" to connection,
            "TLS version" to if (r.tlsVersionTrace == null && r.tlsVersionLocal == null) NA
                else "${r.tlsVersionTrace ?: NA} (local: ${r.tlsVersionLocal ?: NA})",
            "Key exchange group" to (r.kex ?: NA),
            "Cipher suite" to (r.cipherSuite ?: NA),
            "Certificate validation" to certificateText(r),
            "Handshake / total request" to "${r.timings.handshakeMs?.let { "$it ms" } ?: NA} / ${r.timings.totalMs} ms",
            "Session reused" to r.timings.reused.label,
            "Verification source" to "Cloudflare trace response: tls, kex",
            "Status" to r.status.label,
        )
        r.errorMessage?.let { fields += "Error" to "${r.errorClass}: $it" }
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
                    r.tlsVersionTrace ?: NA,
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
                " | avg=${fmt(g.avgMs)} ms | median=${fmt(g.medianMs)} ms | kex=${g.kexValues.joinToString("/").ifEmpty { NA }}"
        }
        val footer = buildList {
            if (summary.isNotEmpty()) {
                add("Summary per library / mode / network (timings over successful runs):")
                addAll(summary)
            }
            if (results.any { it.networkChangedDuringBatch }) add("* network changed during batch")
        }
        return Table(
            title = "PQC Handshake History",
            headerLines = listOf(
                "Device: ${device.deviceLine}",
                "TLS provider: ${device.tlsProvider}",
                "OkHttp ${device.okHttpVersion} / Retrofit ${device.retrofitVersion}",
            ),
            columns = HISTORY_COLUMNS,
            rows = rows,
            statusColumn = 6,
            footerLines = footer,
        )
    }

    private fun certificateText(r: ProbeResult) = when {
        r.status != Status.FAILED -> "Passed (default, not modified)"
        r.errorMessage?.startsWith(ErrorDescriber.CERT_FAILED) == true -> "Failed (default validation rejected the certificate)"
        else -> "$NA (connection failed)"
    }

    private fun fmt(v: Double?) = v?.let { String.format(Locale.US, "%.1f", it) } ?: NA
}

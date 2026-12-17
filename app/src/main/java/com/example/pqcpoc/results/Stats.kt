package com.example.pqcpoc.results

import com.example.pqcpoc.model.ConnMode
import com.example.pqcpoc.model.Library
import com.example.pqcpoc.model.NetworkSnapshot
import com.example.pqcpoc.model.ProbeResult
import com.example.pqcpoc.model.Status

data class GroupStats(
    val library: Library,
    val mode: ConnMode,
    val network: NetworkSnapshot,
    val count: Int,
    val ok: Int,
    val avgMs: Double?,
    val medianMs: Double?,
    val kexValues: List<String>,
)

object Stats {
    fun average(values: List<Long>): Double? = if (values.isEmpty()) null else values.average()

    fun median(values: List<Long>): Double? {
        if (values.isEmpty()) return null
        val s = values.sorted()
        val m = s.size / 2
        return if (s.size % 2 == 1) s[m].toDouble() else (s[m - 1] + s[m]) / 2.0
    }

    /** One group per library + mode + network. "ok" = not FAILED; timings use ok runs only. */
    fun summarize(results: List<ProbeResult>): List<GroupStats> =
        results.groupBy { Triple(it.library, it.mode, it.network.key) }.values.map { group ->
            val ok = group.filter { it.status != Status.FAILED }
            val times = ok.map { it.timings.totalMs }
            GroupStats(
                library = group[0].library,
                mode = group[0].mode,
                network = group[0].network,
                count = group.size,
                ok = ok.size,
                avgMs = average(times),
                medianMs = median(times),
                kexValues = group.mapNotNull { it.kex }.distinct().sorted(),
            )
        }
}

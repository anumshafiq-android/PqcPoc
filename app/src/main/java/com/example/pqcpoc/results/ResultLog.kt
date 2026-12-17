package com.example.pqcpoc.results

import com.example.pqcpoc.model.ProbeResult

class ResultLog {
    private val results = mutableListOf<ProbeResult>()
    private var lastId = 0

    @Synchronized fun nextRunId(): Int = ++lastId
    @Synchronized fun add(r: ProbeResult) { results += r }
    @Synchronized fun all(): List<ProbeResult> = results.toList()
    @Synchronized fun clear() { results.clear(); lastId = 0 }
}

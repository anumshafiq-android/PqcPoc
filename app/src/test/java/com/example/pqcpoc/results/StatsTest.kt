package com.example.pqcpoc.results

import com.example.pqcpoc.model.ConnMode
import com.example.pqcpoc.model.Library
import com.example.pqcpoc.model.Status
import com.example.pqcpoc.sampleResult
import com.example.pqcpoc.wifi
import org.junit.Assert.*
import org.junit.Test

class StatsTest {
    @Test fun medianOddEvenEmpty() {
        assertEquals(3.0, Stats.median(listOf(5L, 1L, 3L))!!, 0.0)
        assertEquals(2.5, Stats.median(listOf(4L, 1L, 3L, 2L))!!, 0.0)
        assertNull(Stats.median(emptyList()))
    }

    @Test fun average() {
        assertEquals(2.5, Stats.average(listOf(1L, 2L, 3L, 4L))!!, 0.0)
        assertNull(Stats.average(emptyList()))
    }

    @Test fun groupsByLibraryModeAndNetwork() {
        val results = listOf(
            sampleResult(runId = 1, network = wifi("A"), totalMs = 100),
            sampleResult(runId = 2, network = wifi("A"), totalMs = 300),
            sampleResult(runId = 3, network = wifi("B"), totalMs = 50, kex = "X25519", status = Status.CLASSICAL),
            sampleResult(runId = 4, library = Library.RETROFIT, network = wifi("A"), totalMs = 70),
            sampleResult(runId = 5, mode = ConnMode.WARM, network = wifi("A"), totalMs = 20),
        )
        val groups = Stats.summarize(results)
        assertEquals(4, groups.size)
        val a = groups.first { it.library == Library.OKHTTP && it.mode == ConnMode.FRESH && it.network.name == "A" }
        assertEquals(2, a.count)
        assertEquals(200.0, a.avgMs!!, 0.0)
        assertEquals(listOf("X25519MLKEM768"), a.kexValues)
        val b = groups.first { it.network.name == "B" }
        assertEquals(listOf("X25519"), b.kexValues)
    }

    @Test fun failuresCountAgainstSuccessAndAreExcludedFromTiming() {
        val results = listOf(
            sampleResult(runId = 1, totalMs = 100),
            sampleResult(runId = 2, totalMs = 15000, status = Status.FAILED, kex = null, errorMessage = "Timeout: t"),
        )
        val g = Stats.summarize(results).single()
        assertEquals(2, g.count)
        assertEquals(1, g.ok)
        assertEquals(100.0, g.avgMs!!, 0.0)
    }

    @Test fun resultLogNumbersRunsAndClears() {
        val log = ResultLog()
        assertEquals(1, log.nextRunId())
        assertEquals(2, log.nextRunId())
        log.add(sampleResult())
        assertEquals(1, log.all().size)
        log.clear()
        assertTrue(log.all().isEmpty())
        assertEquals(1, log.nextRunId())
    }
}

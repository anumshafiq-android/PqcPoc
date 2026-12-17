package com.example.pqcpoc.export

import com.example.pqcpoc.model.Status
import com.example.pqcpoc.sampleDevice
import com.example.pqcpoc.sampleResult
import com.example.pqcpoc.trace.ErrorDescriber
import org.junit.Assert.*
import org.junit.Test

class TablesTest {
    private fun value(t: Table, field: String) = t.rows.first { it.cells[0] == field }.cells[1]

    @Test fun resultTableHasAllFieldsInOrder() {
        val t = Tables.result(sampleResult(), sampleDevice(), "Wi-Fi \"Office\"")
        assertEquals(listOf("Field", "Value"), t.columns)
        assertEquals(
            listOf(
                "Timestamp / Run", "Device / OS", "Networking / Endpoint", "TLS provider", "Connection mode",
                "Network / Wi-Fi name", "Connection status / HTTP", "TLS version", "Key exchange group",
                "Cipher suite", "Certificate validation", "Handshake / total request", "Session reused",
                "Verification source", "Status", "Raw trace (redacted)",
            ),
            t.rows.map { it.cells[0] },
        )
        assertEquals("1970-01-01 00:00:00 UTC / Run #1", value(t, "Timestamp / Run"))
        assertEquals("X25519MLKEM768", value(t, "Key exchange group"))
        assertEquals("Passed (default, not modified)", value(t, "Certificate validation"))
        assertEquals("80 ms / 200 ms", value(t, "Handshake / total request"))
        assertEquals(1, t.statusColumn)
        assertEquals(Status.HYBRID, t.rows.first { it.cells[0] == "Status" }.status)
    }

    @Test fun unmeasuredValuesShowUnavailable() {
        val t = Tables.result(sampleResult(handshakeMs = null), sampleDevice(), "x")
        assertEquals("Unavailable / 200 ms", value(t, "Handshake / total request"))
    }

    @Test fun failedRunShowsErrorRowAndCertificateFailure() {
        val r = sampleResult(status = Status.FAILED, kex = null, errorMessage = "${ErrorDescriber.CERT_FAILED}: expired")
        val t = Tables.result(r, sampleDevice(), "x")
        assertEquals("Failed / Unavailable", value(t, "Connection status / HTTP"))
        assertTrue(value(t, "Certificate validation").startsWith("Failed"))
        assertEquals("SSLHandshakeException: ${ErrorDescriber.CERT_FAILED}: expired", value(t, "Error"))
        assertEquals("Unavailable", value(t, "Key exchange group"))
    }

    @Test fun networkChangeIsMarked() {
        val t = Tables.result(sampleResult(changed = true), sampleDevice(), "Wi-Fi #1")
        assertEquals("Wi-Fi #1 (network changed during batch)", value(t, "Network / Wi-Fi name"))
    }

    @Test fun historyTableHasOneRowPerRunAndSummary() {
        val t = Tables.history(listOf(sampleResult(runId = 1), sampleResult(runId = 2, changed = true)), sampleDevice()) { "Wi-Fi #1" }
        assertEquals(11, t.columns.size)
        assertEquals(2, t.rows.size)
        assertEquals(6, t.statusColumn)
        assertEquals("Wi-Fi #1 *", t.rows[1].cells[10])
        assertTrue(t.footerLines.any { it.contains("n=2") && it.contains("ok=2/2") })
        assertTrue(t.footerLines.any { it.startsWith("*") })
        assertTrue(t.headerLines[0].contains("Pixel 8"))
    }

    @Test fun csvEscapesCommasQuotesAndNewlines() {
        val t = Table("t", emptyList(), listOf("a", "b"), listOf(TableRow(listOf("x,y", "say \"hi\"\nok"))), null, emptyList())
        assertEquals("a,b\n\"x,y\",\"say \"\"hi\"\"\nok\"\n", t.toCsv())
    }

    @Test fun textOutputAlignsColumnsAndKeepsMultilineCells() {
        val t = Table("Title", listOf("h"), listOf("K", "V"), listOf(TableRow(listOf("key", "a\nbb"))), null, listOf("f"))
        assertEquals("Title\nh\n\nK   | V\n----+---\nkey | a\n    | bb\n\nf\n", t.toText())
    }

    @Test fun wrapSplitsNewlinesAndLongLines() {
        assertEquals(listOf("ab", "cd", "e", ""), wrapCell("abcde\n", 2))
    }
}

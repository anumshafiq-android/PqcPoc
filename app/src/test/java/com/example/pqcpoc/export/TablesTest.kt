package com.example.pqcpoc.export

import com.example.pqcpoc.model.Library
import com.example.pqcpoc.model.Status
import com.example.pqcpoc.sampleDevice
import com.example.pqcpoc.sampleResult
import com.example.pqcpoc.trace.ErrorDescriber
import com.example.pqcpoc.trace.ResultBuilder
import org.junit.Assert.*
import org.junit.Test

class TablesTest {
    private fun value(t: Table, field: String) = t.rows.first { it.cells[0] == field }.cells[1]

    @Test fun resultTableHasAllFieldsInOrder() {
        val t = Tables.result(sampleResult(), sampleDevice(), "Wi-Fi \"Office\"")
        assertEquals(listOf("Field", "Value"), t.columns)
        assertEquals(
            listOf(
                "Timestamp / Run", "Device / OS", "Networking / Endpoint", "TLS provider", "TLS socket", "Connection mode",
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
        assertEquals("# t\na,b\n\"x,y\",\"say \"\"hi\"\"\nok\"\n", t.toCsv())
    }

    @Test fun textOutputAlignsColumnsAndKeepsMultilineCells() {
        val t = Table("Title", listOf("h"), listOf("K", "V"), listOf(TableRow(listOf("key", "a\nbb"))), null, listOf("f"))
        assertEquals("Title\nh\n\nK   | V\n----+---\nkey | a\n    | bb\n\nf\n", t.toText())
    }

    @Test fun wrapSplitsNewlinesAndLongLines() {
        assertEquals(listOf("ab", "cd", "e", ""), wrapCell("abcde\n", 2))
    }

    @Test fun nonSuccessHttpIsNotCalledSuccessful() {
        val r = sampleResult(status = Status.UNVERIFIED, kex = null).copy(httpCode = 403)
        assertTrue(value(Tables.result(r, sampleDevice(), "x"), "Connection status / HTTP").startsWith("Connected / HTTP 403"))
    }

    @Test fun footerUnitIsPartOfValueAndUnavailableHasNoUnit() {
        val r = sampleResult(status = Status.FAILED, kex = null, errorMessage = "x")
        val t = Tables.history(listOf(r), sampleDevice()) { "w" }
        assertTrue(t.footerLines.any { it.contains("avg=Unavailable") })
        assertTrue(t.footerLines.none { it.contains("Unavailable ms") })
    }

    @Test fun footerHeadingDefinesTerms() {
        val t = Tables.history(listOf(sampleResult()), sampleDevice()) { "w" }
        assertEquals(
            "Summary per library / mode / network (ok = connection succeeded, not necessarily PQC; avg/median = total request time over ok runs):",
            t.footerLines[0],
        )
    }

    @Test fun verificationSourceOnlyForRealTrace() {
        val r = sampleResult(status = Status.FAILED, kex = null, errorMessage = "x")
        assertEquals("Unavailable", value(Tables.result(r, sampleDevice(), "x"), "Verification source"))
    }

    @Test fun nullErrorClassDoesNotPrintNull() {
        val r = sampleResult(status = Status.FAILED, kex = null, errorMessage = "x").copy(errorClass = null)
        assertEquals("x", value(Tables.result(r, sampleDevice(), "x"), "Error"))
    }

    @Test fun historyTimeColumnIsUtcAndTlsFallsBackToLocal() {
        val r = sampleResult().copy(tlsVersionTrace = null, tlsVersionLocal = "TLSv1.3")
        val t = Tables.history(listOf(r), sampleDevice()) { "w" }
        assertEquals("Time (UTC)", t.columns[1])
        assertEquals("TLSv1.3", t.rows[0].cells[4])
    }

    @Test fun mismatchedRowIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            Table("t", emptyList(), listOf("a", "b"), listOf(TableRow(listOf("x"))), null, emptyList())
        }
    }

    @Test fun carriageReturnsAreHandled() {
        assertEquals(listOf("ab", "cd"), wrapCell("ab\r\ncd", 10))
        val t = Table("t", emptyList(), listOf("a"), listOf(TableRow(listOf("a\rb"))), null, emptyList())
        assertEquals("# t\na\n\"a\rb\"\n", t.toCsv())
    }

    @Test fun endpointShowsActualUrl() {
        val t = Tables.result(sampleResult(url = "https://example.org/x"), sampleDevice(), "w")
        assertEquals("OkHttp 4.12.0 / https://example.org/x", value(t, "Networking / Endpoint"))
    }

    @Test fun verificationSourceNeedsTraceBodyAndKex() {
        val host = java.net.URI(sampleResult().url).host
        assertEquals("Trace response from $host: tls, kex", value(Tables.result(sampleResult(), sampleDevice(), "w"), "Verification source"))
        val hidden = sampleResult(status = Status.UNVERIFIED, kex = null)
            .copy(rawTraceRedacted = "${ResultBuilder.NON_TRACE_PREFIX} response hidden, 10 chars]")
        assertEquals("Unavailable", value(Tables.result(hidden, sampleDevice(), "w"), "Verification source"))
        val noKex = sampleResult(status = Status.UNVERIFIED, kex = null)
        assertEquals("Unavailable", value(Tables.result(noKex, sampleDevice(), "w"), "Verification source"))
    }

    @Test fun endpointOmitsCredentialsAndQuery() {
        val t = Tables.result(sampleResult(url = "https://user:pass@www.cloudflare.com/cdn-cgi/trace?x=1"), sampleDevice(), "w")
        val v = value(t, "Networking / Endpoint")
        assertTrue(v.endsWith("https://www.cloudflare.com/cdn-cgi/trace"))
        assertFalse(v.contains("pass"))
        assertFalse(v.contains("x=1"))
    }

    @Test fun verificationSourceNamesHostFromUrl() {
        val t = Tables.result(sampleResult(url = "https://example.org/x"), sampleDevice(), "w")
        assertEquals("Trace response from example.org: tls, kex", value(t, "Verification source"))
    }

    @Test fun historyShowsEndpointWhenSingleHost() {
        val t = Tables.history(
            listOf(sampleResult(runId = 1, url = "https://example.org/a?q=1"), sampleResult(runId = 2, url = "https://example.org/b")),
            sampleDevice(),
        ) { "w" }
        assertTrue(t.headerLines.contains("Endpoint: https://example.org/a"))
    }

    @Test fun historyShowsMultipleEndpointsWhenHostsDiffer() {
        val t = Tables.history(
            listOf(sampleResult(runId = 1, url = "https://example.org/a"), sampleResult(runId = 2, url = "https://example.com/a")),
            sampleDevice(),
        ) { "w" }
        assertTrue(t.headerLines.contains("Endpoint: multiple — see per-run result files"))
    }

    @Test fun failedStatusLabelIsConnectionFailed() = assertEquals("Connection failed", Status.FAILED.label)

    @Test fun csvCarriesTitleHeaderAndFooterAsComments() {
        val t = Table("Title", listOf("h1", "h2"), listOf("a"), listOf(TableRow(listOf("x"))), null, listOf("f1"))
        assertEquals("# Title\n# h1\n# h2\na\nx\n# f1\n", t.toCsv())
    }

    @Test fun tlsProviderRowUsesTheResultsProvider() {
        val conscrypt = Tables.result(sampleResult(tlsProvider = "Conscrypt 2.10.0 (bundled)"), sampleDevice(), "x")
        assertEquals("Conscrypt 2.10.0 (bundled)", value(conscrypt, "TLS provider"))
        val legacy = Tables.result(sampleResult(), sampleDevice(), "x") // results saved before this field existed
        assertEquals(sampleDevice().tlsProvider, value(legacy, "TLS provider"))
    }

    @Test fun keyExchangeShowsLocalGroupAndFlagsADifference() {
        val same = Tables.result(sampleResult(kexLocal = "X25519MLKEM768"), sampleDevice(), "x")
        assertEquals("X25519MLKEM768 (local: X25519MLKEM768)", value(same, "Key exchange group"))
        val differs = Tables.result(
            sampleResult(status = Status.CLASSICAL, kex = "X25519", kexLocal = "X25519MLKEM768"), sampleDevice(), "x",
        )
        assertEquals("X25519 (local: X25519MLKEM768 — differs)", value(differs, "Key exchange group"))
        val noTrace = Tables.result(sampleResult(status = Status.UNVERIFIED, kex = null, kexLocal = "X25519MLKEM768"), sampleDevice(), "x")
        assertEquals("Unavailable (local: X25519MLKEM768)", value(noTrace, "Key exchange group"))
        val platform = Tables.result(sampleResult(), sampleDevice(), "x")
        assertEquals("X25519MLKEM768", value(platform, "Key exchange group"))
    }

    @Test fun historyNamesBundledTlsOnlyWhenAConscryptRunIsPresent() {
        val plain = Tables.history(listOf(sampleResult()), sampleDevice()) { "n" }
        assertFalse(plain.headerLines.any { it.startsWith("Bundled TLS") })
        val mixed = Tables.history(
            listOf(
                sampleResult(),
                sampleResult(runId = 2, library = Library.CONSCRYPT, tlsProvider = "Conscrypt 2.10.0 (bundled)"),
            ),
            sampleDevice(),
        ) { "n" }
        assertTrue(mixed.headerLines.contains("Bundled TLS (OkHttp + Conscrypt rows): Conscrypt 2.10.0 (bundled)"))
    }

    @Test fun historyListsEveryDistinctBundledProvider() {
        val t = Tables.history(
            listOf(
                sampleResult(runId = 1, library = Library.CONSCRYPT, tlsProvider = "Conscrypt 2.10.0 (bundled)"),
                sampleResult(runId = 2, library = Library.CONSCRYPT, tlsProvider = "Conscrypt 2.10.0 (declared)"),
                sampleResult(runId = 3, library = Library.CONSCRYPT, tlsProvider = "Conscrypt 2.10.0 (bundled)"),
            ),
            sampleDevice(),
        ) { "n" }
        assertTrue(
            t.headerLines.contains(
                "Bundled TLS (OkHttp + Conscrypt rows): Conscrypt 2.10.0 (bundled), Conscrypt 2.10.0 (declared)",
            ),
        )
    }

    @Test fun resultShowsTheSocketClassOrUnavailable() {
        val with = sampleResult(socketClass = "com.google.android.gms.org.conscrypt.Java8EngineSocket")
        assertEquals("com.google.android.gms.org.conscrypt.Java8EngineSocket", value(Tables.result(with, sampleDevice(), "x"), "TLS socket"))
        assertEquals(Tables.NA, value(Tables.result(sampleResult(), sampleDevice(), "x"), "TLS socket"))
    }

    @Test fun historyHeaderNamesPlayServicesProviderAndSocketsPerLibrary() {
        val rows = listOf(
            sampleResult(runId = 1, library = Library.OKHTTP, socketClass = "com.android.org.conscrypt.Java8EngineSocket"),
            sampleResult(runId = 2, library = Library.PLAY_SERVICES, tlsProvider = "GmsCore_OpenSSL 1.0 (Play services 25.0.0)",
                socketClass = "com.google.android.gms.org.conscrypt.Java8EngineSocket"),
            sampleResult(runId = 3, library = Library.PLAY_SERVICES_PQC, tlsProvider = "GmsCore_OpenSSL 1.0 (Play services 25.0.0)",
                socketClass = "com.google.android.gms.org.conscrypt.Java8EngineSocket"),
        )
        val h = Tables.history(rows, sampleDevice()) { "w" }.headerLines
        assertTrue(h.toString(), h.contains("Play services TLS (both Play services options): GmsCore_OpenSSL 1.0 (Play services 25.0.0)"))
        assertTrue(h.toString(), h.contains(
            "TLS sockets: OkHttp = com.android.org.conscrypt.Java8EngineSocket; " +
                "OkHttp + Play services TLS = com.google.android.gms.org.conscrypt.Java8EngineSocket; " +
                "OkHttp + Play services TLS, PQC requested = com.google.android.gms.org.conscrypt.Java8EngineSocket",
        ))
    }

    @Test fun historyHeaderHasNoSocketLineWhenNoneRecorded() {
        val h = Tables.history(listOf(sampleResult()), sampleDevice()) { "w" }.headerLines
        assertTrue(h.none { it.startsWith("TLS sockets:") || it.startsWith("Play services TLS") })
    }

    @Test fun historyHeaderNamesTheCronetEngines() {
        val rows = listOf(
            sampleResult(runId = 1, library = Library.CRONET_PLAY, tlsProvider = "Cronet 141.0 (Google-Play-Services-Cronet-Provider)"),
            sampleResult(runId = 2, library = Library.CRONET_EMBEDDED, tlsProvider = "Cronet 155.0 (App-Packaged-Cronet-Provider)"),
        )
        val h = Tables.history(rows, sampleDevice()) { "w" }.headerLines
        assertTrue(h.toString(), h.contains("Cronet (Play services): Cronet 141.0 (Google-Play-Services-Cronet-Provider)"))
        assertTrue(h.toString(), h.contains("Cronet (embedded): Cronet 155.0 (App-Packaged-Cronet-Provider)"))
    }
}
